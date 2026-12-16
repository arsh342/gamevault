package app.gamevault.ui.liarsdice

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import app.gamevault.ui.components.DiceFace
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

/** Move codes (the FFI contract): Bid = count * 8 + face, Challenge = 255. */
private const val MOVE_CHALLENGE = 255

private fun bidCode(count: Int, face: Int): Int = count * 8 + face

/** Felt-green table surface and die-back colours (as Go Fish). */
private val FeltGreen = Color(0xFF1E6B4A)
private val FeltDarkText = Color(0xFF173F2C)
private val DieBackBlue = Color(0xFF24457E)

private val NumberWordRes = listOf(
    R.string.liarsdice_number_one,
    R.string.liarsdice_number_two,
    R.string.liarsdice_number_three,
    R.string.liarsdice_number_four,
    R.string.liarsdice_number_five,
    R.string.liarsdice_number_six,
    R.string.liarsdice_number_seven,
    R.string.liarsdice_number_eight,
    R.string.liarsdice_number_nine,
    R.string.liarsdice_number_ten,
)

/** "Three 4s" for a (count, face) bid — number words, digit face. */
@Composable
private fun bidText(count: Int, face: Int): String {
    val word = NumberWordRes.getOrNull(count - 1)?.let { stringResource(it) } ?: count.toString()
    return stringResource(R.string.liarsdice_bid_format, word, face.coerceIn(1, 6))
}

/** The smallest bid that raises [current] (or the (1, 1) opener). */
private fun minimalLegalBid(current: Pair<Int, Int>?): Pair<Int, Int> = when {
    current == null -> 1 to 1
    current.second < 6 -> current.first to current.second + 1
    current.first < 10 -> current.first + 1 to 1
    else -> 10 to 6
}

/** Last board seen, used to narrate a resolved challenge (Go Fish PrevBoard pattern). */
private data class PrevBoard(
    val toMove: Int,
    val diceCounts: List<Int>,
    val currentBid: Pair<Int, Int>?,
)

/** A resolved challenge to narrate; resolved to text at composition so it can be localised. */
private data class LastChallenge(
    val challenger: Int,
    val loser: Int?,
    val bidCount: Int,
    val bidFace: Int,
)

/**
 * Liar's Dice screen: a felt-green table with the opponent's dice at the
 * top, the standing bid in the middle, and your dice and bid controls at
 * the bottom.
 *
 * The board carries both hands; they are never rendered the same way twice:
 *
 * - VsAi: the AI seat's dice are masked as face-down backs (one per die in
 *   `diceCounts`) — its faces are in the view but never drawn. Your dice
 *   are the face-up row at the bottom.
 * - Local pass-and-play: both hands are face-up on this one device; the
 *   bottom dice and controls always belong to the seat to move, so passing
 *   the device hands the turn over.
 *
 * The count stepper + face picker build a Bid code (`count * 8 + face`),
 * sent only when that code is in the snapshot's legal moves; Challenge
 * (255) is offered whenever a bid is standing.
 */
@Composable
fun LiarsDiceScreen(vm: TurnGameViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val scores by vm.scores.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    LaunchedEffect(vm) { vm.feedback.collect { feedback.play(it, view) } }
    val tactile = LocalTactileFeedback.current

    val board = snapshot.board as? BoardView.LiarsDice
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    val over = snapshot.result != null
    val isVsAi = setup.mode == PlayMode.VS_AI
    val toMoveSeat = snapshot.toMove.toInt().coerceIn(0, 1)
    // The dice at the bottom of the table: in VsAi always the human's seat;
    // in local play, whoever is to move (pass-and-play on one device).
    val mySeat = if (isVsAi) setup.humanSeat.coerceIn(0, 1) else toMoveSeat
    val opponentSeat = 1 - mySeat

    val hand0 = board.hand0.map { it.toInt() }
    val hand1 = board.hand1.map { it.toInt() }
    val myHand = if (mySeat == 0) hand0 else hand1
    val opponentHand = if (opponentSeat == 0) hand0 else hand1
    val diceCounts = board.diceCounts.map { it.toInt() }
    val myDiceCount = diceCounts.getOrNull(mySeat) ?: myHand.size
    val opponentDiceCount = diceCounts.getOrNull(opponentSeat) ?: opponentHand.size
    val currentBid: Pair<Int, Int>? = if (board.currentBid.size >= 2) {
        board.currentBid[0].toInt().coerceIn(1, 10) to board.currentBid[1].toInt().coerceIn(1, 6)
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
            else -> stringResource(R.string.liarsdice_ai_label)
        }
    }

    // Narrate the last resolved challenge: when a forward move lands on a
    // board with no standing bid but a recorded challenger, the seat whose
    // dice count just dropped lost the challenge (the previous board still
    // held the challenged bid). Restarts and undos clear the narration.
    var prevBoard by remember { mutableStateOf<PrevBoard?>(null) }
    var lastChallenge by remember { mutableStateOf<LastChallenge?>(null) }
    var prevMoveCount by remember { mutableIntStateOf(-1) }
    LaunchedEffect(snapshot.revision) {
        val currentMoveCount = snapshot.moveCount.toInt()
        if (currentMoveCount == prevMoveCount + 1) {
            val prev = prevBoard
            val prevBid = prev?.currentBid
            val prevCounts = prev?.diceCounts ?: emptyList()
            if (currentBid == null && lastChallenger in 0..1 && prevBid != null) {
                val loser = (0..1).firstOrNull { seat ->
                    (diceCounts.getOrNull(seat) ?: 0) < (prevCounts.getOrNull(seat) ?: 0)
                }
                lastChallenge = LastChallenge(lastChallenger, loser, prevBid.first, prevBid.second)
            }
        } else if (currentMoveCount <= prevMoveCount) {
            lastChallenge = null
        }
        prevBoard = PrevBoard(toMoveSeat, diceCounts, currentBid)
        prevMoveCount = currentMoveCount
    }

    val humanPlayTurn = !over && !snapshot.aiToMove

    // The bid being composed. Resets to the smallest legal raise whenever
    // the standing bid or the seat to move changes (opponent bid, round
    // break), so the controls always open on a playable bid.
    var selectedCount by remember { mutableIntStateOf(1) }
    var selectedFace by remember { mutableIntStateOf(1) }
    LaunchedEffect(toMoveSeat, currentBid?.first ?: 0, currentBid?.second ?: 0) {
        val next = minimalLegalBid(currentBid)
        selectedCount = next.first
        selectedFace = next.second
    }

    val canBid = humanPlayTurn && bidCode(selectedCount, selectedFace).toUInt() in snapshot.legalMoves
    val canChallenge = humanPlayTurn && MOVE_CHALLENGE.toUInt() in snapshot.legalMoves

    val toMoveLabel = seatLabel(toMoveSeat)
    val bidderLabel = if (lastBidder in 0..1) seatLabel(lastBidder) else null
    val challenge = lastChallenge
    val status = when {
        over -> finishedStatusText(snapshot, isVsAi, setup.humanSeat)
            .ifBlank { stringResource(R.string.common_game_over) }

        challenge != null && currentBid == null -> {
            val challengedText = bidText(challenge.bidCount, challenge.bidFace)
            val challengerLabel = seatLabel(challenge.challenger)
            val loserSeat = challenge.loser
            if (loserSeat != null) {
                stringResource(R.string.liarsdice_challenged_lost, challengerLabel, challengedText, seatLabel(loserSeat))
            } else {
                stringResource(R.string.liarsdice_challenged, challengerLabel, challengedText)
            }
        }

        snapshot.aiToMove -> ""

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
        LiarsDiceTable(
            opponentFaces = opponentHand,
            opponentDiceCount = opponentDiceCount,
            opponentFaceDown = isVsAi,
            myFaces = myHand,
            myDiceCount = myDiceCount,
            currentBid = currentBid,
            bidderLabel = bidderLabel,
            selectedCount = selectedCount,
            selectedFace = selectedFace,
            controlsEnabled = humanPlayTurn,
            canBid = canBid,
            canChallenge = canChallenge,
            // Count steppers are VaultTonalButtons (their own Select tick
            // covers them); only the face-chip clickable surface ticks here.
            onCountChange = { count -> selectedCount = count.coerceIn(1, 10) },
            onFaceChange = { face ->
                val nextFace = face.coerceIn(1, 6)
                if (nextFace != selectedFace) {
                    selectedFace = nextFace
                    tactile.select()
                }
            },
            onBid = { vm.play(bidCode(selectedCount, selectedFace)) },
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
    // who just finished cannot peek at the next player's dice. This also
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
                    liarsDiceCaption(setup),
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
 * The felt table: opponent at the top, standing bid centre, your dice and
 * the bid controls (count stepper, face picker, Bid/Challenge) at the
 * bottom.
 */
@Composable
private fun LiarsDiceTable(
    opponentFaces: List<Int>,
    opponentDiceCount: Int,
    opponentFaceDown: Boolean,
    myFaces: List<Int>,
    myDiceCount: Int,
    currentBid: Pair<Int, Int>?,
    bidderLabel: String?,
    selectedCount: Int,
    selectedFace: Int,
    controlsEnabled: Boolean,
    canBid: Boolean,
    canChallenge: Boolean,
    onCountChange: (Int) -> Unit,
    onFaceChange: (Int) -> Unit,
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
        // Short-felt guard: with <= 3 dice the count-aware hand size hits
        // the 96dp cap, and two such rows overflow a short felt (the
        // weighted spacers collapse and Controls clip). Cap both hand
        // rows by the felt-height budget instead: chrome = felt padding
        // 32 + outer gaps 48 + badges 64 + hand-column gaps 16 + hand-row
        // padding 8 + bid readout 88 (worst case, with bidder) + stepper
        // 48 + control gaps 16 + buttons 56 = 376dp, plus the actual
        // picker die size; the remaining height splits across the two
        // hand rows. handDieCap = (feltHeight - chrome) / 2 clamped to
        // [36dp, 96dp] — 96dp (unchanged) once felt >= ~620dp at phone
        // width, 64dp or less below ~556dp (e.g. 46dp at a 520dp felt).
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val pickerReserve = feltPickerDieSize((maxWidth - Tokens.Space.l * 2).coerceAtLeast(0.dp))
            val handDieCap = ((maxHeight - (376.dp + pickerReserve)) / 2).coerceIn(36.dp, 96.dp)
            Column(
                Modifier.fillMaxSize().padding(Tokens.Space.l),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                ) {
                    // In VsAi this hand is masked: backs, one per die in
                    // diceCounts — the faces in the view are never drawn. In
                    // local pass-and-play both hands are face-up on this device.
                    TableBadge(stringResource(R.string.liarsdice_dice_count, opponentDiceCount))
                    OpponentDiceRow(
                        faces = opponentFaces,
                        diceCount = opponentDiceCount,
                        faceDown = opponentFaceDown,
                        handDieCap = handDieCap,
                    )
                }
                Spacer(Modifier.weight(1f))
                val currentBidText = currentBid?.let { bidText(it.first, it.second) }
                val bidReadoutDescription = when {
                    currentBidText != null && bidderLabel != null ->
                        stringResource(R.string.liarsdice_current_bid_by, currentBidText, bidderLabel)

                    currentBidText != null -> stringResource(R.string.liarsdice_current_bid, currentBidText)

                    else -> stringResource(R.string.liarsdice_no_bid_yet)
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                    modifier = Modifier.semantics {
                        contentDescription = bidReadoutDescription
                    },
                ) {
                    Text(
                        stringResource(R.string.liarsdice_current_bid_label),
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
                            stringResource(R.string.liarsdice_by_bidder, bidderLabel),
                            color = Color.White.copy(alpha = 0.85f),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                ) {
                    TableBadge(stringResource(R.string.liarsdice_dice_count, myDiceCount))
                    if (myFaces.isEmpty()) {
                        Text(
                            stringResource(R.string.liarsdice_no_dice),
                            color = Color.White,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    } else {
                        DiceFaceRow(myFaces, handDieCap)
                    }
                }
                BidControls(
                    selectedCount = selectedCount,
                    selectedFace = selectedFace,
                    controlsEnabled = controlsEnabled,
                    canBid = canBid,
                    showChallenge = currentBid != null,
                    canChallenge = canChallenge,
                    onCountChange = onCountChange,
                    onFaceChange = onFaceChange,
                    onBid = onBid,
                    onChallenge = onChallenge,
                )
            }
        }
    }
}

/** The bid composer: count stepper, face picker, Bid and Challenge buttons. */
@Composable
private fun BidControls(
    selectedCount: Int,
    selectedFace: Int,
    controlsEnabled: Boolean,
    canBid: Boolean,
    showChallenge: Boolean,
    canChallenge: Boolean,
    onCountChange: (Int) -> Unit,
    onFaceChange: (Int) -> Unit,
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
                description = stringResource(R.string.liarsdice_decrease_bid_count),
                enabled = controlsEnabled && selectedCount > 1,
                onClick = { onCountChange(selectedCount - 1) },
            )
            val bidCountDescription = stringResource(R.string.liarsdice_bid_count, selectedCount)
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
                description = stringResource(R.string.liarsdice_increase_bid_count),
                enabled = controlsEnabled && selectedCount < 10,
                onClick = { onCountChange(selectedCount + 1) },
            )
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val dieSize = feltPickerDieSize(maxWidth)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (face in 1..6) {
                    FaceChip(
                        face = face,
                        selected = face == selectedFace,
                        enabled = controlsEnabled,
                        dieSize = dieSize,
                        onClick = { onFaceChange(face) },
                    )
                }
            }
        }
        val bidButtonDescription = stringResource(
            R.string.liarsdice_bid_label,
            bidText(selectedCount, selectedFace),
        )
        val challengeDescription = stringResource(R.string.liarsdice_challenge_action)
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
                    Text(stringResource(R.string.liarsdice_challenge), style = MaterialTheme.typography.titleMedium, maxLines = 1)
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

/** One face of the face picker: the die face filling the chip box, ringed
 *  when selected (ring and die share the box centre). */
@Composable
private fun FaceChip(face: Int, selected: Boolean, enabled: Boolean, dieSize: Dp, onClick: () -> Unit) {
    val faceDescription = stringResource(R.string.liarsdice_bid_face, face) +
        if (selected) stringResource(R.string.common_selected_suffix) else ""
    Box(
        Modifier
            .size(dieSize)
            .settlePop(face, lifted = selected)
            .semantics {
                contentDescription = faceDescription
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
        DiceFace(face, Modifier.size(dieSize))
    }
}

/**
 * The opponent's dice: face-down backs (count from `diceCounts`) in VsAi —
 * the faces are deliberately never rendered — or face-up dice in local
 * pass-and-play.
 */
@Composable
private fun OpponentDiceRow(faces: List<Int>, diceCount: Int, faceDown: Boolean, handDieCap: Dp = 96.dp) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val dieCount = if (faceDown) diceCount else faces.size
        val dieSize = feltHandDieSize(maxWidth, dieCount, handDieCap)
        Row(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (faceDown) {
                repeat(diceCount.coerceAtLeast(0)) { index ->
                    DiceBack(
                        dieSize = dieSize,
                        description = stringResource(
                            R.string.common_opponent_die_of,
                            index + 1,
                            diceCount,
                        ),
                    )
                }
            } else if (faces.isEmpty()) {
                Text(
                    stringResource(R.string.liarsdice_no_dice),
                    color = Color.White,
                    style = MaterialTheme.typography.bodyLarge,
                )
            } else {
                faces.forEach { face -> DieFace(face, dieSize) }
            }
        }
    }
}

/** Your dice, face-up. */
@Composable
private fun DiceFaceRow(faces: List<Int>, handDieCap: Dp = 96.dp) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val dieSize = feltHandDieSize(maxWidth, faces.size, handDieCap)
        Row(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            faces.forEach { face -> DieFace(face, dieSize) }
        }
    }
}

/**
 * Five-across reference die size on the felt: five dice across the felt's
 * inner width with 8dp gaps, capped so tablets don't blow up (the
 * Yahtzee/Farkle pattern). Hand rows size count-aware via
 * [feltHandDieSize]; this size only caps the face picker (below), so the
 * picker keeps its six-across formula unchanged.
 */
private fun feltDieSize(innerWidth: Dp): Dp = ((innerWidth - 32.dp) / 5).coerceIn(36.dp, 72.dp)

/**
 * Count-aware hand-die size: the actual dice in the row share the felt's
 * inner width with 8dp gaps, so a full five-dice row fills the width
 * (~65dp at 355dp inner) and shorter rows grow toward the 96dp cap
 * instead of leaving the felt half-empty. [cap] is the felt-height
 * budget from LiarsDiceTable (96dp on tall felts, less on short ones).
 */
private fun feltHandDieSize(innerWidth: Dp, count: Int, cap: Dp = 96.dp): Dp {
    val n = count.coerceAtLeast(1)
    return ((innerWidth - 8.dp * (n - 1)) / n).coerceIn(36.dp, cap)
}

/** Picker chip size: six across the felt's inner width with 8dp gaps (five
 *  gaps), capped at the hand-die size so wide screens don't blow up. No
 *  minimum above the fit size, so all six faces always fit without scroll. */
private fun feltPickerDieSize(innerWidth: Dp): Dp = ((innerWidth - 40.dp) / 6).coerceIn(0.dp, feltDieSize(innerWidth))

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

/** One face-up die (the shared vector [DiceFace]). */
@Composable
private fun DieFace(face: Int, dieSize: Dp) {
    val dieDescription = stringResource(R.string.liarsdice_die_showing, face.coerceIn(1, 6))
    Box(
        Modifier
            .size(dieSize)
            .settlePop(face.coerceIn(1, 6))
            .clearAndSetSemantics {
                contentDescription = dieDescription
            },
        contentAlignment = Alignment.Center,
    ) {
        DiceFace(face, Modifier.size(dieSize))
    }
}

/** A face-down die back (the masked opponent dice in VsAi). */
@Composable
private fun DiceBack(dieSize: Dp, description: String? = null) {
    val faceDownDescription = description ?: stringResource(R.string.liarsdice_face_down_die)
    Surface(
        modifier = Modifier
            .size(dieSize)
            .settlePop(0)
            .clearAndSetSemantics { contentDescription = faceDownDescription },
        shape = RoundedCornerShape(8.dp),
        color = DieBackBlue,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.55f)),
        shadowElevation = 2.dp,
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(4.dp)
                .border(1.5.dp, Color.White.copy(alpha = 0.75f), RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center,
        ) {
            BackPattern(
                modifier = Modifier.fillMaxSize(),
                cornerRadius = 8.dp,
            )
        }
    }
}

/** A white pill badge on the felt showing a dice count. */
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
private fun LiarsDiceStatus(status: String) {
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
private fun liarsDiceCaption(setup: GameSetup): String = when (setup.mode) {
    PlayMode.VS_AI -> stringResource(R.string.common_caption_vs_ai, liarsDiceDifficultyLabel(setup.difficulty))
    PlayMode.ONLINE -> stringResource(R.string.common_caption_online_two_players)
    PlayMode.SOLO -> stringResource(R.string.mode_solo)
    else -> stringResource(R.string.common_caption_offline_pass_and_play)
}

@Composable
private fun liarsDiceDifficultyLabel(difficulty: Difficulty): String = when (difficulty) {
    Difficulty.EASY -> stringResource(R.string.difficulty_easy)
    Difficulty.MEDIUM -> stringResource(R.string.difficulty_medium)
    Difficulty.HARD -> stringResource(R.string.difficulty_hard)
}
