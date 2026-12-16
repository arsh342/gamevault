package app.gamevault.ui.blackjack

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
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
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.Difficulty
import app.gamevault.core.GameOutcome
import app.gamevault.core.PlayMode
import app.gamevault.core.PlayerResult
import app.gamevault.feedback.Feedback
import app.gamevault.ui.GameSetup
import app.gamevault.ui.TurnGameViewModel
import app.gamevault.ui.components.ActionDock
import app.gamevault.ui.components.BackPattern
import app.gamevault.ui.components.GameTopBar
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.PaperBurst
import app.gamevault.ui.components.Plaques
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

/** Move codes (the FFI contract): 0 = Hit, 1 = Stand. */
private const val MOVE_HIT = 0
private const val MOVE_STAND = 1

/** Felt-green table surface and card colours (hearts/diamonds red). */
private val FeltGreen = Color(0xFF1E6B4A)
private val FeltDarkText = Color(0xFF173F2C)
private val CardRed = Color(0xFFC62828)
private val CardDark = Color(0xFF212124)
private val CardBackBlue = Color(0xFF24457E)

private val SuitGlyphs = listOf("♠", "♥", "♦", "♣")

@Composable
private fun suitName(suit: Int): String = stringResource(
    when (suit.coerceIn(0, 3)) {
        0 -> R.string.common_suit_spades
        1 -> R.string.common_suit_hearts
        2 -> R.string.common_suit_diamonds
        else -> R.string.common_suit_clubs
    },
)

/**
 * Blackjack screen: a felt-green table with the dealer's hand at the top
 * (hole card face down while [BoardView.Blackjack.holeHidden]), the
 * player's hand at the bottom, and Hit/Stand on the table itself.
 *
 * Card bytes decode as `rank * 4 + suit`: rank 1–13 (Ace…King), suit
 * 0–3 (spades, hearts, diamonds, clubs). While the hole is hidden the
 * dealer list still carries both cards; index 1 is masked here as the
 * face-down hole card. Renders both the local [BlackjackViewModel] and an
 * online VM through [TurnGameViewModel]; Hit/Stand are ordinary play codes 0/1.
 */
@Composable
fun BlackjackScreen(vm: TurnGameViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val scores by vm.scores.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    LaunchedEffect(vm) { vm.feedback.collect { feedback.play(it, view) } }

    val board = snapshot.board as? BoardView.Blackjack
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    val over = snapshot.result != null
    val playerCards = board.player.map { it.toInt() }
    val dealerCards = board.dealer.map { it.toInt() }
    val playerValue = board.playerValue.toInt()
    val dealerValue = board.dealerValue.toInt()
    val holeHidden = board.holeHidden
    val playerBlackjack = playerCards.size == 2 && playerValue == 21

    val canHit = !over && !snapshot.aiToMove && MOVE_HIT.toUInt() in snapshot.legalMoves
    val canStand = !over && !snapshot.aiToMove && MOVE_STAND.toUInt() in snapshot.legalMoves

    val status = when {
        over && snapshot.outcome is GameOutcome.Won ->
            if (playerBlackjack) stringResource(R.string.blackjack_status_blackjack_win) else stringResource(R.string.result_you_won)

        over && snapshot.outcome is GameOutcome.Lost ->
            if (playerValue > 21) stringResource(R.string.blackjack_status_bust_dealer_wins) else stringResource(R.string.result_blackjack_dealer_wins)

        over && snapshot.outcome is GameOutcome.Draw -> stringResource(R.string.blackjack_status_push)

        over -> stringResource(R.string.blackjack_status_hand_over)

        playerValue == 21 -> stringResource(R.string.blackjack_status_dealer_plays)

        else -> ""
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

    val reduceMotion = LocalReduceMotion.current
    val table: @Composable (Modifier) -> Unit = { tableModifier ->
        BlackjackTable(
            dealerCards = dealerCards,
            playerCards = playerCards,
            holeHidden = holeHidden,
            playerValue = playerValue,
            dealerValue = dealerValue,
            playerBlackjack = playerBlackjack,
            canHit = canHit,
            canStand = canStand,
            onHit = { vm.play(MOVE_HIT) },
            onStand = { vm.play(MOVE_STAND) },
            modifier = tableModifier,
        )
    }
    val wide600 = LocalConfiguration.current.screenWidthDp >= 600
    val dock: @Composable () -> Unit = {
        ActionDock(snapshot.canUndo, snapshot.moveCount > 0u, vm::undo, vm::restart, onNewSetup)
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                GameTopBar(
                    localizedGameName(setup.gameId, setup.gameName),
                    blackjackCaption(setup),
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
                        // Phones (portrait): wins plaque, status, table, dock.
                        Column(
                            Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                        ) {
                            Plaques(snapshot, setup, scores, stacked = false)
                            Box(
                                Modifier.weight(1f).fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                table(Modifier.fillMaxSize())
                            }
                            if (!wide600) dock()
                        }
                    } else if (!wide600) {
                        // Foldables / tablets / short windows: table left,
                        // plaque + status + dock in the side column.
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
                                Plaques(snapshot, setup, scores, stacked = true)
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
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                            ) {
                                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                    Plaques(snapshot, setup, scores, stacked = false)
                                }
                            }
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

/** The felt table: dealer hand (top), player hand (bottom), Hit/Stand. */
@Composable
private fun BlackjackTable(
    dealerCards: List<Int>,
    playerCards: List<Int>,
    holeHidden: Boolean,
    playerValue: Int,
    dealerValue: Int,
    playerBlackjack: Boolean,
    canHit: Boolean,
    canStand: Boolean,
    onHit: () -> Unit,
    onStand: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(28.dp),
        color = FeltGreen,
        border = BorderStroke(1.dp, FeltDarkText.copy(alpha = 0.45f)),
        shadowElevation = 4.dp,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // Height clamp (VideoPoker pattern): the felt is a weighted slice
            // of a column that also holds the plaques, status and dock, so on
            // short screens it can be allocated less height than the two
            // hands need. Budget both hands from the height left after the
            // fixed chrome (felt padding, both value badges, column gaps and
            // the Hit/Stand row) and shrink the cards to that budget; on tall
            // screens the cap never engages. The weight spacer above the
            // player hand absorbs any remainder, so the action row stays
            // bottom-anchored at every height.
            val chromeHeight =
                Tokens.Space.l * 2 + Tokens.Space.m * 3 + Tokens.Space.s * 2 + 32.dp * 2 + 56.dp
            // Two card rows, each cardWidth * 1.4 tall.
            val maxCardWidth = ((maxHeight - chromeHeight) / 2.8f).coerceAtLeast(28.dp)
            Column(
                Modifier.fillMaxSize().padding(Tokens.Space.l),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                ) {
                    ValueBadge(if (holeHidden) stringResource(R.string.blackjack_caption_dealer_hidden, dealerValue) else stringResource(R.string.blackjack_caption_dealer_total, dealerValue))
                    HandRow(
                        cards = dealerCards,
                        faceDownIndex = if (holeHidden) 1 else -1,
                        maxCardWidth = maxCardWidth,
                    )
                }
                Spacer(Modifier.weight(1f))
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                ) {
                    HandRow(cards = playerCards, maxCardWidth = maxCardWidth)
                    ValueBadge(
                        when {
                            playerBlackjack -> stringResource(R.string.blackjack_caption_player_blackjack, playerValue)
                            playerValue > 21 -> stringResource(R.string.blackjack_caption_player_bust, playerValue)
                            else -> stringResource(R.string.blackjack_caption_player_total, playerValue)
                        },
                    )
                }
                Row(
                    Modifier.fillMaxWidth().widthIn(max = 480.dp),
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                ) {
                    VaultButton(
                        onClick = onHit,
                        enabled = canHit,
                        modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                    ) {
                        Text(stringResource(R.string.blackjack_action_hit), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    }
                    VaultTonalButton(
                        onClick = onStand,
                        enabled = canStand,
                        modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                    ) {
                        Text(stringResource(R.string.blackjack_action_stand), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    }
                }
            }
        }
    }
}

/** A hand of cards, shrinking as more cards join so any total fits the table. */
@Composable
private fun HandRow(cards: List<Int>, faceDownIndex: Int = -1, maxCardWidth: Dp = Dp.Unspecified) {
    BoxWithConstraints(
        Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        val count = cards.size.coerceAtLeast(1)
        // Wide600 only (same LocalConfiguration detection as the screen):
        // raise the <=2 tier at fold/tablet widths. Phones keep 144.dp
        // even where the height clamp would allow more, and the height
        // clamp passed in as maxCardWidth still caps the result via
        // widthCap below at every width. Other tiers unchanged.
        val wide600 = LocalConfiguration.current.screenWidthDp >= 600
        val baseWidth = when {
            count <= 2 -> if (wide600) 180.dp else 144.dp
            count <= 3 -> 112.dp
            count <= 5 -> 80.dp
            count <= 7 -> 56.dp
            else -> 40.dp
        }
        val available = (maxWidth - 8.dp * (count - 1)) / count
        val widthCap = if (maxCardWidth == Dp.Unspecified) available else minOf(available, maxCardWidth)
        val cardWidth = minOf(baseWidth, widthCap).coerceAtLeast(28.dp)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            cards.forEachIndexed { index, card ->
                if (index == faceDownIndex) {
                    CardBack(width = cardWidth)
                } else {
                    PlayingCard(card = card, width = cardWidth)
                }
            }
        }
    }
}

/**
 * Screen-local settle/lift (the Tangram pickup pattern): pop-settles when
 * [settleKey] changes — a dealt/flipped card or a new value — and lifts
 * while [lifted]. Reduce Motion snaps to scale 1 with no lift.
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
private fun PlayingCard(card: Int, width: Dp) {
    val rank = (card / 4).coerceIn(1, 13)
    val suit = (card % 4).coerceIn(0, 3)
    val label = when (rank) {
        1 -> "A"
        11 -> "J"
        12 -> "Q"
        13 -> "K"
        else -> rank.toString()
    }
    val rankName = when (rank) {
        1 -> stringResource(R.string.common_rank_ace)
        11 -> stringResource(R.string.common_rank_jack)
        12 -> stringResource(R.string.common_rank_queen)
        13 -> stringResource(R.string.common_rank_king)
        else -> rank.toString()
    }
    val color = if (suit == 1 || suit == 2) CardRed else CardDark
    val glyph = SuitGlyphs[suit]
    // Center pip scales with the measured face (<=45% width, <=32% height)
    // so the corner indices stay clear at every card size.
    val cardHeight = width * 1.4f
    val centerGlyphFontSize = minOf(width.value * 0.45f, cardHeight.value * 0.32f).sp
    val cardDesc = stringResource(R.string.common_card_of, rankName, suitName(suit))
    Surface(
        modifier = Modifier
            .size(width, width * 1.4f)
            .settlePop(card)
            .clearAndSetSemantics { contentDescription = cardDesc },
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

/** The dealer's face-down hole card. */
@Composable
private fun CardBack(width: Dp) {
    val faceDownDesc = stringResource(R.string.common_face_down_card)
    Surface(
        modifier = Modifier
            .size(width, width * 1.4f)
            .settlePop(0)
            .clearAndSetSemantics { contentDescription = faceDownDesc },
        shape = RoundedCornerShape(6.dp),
        color = CardBackBlue,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.55f)),
        shadowElevation = 2.dp,
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(5.dp)
                .border(
                    1.5.dp,
                    Color.White.copy(alpha = 0.75f),
                    RoundedCornerShape(7.dp),
                ),
            contentAlignment = Alignment.Center,
        ) {
            BackPattern(modifier = Modifier.fillMaxSize())
        }
    }
}

/** A white pill badge on the felt showing a hand's visible total. */
@Composable
private fun ValueBadge(text: String) {
    Surface(
        modifier = Modifier.settlePop(text),
        shape = RoundedCornerShape(8.dp),
        color = Color.White.copy(alpha = 0.94f),
        shadowElevation = 2.dp,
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
private fun BlackjackStatus(status: String) {
    if (status.isBlank()) return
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

@Composable
private fun blackjackCaption(setup: GameSetup): String = when (setup.mode) {
    PlayMode.VS_AI -> stringResource(R.string.common_caption_vs_ai, blackjackDifficultyLabel(setup.difficulty))
    PlayMode.ONLINE -> stringResource(R.string.blackjack_caption_online)
    PlayMode.SOLO -> stringResource(R.string.blackjack_caption_solo)
    else -> stringResource(R.string.blackjack_caption_offline)
}

@Composable
private fun blackjackDifficultyLabel(difficulty: Difficulty): String = when (difficulty) {
    Difficulty.EASY -> stringResource(R.string.difficulty_easy)
    Difficulty.MEDIUM -> stringResource(R.string.difficulty_medium)
    Difficulty.HARD -> stringResource(R.string.difficulty_hard)
}
