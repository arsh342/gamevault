package app.gamevault.ui.crazyeights

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.Controller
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
import app.gamevault.ui.components.LocalTactileFeedback
import app.gamevault.ui.components.PaperBurst
import app.gamevault.ui.components.PassDeviceCover
import app.gamevault.ui.components.Plaques
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.VaultButton
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.VaultTonalButton
import app.gamevault.ui.components.finishedStatusText
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme
import kotlinx.coroutines.delay

/** Move codes (the FFI contract): play = `card * 4 + chosenSuit`. */
private const val MOVE_DRAW = 1000
private const val MOVE_PASS = 1001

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
 * Crazy Eights screen: a felt-green table with the other seat's hand at the
 * top, the draw pile and discard top in the centre (with the suit to match
 * badged under the top card), and the acting seat's hand at the bottom.
 *
 * Card bytes decode as `rank * 4 + suit`: rank 1–13 (Ace…King), suit
 * 0–3 (spades, hearts, diamonds, clubs). Tapping a playable card plays it
 * (`card * 4 + ownSuit`); tapping an 8 opens a suit picker and only the
 * chosen suit sends the move. The draw pile (or the Draw button) sends
 * code 1000 when legal; Pass sends 1001 when stuck with no draw. In VsAi
 * the opponent's hand is masked as card backs (the board still carries
 * both hands, §C8 hidden-information rule); in local pass-and-play both
 * hands render face-up and the bottom hand is always the seat to move.
 * Renders both the local [CrazyEightsViewModel] and an online VM through
 * [TurnGameViewModel].
 */
@Composable
fun CrazyEightsScreen(vm: TurnGameViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val scores by vm.scores.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    LaunchedEffect(vm) { vm.feedback.collect { feedback.play(it, view) } }
    val tactile = LocalTactileFeedback.current

    val board = snapshot.board as? BoardView.CrazyEights
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    val over = snapshot.result != null
    val isVsAi = setup.mode == PlayMode.VS_AI
    val toMove = snapshot.toMove.toInt()
    val legalSet = snapshot.legalMoves.toSet()

    @Composable
    fun seatName(seat: Int): String = snapshot.seats.getOrNull(seat)?.name ?: stringResource(R.string.default_local_name, seat + 1)

    // The bottom hand is the seat the device is acting for: the human seat
    // in VsAi (fixed, so the layout never flips mid-game), the seat to
    // move in local pass-and-play.
    val bottomSeat = if (isVsAi) setup.humanSeat.coerceIn(0, 1) else toMove
    val topSeat = 1 - bottomSeat
    val interactive = !over && !snapshot.aiToMove && toMove == bottomSeat

    val hand0 = board.hand0.map { it.toInt() }
    val hand1 = board.hand1.map { it.toInt() }
    val bottomCards = if (bottomSeat == 0) hand0 else hand1
    val topCards = if (topSeat == 0) hand0 else hand1
    val activeSuit = board.activeSuit.toInt().coerceIn(0, 3)
    val topCard = board.topCard.toInt()
    val pondCount = board.pondCount.toInt()
    val lastPlayed = board.lastPlayed.toInt()

    val canDraw = interactive && MOVE_DRAW.toUInt() in legalSet
    val canPass = interactive && MOVE_PASS.toUInt() in legalSet
    // Cards in the bottom hand with any legal play code (an 8 has four).
    val playableCards: Set<Int> =
        if (interactive) {
            bottomCards.filter { card -> (0..3).any { suit -> (card * 4 + suit).toUInt() in legalSet } }
                .toSet()
        } else {
            emptySet()
        }

    // Local UI state: the 8 waiting for a suit choice, and the hint shown
    // after tapping an unplayable card. Both reset on every new revision.
    var pendingEight by remember { mutableStateOf<Int?>(null) }
    var hintShown by remember { mutableStateOf(false) }
    LaunchedEffect(snapshot.revision) {
        pendingEight = null
        hintShown = false
    }

    fun onCardTap(card: Int) {
        if (!interactive) return
        if (card !in playableCards) {
            hintShown = true
            tactile.reject()
            return
        }
        hintShown = false
        if (card / 4 == 8) {
            // Wild: wait for the suit picker; no move is sent yet.
            pendingEight = card
            tactile.select()
        } else {
            pendingEight = null
            vm.play(card * 4 + card % 4)
        }
    }

    val status = when {
        over -> finishedStatusText(snapshot, isVsAi, setup.humanSeat).ifBlank { stringResource(R.string.common_game_over) }
        snapshot.aiToMove -> ""
        hintShown -> stringResource(R.string.crazyeights_hint_cant_play)
        pendingEight != null -> stringResource(R.string.crazyeights_status_eight_selected)
        canPass -> stringResource(R.string.crazyeights_status_no_match_no_draw)
        canDraw -> stringResource(R.string.crazyeights_status_no_matching_card)
        interactive -> ""
        else -> stringResource(R.string.common_status_to_move, seatName(toMove))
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
        CrazyEightsTable(
            topCards = topCards,
            topMasked = isVsAi,
            topLabel = stringResource(R.string.crazyeights_caption_hand_size, seatName(topSeat), topCards.size),
            bottomCards = bottomCards,
            bottomLabel = stringResource(R.string.crazyeights_caption_hand_size, seatName(bottomSeat), bottomCards.size),
            topCard = topCard,
            activeSuit = activeSuit,
            pondCount = pondCount,
            lastPlayed = lastPlayed,
            canDraw = canDraw,
            canPass = canPass,
            playableCards = playableCards,
            pendingEight = pendingEight,
            interactive = interactive,
            onCardTap = { card -> onCardTap(card) },
            onDraw = { vm.play(MOVE_DRAW) },
            onPass = { vm.play(MOVE_PASS) },
            onChooseSuit = { suit -> pendingEight?.let { vm.play(it * 4 + suit) } },
            onCancelPending = { pendingEight = null },
            modifier = tableModifier,
        )
    }
    val wide600 = LocalConfiguration.current.screenWidthDp >= 600
    val dock: @Composable () -> Unit = {
        ActionDock(snapshot.canUndo, snapshot.moveCount > 0u, vm::undo, vm::restart, onNewSetup)
    }

    // Local pass-and-play cover: when the seat to move changes to the other
    // human seat, hide the table until that player taps ready, so the player
    // who just finished cannot peek at the next player's hand. The seat only
    // changes once a move completes (an 8's suit picker sends no move yet),
    // so the picker can never trigger or leak through the cover. Vs-AI and
    // solo/online games never cover (all-human local seats only).
    val isLocalHumanGame = setup.mode == PlayMode.LOCAL &&
        snapshot.seats.size >= 2 &&
        snapshot.seats.all { it.controller is Controller.Human }
    var coveredSeat by remember { mutableStateOf<Int?>(null) }
    var lastSeat by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(toMove) {
        val previousSeat = lastSeat
        lastSeat = toMove
        if (previousSeat != null && previousSeat != toMove && isLocalHumanGame && !over) {
            coveredSeat = toMove
        }
    }
    val coverSeat = coveredSeat
    if (coverSeat != null && isLocalHumanGame && !over) {
        PassDeviceCover(
            playerName = snapshot.seats.getOrNull(coverSeat)?.name
                ?: stringResource(R.string.default_local_name, coverSeat + 1),
            onReady = { coveredSeat = null },
        )
        return
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                GameTopBar(
                    localizedGameName(setup.gameId, setup.gameName),
                    crazyEightsCaption(setup),
                    onClose,
                    vm::restart,
                    onNewSetup,
                    showActions = false,
                    actions = { dock() },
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
                        // Phones (portrait): plaques, status, table, dock.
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
                        }
                    } else if (!wide600) {
                        // Foldables / tablets / short windows: table left,
                        // plaques + status + dock in the side column.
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

/** The felt table: other hand (top), piles (centre), acting hand (bottom). */
@Composable
private fun CrazyEightsTable(
    topCards: List<Int>,
    topMasked: Boolean,
    topLabel: String,
    bottomCards: List<Int>,
    bottomLabel: String,
    topCard: Int,
    activeSuit: Int,
    pondCount: Int,
    lastPlayed: Int,
    canDraw: Boolean,
    canPass: Boolean,
    playableCards: Set<Int>,
    pendingEight: Int?,
    interactive: Boolean,
    onCardTap: (Int) -> Unit,
    onDraw: () -> Unit,
    onPass: () -> Unit,
    onChooseSuit: (Int) -> Unit,
    onCancelPending: () -> Unit,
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
            // Height budget (VideoPoker pattern): the felt is a weighted
            // slice of the screen column, so on short screens it can be
            // allocated less height than the three card rows need. Scale
            // every card row by one shared factor when their combined
            // height (each width * 1.4) exceeds the height left after the
            // fixed chrome (felt padding, column/inner gaps, badges and
            // the 56.dp action row, plus the last-played badge and the
            // suit picker when they are showing); on tall screens the
            // factor is 1 and the nominal widths stand. The weight spacer
            // below the centre piles absorbs any remainder, keeping the
            // action row and the acting hand bottom-anchored.
            val feltInnerWidth = (maxWidth - Tokens.Space.l * 2).coerceAtLeast(0.dp)
            // Wide600 (same LocalConfiguration detection as the screen):
            // at fold/tablet widths the fixed phone caps bind long before
            // the felt runs out, so scale the interactive hand and the
            // centre piles up toward the available inner width. Phones
            // keep the exact sizes below. Widths are chosen here, before
            // the heightScale guard, so short felts still shrink every row.
            val wide600 = LocalConfiguration.current.screenWidthDp >= 600
            val topCardWidth =
                if (topCards.isEmpty()) 0.dp else shrinkCardWidth(topCards.size, feltInnerWidth)
            val pileCardWidth =
                if (wide600) {
                    minOf(190.dp, feltInnerWidth * 0.26f)
                } else {
                    minOf(112.dp, ((feltInnerWidth - Tokens.Space.xl) / 2).coerceAtLeast(0.dp))
                }
            val handBaseWidth =
                if (wide600 && bottomCards.isNotEmpty()) {
                    minOf(110.dp, (feltInnerWidth - 8.dp * (bottomCards.size - 1)) / bottomCards.size)
                        .coerceAtLeast(68.dp)
                } else {
                    68.dp
                }
            val handCardWidth = if (bottomCards.isEmpty()) 0.dp else handBaseWidth
            var chromeHeight =
                Tokens.Space.l * 2 + Tokens.Space.m * 4 + Tokens.Space.s * 3 + 32.dp * 3 + 56.dp
            if (lastPlayed >= 0) {
                chromeHeight += Tokens.Space.s + 32.dp
            }
            if (pendingEight != null) {
                // Column gap + picker (label, 52.dp suit row, Cancel).
                chromeHeight += Tokens.Space.m + 140.dp
            }
            // Phone wrap (H79 audit): eight fixed 68dp cards are ~600dp
            // wide at 411dp, so the hand row scrolled. Hands of 8 or fewer
            // now fit-shrink into one row (see InteractiveHandRow); only
            // larger hands wrap to two rows, which is budgeted here.
            val phoneWrapHand = !wide600 && bottomCards.size > 8
            val handHeight = if (phoneWrapHand) handCardWidth * 1.4f * 2 + 8.dp else handCardWidth * 1.4f
            val desiredCardHeight = (topCardWidth + pileCardWidth) * 1.4f + handHeight
            val cardBudget = (maxHeight - chromeHeight).coerceAtLeast(0.dp)
            val heightScale =
                if (desiredCardHeight > 0.dp && desiredCardHeight > cardBudget) {
                    (cardBudget / desiredCardHeight).coerceIn(0f, 1f)
                } else {
                    1f
                }
            val pileWidth = (pileCardWidth * heightScale).coerceAtLeast(28.dp)
            val topMaxCardWidth =
                if (topCards.isEmpty()) {
                    Dp.Unspecified
                } else {
                    (topCardWidth * heightScale).coerceAtLeast(28.dp)
                }
            val handMaxCardWidth =
                if (bottomCards.isEmpty()) {
                    Dp.Unspecified
                } else {
                    (handBaseWidth * heightScale).coerceAtLeast(28.dp)
                }
            Column(
                Modifier.fillMaxSize().padding(Tokens.Space.l),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
            ) {
                // Other seat: masked backs in VsAi, face-up in local play.
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                ) {
                    ValueBadge(topLabel)
                    if (topMasked) {
                        BackRow(count = topCards.size, maxCardWidth = topMaxCardWidth)
                    } else {
                        FaceUpRow(cards = topCards, maxCardWidth = topMaxCardWidth)
                    }
                }

                // Centre: draw pile and discard top, suit to match badged below.
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                        ) {
                            CardBack(
                                width = pileWidth,
                                onClick = if (canDraw) onDraw else null,
                                description = if (canDraw) {
                                    stringResource(R.string.crazyeights_a11y_draw_card, pondCount)
                                } else {
                                    stringResource(R.string.crazyeights_a11y_draw_pile, pondCount)
                                },
                            )
                            ValueBadge(stringResource(R.string.crazyeights_caption_pile_count, pondCount))
                        }
                        Spacer(Modifier.width(Tokens.Space.xl))
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                        ) {
                            PlayingCard(card = topCard, width = pileWidth)
                            ValueBadge(stringResource(R.string.crazyeights_caption_match_suit, SuitGlyphs[activeSuit], suitName(activeSuit)))
                        }
                    }
                    if (lastPlayed >= 0) {
                        ValueBadge(stringResource(R.string.crazyeights_caption_last_played, cardLabel(lastPlayed)))
                    }
                }

                Spacer(Modifier.weight(1f))

                // Draw/Pass actions (the pile itself is tappable for Draw too).
                Row(
                    Modifier.fillMaxWidth().widthIn(max = 480.dp),
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                ) {
                    VaultTonalButton(
                        onClick = onDraw,
                        enabled = canDraw,
                        modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                    ) {
                        Text(stringResource(R.string.crazyeights_action_draw), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    }
                    VaultButton(
                        onClick = onPass,
                        enabled = canPass,
                        modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                    ) {
                        Text(stringResource(R.string.crazyeights_action_pass), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    }
                }

                // Suit picker for a tapped 8: no move is sent until a suit is
                // chosen; Cancel abandons the pending 8.
                if (pendingEight != null) {
                    Column(
                        Modifier.fillMaxWidth().widthIn(max = 480.dp).settlePop(pendingEight),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                    ) {
                        Text(
                            stringResource(R.string.crazyeights_caption_choose_suit),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = Color.White,
                            maxLines = 1,
                        )
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                        ) {
                            SuitGlyphs.indices.forEach { suit ->
                                val chooseSuitDesc = stringResource(R.string.crazyeights_a11y_choose_suit, suitName(suit))
                                VaultButton(
                                    onClick = { onChooseSuit(suit) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 52.dp)
                                        .semantics {
                                            contentDescription = chooseSuitDesc
                                        },
                                ) {
                                    Text(
                                        SuitGlyphs[suit],
                                        style = MaterialTheme.typography.titleLarge,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                        VaultTonalButton(onClick = onCancelPending) {
                            Text(stringResource(R.string.cancel), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        }
                    }
                }

                // Acting seat's hand: scrollable when it grows past a fistful.
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                ) {
                    InteractiveHandRow(
                        cards = bottomCards,
                        playableCards = playableCards,
                        pendingEight = pendingEight,
                        interactive = interactive,
                        onCardTap = onCardTap,
                        maxCardWidth = handMaxCardWidth,
                        baseCardWidth = handBaseWidth,
                    )
                    ValueBadge(bottomLabel)
                }
            }
        }
    }
}

/** Width for a shrinking hand row: cards narrow as the hand grows. */
private fun shrinkCardWidth(count: Int, maxWidth: Dp): Dp {
    val n = count.coerceAtLeast(1)
    val baseWidth = when {
        n <= 3 -> 96.dp
        n <= 5 -> 72.dp
        n <= 7 -> 48.dp
        else -> 40.dp
    }
    val available = (maxWidth - 8.dp * (n - 1)) / n
    return minOf(baseWidth, available).coerceAtLeast(28.dp)
}

/** The masked opponent hand in VsAi: one card back per card held. */
@Composable
private fun BackRow(count: Int, maxCardWidth: Dp = Dp.Unspecified) {
    if (count <= 0) {
        ValueBadge(stringResource(R.string.crazyeights_caption_no_cards))
        return
    }
    BoxWithConstraints(
        Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        val availWidth = shrinkCardWidth(count, maxWidth)
        val cardWidth =
            if (maxCardWidth == Dp.Unspecified) availWidth else minOf(availWidth, maxCardWidth).coerceAtLeast(28.dp)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            (0 until count).forEach { index ->
                CardBack(
                    width = cardWidth,
                    description = stringResource(R.string.crazyeights_a11y_opponent_card, index + 1, count),
                )
            }
        }
    }
}

/** A face-up hand that only shows (the other seat in local play). */
@Composable
private fun FaceUpRow(cards: List<Int>, maxCardWidth: Dp = Dp.Unspecified) {
    if (cards.isEmpty()) {
        ValueBadge(stringResource(R.string.crazyeights_caption_no_cards))
        return
    }
    BoxWithConstraints(
        Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        val availWidth = shrinkCardWidth(cards.size, maxWidth)
        val cardWidth =
            if (maxCardWidth == Dp.Unspecified) availWidth else minOf(availWidth, maxCardWidth).coerceAtLeast(28.dp)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            cards.forEach { card ->
                PlayingCard(card = card, width = cardWidth)
            }
        }
    }
}

/**
 * The acting seat's hand: fit/wrapped on phones (H79), horizontally
 * scrollable on wide screens, playable cards ringed (and announced), the
 * tapped 8 highlighted while its suit is chosen.
 * Tapping lives here so every card is a real button for assistive tech.
 */
@Composable
private fun InteractiveHandRow(
    cards: List<Int>,
    playableCards: Set<Int>,
    pendingEight: Int?,
    interactive: Boolean,
    onCardTap: (Int) -> Unit,
    maxCardWidth: Dp = Dp.Unspecified,
    // Nominal width from the table (phone tier, or the wide600 scaled
    // width); Unspecified keeps the local phone tier for other callers.
    baseCardWidth: Dp = Dp.Unspecified,
) {
    if (cards.isEmpty()) {
        ValueBadge(stringResource(R.string.crazyeights_caption_no_cards))
        return
    }
    val baseWidth = if (baseCardWidth == Dp.Unspecified) 68.dp else baseCardWidth
    val cardWidth =
        if (maxCardWidth == Dp.Unspecified) baseWidth else minOf(baseWidth, maxCardWidth).coerceAtLeast(28.dp)
    // Phone hand (H79 audit): <600dp screens never scroll to reach a card.
    // Up to 8 cards fit-shrink into one row with 4dp gaps (40.9dp wide at
    // 411dp for 8); larger hands wrap to two balanced rows sized to the
    // felt width. Wide600 keeps the previous scrolling row unchanged.
    val phone = LocalConfiguration.current.screenWidthDp < 600
    BoxWithConstraints(
        Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        if (phone && cards.size > 8) {
            val perRow = (cards.size + 1) / 2
            val fitWidth = (maxWidth - 8.dp * (perRow - 1).toFloat()) / perRow.toFloat()
            val wrapCardWidth = minOf(cardWidth, fitWidth).coerceAtLeast(28.dp)
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                cards.chunked(perRow).forEach { rowCards ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        rowCards.forEach { card ->
                            PlayingCard(
                                card = card,
                                width = wrapCardWidth,
                                onClick = if (interactive) ({ onCardTap(card) }) else null,
                                playable = if (interactive) (card in playableCards) else null,
                                chosen = pendingEight == card,
                            )
                        }
                    }
                }
            }
        } else if (phone) {
            val fitWidth = (maxWidth - 4.dp * (cards.size - 1).toFloat()) / cards.size.toFloat()
            val fitCardWidth = minOf(cardWidth, fitWidth).coerceAtLeast(28.dp)
            Row(
                Modifier.padding(horizontal = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                cards.forEach { card ->
                    PlayingCard(
                        card = card,
                        width = fitCardWidth,
                        onClick = if (interactive) ({ onCardTap(card) }) else null,
                        playable = if (interactive) (card in playableCards) else null,
                        chosen = pendingEight == card,
                    )
                }
            }
        } else {
            Row(
                Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                cards.forEach { card ->
                    PlayingCard(
                        card = card,
                        width = cardWidth,
                        onClick = if (interactive) ({ onCardTap(card) }) else null,
                        playable = if (interactive) (card in playableCards) else null,
                        chosen = pendingEight == card,
                    )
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
private fun PlayingCard(
    card: Int,
    width: Dp,
    onClick: (() -> Unit)? = null,
    playable: Boolean? = null,
    chosen: Boolean = false,
) {
    val rank = (card / 4).coerceIn(1, 13)
    val suit = (card % 4).coerceIn(0, 3)
    val label = rankLabel(rank)
    val description = stringResource(R.string.common_card_of, rankName(rank), suitName(suit))
    val selectedStateDesc = stringResource(R.string.common_selected)
    val playableStateDesc = stringResource(R.string.crazyeights_a11y_playable)
    val notPlayableStateDesc = stringResource(R.string.crazyeights_a11y_not_playable)
    val color = if (suit == 1 || suit == 2) CardRed else CardDark
    val glyph = SuitGlyphs[suit]
    // Scale pip and corner labels with the face so small cards stay legible.
    // so the corner indices stay clear at every card size.
    val cardHeight = width * 1.4f
    val centerGlyphFontSize = minOf(width.value * 0.38f, cardHeight.value * 0.28f).sp
    val cornerFontSize = (width.value * 0.3f).coerceIn(7f, 15f).sp
    val borderWidth = when {
        chosen -> 3.dp
        playable == true -> 2.dp
        else -> 1.dp
    }
    val borderColor = when {
        chosen -> MaterialTheme.colorScheme.primary
        playable == true -> CardDark
        else -> Color(0xFFD8D8D8)
    }
    val cardModifier = Modifier
        .size(width, width * 1.4f)
        .settlePop(card, lifted = chosen)
        .then(
            if (onClick != null) {
                Modifier
                    .clickable(role = Role.Button, onClick = onClick)
                    .semantics(mergeDescendants = true) {
                        contentDescription = description
                        stateDescription = when {
                            chosen -> selectedStateDesc
                            playable == true -> playableStateDesc
                            playable == false -> notPlayableStateDesc
                            else -> ""
                        }
                    }
            } else {
                Modifier.clearAndSetSemantics { contentDescription = description }
            },
        )
    Surface(
        modifier = cardModifier,
        shape = RoundedCornerShape(4.dp),
        color = Color.White,
        border = BorderStroke(borderWidth, borderColor),
        shadowElevation = 2.dp,
    ) {
        Box(Modifier.fillMaxSize().padding((width * 0.08f).coerceAtMost(4.dp))) {
            Text(
                label,
                color = color,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = cornerFontSize,
                    lineHeight = (cornerFontSize.value * 1.1f).sp,
                    fontWeight = FontWeight.Bold,
                ),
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
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = (width.value * 0.27f).coerceIn(7f, 13f).sp,
                    lineHeight = (width.value * 0.3f).coerceIn(8f, 14f).sp,
                ),
                modifier = Modifier.align(Alignment.BottomEnd),
            )
        }
    }
}

/** A face-down card back (also the tappable draw pile in the centre). */
@Composable
private fun CardBack(
    width: Dp,
    onClick: (() -> Unit)? = null,
    description: String? = null,
) {
    val backDesc = description ?: stringResource(R.string.common_face_down_card)
    val backModifier = Modifier
        .size(width, width * 1.4f)
        .settlePop(0)
        .then(
            if (onClick != null) {
                Modifier
                    .clickable(role = Role.Button, onClick = onClick)
                    .semantics(mergeDescendants = true) {
                        contentDescription = backDesc
                        role = Role.Button
                    }
            } else {
                Modifier.clearAndSetSemantics { contentDescription = backDesc }
            },
        )
    Surface(
        modifier = backModifier,
        shape = RoundedCornerShape(4.dp),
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
                    RoundedCornerShape(4.dp),
                ),
            contentAlignment = Alignment.Center,
        ) {
            BackPattern(modifier = Modifier.fillMaxSize())
        }
    }
}

/** A white pill badge on the felt showing a label or count. */
@Composable
private fun ValueBadge(text: String) {
    Surface(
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
private fun CrazyEightsStatus(status: String) {
    if (status.isNotEmpty()) {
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
}

private fun rankLabel(rank: Int): String = when (rank) {
    1 -> "A"
    11 -> "J"
    12 -> "Q"
    13 -> "K"
    else -> rank.toString()
}

@Composable
private fun rankName(rank: Int): String = when (rank) {
    1 -> stringResource(R.string.common_rank_ace)
    11 -> stringResource(R.string.common_rank_jack)
    12 -> stringResource(R.string.common_rank_queen)
    13 -> stringResource(R.string.common_rank_king)
    else -> rank.toString()
}

/** Short card label for badges, e.g. `K♥`. */
private fun cardLabel(card: Int): String {
    val rank = (card / 4).coerceIn(1, 13)
    val suit = (card % 4).coerceIn(0, 3)
    return "${rankLabel(rank)}${SuitGlyphs[suit]}"
}

@Composable
private fun crazyEightsCaption(setup: GameSetup): String = when (setup.mode) {
    PlayMode.VS_AI -> stringResource(R.string.common_caption_vs_ai, crazyEightsDifficultyLabel(setup.difficulty))
    PlayMode.ONLINE -> stringResource(R.string.mode_online)
    PlayMode.SOLO -> stringResource(R.string.crazyeights_caption_solo_play)
    else -> stringResource(R.string.common_offline)
}

@Composable
private fun crazyEightsDifficultyLabel(difficulty: Difficulty): String = when (difficulty) {
    Difficulty.EASY -> stringResource(R.string.difficulty_easy)
    Difficulty.MEDIUM -> stringResource(R.string.difficulty_medium)
    Difficulty.HARD -> stringResource(R.string.difficulty_hard)
}
