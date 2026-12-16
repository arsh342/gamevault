package app.gamevault.ui.numberguess

import android.view.KeyEvent
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.GameOutcome
import app.gamevault.feedback.Feedback
import app.gamevault.ui.TurnGameViewModel
import app.gamevault.ui.components.ActionDock
import app.gamevault.ui.components.GameBoardSurface
import androidx.compose.ui.graphics.graphicsLayer
import app.gamevault.ui.components.GameTopBar
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.VaultButton
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.VaultIconButton
import app.gamevault.ui.components.VaultTextField
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import app.gamevault.ui.components.ResultLine as SharedResultLine

// Feedback / warmth / proximity codes, mirroring the core constants:
// feedback 0 none, 1 too low, 2 too high, 3 correct; warmth 0 none,
// 1 warmer, 2 colder, 3 same distance; proximity 0 none, 1 hot, 2 warm, 3 cold.
private const val FEEDBACK_NONE = 0
private const val FEEDBACK_TOO_LOW = 1
private const val FEEDBACK_TOO_HIGH = 2
private const val FEEDBACK_CORRECT = 3

private const val WARMTH_NONE = 0
private const val WARMTH_WARMER = 1
private const val WARMTH_COLDER = 2
private const val WARMTH_SAME = 3

private const val PROXIMITY_HOT = 1
private const val PROXIMITY_WARM = 2
private const val PROXIMITY_COLD = 3

/** What the screen learned about one guess when it was the latest guess. */
private data class RecordedGuess(
    val chip: Int,
    val semantics: Int,
    val warmth: Int?,
)

private fun feedbackChipWord(feedback: Int): Int? = when (feedback) {
    FEEDBACK_TOO_LOW -> R.string.numberguess_chip_low
    FEEDBACK_TOO_HIGH -> R.string.numberguess_chip_high
    FEEDBACK_CORRECT -> R.string.numberguess_chip_correct
    else -> null
}

private fun feedbackSemanticsWord(feedback: Int): Int? = when (feedback) {
    FEEDBACK_TOO_LOW -> R.string.numberguess_feedback_too_low
    FEEDBACK_TOO_HIGH -> R.string.numberguess_feedback_too_high
    FEEDBACK_CORRECT -> R.string.numberguess_feedback_correct
    else -> null
}

private fun feedbackDisplay(feedback: Int): Int? = when (feedback) {
    FEEDBACK_TOO_LOW -> R.string.numberguess_display_too_low
    FEEDBACK_TOO_HIGH -> R.string.numberguess_display_too_high
    FEEDBACK_CORRECT -> R.string.numberguess_display_correct
    else -> null
}

private fun warmthLabel(warmth: Int): Int? = when (warmth) {
    WARMTH_WARMER -> R.string.numberguess_warmth_warmer
    WARMTH_COLDER -> R.string.numberguess_warmth_colder
    WARMTH_SAME -> R.string.numberguess_warmth_same
    else -> null
}

private fun warmthSemanticsWord(warmth: Int): Int? = when (warmth) {
    WARMTH_WARMER -> R.string.numberguess_warmth_a11y_warmer
    WARMTH_COLDER -> R.string.numberguess_warmth_a11y_colder
    WARMTH_SAME -> R.string.numberguess_warmth_a11y_same
    else -> null
}

private fun proximityWord(proximity: Int): Int? = when (proximity) {
    PROXIMITY_HOT -> R.string.numberguess_proximity_hot
    PROXIMITY_WARM -> R.string.numberguess_proximity_warm
    PROXIMITY_COLD -> R.string.numberguess_proximity_cold
    else -> null
}

private fun proximitySemanticsWord(proximity: Int): Int? = when (proximity) {
    PROXIMITY_HOT -> R.string.numberguess_proximity_a11y_hot
    PROXIMITY_WARM -> R.string.numberguess_proximity_a11y_warm
    PROXIMITY_COLD -> R.string.numberguess_proximity_a11y_cold
    else -> null
}

/**
 * Number Guess (one-seat turn game): pick a value on the slider (or type
 * it), press Guess, and read the too low / too high feedback, the
 * warmer/colder warmth and the Hot/Warm/Cold proximity band. The secret
 * is revealed only once the game is over.
 *
 * Everything renders as a static post-move frame: no animations are
 * load-bearing here (the core decides each guess at submit time).
 */
@Composable
fun NumberGuessScreen(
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

    val board = snapshot.board as? BoardView.NumberGuess
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    val over = snapshot.result != null
    val minGuess = board.minGuess.toInt()
    val maxGuess = board.maxGuess.toInt()
    val guessesUsed = board.guessesUsed.toInt()
    val maxGuesses = board.maxGuesses.toInt().coerceAtLeast(1)
    val guessesLeft = (maxGuesses - guessesUsed).coerceAtLeast(0)
    val history = board.history.map { it.toInt() }
    val lastGuess = board.lastGuess.toInt()
    val lastFeedback = board.lastFeedback.toInt()
    val latestFeedback = feedbackDisplay(lastFeedback)
    val hasGuessDetails = history.isNotEmpty() ||
        (latestFeedback != null && lastFeedback != FEEDBACK_NONE)
    val warmth = board.warmth.toInt()
    val proximity = board.proximity.toInt()
    val secret = board.secret.toInt()

    val statusText = when {
        over && snapshot.outcome is GameOutcome.Won ->
            if (secret != 0) {
                stringResource(R.string.result_number_found_guesses, secret, guessesUsed)
            } else {
                stringResource(R.string.result_number_found_it_guesses, guessesUsed)
            }

        over ->
            if (secret != 0) {
                stringResource(R.string.numberguess_status_it_was_out_of_guesses, secret)
            } else {
                stringResource(R.string.numberguess_status_out_of_guesses)
            }

        lastFeedback == FEEDBACK_TOO_LOW ->
            pluralStringResource(R.plurals.numberguess_status_too_low_guesses_left, guessesLeft, guessesLeft)

        lastFeedback == FEEDBACK_TOO_HIGH ->
            pluralStringResource(R.plurals.numberguess_status_too_high_guesses_left, guessesLeft, guessesLeft)

        else -> stringResource(R.string.numberguess_status_usage, guessesUsed, maxGuesses, guessesLeft)
    }

    // Draft guess: remembered per game, reset to the range midpoint when
    // the range changes (a new setup or level). The text field mirrors the
    // draft as its own string so it can be cleared/edited while typing;
    // the typed text replaces the draft only on Done (parse-clamped).
    val midpoint = (minGuess + maxGuess) / 2
    var draft by remember(minGuess, maxGuess) { mutableIntStateOf(midpoint) }
    var draftText by remember(minGuess, maxGuess) { mutableStateOf(midpoint.toString()) }

    fun setDraft(value: Int) {
        val clamped = value.coerceIn(minGuess, maxGuess)
        draft = clamped
        draftText = clamped.toString()
    }

    val canGuess = !over && draft.toUInt() in snapshot.legalMoves

    fun commitDraftTextAndSubmit() {
        val value = (draftText.toIntOrNull() ?: draft).coerceIn(minGuess, maxGuess)
        setDraft(value)
        if (!over && value.toUInt() in snapshot.legalMoves) vm.play(value)
    }

    // The board view only reports feedback for the latest guess, so record
    // each guess's feedback/warmth chip label while it is the latest one;
    // older chips then keep the labels learned at submit time. Cleared when
    // a fresh game starts (no guesses used). Static frames only.
    var feedbackByGuess by remember(minGuess, maxGuess) {
        mutableStateOf<Map<Int, RecordedGuess>>(emptyMap())
    }
    SideEffect {
        if (guessesUsed == 0) {
            if (feedbackByGuess.isNotEmpty()) feedbackByGuess = emptyMap()
        } else if (lastGuess > 0) {
            val chip = feedbackChipWord(lastFeedback)
            val semanticsWord = feedbackSemanticsWord(lastFeedback)
            if (chip != null && semanticsWord != null) {
                val recorded = RecordedGuess(chip, semanticsWord, warmthSemanticsWord(warmth))
                if (feedbackByGuess[lastGuess] != recorded) {
                    feedbackByGuess = feedbackByGuess + (lastGuess to recorded)
                }
            }
        }
    }

    // The result sheet rises a moment after the final guess lands.
    var showResult by remember { mutableStateOf(false) }
    LaunchedEffect(over, snapshot.revision) {
        if (over) {
            delay(Tokens.Motion.resultDelayMs.toLong())
            showResult = true
        } else {
            showResult = false
        }
    }

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || over) {
                    false
                } else {
                    when (event.key.nativeKeyCode) {
                        KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> {
                            setDraft(draft - 1)
                            true
                        }

                        KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_NUMPAD_ADD -> {
                            setDraft(draft + 1)
                            true
                        }

                        else -> false
                    }
                }
            },
    ) {
        val wide600 = LocalConfiguration.current.screenWidthDp >= 600
        GameTopBar(
            title = localizedGameName(setup.gameId, setup.gameName),
            caption = pluralStringResource(
                R.plurals.numberguess_caption_range_guesses_left,
                guessesLeft,
                minGuess,
                maxGuess,
                guessesLeft,
            ),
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
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
                    ),
                )
                .padding(start = Tokens.Space.m, end = Tokens.Space.m, top = Tokens.Space.s, bottom = 24.dp),
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
            ) {
                Text(
                    statusText,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }

            if (hasGuessDetails) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                    modifier = Modifier
                        .weight(0.6f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    val displayRes = latestFeedback
                    if (displayRes != null && lastFeedback != FEEDBACK_NONE) {
                        val display = stringResource(displayRes)
                        val warmthText = warmthLabel(warmth)?.let { stringResource(it) }
                        val proximityText = proximityWord(proximity)?.let { stringResource(it) }
                        val detail = listOfNotNull(warmthText, proximityText).joinToString(" · ")
                        val feedbackDesc = listOfNotNull(
                            feedbackSemanticsWord(lastFeedback)?.let { stringResource(it) },
                            warmthSemanticsWord(warmth)?.let { stringResource(it) },
                            proximitySemanticsWord(proximity)?.let { stringResource(it) },
                        ).joinToString(", ")
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = MaterialTheme.shapes.large,
                            modifier = Modifier.fillMaxWidth().widthIn(max = 720.dp),
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(Tokens.Space.xs),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.m)
                                    .semantics(mergeDescendants = true) {
                                        contentDescription = feedbackDesc
                                    },
                            ) {
                                Text(
                                    display,
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                                if (detail.isNotEmpty()) {
                                    Text(
                                        detail,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                }
                            }
                        }
                    }

                    if (history.isNotEmpty()) {
                        HistoryChips(
                            history = history,
                            feedbackByGuess = feedbackByGuess,
                            lastFeedback = lastFeedback,
                            warmth = warmth,
                        )
                    }
                }
            }

            GameBoardSurface(Modifier.weight(1f).fillMaxWidth().widthIn(max = 720.dp)) {
                // Slot-scaled controls use the board's full available height.
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val wideSlot = maxWidth >= 360.dp
                    val controlSize = (maxWidth * 0.17f).coerceIn(48.dp, 64.dp)
                    val boardGap = if (wideSlot) Tokens.Space.l else Tokens.Space.m
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.SpaceEvenly,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(if (wideSlot) Tokens.Space.s else 0.dp),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(
                                Tokens.Space.s,
                                Alignment.CenterHorizontally,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Pill(stringResource(R.string.numberguess_range, minGuess, maxGuess))
                            Pill(
                                pluralStringResource(
                                    R.plurals.numberguess_guesses_left,
                                    guessesLeft,
                                    guessesLeft,
                                ),
                            )
                        }
                        val draftDesc = stringResource(R.string.numberguess_a11y_draft_guess, draft)
                        Text(
                            draft.toString(),
                            style = MaterialTheme.typography.displayLarge,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.semantics {
                                contentDescription = draftDesc
                            },
                        )
                        Slider(
                            value = draft.toFloat(),
                            onValueChange = { setDraft(it.roundToInt()) },
                            enabled = !over,
                            valueRange = minGuess.toFloat()..maxGuess.toFloat(),
                            steps = (maxGuess - minGuess - 1).coerceAtLeast(0),
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics { stateDescription = draftDesc },
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(boardGap),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            VaultIconButton(
                                onClick = { setDraft(draft - 1) },
                                enabled = !over && draft > minGuess,
                                contentDescription = stringResource(R.string.numberguess_a11y_one_less),
                                modifier = Modifier.size(controlSize),
                            ) {
                                Text("−", style = MaterialTheme.typography.headlineMedium)
                            }
                            VaultTextField(
                                value = draftText,
                                onValueChange = { text ->
                                    draftText = text.filter { it.isDigit() }.take(4)
                                },
                                placeholder = stringResource(R.string.numberguess_range, minGuess, maxGuess),
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Number,
                                    imeAction = ImeAction.Done,
                                ),
                                keyboardActions = KeyboardActions(
                                    onDone = { commitDraftTextAndSubmit() },
                                ),
                            )
                            VaultIconButton(
                                onClick = { setDraft(draft + 1) },
                                enabled = !over && draft < maxGuess,
                                contentDescription = stringResource(R.string.numberguess_a11y_one_more),
                                modifier = Modifier.size(controlSize),
                            ) {
                                Text("+", style = MaterialTheme.typography.headlineMedium)
                            }
                        }
                        VaultButton(
                            onClick = { vm.play(draft) },
                            enabled = canGuess,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = maxOf(controlSize, 56.dp)),
                        ) {
                            Text(
                                stringResource(R.string.numberguess_guess_button),
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                    }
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
            line = resultLine ?: when {
                snapshot.outcome is GameOutcome.Won && secret != 0 ->
                    SharedResultLine.Record(R.string.result_number_found_guesses, secret, guessesUsed)

                secret != 0 -> SharedResultLine.Record(R.string.result_number_it_was_guesses, secret, guessesUsed)

                snapshot.outcome is GameOutcome.Won ->
                    SharedResultLine.Record(R.string.result_number_found_it_guesses, guessesUsed)

                else -> SharedResultLine.Record(R.string.result_game_complete_guesses, guessesUsed)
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

@Composable
private fun Pill(text: String) {
    Surface(
        shape = RoundedCornerShape(Tokens.Radius.pill),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s),
        )
    }
}

/** Guesses as labelled chips in submission order (newest last). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HistoryChips(
    history: List<Int>,
    feedbackByGuess: Map<Int, RecordedGuess>,
    lastFeedback: Int,
    warmth: Int,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Tokens.Space.xs),
        modifier = Modifier.fillMaxWidth().widthIn(max = 720.dp),
    ) {
        Text(
            stringResource(R.string.numberguess_guesses_heading),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xs, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.xs),
        ) {
            history.forEachIndexed { index, guess ->
                val isLast = index == history.lastIndex
                // The latest chip reads the live feedback fields; older
                // chips use the labels recorded when they were submitted.
                val chipRes = if (isLast) feedbackChipWord(lastFeedback) else feedbackByGuess[guess]?.chip
                val semanticsRes =
                    if (isLast) feedbackSemanticsWord(lastFeedback) else feedbackByGuess[guess]?.semantics
                val warmthRes =
                    if (isLast) warmthSemanticsWord(warmth) else feedbackByGuess[guess]?.warmth
                val label = if (chipRes != null) {
                    stringResource(R.string.numberguess_chip_label, guess, stringResource(chipRes))
                } else {
                    "$guess"
                }
                val description = listOfNotNull(
                    stringResource(R.string.numberguess_a11y_guess, guess),
                    semanticsRes?.let { stringResource(it) },
                    warmthRes?.let { stringResource(it) },
                ).joinToString(", ")
                // Guess-chip pop: each chip settles in when its guess
                // value first appears (the newest guess lands last).
                val reduceMotionNow = rememberUpdatedState(LocalReduceMotion.current)
                val chipPop = remember { Animatable(1f) }
                LaunchedEffect(guess) {
                    if (!reduceMotionNow.value) {
                        chipPop.snapTo(0.8f)
                        chipPop.animateTo(1f, VaultMotion.piece())
                    } else {
                        chipPop.snapTo(1f)
                    }
                }
                Surface(
                    shape = RoundedCornerShape(Tokens.Radius.pill),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .graphicsLayer {
                            scaleX = chipPop.value
                            scaleY = chipPop.value
                        }
                        .semantics(mergeDescendants = true) {
                            contentDescription = description
                        },
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        modifier = Modifier.padding(
                            horizontal = Tokens.Space.m,
                            vertical = Tokens.Space.s,
                        ),
                    )
                }
            }
        }
    }
}
