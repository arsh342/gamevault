package app.gamevault.ui.pig

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.Controller
import app.gamevault.core.Difficulty
import app.gamevault.core.GameSnapshot
import app.gamevault.core.PlayMode
import app.gamevault.core.PlayerResult
import app.gamevault.feedback.Feedback
import app.gamevault.feedback.GameSfx
import app.gamevault.feedback.LocalGameSfx
import app.gamevault.ui.GameSetup
import app.gamevault.ui.TurnGameViewModel
import app.gamevault.ui.components.ActionDock
import app.gamevault.ui.components.DiceFace
import app.gamevault.ui.components.GameTopBar
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.PaperBurst
import app.gamevault.ui.components.Plaque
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

/** Move codes (the FFI contract): 0 = Roll, 1 = Hold. */
private const val MOVE_ROLL = 0
private const val MOVE_HOLD = 1

/**
 * Pig screen — die-first layout for a race to 100.
 *
 * The current die face is the centrepiece (face 6 dimmed while nothing has
 * been rolled this turn), with the turn total under it and the Roll/Hold
 * actions beneath. Player cards show banked scores toward 100 and, for the
 * seat to move, the live turn total with a beating marigold underline.
 * Renders both the local [PigViewModel] and an online VM through
 * [TurnGameViewModel]; Roll/Hold are ordinary play codes 0/1.
 */
@Composable
fun PigScreen(vm: TurnGameViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val scores by vm.scores.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    val gameSfx = LocalGameSfx.current
    LaunchedEffect(vm) { vm.feedback.collect { feedback.play(it, view) } }

    val board = snapshot.board as? BoardView.Pig
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    val over = snapshot.result != null
    val humanTurn = !snapshot.aiToMove && !over
    val dice = board.dice.toInt()
    val turnTotal = board.turnTotal.toInt()
    // The plaques show Pig banked scores (progress to 100), taken straight
    // from the board; the VM's scores flow is the fallback if they diverge.
    val boardScores = board.scores.map { it.toInt() }
    val displayScores = if (boardScores.size == snapshot.seats.size) boardScores else scores
    val canRoll = humanTurn && MOVE_ROLL.toUInt() in snapshot.legalMoves
    val canHold = humanTurn && turnTotal > 0 && MOVE_HOLD.toUInt() in snapshot.legalMoves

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
    val stage: @Composable (Modifier) -> Unit = { stageModifier ->
        PigStage(
            dice = dice,
            turnTotal = turnTotal,
            revision = snapshot.revision,
            canRoll = canRoll,
            canHold = canHold,
            showBust = !over && dice == 1 && turnTotal == 0,
            onRoll = { gameSfx?.play(GameSfx.DiceRoll); vm.play(MOVE_ROLL) },
            onHold = { vm.play(MOVE_HOLD) },
            modifier = stageModifier,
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
                    pigCaption(setup),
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
                        // Phones (portrait): scores, status, die + actions, dock.
                        Column(
                            Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                        ) {
                            PigPlaques(snapshot, setup, displayScores, turnTotal, stacked = false)
                            Box(
                                Modifier.weight(1f).fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                stage(Modifier.widthIn(max = 480.dp))
                            }
                            if (!wide600) dock()
                        }
                    } else if (!wide600) {
                        // Foldables / tablets / short windows: stage left,
                        // scores + status + dock in the side column.
                        Row(
                            Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xl),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier.weight(1f).fillMaxHeight(),
                                contentAlignment = Alignment.Center,
                            ) {
                                stage(Modifier.widthIn(max = 420.dp))
                            }
                            Column(
                                Modifier.widthIn(max = 360.dp).fillMaxHeight(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(
                                    Tokens.Space.m,
                                    Alignment.CenterVertically,
                                ),
                            ) {
                                PigPlaques(snapshot, setup, displayScores, turnTotal, stacked = true)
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
                                    PigPlaques(snapshot, setup, displayScores, turnTotal, stacked = false)
                                }
                            }
                            Box(
                                Modifier.weight(1f).fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                stage(Modifier.widthIn(max = minOf(this@BoxWithConstraints.maxWidth * 0.66f, 640.dp)))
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
            titleOverride = finishedStatusText(
                snapshot,
                setup.mode == PlayMode.VS_AI,
                setup.humanSeat,
            ).ifBlank { null },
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

/** Centre stage: the die, the bust call-out, the turn total and Roll/Hold. */
@Composable
private fun PigStage(
    dice: Int,
    turnTotal: Int,
    revision: ULong,
    canRoll: Boolean,
    canHold: Boolean,
    showBust: Boolean,
    onRoll: () -> Unit,
    onHold: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        // Die fills 80% of the stage width, capped at half its height, so
        // it grows on tall phones and shrinks on short ones; the weighted
        // spacers absorb whatever height is left.
        val dieSize = minOf(maxWidth * 0.8f, maxHeight * 0.5f)
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
        ) {
            // Equal weight spacers keep the die cluster optically centred
            // above Roll/Hold, anchored at the bottom of the stage.
            Spacer(Modifier.weight(1f))
            PigDie(dice = dice, canRoll = canRoll, revision = revision, dieSize = dieSize)
            if (showBust) {
                Text(
                    stringResource(R.string.pig_bust),
                    modifier = Modifier.settlePop("bust"),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    stringResource(R.string.pig_turn_total_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    turnTotal.toString(),
                    modifier = Modifier.settlePop(turnTotal),
                    style = MaterialTheme.typography.headlineLarge
                        .copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Spacer(Modifier.weight(1f))
            Row(
                Modifier.fillMaxWidth().widthIn(max = 480.dp),
                horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m),
            ) {
                VaultButton(
                    onClick = onRoll,
                    enabled = canRoll,
                    modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                ) {
                    Text(
                        stringResource(R.string.pig_roll),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                    )
                }
                VaultTonalButton(
                    onClick = onHold,
                    enabled = canHold,
                    modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                ) {
                    Text(
                        if (turnTotal > 0) {
                            stringResource(R.string.pig_hold_amount, turnTotal)
                        } else {
                            stringResource(R.string.pig_hold)
                        },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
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

/** The current die face. Shows face 6 dimmed before the turn's first roll;
 *  beats while a Roll is available and hops whenever the revision changes. */
@Composable
private fun PigDie(dice: Int, canRoll: Boolean, revision: ULong, dieSize: Dp) {
    val reduceMotion = LocalReduceMotion.current
    val pulse by rememberInfiniteTransition(label = "pigDiePulse").animateFloat(
        initialValue = 1f,
        targetValue = 1.07f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
        label = "pigDiePulse",
    )
    val hop = remember { Animatable(1f) }
    LaunchedEffect(revision) {
        if (!reduceMotion) {
            hop.snapTo(0.88f)
            hop.animateTo(1f, VaultMotion.piece())
        }
    }
    val hopScale = hop.value
    val pulseScale = if (canRoll && !reduceMotion) pulse else 1f
    val face = if (dice in 1..6) dice else 6
    val dieDesc = if (dice in 1..6) {
        stringResource(R.string.pig_a11y_die_showing, dice)
    } else {
        stringResource(R.string.pig_a11y_die_not_rolled)
    }
    Box(
        Modifier
            .size(dieSize)
            .graphicsLayer {
                val scale = pulseScale * hopScale
                scaleX = scale
                scaleY = scale
                alpha = if (dice == 0) 0.38f else 1f
            }
            .semantics {
                contentDescription =
                    dieDesc
                liveRegion = LiveRegionMode.Polite
            },
    ) {
        DiceFace(face, Modifier.size(dieSize))
    }
}

/**
 * Player score cards: banked score toward 100 on the shared [Plaque], the
 * live turn total in the active player's detail line, and a beating
 * marigold underline under the active card.
 */
@Composable
private fun PigPlaques(
    snapshot: GameSnapshot,
    setup: GameSetup,
    scores: List<Int>,
    turnTotal: Int,
    stacked: Boolean,
) {
    val over = snapshot.result != null
    val content: @Composable (Int, Modifier) -> Unit = { seat, modifier ->
        val player = snapshot.seats.getOrNull(seat)
        val isAi = player?.controller is Controller.Ai
        val active = !over && snapshot.toMove.toInt() == seat
        Plaque(
            name = player?.name.orEmpty(),
            detail = when {
                active && turnTotal > 0 ->
                    stringResource(R.string.pig_detail_turn_total, turnTotal)

                isAi -> pigDifficultyLabel(setup.difficulty)

                active -> stringResource(R.string.common_a11y_to_move)

                else -> setup.seatLabels.getOrNull(seat)
                    ?: stringResource(R.string.pig_player_number, seat + 1)
            },
            token = {
                PigSeatToken(
                    label = player?.name?.firstOrNull()?.uppercase() ?: "${seat + 1}",
                    seat = seat,
                )
            },
            score = scores.getOrElse(seat) { 0 },
            active = active,
            thinking = active && isAi,
            stateLabel = if (active) stringResource(R.string.common_a11y_to_move) else null,
            modifier = modifier,
        )
    }
    if (stacked) {
        Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
            snapshot.seats.indices.forEach { content(it, Modifier.fillMaxWidth()) }
        }
    } else {
        // Equal heights, so a detail that wraps at large text grows both cards.
        Row(
            Modifier.height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s),
        ) {
            snapshot.seats.indices.forEach { content(it, Modifier.weight(1f).fillMaxHeight()) }
        }
    }
}

@Composable
private fun PigSeatToken(label: String, seat: Int) {
    val color = VaultTheme.colors.seat(seat)
    Box(
        Modifier.size(28.dp).clip(CircleShape).background(color),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label.take(1),
            style = MaterialTheme.typography.labelLarge,
            color = if (color.luminance() > 0.45f) Color(0xFF1C1A16) else Color.White,
        )
    }
}

@Composable
private fun pigCaption(setup: GameSetup): String = when (setup.mode) {
    PlayMode.VS_AI -> stringResource(R.string.common_caption_vs_ai, pigDifficultyLabel(setup.difficulty))
    PlayMode.ONLINE -> stringResource(R.string.mode_online)
    else -> stringResource(R.string.common_offline)
}

@Composable
private fun pigDifficultyLabel(difficulty: Difficulty): String = stringResource(
    when (difficulty) {
        Difficulty.EASY -> R.string.difficulty_easy
        Difficulty.MEDIUM -> R.string.difficulty_medium
        Difficulty.HARD -> R.string.difficulty_hard
    },
)
