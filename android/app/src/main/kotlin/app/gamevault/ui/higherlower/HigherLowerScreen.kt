package app.gamevault.ui.higherlower

import android.view.KeyEvent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.GameOutcome
import app.gamevault.core.PlayMode
import app.gamevault.core.PlayerResult
import app.gamevault.feedback.Feedback
import app.gamevault.ui.GameSetup
import app.gamevault.ui.TurnGameViewModel
import app.gamevault.ui.components.ActionDock
import app.gamevault.ui.components.GameTopBar
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.LocalTactileFeedback
import app.gamevault.ui.components.PaperBurst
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

/** Move codes (the FFI contract): 0 = Higher, 1 = Lower. */
private const val MOVE_HIGHER = 0
private const val MOVE_LOWER = 1

/** Consecutive correct calls that win the run (mirrors the core's target). */
private const val WIN_STREAK = 10

/** Felt-green table surface and card colours (hearts/diamonds red). */
private val FeltGreen = Color(0xFF1E6B4A)
private val FeltDarkText = Color(0xFF173F2C)
private val CardRed = Color(0xFFC62828)
private val CardDark = Color(0xFF212124)

private val SuitGlyphs = listOf("♠", "♥", "♦", "♣")
private val SuitNameRes = listOf(
    R.string.common_suit_spades,
    R.string.common_suit_hearts,
    R.string.common_suit_diamonds,
    R.string.common_suit_clubs,
)

/**
 * Higher or Lower screen: a felt-green stage with the current card large in
 * the centre and the previous card as a smaller faded ghost behind-left
 * (skipped before the first call). Streak, lives and score sit in pills
 * above the cards; the two calls are ≥56dp buttons on the felt itself.
 *
 * Card bytes decode as `rank * 4 + suit`: rank 1–13 (Ace low … King), suit
 * 0–3 (spades, hearts, diamonds, clubs). No card is ever face down, so
 * there is no card back here. The result banner shows the last call's
 * outcome as words only (Correct/Wrong/Tie) — no score maths in the UI.
 * Keyboard: ↑/H calls Higher, ↓/L calls Lower on the focused stage.
 * Animations are not load-bearing: the new card simply replaces the old.
 */
@Composable
fun HigherLowerScreen(vm: TurnGameViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    LaunchedEffect(vm) { vm.feedback.collect { feedback.play(it, view) } }
    val tactile = LocalTactileFeedback.current

    val board = snapshot.board as? BoardView.HigherOrLower
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    val over = snapshot.result != null
    val currentCard = board.currentCard.toInt()
    val prevCard = board.prevCard.toInt()
    val streak = board.streak.toInt()
    val lives = board.lives.toInt()
    val score = board.score.toInt()
    val cardsLeft = board.cardsLeft.toInt()
    val lastResult = board.lastResult.toInt()

    val canHigher = !over && !snapshot.aiToMove && MOVE_HIGHER.toUInt() in snapshot.legalMoves
    val canLower = !over && !snapshot.aiToMove && MOVE_LOWER.toUInt() in snapshot.legalMoves
    // Illegal key presses (the buttons are disabled then) get the reject
    // cue; accepted calls are VM plays and already fire the Move cue.
    val callHigher: () -> Unit =
        { if (canHigher) vm.play(MOVE_HIGHER) else tactile.reject() }
    val callLower: () -> Unit =
        { if (canLower) vm.play(MOVE_LOWER) else tactile.reject() }

    val status = when {
        over && snapshot.outcome is GameOutcome.Won -> stringResource(R.string.higherlower_status_win_streak, WIN_STREAK)

        over && snapshot.outcome is GameOutcome.Lost ->
            if (lives == 0) {
                stringResource(R.string.higherlower_status_out_of_lives)
            } else {
                stringResource(R.string.higherlower_status_deck_exhausted)
            }

        over -> stringResource(R.string.common_game_over)

        else -> stringResource(
            R.string.higherlower_status_streak_lives,
            streak,
            pluralStringResource(R.plurals.common_lives_left, lives, lives),
        )
    }
    val banner = when (lastResult) {
        1 -> stringResource(R.string.higherlower_banner_correct)
        2 -> stringResource(R.string.higherlower_banner_wrong)
        3 -> stringResource(R.string.higherlower_banner_tie)
        else -> null
    }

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

    val reduceMotion = LocalReduceMotion.current
    val table: @Composable (Modifier) -> Unit = { tableModifier ->
        HigherLowerTable(
            currentCard = currentCard,
            prevCard = prevCard,
            streak = streak,
            lives = lives,
            score = score,
            cardsLeft = cardsLeft,
            banner = banner,
            canHigher = canHigher,
            canLower = canLower,
            onHigher = callHigher,
            onLower = callLower,
            modifier = tableModifier,
        )
    }
    val wide600 = LocalConfiguration.current.screenWidthDp >= 600
    val dock: @Composable () -> Unit = {
        ActionDock(snapshot.canUndo, snapshot.moveCount > 0u, vm::undo, vm::restart, onNewSetup)
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Box(Modifier.fillMaxSize()) {
            Column(
                Modifier
                    .fillMaxSize()
                    .focusRequester(focusRequester)
                    .focusable()
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) {
                            false
                        } else {
                            // Swallow held-key repeats: one press, one call
                            // (a repeat would otherwise call again on the
                            // next card before the snapshot catches up).
                            val isRepeat = event.nativeKeyEvent.repeatCount > 0
                            when (event.key.nativeKeyCode) {
                                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_H -> {
                                    if (!isRepeat) callHigher()
                                    true
                                }

                                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_L -> {
                                    if (!isRepeat) callLower()
                                    true
                                }

                                else -> false
                            }
                        }
                    },
            ) {
                GameTopBar(
                    localizedGameName(setup.gameId, setup.gameName),
                    higherLowerCaption(setup),
                    onClose,
                    vm::restart,
                    onNewSetup,
                    showActions = false,
                    actions = { if (wide600) dock() },
                )
                BoxWithConstraints(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .windowInsetsPadding(
                            WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
                        )
                        .padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s),
                ) {
                    val wide = maxWidth >= 600.dp || maxHeight < 520.dp
                    if (!wide) {
                        // Phones (portrait): status, felt stage, dock.
                        Column(
                            Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                        ) {
                            HigherLowerStatus(status)
                            Box(
                                Modifier.weight(1f).fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                table(Modifier.fillMaxSize())
                            }
                            if (!wide600) dock()
                        }
                    } else if (!wide600) {
                        // Foldables / tablets / short windows: felt left,
                        // status + dock in the side column.
                        Row(
                            Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xl),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier.weight(1f).fillMaxHeight(),
                                contentAlignment = Alignment.Center,
                            ) {
                                table(Modifier.fillMaxSize())
                            }
                            Column(
                                Modifier.widthIn(max = 360.dp).fillMaxHeight(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(
                                    Tokens.Space.m,
                                    Alignment.CenterVertically,
                                ),
                            ) {
                                HigherLowerStatus(status)
                                dock()
                            }
                        }
                    } else {
                        // Wide windows (>=600dp): dock lives in the top-bar pill
                        // (actions above); scores/status form a slim top band and
                        // the table takes the full width below it.
                        Column(
                            Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                        ) {
                            HigherLowerStatus(status)
                            Box(
                                Modifier.weight(1f).fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                table(Modifier.fillMaxSize())
                            }
                        }
                    }
                }
            }

            if (showResult && snapshot.outcome is GameOutcome.Won && !reduceMotion) {
                PaperBurst(
                    colors = listOf(
                        VaultTheme.colors.gameAccent(setup.gameId),
                        MaterialTheme.colorScheme.primary,
                        VaultTheme.colors.seat(0),
                        MaterialTheme.colorScheme.tertiary,
                    ),
                    key = snapshot.revision,
                    modifier = Modifier.fillMaxSize(),
                    origin = Offset(0.5f, 0.4f),
                )
            }
        }
    }

    if (showResult) {
        ResultSheet(
            gameId = setup.gameId,
            titleOverride = status,
            status = when (snapshot.result) {
                PlayerResult.WON -> ResultStatus.WON
                PlayerResult.LOST -> ResultStatus.LOST
                PlayerResult.DRAW -> ResultStatus.DRAW
                null -> ResultStatus.GAME_OVER
            },
            line = resultLine,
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

/** The felt stage: stat pills, the cards, the result banner, the calls. */
@Composable
private fun HigherLowerTable(
    currentCard: Int,
    prevCard: Int,
    streak: Int,
    lives: Int,
    score: Int,
    cardsLeft: Int,
    banner: String?,
    canHigher: Boolean,
    canLower: Boolean,
    onHigher: () -> Unit,
    onLower: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(28.dp),
        color = FeltGreen,
        border = BorderStroke(1.dp, FeltDarkText.copy(alpha = 0.45f)),
        shadowElevation = 4.dp,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(Tokens.Space.l)) {
            // Width-driven card size: the current and previous (0.62x)
            // cards plus their gap share the felt width, sized off the
            // 1.62 divisor. The height cap keeps the card (width * 1.4)
            // within 55% of the felt height on short stages, so the
            // pills and buttons still fit below it.
            val widthByWidth = ((maxWidth - 32.dp) / 1.62f).coerceIn(72.dp, 208.dp)
            val widthByHeight = (maxHeight * 0.55f) / 1.4f
            val currentWidth = minOf(widthByWidth, widthByHeight)
            Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
                    Pill(stringResource(R.string.common_score_value, score))
                    Pill(streakText(streak))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
                    Pill(livesText(lives))
                    Pill(stringResource(R.string.higherlower_cards_left, cardsLeft))
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Space.l, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (prevCard >= 0) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(Tokens.Space.xs),
                        ) {
                            Box(Modifier.alpha(0.55f)) {
                                PlayingCard(
                                    card = prevCard,
                                    width = currentWidth * 0.62f,
                                    description = stringResource(R.string.higherlower_previous_card, cardName(prevCard)),
                                )
                            }
                            Text(
                                stringResource(R.string.higherlower_previous_label),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                maxLines = 1,
                            )
                        }
                    }
                    PlayingCard(
                        card = currentCard,
                        width = currentWidth,
                        description = stringResource(R.string.higherlower_current_card, cardName(currentCard)),
                    )
                }
                if (banner != null) {
                    // The Correct/Wrong/Tie verdict is news; announce it
                    // (the status pill only carries streak/lives counts).
                    Pill(banner, Modifier.settlePop(banner).semantics { liveRegion = LiveRegionMode.Polite })
                }
                Spacer(Modifier.weight(1f))
                Row(
                    Modifier.fillMaxWidth().widthIn(max = 480.dp),
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                ) {
                    VaultButton(
                        onClick = onHigher,
                        enabled = canHigher,
                        modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                    ) {
                        Text(stringResource(R.string.higherlower_higher), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    }
                    VaultTonalButton(
                        onClick = onLower,
                        enabled = canLower,
                        modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                    ) {
                        Text(stringResource(R.string.higherlower_lower), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    }
                }
            }
        }
    }
}

/**
 * Screen-local settle/lift (the Tangram pickup pattern): pop-settles when
 * [settleKey] changes — a dealt/flipped card, a new die face, a new value —
 * and lifts while [lifted]. Reduce Motion snaps to scale 1 with no lift.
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

/** One face-up card: rank/suit corners around a big suit glyph. */
@Composable
private fun PlayingCard(card: Int, width: Dp, description: String) {
    val rank = (card / 4).coerceIn(1, 13)
    val suit = (card % 4).coerceIn(0, 3)
    val label = rankLabel(rank)
    val color = if (suit == 1 || suit == 2) CardRed else CardDark
    val glyph = SuitGlyphs[suit]
    // Center pip scales with the measured face (<=45% width, <=32% height)
    // so the corner indices stay clear at every card size.
    val cardHeight = width * 1.4f
    val centerGlyphFontSize = minOf(width.value * 0.45f, cardHeight.value * 0.32f).sp
    Surface(
        modifier = Modifier
            .size(width, width * 1.4f)
            .settlePop(card)
            .clearAndSetSemantics { contentDescription = description },
        shape = RoundedCornerShape(6.dp),
        color = Color.White,
        border = BorderStroke(1.dp, Color(0xFFD8D8D8)),
        shadowElevation = 2.dp,
    ) {
        Box(Modifier.fillMaxSize().padding(6.dp)) {
            Text(
                label,
                color = color,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                modifier = Modifier.align(Alignment.TopStart),
            )
            Text(
                glyph,
                color = color,
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontSize = centerGlyphFontSize,
                    lineHeight = centerGlyphFontSize,
                ),
                modifier = Modifier.align(Alignment.Center),
            )
            Text(
                "$label$glyph",
                color = color,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.BottomEnd),
            )
        }
    }
}

/** A white pill badge on the felt. */
@Composable
private fun Pill(text: String, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = Color.White.copy(alpha = 0.94f),
        shadowElevation = 2.dp,
        modifier = modifier,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = FeltDarkText,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

/** The status line in a pill, announced politely to assistive tech. */
@Composable
private fun HigherLowerStatus(status: String) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large) {
        Text(
            status,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            modifier = Modifier
                .padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s)
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

/** "Streak 4 🔥🔥🔥🔥" — the count in words is the semantics. */
@Composable
private fun streakText(streak: Int): String {
    val flames = "🔥".repeat(streak.coerceIn(0, WIN_STREAK))
    return if (flames.isEmpty()) {
        stringResource(R.string.higherlower_streak, streak)
    } else {
        stringResource(R.string.higherlower_streak_flames, streak, flames)
    }
}

/** "♥♥♡ 2 lives" — hearts for lives left, outlines for lives spent. */
@Composable
private fun livesText(lives: Int): String {
    val remaining = lives.coerceIn(0, 3)
    val hearts = "♥".repeat(remaining) + "♡".repeat(3 - remaining)
    return pluralStringResource(R.plurals.higherlower_lives_count, remaining, hearts, remaining)
}

private fun rankLabel(rank: Int): String = when (rank.coerceIn(1, 13)) {
    1 -> "A"
    11 -> "J"
    12 -> "Q"
    13 -> "K"
    else -> rank.toString()
}

@Composable
private fun rankName(rank: Int): String = when (rank.coerceIn(1, 13)) {
    1 -> stringResource(R.string.common_rank_ace)
    11 -> stringResource(R.string.common_rank_jack)
    12 -> stringResource(R.string.common_rank_queen)
    13 -> stringResource(R.string.common_rank_king)
    else -> rank.toString()
}

/** A card byte as a noun phrase: "King of hearts", "7 of spades". */
@Composable
private fun cardName(card: Int): String {
    val rank = (card / 4).coerceIn(1, 13)
    val suit = (card % 4).coerceIn(0, 3)
    return stringResource(R.string.common_card_of, rankName(rank), stringResource(SuitNameRes[suit]))
}

@Composable
private fun higherLowerCaption(setup: GameSetup): String = when (setup.mode) {
    PlayMode.ONLINE -> stringResource(R.string.common_caption_online_solo)
    else -> stringResource(R.string.mode_solo)
}
