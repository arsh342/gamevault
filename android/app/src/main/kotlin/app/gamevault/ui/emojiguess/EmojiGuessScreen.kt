package app.gamevault.ui.emojiguess

import android.view.KeyEvent
import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.feedback.Feedback
import app.gamevault.ui.components.ActionDock
import app.gamevault.ui.components.GameTopBar
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.VaultButton
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.VaultTonalButton
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme
import kotlinx.coroutines.delay
import app.gamevault.ui.components.ResultLine as SharedResultLine

/** How long a recorded pick stays on screen before the round advances itself. */
private const val ADVANCE_DELAY_MS = 1000L

/** Options per round (the core contract fixes exactly four). */
private const val OPTION_COUNT = 4

/** Total lives a run starts with (the lives pips). */
private const val LIVES_TOTAL = 3

private val ContentMaxSize = 640.dp

/** Game id, for the accent token lookup. */
private const val GAME_ID = "emojiguess"

/**
 * Emoji Guess (one-seat solo game, untimed): read the emoji sequence,
 * pick which of the four options it means, then the next round
 * advances itself after a short feedback pause — tapping any option
 * again advances sooner. Correct picks build score and streak;
 * wrong picks cost a life, and advancing with no lives left ends
 * the run. The board carries everything shown here; no scoring
 * maths lives in the UI. Keys 1–4 pick options on the focused stage.
 */
@Composable
fun EmojiGuessScreen(
    vm: EmojiGuessViewModel,
    feedback: Feedback,
    onClose: () -> Unit,
    onNewSetup: () -> Unit,
) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val bestScore by vm.bestScore.collectAsStateWithLifecycle()
    val newBestScore by vm.newBestScore.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    LaunchedEffect(vm) { vm.feedback.collect { feedback.play(it, view) } }

    val board = snapshot.board as? BoardView.EmojiGuess
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    val over = snapshot.result != null
    val emojis = board.emojis
    val category = board.category
    val options = board.options
    val answerIndex = board.answerIndex.toInt()
    val round = board.round.toInt()
    val score = board.score.toInt()
    val streak = board.streak.toInt()
    val livesLeft = board.livesLeft.toInt()
    val picked = board.picked.toInt()
    val pickedCorrect = board.pickedCorrect
    val hasPicked = picked >= 0
    val answer = options.getOrNull(answerIndex)
    val legal = remember(snapshot.legalMoves) { snapshot.legalMoves.map { it.toInt() }.toSet() }

    val accent = VaultTheme.colors.gameAccent(GAME_ID)
    val onAccent = VaultTheme.colors.gameOnAccent(GAME_ID)

    // One entry point for taps and keys: while awaiting a pick the
    // index records the pick; after a pick any index advances.
    val pickOption: (Int) -> Unit = { index -> if (!over) vm.play(index) }

    // A recorded pick advances on its own after the feedback pause; a
    // sooner tap changes the snapshot and cancels this effect.
    LaunchedEffect(snapshot.revision, picked, over) {
        if (hasPicked && !over) {
            delay(ADVANCE_DELAY_MS)
            vm.play(picked)
        }
    }

    // The result sheet rises a moment after the game ends.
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

    val cardDescription = if (category.isBlank()) {
        "Emojis $emojis."
    } else {
        "Emojis $emojis. Category $category."
    }
    val feedbackText = when {
        !hasPicked -> ""
        pickedCorrect -> stringResource(R.string.emojiguess_feedback_correct)
        answer != null -> stringResource(R.string.emojiguess_feedback_it_was, answer)
        else -> stringResource(R.string.emojiguess_feedback_wrong)
    }
    val optionIndices = options.indices.take(OPTION_COUNT)

    // Short windows (landscape phones, foldable half-open) cannot stack
    // plaques + card + feedback + a 2x2 options grid above the dock: at
    // ~411dp tall the stage between top bar and dock is only ~275dp, and
    // that column's unweighted children are measured sequentially, each
    // with whatever height is left, so the options at the end were
    // squeezed to ~7dp slivers (heightIn(min = 48dp) is coerced down to
    // the incoming max height) while the weighted spacer, measured last,
    // got nothing. Short and wide (>= 600dp) windows therefore use a
    // full-width stacked stage instead: plaques on top, the emoji card
    // weighted to take all remaining stage height, then feedback and
    // the four options as a single bottom row, so no option depends on
    // sequential leftover height and no option grows taller than the
    // board. (The previous two-column stage put the options as a
    // right-hand stack of giant ovals beside a mostly-empty card.)
    // Only extreme heights (< 360dp) fall back to the scrolling stacked
    // stage. Tall portrait windows (>= 520dp tall, < 600dp wide) keep
    // the original bounded stacked column with its weighted spacer
    // pinning the options over the dock.
    val windowSize = LocalWindowInfo.current.containerDpSize
    val windowWidth = windowSize.width
    val windowHeight = windowSize.height
    val compactWindow = windowHeight < 520.dp
    val scrollableWindow = windowHeight < 360.dp
    val wideShortWindow = !scrollableWindow && (compactWindow || windowWidth >= 600.dp)
    val wide600 = windowWidth >= 600.dp
    val stageScrollState = rememberScrollState()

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
                } else if (event.nativeKeyEvent.repeatCount > 0) {
                    // Held digit repeats would pick on the next round the
                    // moment the auto-advance lands; swallow repeats.
                    true
                } else {
                    when (event.key.nativeKeyCode) {
                        KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_NUMPAD_1 -> {
                            pickOption(0)
                            true
                        }

                        KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_NUMPAD_2 -> {
                            pickOption(1)
                            true
                        }

                        KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_NUMPAD_3 -> {
                            pickOption(2)
                            true
                        }

                        KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_NUMPAD_4 -> {
                            pickOption(3)
                            true
                        }

                        else -> false
                    }
                }
            },
    ) {
        GameTopBar(
            title = localizedGameName(setup.gameId, setup.gameName),
            caption = stringResource(R.string.chip_solo),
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
                .padding(
                    horizontal = Tokens.Space.m,
                    vertical = if (compactWindow) 0.dp else Tokens.Space.s,
                ),
        ) {
            // Plaques need ~360dp to sit on one row; below that they wrap
            // to two rows of two instead of being squeezed, and the
            // flexible weighted card below absorbs the extra row's height.
            val wrappedPlaques = wideShortWindow && maxWidth < 360.dp
            if (wideShortWindow) {
                // Short/wide stage: one full-width column. Plaques, then
                // the emoji card weighted to fill the remaining stage
                // height (so the board dominates), feedback, and the
                // four options as a single bottom row of fixed height.
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                ) {
                    EmojiGuessPlaques(
                        score = score,
                        round = round,
                        streak = streak,
                        livesLeft = livesLeft,
                        compact = compactWindow,
                        wrapped = wrappedPlaques,
                        modifier = Modifier.fillMaxWidth().widthIn(max = ContentMaxSize),
                    )
                    EmojiGuessCard(
                        emojis = emojis,
                        category = category,
                        cardDescription = cardDescription,
                        accent = accent,
                        compact = compactWindow,
                        fillHeight = true,
                        modifier = Modifier.weight(1f).fillMaxWidth().heightIn(min = 132.dp),
                    )
                    EmojiGuessFeedback(
                        text = feedbackText,
                        pickedCorrect = pickedCorrect,
                        compact = compactWindow,
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                    ) {
                        optionIndices.forEach { index ->
                            EmojiGuessOptionButton(
                                index = index,
                                text = options[index],
                                answerIndex = answerIndex,
                                picked = picked,
                                pickedCorrect = pickedCorrect,
                                hasPicked = hasPicked,
                                over = over,
                                legal = legal,
                                accent = accent,
                                onAccent = onAccent,
                                onPick = pickOption,
                                modifier = Modifier.weight(1f).heightIn(min = 64.dp),
                            )
                        }
                    }
                }
            } else {
                Column(
                    Modifier
                        .fillMaxSize()
                        .then(if (scrollableWindow) Modifier.verticalScroll(stageScrollState) else Modifier),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(
                        if (compactWindow) Tokens.Space.s else Tokens.Space.m,
                    ),
                ) {
                    // Plaques: score, round, streak (once there is one) and lives.
                    EmojiGuessPlaques(
                        score = score,
                        round = round,
                        streak = streak,
                        livesLeft = livesLeft,
                        compact = compactWindow,
                        wrapped = false,
                        modifier = Modifier.fillMaxWidth().widthIn(max = ContentMaxSize),
                    )

                    // The emoji sequence and its category hint. In tall
                    // windows the card is weighted (min 132dp kept) so it
                    // expands into the slack the spacer used to absorb;
                    // the scrolling extreme-height stage keeps its floor.
                    EmojiGuessCard(
                        emojis = emojis,
                        category = category,
                        cardDescription = cardDescription,
                        accent = accent,
                        compact = compactWindow,
                        fillHeight = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = ContentMaxSize)
                            .then(
                                if (scrollableWindow) {
                                    Modifier.heightIn(min = 84.dp)
                                } else {
                                    Modifier.weight(1f).heightIn(min = 132.dp)
                                },
                            ),
                    )

                    // Result of the recorded pick. Tall windows reserve its height
                    // so the options do not jump when it appears; compact windows
                    // collapse it to zero while empty and only take its line
                    // height while a pick's feedback is showing.
                    EmojiGuessFeedback(
                        text = feedbackText,
                        pickedCorrect = pickedCorrect,
                        compact = compactWindow,
                    )

                    // Options, 2×2. After a pick they stay tappable — any tap
                    // advances — so the result is carried by colour and the
                    // state description, not by disabling (the shared button's
                    // disabled palette would wash the result colours out).
                    Column(
                        Modifier.fillMaxWidth().widthIn(max = ContentMaxSize),
                        verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                    ) {
                        optionIndices.chunked(2).forEach { rowIndices ->
                            Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
                                rowIndices.forEach { index ->
                                    EmojiGuessOptionButton(
                                        index = index,
                                        text = options[index],
                                        answerIndex = answerIndex,
                                        picked = picked,
                                        pickedCorrect = pickedCorrect,
                                        hasPicked = hasPicked,
                                        over = over,
                                        legal = legal,
                                        accent = accent,
                                        onAccent = onAccent,
                                        onPick = pickOption,
                                        modifier = Modifier.weight(1f).heightIn(
                                            min = if (compactWindow) 48.dp else 72.dp,
                                        ),
                                    )
                                }
                                if (rowIndices.size == 1) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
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
        // Endless score chase that ends out of lives: Score/Best
        // only, never a win title (mirrors the SpellingBee result).
        ResultSheet(
            gameId = setup.gameId,
            status = ResultStatus.GAME_OVER,
            titleOverride = if (newBestScore) stringResource(R.string.common_new_best_score) else stringResource(R.string.common_score_value, score),
            line = resultLine ?: SharedResultLine.Record(R.string.result_score_best, score, bestScore),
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

/** The plaques row: score, round, streak (once there is one) and lives. */
@Composable
private fun EmojiGuessPlaques(
    score: Int,
    round: Int,
    streak: Int,
    livesLeft: Int,
    compact: Boolean,
    wrapped: Boolean,
    modifier: Modifier = Modifier,
) {
    if (!wrapped) {
        Row(
            modifier,
            horizontalArrangement = Arrangement.spacedBy(
                Tokens.Space.s,
                Alignment.CenterHorizontally,
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EmojiGuessPill(stringResource(R.string.common_score_value, score), compact = compact)
            EmojiGuessPill(stringResource(R.string.emojiguess_pill_round, round), compact = compact)
            if (streak > 0) {
                EmojiGuessPill(stringResource(R.string.emojiguess_pill_streak, streak), compact = compact)
            }
            LivesPill(livesLeft, compact = compact)
        }
    } else {
        // Narrow short/wide stage: two centred rows of two pills, so no
        // pill is squeezed by its neighbours. The flexible weighted
        // card below absorbs the extra row's height.
        Column(
            modifier,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(
                    Tokens.Space.s,
                    Alignment.CenterHorizontally,
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                EmojiGuessPill(stringResource(R.string.common_score_value, score), compact = compact)
                EmojiGuessPill(stringResource(R.string.emojiguess_pill_round, round), compact = compact)
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(
                    Tokens.Space.s,
                    Alignment.CenterHorizontally,
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (streak > 0) {
                    EmojiGuessPill(stringResource(R.string.emojiguess_pill_streak, streak), compact = compact)
                }
                LivesPill(livesLeft, compact = compact)
            }
        }
    }
}

/** The emoji sequence card and its category hint. */
@Composable
private fun EmojiGuessCard(
    emojis: String,
    category: String,
    cardDescription: String,
    accent: Color,
    compact: Boolean,
    fillHeight: Boolean,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.semantics(mergeDescendants = true) {
            contentDescription = cardDescription
        },
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // Emoji glyph size scales with the card's available space,
            // width-bound for a row of emojis and height-bound so the
            // line can never crowd the category pill below it:
            // min(cardWidth / (count * 2.4), cardHeight * 0.22), clamped
            // to a sane 40..140dp band. The dp size is converted through
            // LocalDensity so the glyphs keep that physical size at any
            // system font scale (a raw .sp value would grow/shrink the
            // felt layout with fontScale). On the fold (828dp card) a
            // typical trio lands at ~115dp. On narrow (<600dp) cards the
            // old 72dp glyph size is the floor — phone portrait keeps its
            // status-quo 72dp instead of shrinking to the ~54dp trio the
            // width bound alone gives — but the height term still caps
            // the result, so a short narrow card stays height-bound and
            // cannot overflow into the category pill.
            val scaledEmoji = fillHeight || !compact
            val emojiCount = emojiGlyphCount(emojis)
            val widthBoundDp = maxWidth.value / (emojiCount * 2.4f)
            val heightBoundDp = maxHeight.value * 0.22f
            val formulaDp = minOf(widthBoundDp, heightBoundDp)
            val flooredDp = if (maxWidth < 600.dp) {
                minOf(maxOf(formulaDp, 72f), heightBoundDp)
            } else {
                formulaDp
            }
            val emojiSizeDp = flooredDp.coerceIn(40f, 140f)
            val density = LocalDensity.current
            val emojiFontSize = with(density) { emojiSizeDp.dp.toSp() }
            Column(
                Modifier
                    .fillMaxWidth()
                    .then(
                        when {
                            fillHeight -> Modifier.fillMaxHeight()
                            compact -> Modifier.heightIn(min = 84.dp)
                            scaledEmoji -> Modifier.fillMaxHeight()
                            else -> Modifier
                        },
                    )
                    .padding(
                        horizontal = Tokens.Space.xl,
                        vertical = if (compact) Tokens.Space.xs else Tokens.Space.l,
                    ),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = if (compact || fillHeight || scaledEmoji) {
                    Arrangement.spacedBy(Tokens.Space.s, Alignment.CenterVertically)
                } else {
                    Arrangement.spacedBy(Tokens.Space.m)
                },
            ) {
                Text(
                    emojis,
                    style = MaterialTheme.typography.headlineLarge.copy(
                        fontSize = emojiFontSize,
                        // Always 1.15x the glyph size: the line box must
                        // contain the emoji ascent/descent so the glyphs
                        // never paint over the category pill below.
                        lineHeight = emojiFontSize * 1.15f,
                    ),
                    textAlign = TextAlign.Center,
                )
                if (category.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = accent.copy(alpha = 0.16f),
                    ) {
                        Text(
                            category,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            modifier = Modifier.padding(
                                horizontal = Tokens.Space.m,
                                vertical = Tokens.Space.xs,
                            ),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Number of emoji glyphs in [sequence] for sizing: mirrors the core's
 * emoji_count — a variation selector, keycap mark or skin tone does
 * not start a new emoji, a ZWJ-joined code point does not either, and
 * a pair of regional indicators is one flag glyph. At least 1 so the
 * width divisor is never zero on an empty sequence.
 */
private fun emojiGlyphCount(sequence: String): Int {
    var count = 0
    var joined = false
    var regionalOpen = false
    var index = 0
    while (index < sequence.length) {
        val codePoint = Character.codePointAt(sequence, index)
        index += Character.charCount(codePoint)
        when {
            codePoint == 0xFE0F || codePoint == 0x20E3 || codePoint in 0x1F3FB..0x1F3FF -> continue
            codePoint == 0x200D -> joined = true
            codePoint in 0x1F1E6..0x1F1FF -> {
                if (regionalOpen) {
                    regionalOpen = false
                    joined = false
                } else {
                    regionalOpen = true
                    count += 1
                    joined = false
                }
            }
            else -> {
                regionalOpen = false
                if (joined) {
                    joined = false
                } else {
                    count += 1
                }
            }
        }
    }
    return count.coerceAtLeast(1)
}

/** Result of the recorded pick, announced politely to assistive tech. */
@Composable
private fun EmojiGuessFeedback(
    text: String,
    pickedCorrect: Boolean,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        style = if (compact) {
            MaterialTheme.typography.labelLarge
        } else {
            MaterialTheme.typography.titleMedium
        },
        color = if (pickedCorrect) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.error
        },
        textAlign = TextAlign.Center,
        modifier = modifier
            .heightIn(min = if (compact) 0.dp else 24.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/**
 * One option with its result colouring: before a pick it is tonal and
 * enabled only when legal; after a pick it stays tappable (any tap
 * advances) and carries the result by colour and state description.
 */
@Composable
private fun EmojiGuessOptionButton(
    index: Int,
    text: String,
    answerIndex: Int,
    picked: Int,
    pickedCorrect: Boolean,
    hasPicked: Boolean,
    over: Boolean,
    legal: Set<Int>,
    accent: Color,
    onAccent: Color,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isAnswer = index == answerIndex
    val isPicked = index == picked
    val tonal: Boolean
    val containerColor: Color
    val contentColor: Color
    val state: String?
    when {
        !hasPicked -> {
            tonal = true
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest
            contentColor = MaterialTheme.colorScheme.onSurface
            state = null
        }

        isAnswer && pickedCorrect -> {
            tonal = false
            containerColor = accent
            contentColor = onAccent
            state = stringResource(R.string.emojiguess_a11y_correct_answer)
        }

        isAnswer -> {
            tonal = false
            containerColor = accent.copy(alpha = 0.16f)
            contentColor = MaterialTheme.colorScheme.onSurface
            state = stringResource(R.string.emojiguess_a11y_correct_answer)
        }

        isPicked -> {
            tonal = false
            containerColor = MaterialTheme.colorScheme.errorContainer
            contentColor = MaterialTheme.colorScheme.onErrorContainer
            state = stringResource(R.string.emojiguess_a11y_your_pick)
        }

        else -> {
            tonal = true
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest
            contentColor = MaterialTheme.colorScheme.onSurface
            state = stringResource(R.string.emojiguess_a11y_not_picked)
        }
    }
    // Reveal pop: pulse scales the option when a pick is revealed (the
    // picked option and the correct answer both change state here);
    // seeded with hasPicked so a restored reveal does not pop.
    val reduceMotionNow = rememberUpdatedState(LocalReduceMotion.current)
    val revealPop = remember { Animatable(1f) }
    var prevHasPicked by remember { mutableStateOf(hasPicked) }
    LaunchedEffect(hasPicked) {
        val wasPicked = prevHasPicked
        prevHasPicked = hasPicked
        if (!wasPicked && hasPicked && !reduceMotionNow.value) {
            revealPop.snapTo(0.88f)
            revealPop.animateTo(1f, VaultMotion.piece())
        }
    }
    EmojiGuessOption(
        text = text,
        tonal = tonal,
        containerColor = containerColor,
        contentColor = contentColor,
        enabled = !over && (hasPicked || index in legal),
        stateDescription = state,
        onClick = { onPick(index) },
        modifier = modifier.graphicsLayer {
            scaleX = revealPop.value
            scaleY = revealPop.value
        },
    )
}

/** A stat pill in the plaques row. */
@Composable
private fun EmojiGuessPill(text: String, modifier: Modifier = Modifier, compact: Boolean = false) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            modifier = Modifier.padding(
                horizontal = if (compact) Tokens.Space.s else Tokens.Space.m,
                vertical = if (compact) Tokens.Space.xs else Tokens.Space.s,
            ),
        )
    }
}

/** Lives as three pips: filled for lives left, dim for lives spent. */
@Composable
private fun LivesPill(livesLeft: Int, modifier: Modifier = Modifier, compact: Boolean = false) {
    val remaining = livesLeft.coerceIn(0, LIVES_TOTAL)
    val label = pluralStringResource(R.plurals.common_lives_left, livesLeft, livesLeft)
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.semantics(mergeDescendants = true) {
            contentDescription = label
        },
    ) {
        Row(
            Modifier.padding(
                horizontal = if (compact) Tokens.Space.s else Tokens.Space.m,
                vertical = if (compact) Tokens.Space.xs else Tokens.Space.s,
            ),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repeat(LIVES_TOTAL) { index ->
                Box(
                    Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(
                            if (index < remaining) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.15f)
                            },
                        ),
                )
            }
        }
    }
}

/**
 * One option button. [tonal] options use the raised One UI pill;
 * result states pass explicit container/content colours instead.
 */
@Composable
private fun EmojiGuessOption(
    text: String,
    tonal: Boolean,
    containerColor: Color,
    contentColor: Color,
    enabled: Boolean,
    stateDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val optionModifier = if (stateDescription != null) {
        modifier.semantics { this.stateDescription = stateDescription }
    } else {
        modifier
    }
    val label: @Composable () -> Unit = {
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (tonal) {
        VaultTonalButton(
            onClick = onClick,
            enabled = enabled,
            modifier = optionModifier,
        ) { label() }
    } else {
        VaultButton(
            onClick = onClick,
            enabled = enabled,
            containerColor = containerColor,
            contentColor = contentColor,
            modifier = optionModifier,
        ) { label() }
    }
}
