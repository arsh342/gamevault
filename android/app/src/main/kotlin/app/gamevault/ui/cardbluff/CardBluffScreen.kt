package app.gamevault.ui.cardbluff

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
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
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
import dev.oneuiproject.oneui.R as OneUiR

/** Move codes (the FFI contract): Bid = count * 16 + rank, Challenge = 255. */
private const val MOVE_CHALLENGE = 255

private fun bidCode(count: Int, rank: Int): Int = count * 16 + rank

/** Felt-green table surface and card colours (as Go Fish / Liar's Dice). */
private val FeltGreen = Color(0xFF1E6B4A)
private val FeltDarkText = Color(0xFF173F2C)
private val CardRed = Color(0xFFC62828)
private val CardDark = Color(0xFF212124)
private val CardBackPlum = Color(0xFF5B2A4A)

private val SuitGlyphs = listOf("♠", "♥", "♦", "♣")
private val SuitNameRes = listOf(
    R.string.common_suit_spades,
    R.string.common_suit_hearts,
    R.string.common_suit_diamonds,
    R.string.common_suit_clubs,
)

/** "3 Jacks" for a (count, rank) bid — digit count, plural rank name. */
@Composable
private fun bidText(count: Int, rank: Int): String = stringResource(
    R.string.cardbluff_bid_format,
    count.coerceIn(1, 10),
    rankPluralText(rank),
)

/** The plural rank name for a bid: Aces/Jacks/Queens/Kings, or "7s" for digits. */
@Composable
private fun rankPluralText(rank: Int): String = when (rank.coerceIn(1, 13)) {
    1 -> stringResource(R.string.cardbluff_rank_aces)
    11 -> stringResource(R.string.cardbluff_rank_jacks)
    12 -> stringResource(R.string.cardbluff_rank_queens)
    13 -> stringResource(R.string.cardbluff_rank_kings)
    else -> stringResource(R.string.cardbluff_rank_s_format, rank)
}

/** The smallest bid that raises [current] (or the (1, 1) opener). */
private fun minimalLegalBid(current: Pair<Int, Int>?, maxCount: Int): Pair<Int, Int> = when {
    current == null -> 1 to 1
    current.second < 13 -> current.first to current.second + 1
    current.first < maxCount -> current.first + 1 to 1
    else -> maxCount to 13
}

/** Last board seen, used to narrate a resolved challenge (Liar's Dice PrevBoard pattern). */
private data class PrevBoard(
    val toMove: Int,
    val cardCounts: List<Int>,
    val currentBid: Pair<Int, Int>?,
)

/** A resolved challenge to narrate; resolved to text at composition so it can be localised. */
private data class LastChallenge(
    val challenger: Int,
    val loser: Int?,
    val bidCount: Int,
    val bidRank: Int,
)

/**
 * Card Bluff screen: a felt-green table with the opponent's hidden cards at
 * the top, the standing bid in the middle, and your cards and bid controls
 * at the bottom.
 *
 * The board carries both hands; they are never rendered the same way twice:
 *
 * - VsAi: the AI seat's cards are masked as face-down backs (one per card in
 *   `cardCounts`) — its faces are in the view but never drawn — until the
 *   game ends, when the final reveal shows them.
 * - Local pass-and-play: the bottom cards and controls always belong to the
 *   seat to move; the other seat's cards stay as backs on top while a round
 *   is being bid, and both hands are shown face-up in the moment right after
 *   a challenge resolves a round (and at game over). A pass cover hides the
 *   table whenever the turn passes to the other human seat.
 *
 * The count stepper + rank picker build a Bid code (`count * 16 + rank`),
 * sent only when that code is in the snapshot's legal moves; Challenge
 * (255) is offered whenever a bid is standing.
 */
@Composable
fun CardBluffScreen(vm: TurnGameViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val scores by vm.scores.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    LaunchedEffect(vm) { vm.feedback.collect { feedback.play(it, view) } }
    val tactile = LocalTactileFeedback.current

    val board = snapshot.board as? BoardView.CardBluff
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    val over = snapshot.result != null
    val isVsAi = setup.mode == PlayMode.VS_AI
    val toMoveSeat = snapshot.toMove.toInt().coerceIn(0, 1)
    // The cards at the bottom of the table: in VsAi always the human's seat;
    // in local play, whoever is to move (pass-and-play on one device).
    val mySeat = if (isVsAi) setup.humanSeat.coerceIn(0, 1) else toMoveSeat
    val opponentSeat = 1 - mySeat

    // Card codes are rankIndex * 4 + suit (rankIndex 0 = Ace … 12 = King).
    val hand0 = board.hand0.map { it.toInt().and(0xFF) }
    val hand1 = board.hand1.map { it.toInt().and(0xFF) }
    val myHand = if (mySeat == 0) hand0 else hand1
    val opponentHand = if (opponentSeat == 0) hand0 else hand1
    val cardCounts = board.cardCounts.map { it.toInt().and(0xFF) }
    val myCardCount = cardCounts.getOrNull(mySeat) ?: myHand.size
    val opponentCardCount = cardCounts.getOrNull(opponentSeat) ?: opponentHand.size
    val maxBidCount = cardCounts.sum().coerceIn(1, 10)
    val currentBid: Pair<Int, Int>? = if (board.currentBid.size >= 2) {
        board.currentBid[0].toInt().and(0xFF).coerceIn(1, 10) to board.currentBid[1].toInt().and(0xFF).coerceIn(1, 13)
    } else {
        null
    }
    val lastBidder = board.lastBidder.toInt()
    val lastChallenger = board.lastChallenger.toInt()

    @Composable
    fun seatLabel(seat: Int): String {
        val name = snapshot.seats.getOrNull(seat)?.name ?: stringResource(R.string.default_local_name, seat + 1)
        return when {
            !isVsAi -> name
            seat == setup.humanSeat -> stringResource(R.string.default_player_name)
            else -> stringResource(R.string.cardbluff_ai_label)
        }
    }

    // Narrate the last resolved challenge: when a forward move lands on a
    // board with no standing bid but a recorded challenger, the seat whose
    // card count just dropped lost the challenge (the previous board still
    // held the challenged bid). Restarts and undos clear the narration.
    var prevBoard by remember { mutableStateOf<PrevBoard?>(null) }
    var lastChallenge by remember { mutableStateOf<LastChallenge?>(null) }
    var prevMoveCount by remember { mutableIntStateOf(-1) }
    LaunchedEffect(snapshot.revision) {
        val currentMoveCount = snapshot.moveCount.toInt()
        if (currentMoveCount == prevMoveCount + 1) {
            val prev = prevBoard
            val prevBid = prev?.currentBid
            val prevCounts = prev?.cardCounts ?: emptyList()
            if (currentBid == null && lastChallenger in 0..1 && prevBid != null) {
                val loser = (0..1).firstOrNull { seat ->
                    (cardCounts.getOrNull(seat) ?: 0) < (prevCounts.getOrNull(seat) ?: 0)
                }
                lastChallenge = LastChallenge(lastChallenger, loser, prevBid.first, prevBid.second)
            }
        } else if (currentMoveCount <= prevMoveCount) {
            lastChallenge = null
        }
        prevBoard = PrevBoard(toMoveSeat, cardCounts, currentBid)
        prevMoveCount = currentMoveCount
    }

    val humanPlayTurn = !over && !snapshot.aiToMove

    // The bid being composed. Resets to the smallest legal raise whenever
    // the standing bid or the seat to move changes (opponent bid, round
    // break), so the controls always open on a playable bid.
    var selectedCount by remember { mutableIntStateOf(1) }
    var selectedRank by remember { mutableIntStateOf(1) }
    LaunchedEffect(toMoveSeat, currentBid?.first ?: 0, currentBid?.second ?: 0, maxBidCount) {
        val next = minimalLegalBid(currentBid, maxBidCount)
        selectedCount = next.first
        selectedRank = next.second
    }

    val canBid = humanPlayTurn && bidCode(selectedCount, selectedRank).toUInt() in snapshot.legalMoves
    val canChallenge = humanPlayTurn && MOVE_CHALLENGE.toUInt() in snapshot.legalMoves

    val toMoveLabel = seatLabel(toMoveSeat)
    val bidderLabel = if (lastBidder in 0..1) seatLabel(lastBidder) else null
    val challenge = lastChallenge
    val status = when {
        over -> finishedStatusText(snapshot, isVsAi, setup.humanSeat)
            .ifBlank { stringResource(R.string.common_game_over) }

        challenge != null && currentBid == null -> {
            val challengedText = bidText(challenge.bidCount, challenge.bidRank)
            val challengerLabel = seatLabel(challenge.challenger)
            val loserSeat = challenge.loser
            if (loserSeat != null) {
                stringResource(R.string.cardbluff_challenged_lost, challengerLabel, challengedText, seatLabel(loserSeat))
            } else {
                stringResource(R.string.cardbluff_challenged, challengerLabel, challengedText)
            }
        }

        snapshot.aiToMove -> ""

        currentBid != null -> if (isVsAi) {
            ""
        } else {
            stringResource(R.string.common_status_to_move, toMoveLabel)
        }

        isVsAi -> ""

        else -> stringResource(R.string.common_status_to_move, toMoveLabel)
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

    // The opponent's hands are revealed face-up once the game is decided
    // (the just-resolved hands, no future round to leak into) and, in local
    // pass-and-play, in the window right after a challenge resolves a round.
    val opponentFaceDown = !over && (isVsAi || challenge == null || currentBid != null)

    val reduceMotion = LocalReduceMotion.current
    val table: @Composable (Modifier) -> Unit = { tableModifier ->
        CardBluffTable(
            opponentCards = opponentHand,
            opponentCardCount = opponentCardCount,
            opponentFaceDown = opponentFaceDown,
            myCards = myHand,
            myCardCount = myCardCount,
            currentBid = currentBid,
            bidderLabel = bidderLabel,
            selectedCount = selectedCount,
            selectedRank = selectedRank,
            maxBidCount = maxBidCount,
            controlsEnabled = humanPlayTurn,
            canBid = canBid,
            canChallenge = canChallenge,
            // Count steppers are VaultTonalButtons (their own Select tick
            // covers them); only the rank-chip clickable surface ticks here.
            onCountChange = { count -> selectedCount = count.coerceIn(1, maxBidCount) },
            onRankChange = { rank ->
                val nextRank = rank.coerceIn(1, 13)
                if (nextRank != selectedRank) {
                    selectedRank = nextRank
                    tactile.select()
                }
            },
            onBid = { vm.play(bidCode(selectedCount, selectedRank)) },
            onChallenge = { vm.play(MOVE_CHALLENGE) },
            modifier = tableModifier,
        )
    }
    val wide600 = LocalConfiguration.current.screenWidthDp >= 600
    val dock: @Composable () -> Unit = {
        ActionDock(snapshot.canUndo, snapshot.moveCount > 0u, vm::undo, vm::restart, onNewSetup)
    }

    // Local pass-and-play cover: when the seat to move changes to the other
    // human seat, hide the table until that player taps ready, so the player
    // who just finished cannot peek at the next player's cards. This also
    // covers a round break where the loser (the new opener) differs from the
    // challenger who just acted; when the loser is the challenger the seat
    // stays put and no cover is needed. Vs-AI and solo/online games never
    // cover (all-human local seats only).
    val isLocalHumanGame = setup.mode == PlayMode.LOCAL &&
        snapshot.seats.size >= 2 &&
        snapshot.seats.all { it.controller is Controller.Human }
    var coveredSeat by remember { mutableStateOf<Int?>(null) }
    var lastSeat by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(toMoveSeat) {
        val previousSeat = lastSeat
        lastSeat = toMoveSeat
        if (previousSeat != null && previousSeat != toMoveSeat && isLocalHumanGame && !over) {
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
                    cardBluffCaption(setup),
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

/**
 * The felt table: opponent at the top, standing bid centre, your cards and
 * the bid controls (count stepper, rank picker, Bid/Challenge) at the
 * bottom.
 */
@Composable
private fun CardBluffTable(
    opponentCards: List<Int>,
    opponentCardCount: Int,
    opponentFaceDown: Boolean,
    myCards: List<Int>,
    myCardCount: Int,
    currentBid: Pair<Int, Int>?,
    bidderLabel: String?,
    selectedCount: Int,
    selectedRank: Int,
    maxBidCount: Int,
    controlsEnabled: Boolean,
    canBid: Boolean,
    canChallenge: Boolean,
    onCountChange: (Int) -> Unit,
    onRankChange: (Int) -> Unit,
    onBid: () -> Unit,
    onChallenge: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(28.dp),
        color = FeltGreen,
        border = BorderStroke(1.dp, FeltDarkText.copy(alpha = 0.45f)),
        shadowElevation = 4.dp,
    ) {
        // Keep bid controls pinned below a scrollable card/readout area so
        // the stepper and action buttons cannot be covered by cards.
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val pickerReserve = feltPickerHeight((maxWidth - Tokens.Space.l * 2).coerceAtLeast(0.dp))
            val handHeightCap = ((maxHeight - (376.dp + pickerReserve)) / 2).coerceIn(36.dp, 96.dp)
            val handWidthCap = handHeightCap / 1.4f
            Column(
                Modifier.fillMaxSize().padding(Tokens.Space.l),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
            ) {
                Column(
                    modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                    ) {
                        // In VsAi this hand is masked: patterned backs, one per
                        // card in cardCounts — the faces in the view are never
                        // drawn. In local play it is masked while bidding and
                        // revealed face-up right after a challenge resolves.
                        TableBadge(stringResource(R.string.cardbluff_card_count, opponentCardCount))
                        OpponentCardRow(
                            cards = opponentCards,
                            cardCount = opponentCardCount,
                            faceDown = opponentFaceDown,
                            handWidthCap = handWidthCap,
                        )
                    }
                    val currentBidText = currentBid?.let { bidText(it.first, it.second) }
                    val bidReadoutDescription = when {
                        currentBidText != null && bidderLabel != null ->
                            stringResource(R.string.cardbluff_current_bid_by, currentBidText, bidderLabel)

                        currentBidText != null -> stringResource(R.string.cardbluff_current_bid, currentBidText)

                        else -> stringResource(R.string.cardbluff_no_bid_yet)
                    }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                        modifier = Modifier.semantics {
                            contentDescription = bidReadoutDescription
                        },
                    ) {
                        Text(
                            stringResource(R.string.cardbluff_current_bid_label),
                            color = Color.White.copy(alpha = 0.75f),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        )
                        Text(
                            currentBidText ?: "—",
                            color = Color.White,
                            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                            maxLines = 1,
                        )
                        if (bidderLabel != null && currentBid != null) {
                            Text(
                                stringResource(R.string.cardbluff_by_bidder, bidderLabel),
                                color = Color.White.copy(alpha = 0.85f),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                    ) {
                        TableBadge(stringResource(R.string.cardbluff_card_count, myCardCount))
                        if (myCards.isEmpty()) {
                            Text(
                                stringResource(R.string.cardbluff_no_cards),
                                color = Color.White,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        } else {
                            CardFaceRow(myCards, handWidthCap)
                        }
                    }
                }
                BidControls(
                    selectedCount = selectedCount,
                    selectedRank = selectedRank,
                    maxBidCount = maxBidCount,
                    controlsEnabled = controlsEnabled,
                    canBid = canBid,
                    showChallenge = currentBid != null,
                    canChallenge = canChallenge,
                    onCountChange = onCountChange,
                    onRankChange = onRankChange,
                    onBid = onBid,
                    onChallenge = onChallenge,
                )
            }
        }
    }
}

/** The bid composer: count stepper, rank picker, Bid and Challenge buttons. */
@Composable
private fun BidControls(
    selectedCount: Int,
    selectedRank: Int,
    maxBidCount: Int,
    controlsEnabled: Boolean,
    canBid: Boolean,
    showChallenge: Boolean,
    canChallenge: Boolean,
    onCountChange: (Int) -> Unit,
    onRankChange: (Int) -> Unit,
    onBid: () -> Unit,
    onChallenge: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StepperButton(
                iconRes = OneUiR.drawable.ic_oui_minus,
                description = stringResource(R.string.cardbluff_decrease_bid_count),
                enabled = controlsEnabled && selectedCount > 1,
                onClick = { onCountChange(selectedCount - 1) },
            )
            val bidCountDescription = stringResource(R.string.cardbluff_bid_count, selectedCount)
            Text(
                selectedCount.toString(),
                color = Color.White,
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontWeight = FontWeight.Bold,
                    lineHeight = MaterialTheme.typography.headlineSmall.fontSize,
                ),
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .width(56.dp)
                    .settlePop(selectedCount)
                    .semantics { contentDescription = bidCountDescription },
            )
            StepperButton(
                iconRes = OneUiR.drawable.ic_oui_add,
                description = stringResource(R.string.cardbluff_increase_bid_count),
                enabled = controlsEnabled && selectedCount < maxBidCount,
                onClick = { onCountChange(selectedCount + 1) },
            )
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val chipSize = feltRankChipSize(maxWidth)
            Column(
                Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (rank in 1..7) {
                        RankChip(
                            rank = rank,
                            selected = rank == selectedRank,
                            enabled = controlsEnabled,
                            chipSize = chipSize,
                            onClick = { onRankChange(rank) },
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (rank in 8..13) {
                        RankChip(
                            rank = rank,
                            selected = rank == selectedRank,
                            enabled = controlsEnabled,
                            chipSize = chipSize,
                            onClick = { onRankChange(rank) },
                        )
                    }
                }
            }
        }
        val bidButtonDescription = stringResource(
            R.string.cardbluff_bid_label,
            selectedCount,
            rankPluralText(selectedRank),
        )
        val challengeDescription = stringResource(R.string.cardbluff_challenge_action)
        Row(
            Modifier.fillMaxWidth().widthIn(max = 480.dp),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m),
        ) {
            VaultButton(
                onClick = onBid,
                enabled = canBid,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 56.dp)
                    .semantics { contentDescription = bidButtonDescription },
            ) {
                Text(
                    bidButtonDescription,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                )
            }
            if (showChallenge) {
                VaultTonalButton(
                    onClick = onChallenge,
                    enabled = canChallenge,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 56.dp)
                        .semantics { contentDescription = challengeDescription },
                ) {
                    Text(stringResource(R.string.cardbluff_challenge), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                }
            }
        }
    }
}

/** One round −/+ button of the count stepper: a 48dp circle whose icon is
 *  centred in a Box with zero content padding, so the glyph cannot drift
 *  with font metrics the way a Text glyph in a padded button does. */
@Composable
private fun StepperButton(iconRes: Int, description: String, enabled: Boolean, onClick: () -> Unit) {
    VaultTonalButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(0.dp),
        modifier = Modifier
            .size(48.dp)
            .semantics { contentDescription = description },
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = LocalContentColor.current,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

/** One rank of the rank picker: the rank label filling the chip box, ringed
 *  when selected (ring and label share the box centre). */
@Composable
private fun RankChip(rank: Int, selected: Boolean, enabled: Boolean, chipSize: Dp, onClick: () -> Unit) {
    val rankDescription = stringResource(R.string.cardbluff_bid_rank, rankName(rank)) +
        if (selected) stringResource(R.string.common_selected_suffix) else ""
    Box(
        Modifier
            .size(chipSize)
            .settlePop(rank, lifted = selected)
            .semantics {
                contentDescription = rankDescription
            }
            .clip(RoundedCornerShape(8.dp))
            .then(
                if (selected) {
                    Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp))
                } else {
                    Modifier.border(1.dp, Color.White.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                },
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            rankLabel(rank),
            color = Color.White,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            maxLines = 1,
        )
    }
}

/**
 * The opponent's cards: face-down patterned backs (count from `cardCounts`)
 * while masked — the faces are deliberately never rendered — or face-up
 * cards when revealed.
 */
@Composable
private fun OpponentCardRow(cards: List<Int>, cardCount: Int, faceDown: Boolean, handWidthCap: Dp = 64.dp) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val shownCount = if (faceDown) cardCount else cards.size
        val cardWidth = feltHandCardWidth(maxWidth, shownCount, handWidthCap)
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (faceDown) {
                repeat(cardCount.coerceAtLeast(0)) { index ->
                    CardBack(
                        width = cardWidth,
                        description = stringResource(
                            R.string.cardbluff_opponent_card_of,
                            index + 1,
                            cardCount,
                        ),
                    )
                }
            } else if (cards.isEmpty()) {
                Text(
                    stringResource(R.string.cardbluff_no_cards),
                    color = Color.White,
                    style = MaterialTheme.typography.bodyLarge,
                )
            } else {
                cards.forEach { card -> PlayingCard(card, cardWidth) }
            }
        }
    }
}

/** Your cards, face-up, in the order dealt. */
@Composable
private fun CardFaceRow(cards: List<Int>, handWidthCap: Dp = 64.dp) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cardWidth = feltHandCardWidth(maxWidth, cards.size, handWidthCap)
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            cards.forEach { card -> PlayingCard(card, cardWidth) }
        }
    }
}

/** Keep up to five cards visible at a readable width; larger hands scroll. */
private fun feltHandCardWidth(innerWidth: Dp, count: Int, cap: Dp = 64.dp): Dp {
    val visibleCards = count.coerceAtLeast(1).coerceAtMost(5)
    val minWidth = minOf(36.dp, cap)
    return ((innerWidth - 8.dp * (visibleCards - 1).toFloat()) / visibleCards.toFloat()).coerceIn(minWidth, cap)
}

/** Picker chip size: seven across the felt's inner width with 8dp gaps,
 *  capped at 48dp so wide screens don't blow up. */
private fun feltRankChipSize(innerWidth: Dp): Dp = ((innerWidth - 48.dp) / 7).coerceIn(28.dp, 48.dp)

/** Rank-picker height at [innerWidth]: two chip rows with an 8dp gap. */
private fun feltPickerHeight(innerWidth: Dp): Dp = feltRankChipSize(innerWidth) * 2 + 8.dp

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
private fun PlayingCard(card: Int, width: Dp) {
    val rank = (card / 4).coerceIn(0, 12) + 1
    val suit = (card % 4).coerceIn(0, 3)
    val label = rankLabel(rank)
    val color = if (suit == 1 || suit == 2) CardRed else CardDark
    val glyph = SuitGlyphs[suit]
    // Scale pip and corner labels with the face so small cards stay legible.
    // so the corner indices stay clear at every card size.
    val cardHeight = width * 1.4f
    val centerGlyphFontSize = minOf(width.value * 0.38f, cardHeight.value * 0.28f).sp
    val cornerFontSize = (width.value * 0.3f).coerceIn(7f, 15f).sp
    val cardDescription = stringResource(R.string.common_card_of, rankName(rank), stringResource(SuitNameRes[suit]))
    Surface(
        modifier = Modifier
            .size(width, width * 1.4f)
            .settlePop(card)
            .clearAndSetSemantics { contentDescription = cardDescription },
        shape = RoundedCornerShape(4.dp),
        color = Color.White,
        border = BorderStroke(1.dp, Color(0xFFD8D8D8)),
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

/** A face-down patterned card back (the masked opponent hand). */
@Composable
private fun CardBack(width: Dp, description: String? = null) {
    val cardDescription = description ?: stringResource(R.string.common_face_down_card)
    Surface(
        modifier = Modifier
            .size(width, width * 1.4f)
            .settlePop(0)
            .clearAndSetSemantics { contentDescription = cardDescription },
        shape = RoundedCornerShape(4.dp),
        color = CardBackPlum,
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

/** A white pill badge on the felt showing a card count. */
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
private fun CardBluffStatus(status: String) {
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

@Composable
private fun cardBluffCaption(setup: GameSetup): String = when (setup.mode) {
    PlayMode.VS_AI -> stringResource(R.string.common_caption_vs_ai, cardBluffDifficultyLabel(setup.difficulty))
    PlayMode.ONLINE -> stringResource(R.string.common_caption_online_two_players)
    PlayMode.SOLO -> stringResource(R.string.mode_solo)
    else -> stringResource(R.string.common_caption_offline_pass_and_play)
}

@Composable
private fun cardBluffDifficultyLabel(difficulty: Difficulty): String = when (difficulty) {
    Difficulty.EASY -> stringResource(R.string.difficulty_easy)
    Difficulty.MEDIUM -> stringResource(R.string.difficulty_medium)
    Difficulty.HARD -> stringResource(R.string.difficulty_hard)
}
