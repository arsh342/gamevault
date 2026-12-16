package app.gamevault.ui.dicepoker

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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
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
import app.gamevault.feedback.GameSfx
import app.gamevault.feedback.LocalGameSfx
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

/** Move codes (the FFI contract): RollAgain = keep mask 0–31, Stand = 100, NextRound = 101. */
private const val MOVE_STAND = 100
private const val MOVE_NEXT_ROUND = 101

/** Board phases (the FFI contract): 0 = rolling, 1 = showdown. */
private const val PHASE_ROLLING = 0
private const val PHASE_SHOWDOWN = 1

/** Felt-green table surface and die-back colours (as Liar's Dice). */
private val FeltGreen = Color(0xFF1E6B4A)
private val FeltDarkText = Color(0xFF173F2C)
private val DieBackBlue = Color(0xFF24457E)

/** Hand category names, in rank order (copied from the core consts). */
@Composable
private fun categoryName(categories: List<Int>, seat: Int): String = stringResource(
    when (categories.getOrElse(seat) { 0 }.coerceIn(0, 7)) {
        0 -> R.string.dicepoker_category_high_card
        1 -> R.string.dicepoker_category_pair
        2 -> R.string.dicepoker_category_two_pair
        3 -> R.string.dicepoker_category_three_of_a_kind
        4 -> R.string.dicepoker_category_straight
        5 -> R.string.dicepoker_category_full_house
        6 -> R.string.dicepoker_category_four_of_a_kind
        else -> R.string.dicepoker_category_five_of_a_kind
    },
)

/**
 * Dice Poker screen: a felt-green table with the opponent's dice at the
 * top, the round/showdown centre, and your dice and controls at the
 * bottom. First seat to 10 round wins takes the game (see the plaques).
 *
 * The board carries both hands; they are never rendered the same way
 * twice:
 *
 * - VsAi: the opponent's dice are masked as face-down backs while the
 *   phase is rolling — its faces are in the view but never drawn — and
 *   are revealed at showdown. Your dice are the tappable row at the
 *   bottom; tapping toggles a local keep set (lift + "Kept") sent as the
 *   RollAgain keep mask.
 * - Local pass-and-play: both hands are face-up on this one device; the
 *   bottom dice and controls always belong to the seat to move, so
 *   passing the device hands the turn over.
 *
 * Dice pop-settle when a face changes (a roll, a showdown reveal) and
 * kept dice lift; Reduce Motion snaps both to their final state.
 */
@Composable
fun DicePokerScreen(vm: TurnGameViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val scores by vm.scores.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    val gameSfx = LocalGameSfx.current
    LaunchedEffect(vm) { vm.feedback.collect { feedback.play(it, view) } }
    val tactile = LocalTactileFeedback.current

    val board = snapshot.board as? BoardView.DicePoker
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
    val categories = board.categories.map { it.toInt() }
    val phase = board.phase.toInt()
    val showdown = phase == PHASE_SHOWDOWN
    val rollsUsed = board.rollsUsed.toInt()
    val roundNumber = board.roundNumber.toInt()
    val lastWinner = board.lastWinner.toInt()
    // VsAi: the opponent's hand stays masked until the showdown reveals it.
    val opponentHidden = isVsAi && !showdown

    @Composable
    fun seatLabel(seat: Int): String {
        val name = snapshot.seats.getOrNull(seat)?.name ?: stringResource(R.string.default_local_name, seat + 1)
        return when {
            !isVsAi -> name
            seat == setup.humanSeat -> stringResource(R.string.default_player_name)
            else -> stringResource(R.string.ai_name)
        }
    }

    val humanTurn = !over && !snapshot.aiToMove && toMoveSeat == mySeat

    // Local keep set for the next RollAgain (bit i keeps die i). It only
    // ever holds dice from the current roll: any new snapshot — my own
    // roll landing, the turn passing, a new round — clears it.
    var keepMask by remember { mutableIntStateOf(0) }
    LaunchedEffect(snapshot.revision, mySeat, toMoveSeat) { keepMask = 0 }

    val canToggleMyDice = humanTurn && phase == PHASE_ROLLING
    val canRoll = canToggleMyDice && rollsUsed < 3 && keepMask.toUInt() in snapshot.legalMoves
    val canStand = humanTurn && phase == PHASE_ROLLING &&
        MOVE_STAND.toUInt() in snapshot.legalMoves
    val canNextRound = humanTurn && showdown &&
        MOVE_NEXT_ROUND.toUInt() in snapshot.legalMoves

    val bannerText: String? = if (!showdown) {
        null
    } else if (lastWinner == 2) {
        stringResource(R.string.dicepoker_status_round_drawn, categoryName(categories, 0), categoryName(categories, 1))
    } else if (lastWinner in 0..1) {
        if (isVsAi && lastWinner == setup.humanSeat) {
            stringResource(R.string.dicepoker_status_you_win_round, categoryName(categories, lastWinner))
        } else {
            stringResource(R.string.dicepoker_status_seat_wins_round, seatLabel(lastWinner), categoryName(categories, lastWinner))
        }
    } else {
        null
    }

    val toMoveLabel = seatLabel(toMoveSeat)
    val status = when {
        over -> finishedStatusText(snapshot, isVsAi, setup.humanSeat).ifBlank { stringResource(R.string.common_game_over) }

        bannerText != null -> bannerText

        snapshot.aiToMove -> ""

        phase == PHASE_ROLLING && rollsUsed < 3 ->
            if (isVsAi) stringResource(R.string.dicepoker_status_your_turn_roll, rollsUsed)
            else stringResource(R.string.dicepoker_status_seat_to_roll, toMoveLabel, rollsUsed)

        phase == PHASE_ROLLING ->
            if (isVsAi) stringResource(R.string.dicepoker_status_your_turn_last_roll)
            else stringResource(R.string.dicepoker_status_seat_to_stand, toMoveLabel)

        else -> stringResource(R.string.dicepoker_status_round, roundNumber)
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
        DicePokerTable(
            opponentFaces = opponentHand,
            opponentHidden = opponentHidden,
            opponentBadge = if (opponentHidden) {
                stringResource(R.string.dicepoker_caption_hidden_hand, seatLabel(opponentSeat))
            } else {
                stringResource(R.string.dicepoker_caption_seat_category, seatLabel(opponentSeat), categoryName(categories, opponentSeat))
            },
            myFaces = myHand,
            myBadge = stringResource(R.string.dicepoker_caption_seat_category, seatLabel(mySeat), categoryName(categories, mySeat)),
            roundNumber = roundNumber,
            bannerText = bannerText,
            rollsUsed = rollsUsed,
            keepMask = keepMask,
            canToggleMyDice = canToggleMyDice,
            canRoll = canRoll,
            canStand = canStand,
            canNextRound = canNextRound,
            onToggleDie = { die ->
                keepMask = keepMask xor (1 shl die)
                tactile.select()
            },
            onRoll = { gameSfx?.play(GameSfx.DiceRoll); vm.play(keepMask) },
            onStand = { vm.play(MOVE_STAND) },
            onNextRound = { vm.play(MOVE_NEXT_ROUND) },
            modifier = tableModifier,
        )
    }
    val wide600 = LocalConfiguration.current.screenWidthDp >= 600
    val dock: @Composable () -> Unit = {
        ActionDock(snapshot.canUndo, snapshot.moveCount > 0u, vm::undo, vm::restart, onNewSetup)
    }
    // One device, both hands visible: say so in local pass-and-play.
    val localNote: @Composable () -> Unit = {
        if (!isVsAi && !over) {
            Text(
                stringResource(R.string.dicepoker_hint_pass_device),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    // Local pass-and-play cover: when the rolling seat changes to the other
    // human seat (Stand passing the turn), hide the table until that player
    // taps ready, so the player who just finished cannot peek at the next
    // player's dice. Entering the showdown never covers (both hands are
    // revealed publicly there); starting a new round's rolling phase with a
    // different seat does. Vs-AI and solo/online games never cover
    // (all-human local seats only).
    val isLocalHumanGame = setup.mode == PlayMode.LOCAL &&
        snapshot.seats.size >= 2 &&
        snapshot.seats.all { it.controller is Controller.Human }
    var coveredSeat by remember { mutableStateOf<Int?>(null) }
    var lastSeat by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(toMoveSeat) {
        val previousSeat = lastSeat
        lastSeat = toMoveSeat
        if (previousSeat != null && previousSeat != toMoveSeat && isLocalHumanGame && !over &&
            phase == PHASE_ROLLING
        ) {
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
                    dicePokerCaption(setup),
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
                            if (!wide600) dock()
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

/**
 * The felt table: opponent at the top, the round number or showdown
 * banner (with Next round) in the centre, and your tappable dice with
 * Roll/Stand at the bottom.
 */
@Composable
private fun DicePokerTable(
    opponentFaces: List<Int>,
    opponentHidden: Boolean,
    opponentBadge: String,
    myFaces: List<Int>,
    myBadge: String,
    roundNumber: Int,
    bannerText: String?,
    rollsUsed: Int,
    keepMask: Int,
    canToggleMyDice: Boolean,
    canRoll: Boolean,
    canStand: Boolean,
    canNextRound: Boolean,
    onToggleDie: (Int) -> Unit,
    onRoll: () -> Unit,
    onStand: () -> Unit,
    onNextRound: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(28.dp),
        color = FeltGreen,
        border = BorderStroke(1.dp, FeltDarkText.copy(alpha = 0.45f)),
        shadowElevation = 4.dp,
    ) {
        Column(
            Modifier.fillMaxSize().padding(Tokens.Space.l),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
            ) {
                // In VsAi while rolling this hand is masked: backs, and
                // the faces in the view are never drawn. At showdown (and
                // always in local pass-and-play) both hands are face-up.
                TableBadge(opponentBadge)
                OpponentDiceRow(faces = opponentFaces, hidden = opponentHidden)
            }
            Spacer(Modifier.weight(1f))
            val centreDesc = bannerText ?: stringResource(R.string.dicepoker_a11y_round_roll, roundNumber, rollsUsed)
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                modifier = Modifier.semantics {
                    contentDescription = centreDesc
                },
            ) {
                Text(
                    stringResource(R.string.dicepoker_caption_round_first_to, roundNumber),
                    color = Color.White.copy(alpha = 0.75f),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    textAlign = TextAlign.Center,
                )
                if (bannerText != null) {
                    Text(
                        bannerText,
                        color = Color.White,
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                        textAlign = TextAlign.Center,
                        maxLines = 3,
                    )
                    val nextRoundText = stringResource(R.string.dicepoker_action_next_round)
                    VaultButton(
                        onClick = onNextRound,
                        enabled = canNextRound,
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 480.dp)
                            .heightIn(min = 56.dp)
                            .semantics { contentDescription = nextRoundText },
                    ) {
                        Text(nextRoundText, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    }
                } else {
                    Text(
                        stringResource(R.string.dicepoker_caption_roll_of, rollsUsed),
                        color = Color.White,
                        style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
            ) {
                TableBadge(myBadge)
                OwnDiceRow(
                    faces = myFaces,
                    keepMask = keepMask,
                    canToggle = canToggleMyDice,
                    onToggleDie = onToggleDie,
                )
            }
            if (bannerText == null) {
                Row(
                    Modifier.fillMaxWidth().widthIn(max = 480.dp),
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                ) {
                    val rollAgainDesc = stringResource(R.string.dicepoker_a11y_roll_again, keepMask.countOneBits())
                    val standHandDesc = stringResource(R.string.dicepoker_a11y_stand_hand)
                    VaultButton(
                        onClick = onRoll,
                        enabled = canRoll,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 56.dp)
                            .semantics {
                                contentDescription = rollAgainDesc
                            },
                    ) {
                        Text(stringResource(R.string.dicepoker_action_roll), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    }
                    VaultTonalButton(
                        onClick = onStand,
                        enabled = canStand,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 56.dp)
                            .semantics { contentDescription = standHandDesc },
                    ) {
                        Text(stringResource(R.string.dicepoker_action_stand), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    }
                }
            }
        }
    }
}

/**
 * The opponent's dice: face-down backs in VsAi while rolling — the
 * faces are deliberately never rendered — or face-up dice at showdown
 * and in local pass-and-play.
 */
@Composable
private fun OpponentDiceRow(faces: List<Int>, hidden: Boolean) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val dieSize = dicePokerDieSize(maxWidth)
        Row(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (hidden) {
                // Always five dice a side in Dice Poker.
                repeat(if (faces.isEmpty()) 5 else faces.size) { DiceBack(dieSize) }
            } else if (faces.isEmpty()) {
                Text(
                    stringResource(R.string.dicepoker_caption_no_dice),
                    color = Color.White,
                    style = MaterialTheme.typography.bodyLarge,
                )
            } else {
                faces.forEach { face ->
                    DieFace(face, stringResource(R.string.dicepoker_a11y_opponent_die, face.coerceIn(1, 6)), dieSize)
                }
            }
        }
    }
}

/** Your dice, face-up and tappable while it is your rolling turn. */
@Composable
private fun OwnDiceRow(
    faces: List<Int>,
    keepMask: Int,
    canToggle: Boolean,
    onToggleDie: (Int) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val dieSize = dicePokerDieSize(maxWidth)
        Row(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (faces.isEmpty()) {
                Text(
                    stringResource(R.string.dicepoker_caption_no_dice),
                    color = Color.White,
                    style = MaterialTheme.typography.bodyLarge,
                )
            } else {
                faces.forEachIndexed { index, face ->
                    DicePokerDie(
                        dieIndex = index,
                        face = face,
                        kept = keepMask and (1 shl index) != 0,
                        canToggle = canToggle,
                        dieSize = dieSize,
                        onClick = { onToggleDie(index) },
                    )
                }
            }
        }
    }
}

/** Both dice rows share one size (the Farkle pattern): five across the
 *  felt's inner width with 8dp gaps, capped so tablets don't blow up. */
private fun dicePokerDieSize(innerWidth: Dp): Dp = ((innerWidth - 32.dp) / 5).coerceIn(40.dp, 72.dp)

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

/**
 * One of your dice (the FarkleDie/YahtzeeDie pattern): a kept die lifts
 * above the others (no border). Taps toggle the local keep set and
 * are only enabled during your own rolling turn.
 */
@Composable
private fun DicePokerDie(
    dieIndex: Int,
    face: Int,
    kept: Boolean,
    canToggle: Boolean,
    dieSize: Dp,
    onClick: () -> Unit,
) {
    val reduceMotion = LocalReduceMotion.current
    val lift by animateFloatAsState(
        targetValue = if (kept && !reduceMotion) 1f else 0f,
        animationSpec = tween(Tokens.Motion.quickMs),
        label = "dicePokerDieLift",
    )
    val liftPx = with(LocalDensity.current) { (-10).dp.toPx() } * lift
    val shownFace = face.coerceIn(1, 6)
    val dieDesc = stringResource(
        if (kept) R.string.dicepoker_a11y_die_kept else R.string.dicepoker_a11y_die_not_kept,
        dieIndex + 1,
        shownFace,
    )
    val keptStateDesc = stringResource(R.string.dicepoker_a11y_kept)
    val notKeptStateDesc = stringResource(R.string.dicepoker_a11y_not_kept)
    Box(
        Modifier
            .size(dieSize)
            .settlePop(shownFace, fromScale = 0.85f)
            .graphicsLayer { translationY = liftPx }
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = canToggle, role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = dieDesc
                stateDescription = if (kept) keptStateDesc else notKeptStateDesc
            },
        contentAlignment = Alignment.Center,
    ) {
        DiceFace(shownFace, Modifier.size(dieSize))
    }
}

/** One face-up die (the shared vector [DiceFace]), non-interactive. */
@Composable
private fun DieFace(face: Int, description: String, dieSize: Dp) {
    Box(
        Modifier
            .size(dieSize)
            .settlePop(face.coerceIn(1, 6), fromScale = 0.85f)
            .clearAndSetSemantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        DiceFace(face, Modifier.size(dieSize))
    }
}

/** A face-down die back (the masked opponent dice in VsAi). */
@Composable
private fun DiceBack(dieSize: Dp) {
    val hiddenDesc = stringResource(R.string.dicepoker_a11y_opponent_die_hidden)
    Surface(
        modifier = Modifier
            .size(dieSize)
            .settlePop(0, fromScale = 0.85f)
            .clearAndSetSemantics { contentDescription = hiddenDesc },
        shape = RoundedCornerShape(12.dp),
        color = DieBackBlue,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.55f)),
        shadowElevation = 2.dp,
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(5.dp)
                .border(1.5.dp, Color.White.copy(alpha = 0.75f), RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            BackPattern(
                modifier = Modifier.fillMaxSize(),
                cornerRadius = 8.dp,
            )
        }
    }
}

/** A white pill badge on the felt showing a hand/category line. */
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
private fun DicePokerStatus(status: String) {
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
private fun dicePokerCaption(setup: GameSetup): String = when (setup.mode) {
    PlayMode.VS_AI -> stringResource(R.string.common_caption_vs_ai, dicePokerDifficultyLabel(setup.difficulty))
    PlayMode.ONLINE -> stringResource(R.string.common_caption_online_two_players)
    PlayMode.SOLO -> stringResource(R.string.mode_solo)
    else -> stringResource(R.string.common_caption_offline_pass_and_play)
}

@Composable
private fun dicePokerDifficultyLabel(difficulty: Difficulty): String = when (difficulty) {
    Difficulty.EASY -> stringResource(R.string.difficulty_easy)
    Difficulty.MEDIUM -> stringResource(R.string.difficulty_medium)
    Difficulty.HARD -> stringResource(R.string.difficulty_hard)
}
