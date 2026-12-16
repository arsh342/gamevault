package app.gamevault.ui.wordhunch
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.GameOutcome
import app.gamevault.feedback.Feedback
import app.gamevault.ui.GameSetup
import app.gamevault.ui.components.GameTopBar
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.LocalTactileFeedback
import app.gamevault.ui.components.ResultLine
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.RulesInfoButton
import app.gamevault.ui.components.TopBarControlPill
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.VaultTonalButton
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.delay

@Composable
fun WordHunchScreen(
    vm: WordHunchViewModel,
    setup: GameSetup,
    feedback: Feedback,
    onClose: () -> Unit,
    onNewSetup: () -> Unit,
) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val view = LocalView.current
    LaunchedEffect(vm) { vm.feedback.collect { feedback.play(it, view) } }
    val board = snapshot.board as? BoardView.WordHunch
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }
    // The only way to lose with fewer than six submitted guesses is the
    // core's give-up move (it consumes no guess row), so this separates
    // "gave up" from an exhausted loss even after process-death replay.
    val gaveUp = snapshot.outcome is GameOutcome.Lost && board.row.toInt() < 6
    val draft = remember { mutableStateListOf<Char>() }
    var message by remember { mutableStateOf<String?>(null) }
    var showResult by remember { mutableStateOf(snapshot.result != null) }
    val wordLength = board.wordLength.toInt()
    val letterStates = remember(board.letters, board.states, board.row) {
        val best = mutableMapOf<Char, Int>()
        val submitted = board.row.toInt() * wordLength
        for (i in 0 until submitted.coerceAtMost(board.letters.size)) {
            val code = board.letters[i].toInt()
            if (code in 1..26) {
                val ch = ('A'.code + code - 1).toChar()
                val st = board.states.getOrElse(i) { 0 }.toInt()
                if (st > (best[ch] ?: -1)) best[ch] = st
            }
        }
        best
    }

    LaunchedEffect(snapshot.revision) {
        // Every revision is a submitted move, undo or restart: the draft
        // belongs to the row it was typed for, so always drop it (a
        // restart lands on moveCount 0 and must not inherit stale letters).
        draft.clear()
        message = null
        if (snapshot.result != null) {
            delay(Tokens.Motion.resultDelayMs.toLong())
            showResult = true
        } else {
            showResult = false
        }
    }

    val tactile = LocalTactileFeedback.current
    val enter: (Char) -> Unit = { letter ->
        if (snapshot.result == null && letter in 'A'..'Z') {
            if (draft.size < wordLength) {
                // Draft typing is screen-local (no VM event until submit),
                // so the key tap ticks here; a letter past a full draft
                // is the rejected-move buzz.
                tactile.select()
                draft.add(letter)
                message = null
            } else {
                tactile.reject()
            }
        }
    }
    val remove: () -> Unit = {
        if (draft.isNotEmpty()) draft.removeAt(draft.lastIndex)
        message = null
    }
    val enterAllMessage = stringResource(R.string.wordhunch_msg_enter_all, wordLength)
    val couldntSubmitMessage = stringResource(R.string.wordhunch_msg_couldnt_submit)
    val submit: () -> Unit = {
        val guess = draft.joinToString("")
        when {
            guess.length != wordLength -> {
                message = enterAllMessage
                vm.reject()
            }

            else -> {
                val code = guess.fold(0u) { packed, char ->
                    (packed shl 5) or (char.code - 'A'.code + 1).toUInt()
                }
                if (!vm.submit(code)) message = couldntSubmitMessage else draft.clear()
            }
        }
    }

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) {
                    false
                } else {
                    when (event.key) {
                        Key.Backspace -> {
                            remove()
                            true
                        }

                        Key.Enter, Key.NumPadEnter -> {
                            // Holding Enter repeats KeyDown: submit once,
                            // swallow the repeats (letters/backspace keep
                            // their repeat behaviour).
                            if (event.nativeKeyEvent.repeatCount == 0) submit()
                            true
                        }

                        else -> when (event.key) {
                            Key.A -> {
                                enter('A')
                                true
                            }

                            Key.B -> {
                                enter('B')
                                true
                            }

                            Key.C -> {
                                enter('C')
                                true
                            }

                            Key.D -> {
                                enter('D')
                                true
                            }

                            Key.E -> {
                                enter('E')
                                true
                            }

                            Key.F -> {
                                enter('F')
                                true
                            }

                            Key.G -> {
                                enter('G')
                                true
                            }

                            Key.H -> {
                                enter('H')
                                true
                            }

                            Key.I -> {
                                enter('I')
                                true
                            }

                            Key.J -> {
                                enter('J')
                                true
                            }

                            Key.K -> {
                                enter('K')
                                true
                            }

                            Key.L -> {
                                enter('L')
                                true
                            }

                            Key.M -> {
                                enter('M')
                                true
                            }

                            Key.N -> {
                                enter('N')
                                true
                            }

                            Key.O -> {
                                enter('O')
                                true
                            }

                            Key.P -> {
                                enter('P')
                                true
                            }

                            Key.Q -> {
                                enter('Q')
                                true
                            }

                            Key.R -> {
                                enter('R')
                                true
                            }

                            Key.S -> {
                                enter('S')
                                true
                            }

                            Key.T -> {
                                enter('T')
                                true
                            }

                            Key.U -> {
                                enter('U')
                                true
                            }

                            Key.V -> {
                                enter('V')
                                true
                            }

                            Key.W -> {
                                enter('W')
                                true
                            }

                            Key.X -> {
                                enter('X')
                                true
                            }

                            Key.Y -> {
                                enter('Y')
                                true
                            }

                            Key.Z -> {
                                enter('Z')
                                true
                            }

                            else -> false
                        }
                    }
                }
            },
    ) {
        val wide600 = LocalConfiguration.current.screenWidthDp >= 600
        GameTopBar(
            title = localizedGameName(setup.gameId, setup.gameName),
            caption = stringResource(R.string.wordhunch_caption, wordLength),
            onClose = onClose,
            onRestart = {
                draft.clear()
                vm.restart()
            },
            onNewSetup = onNewSetup,
            // How-to-play lives in the top controls pill (first button) at
            // every window size for this game, not in the keyboard row.
            actions = {
                TopBarControlPill(
                    onRestart = {
                        draft.clear()
                        vm.restart()
                    },
                    onNewSetup = onNewSetup,
                ) {
                    if (snapshot.result == null) {
                        GiveUpButton { vm.giveUp() }
                    }
                    RulesInfoButton()
                }
            },
        )
        BoxWithConstraints(
            Modifier.fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .then(if (wide600) Modifier else Modifier.widthIn(max = 600.dp))
                .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 24.dp),
        ) {
            if (maxHeight < 520.dp) {
                // Short windows (landscape phones, foldable half-open): board
                // left, keyboard right -- stacked, the fixed keyboard reserve
                // starved the board to ~30dp tall.
                Row(
                    Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GuessBoard(board, draft, wordLength, snapshot.result != null, Modifier.weight(1f).fillMaxHeight())
                    Column(
                        Modifier.widthIn(max = 340.dp).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (snapshot.result != null) {
                            Text(
                                stringResource(R.string.wordhunch_complete),
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        message?.let {
                            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelLarge)
                        }
                        WordKeyboard(
                            enabled = snapshot.result == null,
                            letterStates = letterStates,
                            onLetter = enter,
                            onDelete = remove,
                            onSubmit = submit,
                        )
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (snapshot.result != null) {
                        Text(
                            stringResource(R.string.wordhunch_complete),
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    GuessBoard(board, draft, wordLength, snapshot.result != null, Modifier.weight(1f).fillMaxWidth())
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(Modifier.weight(1f)) {
                            message?.let {
                                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelLarge)
                            } ?: Spacer(Modifier.height(20.dp))
                        }
                    }
                    WordKeyboard(
                        enabled = snapshot.result == null,
                        letterStates = letterStates,
                        onLetter = enter,
                        onDelete = remove,
                        onSubmit = submit,
                    )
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
            line = if (gaveUp) {
                ResultLine.Record(R.string.wordhunch_gave_up_word, board.answer.uppercase())
            } else {
                ResultLine.Record(R.string.result_word_was_guesses, board.answer.uppercase(), snapshot.moveCount.toInt())
            },
            onDismiss = { showResult = false },
            onPlayAgain = {
                showResult = false
                draft.clear()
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
private fun GuessTile(letter: Int, state: Int, active: Boolean, modifier: Modifier, row: Int = 0, position: Int = 0, submitted: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val fill = when (state) {
        2 -> Color(0xFF43A047)

        // correct: green
        1 -> Color(0xFFE3B505)

        // present: yellow
        else -> colors.surfaceContainerHigh
    }
    val foreground = when (state) {
        2 -> Color.White
        1 -> Color(0xFF1C1A16)
        else -> colors.onSurface
    }
    // Colour alone carried correct/present/absent before; name the row,
    // position and state so tiles are distinguishable by ear.
    val tilePlace = stringResource(R.string.wordhunch_a11y_place, row + 1, position + 1)
    val tileDescription = if (letter in 1..26) {
        val ch = ('A'.code + letter - 1).toChar().toString()
        val verdict = stringResource(
            when {
                !submitted -> R.string.wordhunch_a11y_not_submitted_suffix
                state == 2 -> R.string.wordhunch_a11y_correct_suffix
                state == 1 -> R.string.wordhunch_a11y_present_suffix
                else -> R.string.wordhunch_a11y_absent_suffix
            },
        )
        stringResource(R.string.wordhunch_a11y_tile_letter, tilePlace, ch, verdict)
    } else {
        tilePlace + stringResource(R.string.wordhunch_a11y_empty_suffix)
    }
    // Tile settle: pops as a letter is typed into the draft and again
    // when the submitted row's verdict (state) lands.
    Box(
        modifier
            .settlePop(settleKey = listOf(letter, state, submitted))
            .background(fill, RoundedCornerShape(8.dp))
            .border(
                if (active) 2.dp else 1.dp,
                if (active) colors.primary else colors.outlineVariant,
                RoundedCornerShape(8.dp),
            )
            .semantics {
                contentDescription = tileDescription
            },
        contentAlignment = Alignment.Center,
    ) {
        if (letter in 1..26) {
            Text(
                ('A'.code + letter - 1).toChar().toString(),
                color = foreground,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun GuessBoard(
    board: BoardView.WordHunch,
    draft: List<Char>,
    wordLength: Int,
    finished: Boolean,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val tileGap = 6.dp
        val boardWidth = minOf(maxWidth, maxHeight * wordLength / 6f)
        Column(
            Modifier.width(boardWidth).aspectRatio(wordLength / 6f),
            verticalArrangement = Arrangement.spacedBy(tileGap),
        ) {
            repeat(6) { row ->
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(tileGap)) {
                    repeat(wordLength) { col ->
                        val index = row * wordLength + col
                        val stored = board.letters.getOrElse(index) { 0 }.toInt()
                        val current = if (row == board.row.toInt() && col < draft.size) draft[col].code - 'A'.code + 1 else 0
                        val value = if (stored > 0) stored else current
                        val state = board.states.getOrElse(index) { 0 }.toInt()
                        GuessTile(
                            letter = value,
                            state = state,
                            active = row == board.row.toInt() && col == draft.size && !finished,
                            modifier = Modifier.weight(1f).fillMaxSize(),
                            row = row,
                            position = col,
                            submitted = stored > 0,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WordKeyboard(
    enabled: Boolean,
    letterStates: Map<Char, Int> = emptyMap(),
    onLetter: (Char) -> Unit,
    onDelete: () -> Unit,
    onSubmit: () -> Unit,
) {
    val rows = listOf("QWERTYUIOP", "ASDFGHJKL")
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                row.forEach { letter ->
                    KeyButton(letter.toString(), enabled, letterStates[letter], Modifier.weight(1f)) { onLetter(letter) }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            VaultTonalButton(
                onClick = onDelete,
                enabled = enabled,
                contentPadding = PaddingValues(horizontal = 4.dp),
                modifier = Modifier.weight(1.6f).height(52.dp),
            ) { Text("⌫") }
            "ZXCVBNM".forEach { letter ->
                KeyButton(letter.toString(), enabled, letterStates[letter], Modifier.weight(1f)) { onLetter(letter) }
            }
            VaultTonalButton(
                onClick = onSubmit,
                enabled = enabled,
                contentPadding = PaddingValues(horizontal = 4.dp),
                modifier = Modifier.weight(1.6f).height(52.dp),
            ) { Text(stringResource(R.string.wordhunch_enter_key), maxLines = 1, softWrap = false) }
        }
    }
}

@Composable
private fun KeyButton(
    label: String,
    enabled: Boolean,
    state: Int?,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val colors = when (state) {
        2 -> ButtonDefaults.buttonColors(
            containerColor = Color(0xFF43A047),
            contentColor = Color.White,
        )

        1 -> ButtonDefaults.buttonColors(
            containerColor = Color(0xFFE3B505),
            contentColor = Color(0xFF1C1A16),
        )

        0 -> ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
        )

        else -> ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurface,
        )
    }
    // The key's guess state was colour-only; say it (Hangman LetterKey pattern).
    val keyDescription = when (state) {
        2 -> label + stringResource(R.string.wordhunch_a11y_correct_suffix)
        1 -> label + stringResource(R.string.wordhunch_a11y_present_suffix)
        0 -> label + stringResource(R.string.wordhunch_a11y_absent_suffix)
        else -> label
    }
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(52.dp).semantics { contentDescription = keyDescription },
        colors = colors,
        contentPadding = PaddingValues(horizontal = 2.dp),
        shape = RoundedCornerShape(8.dp),
    ) { Text(label, maxLines = 1) }
}

@Composable
private fun GiveUpButton(onClick: () -> Unit) {
    // Visible text is the TalkBack label; a direct tap gives up (no confirm
    // dialog: pressing a button labelled "Give up" is deliberate enough).
    VaultTonalButton(onClick = onClick) {
        Text(stringResource(R.string.wordhunch_give_up))
    }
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
