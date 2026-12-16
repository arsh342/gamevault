package app.gamevault.ui.hangman

import android.view.KeyEvent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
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
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.delay
import app.gamevault.ui.components.ResultLine as SharedResultLine

/**
 * Hangman (one-seat turn game): the gallows builds up one body part per
 * miss, the word shows as blanks filling in, and the A–Z keyboard guesses
 * one letter at a time (6 wrong guesses loses — see the core).
 */
@Composable
fun HangmanScreen(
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

    val board = snapshot.board as? BoardView.Hangman
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    val over = snapshot.result != null
    val misses = board.misses.toInt()
    val maxMisses = board.maxMisses.toInt().coerceAtLeast(1)
    val missesLeft = (maxMisses - misses).coerceAtLeast(0)
    // 0 = hidden, else the ASCII letter byte (lowercase from the core).
    val pattern = board.pattern.map { it.toInt() }
    val guessedLetters = board.guessed.map { it.toInt().toChar().uppercaseChar() }.toSet()
    val answerLetters = board.answer.map { it.uppercaseChar() }.toSet()
    val revealedLetters = pattern.filter { it != 0 }.map { it.toChar().uppercaseChar() }.toSet()
    // A guessed letter is correct exactly when it is in the word: the
    // revealed answer once the game is over, else the pattern so far
    // (every occurrence of a correct guess is revealed immediately).
    val correctLetters =
        if (answerLetters.isNotEmpty()) {
            guessedLetters.intersect(answerLetters)
        } else {
            guessedLetters.intersect(revealedLetters)
        }
    val wrongLetters = guessedLetters - correctLetters

    val statusText = when {
        over && snapshot.outcome is GameOutcome.Won -> stringResource(R.string.hangman_status_won, missesLeft)
        over -> stringResource(R.string.hangman_status_lost, missesLeft)
        else -> stringResource(R.string.hangman_status_misses_left, missesLeft)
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

    val guessLetter: (Int) -> Unit = { letter -> if (!over) vm.play(letter) }

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    val keyboard: @Composable () -> Unit = {
        LetterKeyboard(
            enabled = !over,
            correct = correctLetters,
            wrong = wrongLetters,
            onLetter = guessLetter,
        )
    }
    val statusLine: @Composable () -> Unit = {
        Text(
            statusText,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }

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
                    if (code in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) {
                        // Each letter guesses once; held-key repeats would
                        // just re-send an already-guessed letter.
                        if (event.nativeKeyEvent.repeatCount == 0) {
                            guessLetter(code - KeyEvent.KEYCODE_A)
                        }
                        true
                    } else {
                        false
                    }
                }
            },
    ) {
        val wide600 = LocalConfiguration.current.screenWidthDp >= 600
        GameTopBar(
            title = localizedGameName(setup.gameId, setup.gameName),
            caption = stringResource(R.string.hangman_caption, pattern.size, missesLeft),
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
                // gallows and word left, keyboard right.
                Row(
                    Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        Modifier.weight(1f).fillMaxHeight(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                    ) {
                        Gallows(misses, maxMisses, Modifier.fillMaxWidth().weight(1f))
                        WordRow(pattern, Modifier.fillMaxWidth())
                    }
                    Column(
                        Modifier.widthIn(max = 340.dp).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                    ) {
                        statusLine()
                        keyboard()
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    statusLine()
                    Gallows(
                        misses,
                        maxMisses,
                        Modifier.fillMaxWidth().widthIn(max = 680.dp).weight(1f),
                    )
                    WordRow(pattern, Modifier.fillMaxWidth().widthIn(max = 680.dp))
                    keyboard()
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
            line = resultLine ?: if (board.answer.isNotBlank()) {
                SharedResultLine.Record(R.string.result_word_was_guesses, board.answer.uppercase(), snapshot.moveCount.toInt())
            } else {
                SharedResultLine.Record(R.string.result_game_complete_guesses_used, snapshot.moveCount.toInt())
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

/**
 * The gallows: the frame is always drawn; each miss adds one part of the
 * figure — head, body, left arm, right arm, left leg, right leg.
 */
@Composable
private fun Gallows(misses: Int, maxMisses: Int, modifier: Modifier = Modifier) {
    val frame = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
    val ink = MaterialTheme.colorScheme.onSurface
    val gallowsDescription = stringResource(R.string.hangman_a11y_gallows, misses, maxMisses)
    // Stroke draw-in: only the newest body stage animates (its line
    // grows / the head arc sweeps); earlier stages and the frame are
    // already complete. Seeded at 1 so a restored game draws whole.
    // Reduce Motion snaps the newest stage straight to complete.
    val reduceMotionNow = rememberUpdatedState(LocalReduceMotion.current)
    val drawProgress = remember { Animatable(1f) }
    var prevMisses by remember { mutableStateOf(misses) }
    LaunchedEffect(misses) {
        val wasMisses = prevMisses
        prevMisses = misses
        if (misses > wasMisses && !reduceMotionNow.value) {
            drawProgress.snapTo(0f)
            drawProgress.animateTo(1f, tween(Tokens.Motion.standardMs))
        } else {
            drawProgress.snapTo(1f)
        }
    }
    Box(
        modifier.semantics {
            contentDescription = gallowsDescription
        },
    ) {
        Canvas(Modifier.fillMaxSize().clearAndSetSemantics {}) {
            val w = size.width
            val h = size.height
            val stroke = 4.dp.toPx()
            fun line(x1: Float, y1: Float, x2: Float, y2: Float, color: Color, fraction: Float = 1f) {
                drawLine(
                    color = color,
                    start = Offset(w * x1, h * y1),
                    end = Offset(w * (x1 + (x2 - x1) * fraction), h * (y1 + (y2 - y1) * fraction)),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
            }
            // Frame: base, post, beam, brace and rope.
            line(0.08f, 0.92f, 0.58f, 0.92f, frame)
            line(0.22f, 0.92f, 0.22f, 0.10f, frame)
            line(0.22f, 0.10f, 0.62f, 0.10f, frame)
            line(0.22f, 0.30f, 0.40f, 0.10f, frame)
            line(0.62f, 0.10f, 0.62f, 0.20f, frame)
            // Figure, one stage per miss; the newest stage draws in.
            val newestProgress = drawProgress.value
            if (misses >= 1) {
                val headRadius = minOf(w, h) * 0.09f
                val headCenter = Offset(w * 0.62f, h * 0.29f)
                if (misses == 1 && newestProgress < 1f) {
                    drawArc(
                        color = ink,
                        startAngle = -90f,
                        sweepAngle = 360f * newestProgress,
                        useCenter = false,
                        topLeft = Offset(headCenter.x - headRadius, headCenter.y - headRadius),
                        size = Size(headRadius * 2f, headRadius * 2f),
                        style = Stroke(width = stroke),
                    )
                } else {
                    drawCircle(
                        color = ink,
                        radius = headRadius,
                        center = headCenter,
                        style = Stroke(width = stroke),
                    )
                }
            }
            if (misses >= 2) line(0.62f, 0.38f, 0.62f, 0.62f, ink, if (misses == 2) newestProgress else 1f)
            if (misses >= 3) line(0.62f, 0.46f, 0.50f, 0.56f, ink, if (misses == 3) newestProgress else 1f)
            if (misses >= 4) line(0.62f, 0.46f, 0.74f, 0.56f, ink, if (misses == 4) newestProgress else 1f)
            if (misses >= 5) line(0.62f, 0.62f, 0.52f, 0.79f, ink, if (misses == 5) newestProgress else 1f)
            if (misses >= 6) line(0.62f, 0.62f, 0.72f, 0.79f, ink, if (misses == 6) newestProgress else 1f)
        }
    }
}

/** The word as underlined blanks; revealed letters fill their blank in. */
@Composable
private fun WordRow(pattern: List<Int>, modifier: Modifier = Modifier) {
    val blankLabel = stringResource(R.string.hangman_a11y_blank)
    val description = stringResource(
        R.string.hangman_a11y_word,
        pattern.joinToString(", ") { code ->
            if (code == 0) blankLabel else code.toChar().uppercaseChar().toString()
        },
    )
    Row(
        modifier.semantics(mergeDescendants = true) { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        pattern.forEach { code ->
            // Reveal pop per blank: settle when a letter fills in.
            val reduceMotionNow = rememberUpdatedState(LocalReduceMotion.current)
            val letterPop = remember { Animatable(1f) }
            var prevCode by remember { mutableStateOf(code) }
            LaunchedEffect(code) {
                val wasCode = prevCode
                prevCode = code
                if (wasCode != code && !reduceMotionNow.value) {
                    letterPop.snapTo(0.7f)
                    letterPop.animateTo(1f, VaultMotion.piece())
                }
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .graphicsLayer {
                            scaleX = letterPop.value
                            scaleY = letterPop.value
                        },
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    if (code != 0) {
                        Text(
                            code.toChar().uppercaseChar().toString(),
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            RoundedCornerShape(2.dp),
                        ),
                )
            }
        }
    }
}

private enum class LetterKind { Unguessed, Correct, Wrong }

@Composable
private fun LetterKeyboard(
    enabled: Boolean,
    correct: Set<Char>,
    wrong: Set<Char>,
    onLetter: (Int) -> Unit,
) {
    val rows = listOf("QWERTYUIOP", "ASDFGHJKL")
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                row.forEach { letter ->
                    LetterKey(letter, correct, wrong, enabled, Modifier.weight(1f)) {
                        onLetter(letter - 'A')
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Spacer(Modifier.weight(1.5f))
            "ZXCVBNM".forEach { letter ->
                LetterKey(letter, correct, wrong, enabled, Modifier.weight(1f)) {
                    onLetter(letter - 'A')
                }
            }
            Spacer(Modifier.weight(1.5f))
        }
    }
}

@Composable
private fun LetterKey(
    letter: Char,
    correct: Set<Char>,
    wrong: Set<Char>,
    enabled: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val kind = when {
        letter in correct -> LetterKind.Correct
        letter in wrong -> LetterKind.Wrong
        else -> LetterKind.Unguessed
    }
    val colors = when (kind) {
        LetterKind.Correct -> ButtonDefaults.buttonColors(
            containerColor = Color(0xFF43A047),
            contentColor = Color.White,
            disabledContainerColor = Color(0xFF43A047),
            disabledContentColor = Color.White,
        )

        LetterKind.Wrong -> ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
            disabledContainerColor = MaterialTheme.colorScheme.errorContainer,
            disabledContentColor = MaterialTheme.colorScheme.onErrorContainer,
        )

        LetterKind.Unguessed -> ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurface,
        )
    }
    val letterLabel = letter.toString()
    val description = when (kind) {
        LetterKind.Correct -> stringResource(R.string.hangman_a11y_letter_correct, letterLabel)
        LetterKind.Wrong -> stringResource(R.string.hangman_a11y_letter_incorrect, letterLabel)
        LetterKind.Unguessed -> stringResource(R.string.hangman_a11y_letter, letterLabel)
    }
    // Guessed-state pop when the key resolves to correct/wrong.
    val reduceMotionNow = rememberUpdatedState(LocalReduceMotion.current)
    val keyPop = remember { Animatable(1f) }
    var prevKind by remember { mutableStateOf(kind) }
    LaunchedEffect(kind) {
        val wasKind = prevKind
        prevKind = kind
        if (wasKind != kind && !reduceMotionNow.value) {
            keyPop.snapTo(0.85f)
            keyPop.animateTo(1f, VaultMotion.piece())
        }
    }
    Button(
        onClick = onClick,
        enabled = enabled && kind == LetterKind.Unguessed,
        modifier = modifier
            .graphicsLayer {
                scaleX = keyPop.value
                scaleY = keyPop.value
            }
            .height(52.dp).semantics { contentDescription = description },
        colors = colors,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 2.dp),
        shape = RoundedCornerShape(8.dp),
    ) { Text(letter.toString(), maxLines = 1) }
}
