package app.gamevault.ui.wordladder

import android.view.KeyEvent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.GameOutcome
import app.gamevault.feedback.Feedback
import app.gamevault.ui.TurnGameViewModel
import app.gamevault.ui.components.ActionDock
import app.gamevault.ui.components.GameBoardSurface
import app.gamevault.ui.components.GameTopBar
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.LocalTactileFeedback
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.VaultButton
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.delay
import app.gamevault.ui.components.ResultLine as SharedResultLine

/**
 * Word Ladder (one-seat turn game): climb from the start word to the
 * target word by submitting dictionary words one letter different from
 * the current word, never repeating a word, within the step cap (see
 * the core). The editable row starts as the current word; tap a slot,
 * then a keyboard letter, to change it, and Submit enabled only when
 * the row is a legal next step (the core re-checks on submission).
 */
@Composable
fun WordLadderScreen(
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

    val board = snapshot.board as? BoardView.WordLadder
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    val over = snapshot.result != null
    val steps = board.steps.toInt()
    val maxSteps = board.maxSteps.toInt()
    val par = board.par.toInt()
    val currentWord = board.current.lowercase()

    // The editable row starts from the current word and resets whenever
    // the word (or the game revision, e.g. undo/restart) changes.
    var draft by remember { mutableStateOf(board.current.uppercase()) }
    var selectedSlot by remember { mutableStateOf(0) }
    var hasEdited by remember { mutableStateOf(false) }
    LaunchedEffect(board.current, snapshot.revision) {
        draft = board.current.uppercase()
        selectedSlot = 0
        hasEdited = false
    }

    val dictionaryWords = remember(board.words) { board.words.map { it.lowercase() }.toSet() }
    val usedWords = remember(board.used) { board.used.map { it.lowercase() }.toSet() }
    val draftWord = draft.lowercase()
    fun oneLetterDifferent(a: String, b: String): Boolean = a.length == b.length && a.zip(b).count { (x, y) -> x != y } == 1
    val canSubmit = !over && draftWord.length == 4 &&
        draftWord in dictionaryWords &&
        oneLetterDifferent(draftWord, currentWord) &&
        draftWord !in usedWords

    // Why Submit is disabled, once the draft has been edited (same-word
    // first: the current word is itself in `usedWords`, so already-used
    // would otherwise mask it).
    val invalidReason: String? = when {
        over || canSubmit || !hasEdited -> null

        draftWord == currentWord -> stringResource(R.string.wordladder_msg_change_one, currentWord.uppercase())

        draftWord in usedWords -> stringResource(R.string.wordladder_msg_already_used, draftWord.uppercase())

        draftWord !in dictionaryWords -> stringResource(R.string.wordladder_msg_not_a_word, draftWord.uppercase())

        !oneLetterDifferent(draftWord, currentWord) ->
            stringResource(R.string.wordladder_msg_change_only_one, currentWord.uppercase())

        else -> null
    }

    fun submitDraft() {
        if (!canSubmit) return
        // Packed code: slot i at 5*i bits, letter code from 'A' (the core
        // unpacks lowercase; the numeric slot values are case-independent).
        var code = 0
        for (i in draftWord.indices) {
            code = code or ((draftWord[i].uppercaseChar() - 'A' + 1) shl (5 * i))
        }
        vm.play(code)
    }

    val tactile = LocalTactileFeedback.current

    fun enterLetter(letter: Char) {
        if (over || selectedSlot !in 0..3 || draft.length != 4) return
        // Draft edits are screen-local (no VM event until Submit), so
        // the letter tap ticks here; Submit itself is VM-cued.
        tactile.select()
        hasEdited = true
        draft = draft.replaceRange(selectedSlot, selectedSlot + 1, letter.toString())
        if (selectedSlot < 3) selectedSlot += 1
    }

    val statusText = stringResource(R.string.wordladder_status_step, steps, maxSteps, par)
    val previousWord = if (board.used.size >= 2) board.used[board.used.lastIndex - 1] else null

    // The result sheet rises a moment after the last step lands.
    var showResult by remember { mutableStateOf(false) }
    LaunchedEffect(over, snapshot.revision) {
        if (over) {
            delay(Tokens.Motion.resultDelayMs.toLong())
            showResult = true
        } else {
            showResult = false
        }
    }

    val historyState = rememberScrollState()
    LaunchedEffect(board.used.size) {
        historyState.scrollTo(historyState.maxValue)
    }

    val statusLine: @Composable () -> Unit = { StatusPill(statusText) }
    val chipsRow: @Composable () -> Unit = {
        StartTargetRow(board.start, board.target, par)
    }
    val currentRow: @Composable () -> Unit = {
        CurrentWordRow(board.current, previousWord, Modifier.fillMaxWidth().widthIn(max = 440.dp))
    }
    val draftSection: @Composable () -> Unit = {
        Column(
            Modifier.fillMaxWidth().widthIn(max = 440.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            DraftRow(
                draft = draft,
                selectedSlot = selectedSlot,
                enabled = !over,
                onSelect = { selectedSlot = it },
            )
            Text(
                text = invalidReason.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .heightIn(min = 20.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
    val historyBoard: @Composable (Modifier) -> Unit = { modifier ->
        GameBoardSurface(modifier) {
            HistoryList(board.used, historyState, Modifier.fillMaxSize())
        }
    }
    val keyboard: @Composable () -> Unit = {
        LetterKeyboard(enabled = !over) { enterLetter(it) }
    }
    val submitButton: @Composable () -> Unit = {
        VaultButton(
            onClick = { submitDraft() },
            enabled = canSubmit,
            modifier = Modifier.fillMaxWidth().widthIn(max = 340.dp),
        ) { Text(stringResource(R.string.wordladder_submit)) }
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
                if (event.type != KeyEventType.KeyDown) {
                    false
                } else {
                    val code = event.key.nativeKeyCode
                    when {
                        code in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> {
                            enterLetter(('A'.code + (code - KeyEvent.KEYCODE_A)).toChar())
                            true
                        }

                        code == KeyEvent.KEYCODE_ENTER ||
                            code == KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                            submitDraft()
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
            caption = stringResource(R.string.wordladder_caption, board.start.uppercase(), board.target.uppercase(), par),
            onClose = onClose,
            onRestart = vm::restart,
            onNewSetup = onNewSetup,
            showActions = false,
            actions = {
                ActionDock(
                    canUndo = snapshot.canUndo,
                    canRestart = snapshot.moveCount > 0u,
                    onUndo = vm::undo,
                    onRestart = vm::restart,
                    onNewSetup = onNewSetup,
                )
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
                // ladder left, keyboard right.
                Row(
                    Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        Modifier.weight(1f).fillMaxHeight(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        statusLine()
                        chipsRow()
                        currentRow()
                        draftSection()
                        historyBoard(Modifier.weight(1f).fillMaxWidth())
                    }
                    Column(
                        Modifier.widthIn(max = 340.dp).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        keyboard()
                        submitButton()
                        Spacer(Modifier.weight(1f))
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    statusLine()
                    chipsRow()
                    currentRow()
                    draftSection()
                    historyBoard(Modifier.weight(1f).fillMaxWidth())
                    keyboard()
                    submitButton()
                }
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
            line = resultLine ?: SharedResultLine.Record(
                R.string.result_wordladder_steps_par,
                board.start.uppercase(),
                board.target.uppercase(),
                steps,
                par,
            ),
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

/** Status pill with a polite live region (the solo-template status). */
@Composable
private fun StatusPill(text: String) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large) {
        Text(
            text,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

/** `Start → Target` chips plus the par, as one merged description. */
@Composable
private fun StartTargetRow(start: String, target: String, par: Int) {
    val startTargetDescription = stringResource(R.string.wordladder_a11y_start_target, start.uppercase(), target.uppercase(), par)
    Row(
        Modifier.semantics(mergeDescendants = true) {
            contentDescription = startTargetDescription
        },
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WordChip(stringResource(R.string.wordladder_start_label), start)
        Text("→", style = MaterialTheme.typography.titleLarge)
        WordChip(stringResource(R.string.wordladder_target_label), target)
        WordChip(stringResource(R.string.wordladder_par_label), par.toString())
    }
}

@Composable
private fun WordChip(label: String, word: String) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Column(
            Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                word.uppercase(),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/**
 * The current word as four slots; the slot that changed versus the
 * previous word is highlighted in the primary colour.
 */
@Composable
private fun CurrentWordRow(current: String, previous: String?, modifier: Modifier = Modifier) {
    val word = current.uppercase()
    val currentDescription = stringResource(R.string.wordladder_a11y_current_word, word)
    Row(
        modifier.semantics(mergeDescendants = true) {
            contentDescription = currentDescription
        },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        word.forEachIndexed { index, letter ->
            val changed = previous != null && previous.length > index &&
                previous[index].uppercaseChar() != letter
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 56.dp)
                    .background(
                        if (changed) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHighest
                        },
                        RoundedCornerShape(10.dp),
                    )
                    .border(
                        1.dp,
                        if (changed) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        },
                        RoundedCornerShape(10.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    letter.toString(),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (changed) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
            }
        }
    }
}

/** The editable row: tap a slot to select it, then tap a keyboard
 * letter (or type) to replace it. */
@Composable
private fun DraftRow(
    draft: String,
    selectedSlot: Int,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
) {
    val tactile = LocalTactileFeedback.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (position in 0..3) {
            val letter = draft.getOrElse(position) { ' ' }
            val selected = position == selectedSlot
            val slotDescription = stringResource(R.string.wordladder_a11y_slot, position + 1, letter.toString())
            val slotState = stringResource(if (selected) R.string.common_a11y_selected else R.string.common_a11y_not_selected)
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 56.dp)
                    // Tile settle: pops when this slot's letter changes.
                    .settlePop(settleKey = letter)
                    .background(
                        if (selected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHighest
                        },
                        RoundedCornerShape(10.dp),
                    )
                    .border(
                        if (selected) 3.dp else 1.dp,
                        if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        },
                        RoundedCornerShape(10.dp),
                    )
                    // Slot selection is screen-local, so the tap ticks here.
                    .clickable(enabled = enabled, role = Role.Button) {
                        tactile.select()
                        onSelect(position)
                    }
                    .semantics {
                        role = Role.Button
                        contentDescription = slotDescription
                        stateDescription = slotState
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    letter.toString(),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
            }
        }
    }
}

/** The ladder so far: every used word in order, current last. */
@Composable
private fun HistoryList(
    used: List<String>,
    scrollState: androidx.compose.foundation.ScrollState,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        used.forEachIndexed { index, word ->
            val isCurrent = index == used.lastIndex
            val stepDescription = stringResource(R.string.wordladder_a11y_step, index, word.uppercase())
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(
                        if (isCurrent) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            Color.Transparent
                        },
                        RoundedCornerShape(8.dp),
                    )
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .semantics(mergeDescendants = true) {
                        contentDescription = stepDescription
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.wordladder_step_label, index),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(56.dp),
                )
                Text(
                    word.uppercase(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                    color = if (isCurrent) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
            }
        }
    }
}

/** Letter keys copied from the Hangman keyboard pattern (private there):
 * QWERTY rows that funnel letters into the selected draft slot. */
@Composable
private fun LetterKeyboard(enabled: Boolean, onLetter: (Char) -> Unit) {
    val rows = listOf("QWERTYUIOP", "ASDFGHJKL")
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                row.forEach { letter ->
                    LetterKey(letter, enabled, Modifier.weight(1f)) { onLetter(letter) }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Spacer(Modifier.weight(1.5f))
            "ZXCVBNM".forEach { letter ->
                LetterKey(letter, enabled, Modifier.weight(1f)) { onLetter(letter) }
            }
            Spacer(Modifier.weight(1.5f))
        }
    }
}

@Composable
private fun LetterKey(
    letter: Char,
    enabled: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val letterDescription = stringResource(R.string.wordladder_a11y_letter_key, letter.toString())
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(52.dp).semantics { contentDescription = letterDescription },
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        contentPadding = PaddingValues(horizontal = 2.dp),
        shape = RoundedCornerShape(8.dp),
    ) { Text(letter.toString(), maxLines = 1) }
}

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
