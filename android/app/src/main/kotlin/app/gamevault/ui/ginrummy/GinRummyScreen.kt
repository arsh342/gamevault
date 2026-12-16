package app.gamevault.ui.ginrummy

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
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.Controller
import app.gamevault.core.Difficulty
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

/** Move codes (the FFI contract): 0 = draw stock, 1 = take discard top, 2 = knock, 3 = next hand, `100 + card` = discard. */
private const val MOVE_DRAW_STOCK = 0
private const val MOVE_DRAW_DISCARD = 1
private const val MOVE_KNOCK = 2
private const val MOVE_NEXT_HAND = 3
private const val DISCARD_CODE_BASE = 100

/** Board phases (the FFI contract): 0 = draw, 1 = discard, 2 = hand over. */
private const val PHASE_DRAW = 0
private const val PHASE_DISCARD = 1
private const val PHASE_HAND_OVER = 2

/** Felt-green table surface and card colours (hearts/diamonds red). */
private val FeltGreen = Color(0xFF1E6B4A)
private val FeltDarkText = Color(0xFF173F2C)
private val CardRed = Color(0xFFC62828)
private val CardDark = Color(0xFF212124)
private val CardBackBlue = Color(0xFF24457E)

private val SuitGlyphs = listOf("♠", "♥", "♦", "♣")
private val SuitNameRes = listOf(
    R.string.common_suit_spades,
    R.string.common_suit_hearts,
    R.string.common_suit_diamonds,
    R.string.common_suit_clubs,
)

/**
 * Gin Rummy screen: a felt-green table with the other seat's hand at the
 * top, the stock and discard piles in the centre, and the acting seat's
 * hand at the bottom. The plaques show the match score (first to 100).
 *
 * Card bytes decode as `rank * 4 + suit`: rank 1–13 (Ace…King), suit
 * 0–3 (spades, hearts, diamonds, clubs). Play runs in phases: draw from
 * the stock or take the discard top (tapping a pile works too), then tap
 * a card to select it and press Discard — or press Knock when the board
 * offers it (deadwood ≤ 10 after the best discard). Between hands the
 * deadwoods are revealed and the hand winner deals the next hand.
 *
 * The board carries both hands (§C8): they are never rendered the same
 * way twice outside local play. In VsAi the AI seat's hand is masked as
 * card backs while a hand is live and revealed face-up once the hand
 * ends; in local pass-and-play both hands are face-up on this one
 * device, and the bottom hand always belongs to the seat to move.
 */
@Composable
fun GinRummyScreen(vm: TurnGameViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val scores by vm.scores.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    LaunchedEffect(vm) { vm.feedback.collect { feedback.play(it, view) } }
    val tactile = LocalTactileFeedback.current

    val board = snapshot.board as? BoardView.GinRummy
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    val over = snapshot.result != null
    val isVsAi = setup.mode == PlayMode.VS_AI
    val toMoveSeat = snapshot.toMove.toInt().coerceIn(0, 1)
    val legalSet = snapshot.legalMoves.toSet()
    // The hand at the bottom of the table: in VsAi always the human's seat;
    // in local play, whoever is to move (pass-and-play on one device).
    val mySeat = if (isVsAi) setup.humanSeat.coerceIn(0, 1) else toMoveSeat
    val opponentSeat = 1 - mySeat

    val playerFallbacks = listOf(
        stringResource(R.string.default_local_name, 1),
        stringResource(R.string.default_local_name, 2),
    )

    fun seatName(seat: Int): String = snapshot.seats.getOrNull(seat)?.name ?: playerFallbacks[seat.coerceIn(0, 1)]

    val hand0 = board.hand0.map { it.toInt() }
    val hand1 = board.hand1.map { it.toInt() }
    val myHand = if (mySeat == 0) hand0 else hand1
    val opponentHand = if (opponentSeat == 0) hand0 else hand1
    val phase = board.phase.toInt()
    val stockCount = board.stockCount.toInt()
    val discardTop = board.discardTop.toInt()
    val deadwood = board.deadwood.map { it.toInt() }
    val myDeadwood = deadwood.getOrElse(mySeat) { -1 }
    val opponentDeadwood = deadwood.getOrElse(opponentSeat) { -1 }
    val handScores = board.handScores.map { it.toInt() }
    val myHandPoints = handScores.getOrElse(mySeat) { 0 }
    val opponentHandPoints = handScores.getOrElse(opponentSeat) { 0 }
    val handOver = phase == PHASE_HAND_OVER

    // The AI hand is masked only while a hand is live: at hand over the
    // deadwoods (and hands) are revealed, VsAi included.
    val opponentFaceDown = isVsAi && !handOver

    val interactive = !over && !snapshot.aiToMove
    val isMyTurn = interactive && toMoveSeat == mySeat
    val canDrawStock = isMyTurn && phase == PHASE_DRAW && MOVE_DRAW_STOCK.toUInt() in legalSet
    val canDrawDiscard = isMyTurn && phase == PHASE_DRAW && MOVE_DRAW_DISCARD.toUInt() in legalSet
    val canKnock = isMyTurn && phase == PHASE_DISCARD && MOVE_KNOCK.toUInt() in legalSet
    val canNextHand = isMyTurn && handOver && MOVE_NEXT_HAND.toUInt() in legalSet
    val canDiscardPhase = isMyTurn && phase == PHASE_DISCARD

    // Local UI state: the card selected for discarding. Tap to select,
    // tap again to clear; the Discard button confirms. Resets each move.
    var selectedCard by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(snapshot.revision) { selectedCard = null }
    val discardSelected =
        selectedCard?.takeIf { canDiscardPhase && (DISCARD_CODE_BASE + it).toUInt() in legalSet }

    val status = when {
        over -> finishedStatusText(snapshot, isVsAi, setup.humanSeat).ifBlank { stringResource(R.string.common_game_over) }

        snapshot.aiToMove ->
            if (handOver) {
                stringResource(R.string.ginrummy_status_deals_next, seatName(toMoveSeat))
            } else {
                ""
            }

        handOver -> when {
            myHandPoints == 0 && opponentHandPoints == 0 ->
                stringResource(R.string.ginrummy_status_walled_hand, seatName(toMoveSeat))

            canNextHand -> stringResource(R.string.ginrummy_status_hand_over)

            else -> stringResource(R.string.ginrummy_status_hand_over_deals, seatName(toMoveSeat))
        }

        phase == PHASE_DRAW ->
            if (isVsAi) {
                ""
            } else {
                stringResource(R.string.ginrummy_status_to_draw, seatName(toMoveSeat))
            }

        phase == PHASE_DISCARD -> when {
            discardSelected != null -> stringResource(R.string.ginrummy_status_card_selected, cardLabel(discardSelected))
            canKnock -> ""
            isVsAi -> ""
            else -> stringResource(R.string.common_status_to_move, seatName(toMoveSeat))
        }

        else -> stringResource(R.string.common_status_to_move, seatName(toMoveSeat))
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
        GinRummyTable(
            opponentCards = opponentHand,
            opponentFaceDown = opponentFaceDown,
            opponentLabel = opponentLabel(seatName(opponentSeat), opponentDeadwood, opponentHandPoints, handOver),
            myCards = myHand,
            myLabel = myLabel(seatName(mySeat), myDeadwood, myHandPoints, handOver),
            stockCount = stockCount,
            discardTop = discardTop,
            phase = phase,
            canDrawStock = canDrawStock,
            canDrawDiscard = canDrawDiscard,
            canKnock = canKnock,
            canNextHand = canNextHand,
            canDiscardPhase = canDiscardPhase,
            selectedCard = selectedCard,
            canDiscardSelected = discardSelected != null,
            onDrawStock = { vm.play(MOVE_DRAW_STOCK) },
            onDrawDiscard = { vm.play(MOVE_DRAW_DISCARD) },
            onCardTap = { card ->
                selectedCard = if (selectedCard == card) null else card
                tactile.select()
            },
            onDiscard = { discardSelected?.let { vm.play(DISCARD_CODE_BASE + it) } },
            onKnock = { vm.play(MOVE_KNOCK) },
            onNextHand = { vm.play(MOVE_NEXT_HAND) },
            modifier = tableModifier,
        )
    }
    val wide600 = LocalConfiguration.current.screenWidthDp >= 600
    val dock: @Composable () -> Unit = {
        ActionDock(snapshot.canUndo, snapshot.moveCount > 0u, vm::undo, vm::restart, onNewSetup)
    }
    // One device, both hands visible: say so in local pass-and-play (§C8).
    val localNote: @Composable () -> Unit = {
        if (!isVsAi && !over) {
            Text(
                stringResource(R.string.ginrummy_pass_device_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    // Local pass-and-play cover: when the seat to move changes to the other
    // human seat, hide the table until that player taps ready, so the player
    // who just finished cannot peek at the next player's hand. A change
    // into the hand-over reveal never covers (both hands are public there);
    // dealing the next hand to a different seat does. Vs-AI and solo/online
    // games never cover (all-human local seats only).
    val isLocalHumanGame = setup.mode == PlayMode.LOCAL &&
        snapshot.seats.size >= 2 &&
        snapshot.seats.all { it.controller is Controller.Human }
    var coveredSeat by remember { mutableStateOf<Int?>(null) }
    var lastSeat by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(toMoveSeat) {
        val previousSeat = lastSeat
        lastSeat = toMoveSeat
        if (previousSeat != null && previousSeat != toMoveSeat && isLocalHumanGame && !over && !handOver) {
            coveredSeat = toMoveSeat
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
                    ginRummyCaption(setup),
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
                            localNote()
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
                                localNote()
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
                            localNote()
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

            if (showResult && snapshot.result == PlayerResult.WON && !reduceMotion) {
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

/** Badge line for the other seat: deadwood and hand points once revealed. */
@Composable
private fun opponentLabel(name: String, deadwood: Int, handPoints: Int, handOver: Boolean): String = if (handOver) {
    if (handPoints > 0) {
        stringResource(R.string.ginrummy_label_deadwood_points, name, deadwood, handPoints)
    } else {
        stringResource(R.string.ginrummy_label_deadwood, name, deadwood)
    }
} else {
    name
}

/** Badge line for the acting seat, mirroring [opponentLabel]. */
@Composable
private fun myLabel(name: String, deadwood: Int, handPoints: Int, handOver: Boolean): String = if (handOver) {
    if (handPoints > 0) {
        stringResource(R.string.ginrummy_label_deadwood_points, name, deadwood, handPoints)
    } else {
        stringResource(R.string.ginrummy_label_deadwood, name, deadwood)
    }
} else {
    name
}

/** The felt table: other hand (top), piles (centre), actions, acting hand (bottom). */
@Composable
private fun GinRummyTable(
    opponentCards: List<Int>,
    opponentFaceDown: Boolean,
    opponentLabel: String,
    myCards: List<Int>,
    myLabel: String,
    stockCount: Int,
    discardTop: Int,
    phase: Int,
    canDrawStock: Boolean,
    canDrawDiscard: Boolean,
    canKnock: Boolean,
    canNextHand: Boolean,
    canDiscardPhase: Boolean,
    selectedCard: Int?,
    canDiscardSelected: Boolean,
    onDrawStock: () -> Unit,
    onDrawDiscard: () -> Unit,
    onCardTap: (Int) -> Unit,
    onDiscard: () -> Unit,
    onKnock: () -> Unit,
    onNextHand: () -> Unit,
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
            // fixed chrome (felt padding, column/inner gaps, three badges
            // and the 56.dp action row); on tall screens the factor is 1
            // and the nominal widths stand. The weight spacer below the
            // centre piles absorbs any remainder, keeping the action row
            // and the acting hand bottom-anchored.
            val feltInnerWidth = (maxWidth - Tokens.Space.l * 2).coerceAtLeast(0.dp)
            // Wide600 (same LocalConfiguration detection as the screen):
            // at fold/tablet widths the fixed phone caps bind long before
            // the felt runs out, so scale the interactive hand and the
            // centre piles up toward the available inner width. Phones
            // keep the exact tiers below. Widths are chosen here, before
            // the heightScale guard, so short felts still shrink every row.
            val wide600 = LocalConfiguration.current.screenWidthDp >= 600
            val opponentCardWidth =
                if (opponentCards.isEmpty()) 0.dp else shrinkCardWidth(opponentCards.size, feltInnerWidth)
            val pileCardWidth =
                if (wide600) {
                    minOf(180.dp, feltInnerWidth * 0.24f)
                } else {
                    minOf(104.dp, ((feltInnerWidth - Tokens.Space.xl) / 2).coerceAtLeast(0.dp))
                }
            val handTierWidth = if (myCards.size <= 7) 68.dp else 60.dp
            val handBaseWidth =
                if (wide600 && myCards.isNotEmpty()) {
                    minOf(120.dp, (feltInnerWidth - 8.dp * (myCards.size - 1)) / myCards.size)
                        .coerceAtLeast(handTierWidth)
                } else {
                    handTierWidth
                }
            val handCardWidth = if (myCards.isEmpty()) 0.dp else handBaseWidth
            val chromeHeight =
                Tokens.Space.l * 2 + Tokens.Space.m * 4 + Tokens.Space.s * 3 + 32.dp * 4 + 56.dp
            // Phone wrap (H79 audit): at 411dp ten 60dp cards + gaps are
            // ~672dp wide, so the hand row scrolled to reach its last
            // cards. On <600dp screens it wraps to two rows instead (see
            // InteractiveHandRow); budget both row heights here so the
            // heightScale guard below still fits the felt.
            val phoneWrapHand = !wide600 && myCards.size > 5
            val handHeight = if (phoneWrapHand) handCardWidth * 1.4f * 2 + 8.dp else handCardWidth * 1.4f
            val desiredCardHeight = (opponentCardWidth + pileCardWidth) * 1.4f + handHeight
            val cardBudget = (maxHeight - chromeHeight).coerceAtLeast(0.dp)
            val heightScale =
                if (desiredCardHeight > 0.dp && desiredCardHeight > cardBudget) {
                    (cardBudget / desiredCardHeight).coerceIn(0f, 1f)
                } else {
                    1f
                }
            val pileWidth = (pileCardWidth * heightScale).coerceAtLeast(28.dp)
            val opponentMaxCardWidth =
                if (opponentCards.isEmpty()) {
                    Dp.Unspecified
                } else {
                    (opponentCardWidth * heightScale).coerceAtLeast(28.dp)
                }
            val handMaxCardWidth =
                if (myCards.isEmpty()) {
                    Dp.Unspecified
                } else {
                    (handBaseWidth * heightScale).coerceAtLeast(28.dp)
                }
            Column(
                Modifier.fillMaxSize().padding(Tokens.Space.l),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
            ) {
                // Other seat: masked backs in VsAi while the hand is live,
                // face-up in local play and at hand over (the reveal).
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                ) {
                    HandRow(
                        cards = opponentCards,
                        faceDownAll = opponentFaceDown,
                        maxCardWidth = opponentMaxCardWidth,
                    )
                    TableBadge(opponentLabel)
                }

                // Centre: stock pile (tappable to draw) and discard top
                // (tappable to take it).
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
                                countLabel = stockCount,
                                onClick = if (canDrawStock) onDrawStock else null,
                                description = if (canDrawStock) {
                                    stringResource(R.string.ginrummy_a11y_draw_from_stock, stockCount)
                                } else {
                                    stringResource(R.string.ginrummy_a11y_stock, stockCount)
                                },
                            )
                            TableBadge(stringResource(R.string.ginrummy_badge_in_stock, stockCount))
                        }
                        Spacer(Modifier.width(Tokens.Space.xl))
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                        ) {
                            if (discardTop >= 0) {
                                PlayingCard(
                                    card = discardTop,
                                    width = pileWidth,
                                    onClick = if (canDrawDiscard) onDrawDiscard else null,
                                )
                            } else {
                                EmptySlot(width = pileWidth)
                            }
                            TableBadge(
                                if (discardTop >= 0) {
                                    cardLabel(discardTop)
                                } else {
                                    stringResource(R.string.ginrummy_no_discard_yet)
                                },
                            )
                        }
                    }
                }

                // Phase actions: draws, then discard/knock, then next hand.
                // The pile taps above duplicate the draw buttons on purpose.
                val discardButtonText = if (selectedCard != null) {
                    stringResource(R.string.ginrummy_discard_card, cardLabel(selectedCard))
                } else {
                    stringResource(R.string.ginrummy_discard)
                }
                when (phase) {
                    PHASE_DRAW -> Row(
                        Modifier.fillMaxWidth().widthIn(max = 480.dp),
                        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                    ) {
                        VaultTonalButton(
                            onClick = onDrawStock,
                            enabled = canDrawStock,
                            modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                        ) {
                            Text(
                                stringResource(R.string.ginrummy_draw_from_stock),
                                modifier = Modifier.fillMaxWidth(),
                                style = MaterialTheme.typography.titleMedium,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                            )
                        }
                        VaultButton(
                            onClick = onDrawDiscard,
                            enabled = canDrawDiscard,
                            modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                        ) {
                            Text(
                                stringResource(R.string.ginrummy_take_discard),
                                modifier = Modifier.fillMaxWidth(),
                                style = MaterialTheme.typography.titleMedium,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                            )
                        }
                    }

                    PHASE_DISCARD -> Row(
                        Modifier.fillMaxWidth().widthIn(max = 480.dp),
                        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                    ) {
                        VaultButton(
                            onClick = onDiscard,
                            enabled = canDiscardSelected,
                            modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                        ) {
                            Text(
                                discardButtonText,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                            )
                        }
                        VaultTonalButton(
                            onClick = onKnock,
                            enabled = canKnock,
                            modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                        ) {
                            Text(stringResource(R.string.ginrummy_knock), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        }
                    }

                    PHASE_HAND_OVER -> Row(
                        Modifier.fillMaxWidth().widthIn(max = 480.dp),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        VaultButton(
                            onClick = onNextHand,
                            enabled = canNextHand,
                            modifier = Modifier.widthIn(max = 320.dp).fillMaxWidth().heightIn(min = 56.dp),
                        ) {
                            Text(stringResource(R.string.ginrummy_next_hand), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        }
                    }
                }

                Spacer(Modifier.weight(1f))

                // Acting seat's hand: tap to select the discard in the
                // discard phase; face-up only the rest of the time.
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                ) {
                    InteractiveHandRow(
                        cards = myCards,
                        selectedCard = selectedCard,
                        interactive = canDiscardPhase,
                        onCardTap = onCardTap,
                        maxCardWidth = handMaxCardWidth,
                        baseCardWidth = handBaseWidth,
                        wrapTwoRows = phoneWrapHand,
                    )
                    TableBadge(myLabel)
                }
            }
        }
    }
}

/** Width for a shrinking hand row: cards narrow as the hand grows. */
private fun shrinkCardWidth(count: Int, maxWidth: Dp): Dp {
    val n = count.coerceAtLeast(1)
    val baseWidth = when {
        n <= 3 -> 88.dp
        n <= 5 -> 72.dp
        n <= 7 -> 48.dp
        else -> 40.dp
    }
    val available = (maxWidth - 8.dp * (n - 1)) / n
    return minOf(baseWidth, available).coerceAtLeast(28.dp)
}

/** A hand of cards that only shows (the other seat, unmasked). */
@Composable
private fun HandRow(cards: List<Int>, faceDownAll: Boolean = false, maxCardWidth: Dp = Dp.Unspecified) {
    if (cards.isEmpty()) {
        TableBadge(stringResource(R.string.ginrummy_no_cards))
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
            cards.forEachIndexed { index, card ->
                if (faceDownAll) {
                    // Masked seat (VsAi, hand live): draw the back only —
                    // the card byte in the view is deliberately not rendered.
                    CardBack(
                        width = cardWidth,
                        description = stringResource(R.string.ginrummy_a11y_opponent_card, index + 1, cards.size),
                    )
                } else {
                    PlayingCard(card = card, width = cardWidth)
                }
            }
        }
    }
}

/**
 * The acting seat's hand: horizontally scrollable, the selected discard
 * ringed while in the discard phase. Tapping lives here so every card is
 * a real button for assistive tech.
 */
@Composable
private fun InteractiveHandRow(
    cards: List<Int>,
    selectedCard: Int?,
    interactive: Boolean,
    onCardTap: (Int) -> Unit,
    maxCardWidth: Dp = Dp.Unspecified,
    // Nominal width from the table (phone tier, or the wide600 scaled
    // width); Unspecified keeps the local phone tier for other callers.
    baseCardWidth: Dp = Dp.Unspecified,
    // Phone wrap (H79): two balanced rows sized to the felt width (cards
    // narrow only as far as the widest row requires: 60dp for 10 cards,
    // ~52dp for 11 at 411dp) instead of a horizontally scrolling row.
    wrapTwoRows: Boolean = false,
) {
    if (cards.isEmpty()) {
        TableBadge(stringResource(R.string.ginrummy_no_cards))
        return
    }
    val baseWidth =
        if (baseCardWidth == Dp.Unspecified) {
            if (cards.size <= 7) 68.dp else 60.dp
        } else {
            baseCardWidth
        }
    val cardWidth =
        if (maxCardWidth == Dp.Unspecified) baseWidth else minOf(baseWidth, maxCardWidth).coerceAtLeast(28.dp)
    if (wrapTwoRows) {
        BoxWithConstraints(
            Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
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
                                chosen = interactive && selectedCard == card,
                            )
                        }
                    }
                }
            }
        }
        return
    }
    Box(
        Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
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
                    chosen = interactive && selectedCard == card,
                )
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
    chosen: Boolean = false,
) {
    val rank = (card / 4).coerceIn(1, 13)
    val suit = (card % 4).coerceIn(0, 3)
    val label = rankLabel(rank)
    val description = stringResource(R.string.common_card_of, rankName(rank), stringResource(SuitNameRes[suit]))
    val color = if (suit == 1 || suit == 2) CardRed else CardDark
    val glyph = SuitGlyphs[suit]
    // Scale pip and corner labels with the face so small cards stay legible.
    // so the corner indices stay clear at every card size.
    val cardHeight = width * 1.4f
    val centerGlyphFontSize = minOf(width.value * 0.38f, cardHeight.value * 0.28f).sp
    val cornerFontSize = (width.value * 0.3f).coerceIn(7f, 15f).sp
    val borderWidth = if (chosen) 3.dp else 1.dp
    val discardState = if (chosen) stringResource(R.string.ginrummy_a11y_selected_for_discard) else stringResource(R.string.common_not_selected)
    val borderColor = if (chosen) {
        MaterialTheme.colorScheme.primary
    } else {
        Color(0xFFD8D8D8)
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
                        stateDescription = discardState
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

/** The empty discard slot (only transiently, right after the top is taken). */
@Composable
private fun EmptySlot(width: Dp) {
    val noDiscardLabel = stringResource(R.string.ginrummy_no_discard_yet)
    Surface(
        modifier = Modifier
            .size(width, width * 1.4f)
            .clearAndSetSemantics { contentDescription = noDiscardLabel },
        shape = RoundedCornerShape(4.dp),
        color = Color.White.copy(alpha = 0.25f),
        border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.55f)),
        shadowElevation = 2.dp,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                "—",
                color = Color.White,
                style = MaterialTheme.typography.headlineMedium,
            )
        }
    }
}

/** A face-down card back (also the tappable stock pile in the centre). */
@Composable
private fun CardBack(
    width: Dp,
    countLabel: Int? = null,
    onClick: (() -> Unit)? = null,
    description: String? = null,
) {
    val cardDescription = description ?: stringResource(R.string.common_face_down_card)
    val backModifier = Modifier
        .size(width, width * 1.4f)
        .settlePop(countLabel ?: -1)
        .then(
            if (onClick != null) {
                Modifier
                    .clickable(role = Role.Button, onClick = onClick)
                    .semantics(mergeDescendants = true) {
                        contentDescription = cardDescription
                        role = Role.Button
                    }
            } else {
                Modifier.clearAndSetSemantics { contentDescription = cardDescription }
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
                .padding(4.dp)
                .border(
                    1.5.dp,
                    Color.White.copy(alpha = 0.75f),
                    RoundedCornerShape(4.dp),
                ),
            contentAlignment = Alignment.Center,
        ) {
            BackPattern(
                modifier = Modifier.fillMaxSize(),
                showEmblem = countLabel == null,
            )
            if (countLabel != null) {
                Text(
                    countLabel.toString(),
                    color = Color.White,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                )
            }
        }
    }
}

/** A white pill badge on the felt showing a label or count. */
@Composable
private fun TableBadge(text: String) {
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
private fun GinRummyStatus(status: String) {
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

@Composable
private fun rankLabel(rank: Int): String = when (rank.coerceIn(1, 13)) {
    1 -> stringResource(R.string.common_rank_a)
    11 -> stringResource(R.string.common_rank_j)
    12 -> stringResource(R.string.common_rank_q)
    13 -> stringResource(R.string.common_rank_k)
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

/** Short card label for badges and buttons, e.g. `K♥`. */
@Composable
private fun cardLabel(card: Int): String {
    val rank = (card / 4).coerceIn(1, 13)
    val suit = (card % 4).coerceIn(0, 3)
    return "${rankLabel(rank)}${SuitGlyphs[suit]}"
}

@Composable
private fun ginRummyCaption(setup: GameSetup): String = when (setup.mode) {
    PlayMode.VS_AI -> stringResource(R.string.common_caption_vs_ai, ginRummyDifficultyLabel(setup.difficulty))
    PlayMode.ONLINE -> stringResource(R.string.common_caption_online_two_players)
    PlayMode.SOLO -> stringResource(R.string.chip_solo)
    else -> stringResource(R.string.common_caption_offline_pass_and_play)
}

@Composable
private fun ginRummyDifficultyLabel(difficulty: Difficulty): String = when (difficulty) {
    Difficulty.EASY -> stringResource(R.string.difficulty_easy)
    Difficulty.MEDIUM -> stringResource(R.string.difficulty_medium)
    Difficulty.HARD -> stringResource(R.string.difficulty_hard)
}
