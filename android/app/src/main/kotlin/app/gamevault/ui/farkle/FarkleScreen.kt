package app.gamevault.ui.farkle

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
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
import app.gamevault.ui.components.LocalTactileFeedback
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

/** Move codes (the FFI contract): 0 = Roll, 1 = Bank, 100 + mask = Keep. */
private const val MOVE_ROLL = 0
private const val MOVE_BANK = 1
private const val MOVE_KEEP_BASE = 100

/** Board phases (the FFI contract). */
private const val PHASE_ROLL = 0
private const val PHASE_KEEP = 1
private const val PHASE_ROLL_OR_BANK = 2

/** Last board seen, used only to announce a Farkle (turn passed, scores unchanged). */
private data class PrevBoard(val toMove: Int, val scores: List<Int>, val seatName: String)

/**
 * Farkle screen — five dice for a race to 1000.
 *
 * The dice row is the centrepiece: tap dice to build a keep selection
 * during the keep phase (selected dice lift above the others), then
 * confirm with Keep. Dice set aside by earlier keeps this turn shrink and dim in
 * place. Roll/Bank appear in the roll-or-bank phase, scores show banked
 * totals toward 1000, and the turn total sits under the dice. Renders
 * both the local [FarkleViewModel] and an online VM through [TurnGameViewModel];
 * move codes are Roll 0, Bank 1 and Keep 100 + selection mask.
 */
@Composable
fun FarkleScreen(vm: TurnGameViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val scores by vm.scores.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    val gameSfx = LocalGameSfx.current
    LaunchedEffect(vm) { vm.feedback.collect { feedback.play(it, view) } }
    val tactile = LocalTactileFeedback.current

    val board = snapshot.board as? BoardView.Farkle
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    val over = snapshot.result != null
    val humanTurn = !snapshot.aiToMove && !over
    val phase = board.phase.toInt()
    val turnTotal = board.turnTotal.toInt()
    val toMove = snapshot.toMove.toInt()
    val seatName = snapshot.seats.getOrNull(toMove)?.name ?: stringResource(R.string.common_player)
    val diceFaces = List(5) { board.dice.getOrElse(it) { 0.toByte() }.toInt() }
    val keptDice = List(5) { board.kept.getOrElse(it) { false } }
    // The plaques show Farkle banked scores (progress to 1000), taken
    // straight from the board; the VM's scores flow is the fallback.
    val boardScores = board.scores.map { it.toInt() }
    val displayScores = if (boardScores.size == snapshot.seats.size) boardScores else scores

    // Keep-selection mask over the five die positions. Local UI state
    // only: it resets on every new revision and is sent as the Keep
    // move code (100 + mask) when the player confirms.
    var selectedMask by remember { mutableIntStateOf(0) }
    val selectedCount = selectedMask.countOneBits()

    // A Farkle clears the dice and passes the turn with scores unchanged,
    // which is otherwise indistinguishable from a fresh turn start.
    // Detect that transition (seat flipped, scores same; a bank always
    // changes the score) so the status line can call it out.
    var prevBoard by remember { mutableStateOf<PrevBoard?>(null) }
    var farkleNotice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(snapshot.revision) {
        selectedMask = 0
        val prev = prevBoard
        val farkled = prev != null && !over && prev.toMove != toMove && prev.scores == boardScores
        if (farkled) {
            farkleNotice = prev.seatName
        } else if (phase != PHASE_ROLL) {
            farkleNotice = null
        }
        prevBoard = PrevBoard(toMove, boardScores, seatName)
    }

    val canSelect = humanTurn && phase == PHASE_KEEP
    val keepCode = (MOVE_KEEP_BASE + selectedMask).toUInt()
    val canRoll = humanTurn && phase != PHASE_KEEP && MOVE_ROLL.toUInt() in snapshot.legalMoves
    val canKeep = canSelect && selectedMask != 0 && keepCode in snapshot.legalMoves
    val canBank =
        humanTurn && phase == PHASE_ROLL_OR_BANK && turnTotal > 0 &&
            MOVE_BANK.toUInt() in snapshot.legalMoves
    // A non-empty selection the core does not offer as a legal keep does
    // not form a scoring subset.
    val invalidSelection = canSelect && selectedMask != 0 && keepCode !in snapshot.legalMoves

    val status = when {
        over -> finishedStatusText(snapshot, setup.mode == PlayMode.VS_AI, setup.humanSeat)
            .ifBlank { stringResource(R.string.common_game_over) }

        snapshot.aiToMove -> ""

        farkleNotice != null && phase == PHASE_ROLL -> stringResource(R.string.farkle_status_notice_to_roll, stringResource(R.string.farkle_notice_loses_turn, farkleNotice.orEmpty()), seatName)

        invalidSelection -> stringResource(R.string.farkle_status_doesnt_score)

        canSelect -> stringResource(R.string.farkle_status_to_keep, seatName)

        humanTurn && phase == PHASE_ROLL_OR_BANK -> stringResource(R.string.farkle_status_kept, seatName, turnTotal)

        else -> stringResource(R.string.farkle_status_to_roll, seatName)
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
    val stage: @Composable (Modifier) -> Unit = { stageModifier ->
        FarkleStage(
            diceFaces = diceFaces,
            keptDice = keptDice,
            phase = phase,
            turnTotal = turnTotal,
            revision = snapshot.revision,
            selectedMask = selectedMask,
            selectedCount = selectedCount,
            selectEnabled = canSelect,
            canRoll = canRoll,
            canKeep = canKeep,
            canBank = canBank,
            invalidSelection = invalidSelection,
            onToggleDie = { i ->
                selectedMask = selectedMask xor (1 shl i)
                tactile.select()
            },
            onRoll = { gameSfx?.play(GameSfx.DiceRoll); vm.play(MOVE_ROLL) },
            onKeep = { vm.play(MOVE_KEEP_BASE + selectedMask) },
            onBank = { vm.play(MOVE_BANK) },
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
                    farkleCaption(setup),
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
                        // Phones (portrait): scores, status, dice + actions, dock.
                        Column(
                            Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                        ) {
                            FarklePlaques(snapshot, setup, displayScores, turnTotal, stacked = false)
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
                                FarklePlaques(snapshot, setup, displayScores, turnTotal, stacked = true)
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
                                    FarklePlaques(snapshot, setup, displayScores, turnTotal, stacked = false)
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

/** Centre stage: the five dice, the turn total and the phase's actions. */
@Composable
private fun FarkleStage(
    diceFaces: List<Int>,
    keptDice: List<Boolean>,
    phase: Int,
    turnTotal: Int,
    revision: ULong,
    selectedMask: Int,
    selectedCount: Int,
    selectEnabled: Boolean,
    canRoll: Boolean,
    canKeep: Boolean,
    canBank: Boolean,
    invalidSelection: Boolean,
    onToggleDie: (Int) -> Unit,
    onRoll: () -> Unit,
    onKeep: () -> Unit,
    onBank: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = LocalReduceMotion.current
    val hop = remember { Animatable(1f) }
    LaunchedEffect(revision) {
        if (!reduceMotion) {
            hop.snapTo(0.94f)
            hop.animateTo(1f, VaultMotion.piece())
        }
    }
    Column(
        modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
    ) {
        // Equal weight spacers keep the dice cluster optically centred
        // above the phase actions, anchored at the bottom of the stage.
        Spacer(Modifier.weight(1f))
        Box(
            Modifier.graphicsLayer {
                val scale = hop.value
                scaleX = scale
                scaleY = scale
            },
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                // Five dice across the stage width, capped for tablets.
                val dieSize = ((maxWidth - 32.dp) / 5).coerceIn(40.dp, 72.dp)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    diceFaces.indices.forEach { i ->
                        val face = diceFaces.getOrElse(i) { 0 }
                        val kept = keptDice.getOrElse(i) { false }
                        FarkleDie(
                            face = face,
                            kept = kept,
                            selected = selectedMask and (1 shl i) != 0,
                            canSelect = selectEnabled && !kept && face in 1..6,
                            size = if (kept) dieSize * 0.72f else dieSize,
                            onClick = { onToggleDie(i) },
                        )
                    }
                }
            }
        }
        if (invalidSelection) {
            Text(
                stringResource(R.string.farkle_status_doesnt_score),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                stringResource(R.string.farkle_turn_total_label),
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
        when (phase) {
            PHASE_KEEP -> VaultButton(
                onClick = onKeep,
                enabled = canKeep,
                modifier = Modifier.fillMaxWidth().widthIn(max = 480.dp).heightIn(min = 56.dp),
            ) {
                Text(
                    if (selectedCount > 0) stringResource(R.string.farkle_keep_selected_count, selectedCount) else stringResource(R.string.farkle_keep_selected),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            PHASE_ROLL_OR_BANK -> Row(
                Modifier.fillMaxWidth().widthIn(max = 480.dp),
                horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m),
            ) {
                VaultButton(
                    onClick = onRoll,
                    enabled = canRoll,
                    modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                ) {
                    Text(stringResource(R.string.farkle_roll), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                }
                VaultTonalButton(
                    onClick = onBank,
                    enabled = canBank,
                    modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                ) {
                    Text(
                        if (turnTotal > 0) stringResource(R.string.farkle_bank_count, turnTotal) else stringResource(R.string.farkle_bank),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            else -> VaultButton(
                onClick = onRoll,
                enabled = canRoll,
                modifier = Modifier.fillMaxWidth().widthIn(max = 480.dp).heightIn(min = 56.dp),
            ) {
                Text(stringResource(R.string.farkle_roll), style = MaterialTheme.typography.titleMedium, maxLines = 1)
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

/**
 * One die. Selected dice lift above the others (no border); kept dice
 * render smaller and dimmed (a placeholder when the board clears a kept
 * die's face to 0). Before the turn's first roll a dimmed 6 shows.
 */
@Composable
private fun FarkleDie(
    face: Int,
    kept: Boolean,
    selected: Boolean,
    canSelect: Boolean,
    size: Dp,
    onClick: () -> Unit,
) {
    val reduceMotion = LocalReduceMotion.current
    val lift by animateFloatAsState(
        targetValue = if (selected && !reduceMotion) 1f else 0f,
        animationSpec = tween(Tokens.Motion.quickMs),
        label = "farkleDieLift",
    )
    val liftPx = with(LocalDensity.current) { (-10).dp.toPx() } * lift
    val description = when {
        face in 1..6 && kept -> stringResource(R.string.farkle_a11y_die_kept, face)
        face in 1..6 && selected -> stringResource(R.string.farkle_a11y_die_selected, face)
        face in 1..6 -> stringResource(R.string.farkle_a11y_die_showing, face)
        kept -> stringResource(R.string.farkle_a11y_die_set_aside)
        else -> stringResource(R.string.farkle_a11y_die_not_rolled)
    }
    val dieState = when {
        kept -> stringResource(R.string.farkle_a11y_kept)
        selected -> stringResource(R.string.common_selected)
        else -> stringResource(R.string.common_not_selected)
    }
    Box(
        Modifier
            .size(size)
            .settlePop(face, fromScale = 0.88f)
            .graphicsLayer {
                translationY = liftPx
                alpha = if (kept) 0.45f else 1f
            }
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = canSelect, role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = description
                stateDescription = dieState
            },
        contentAlignment = Alignment.Center,
    ) {
        when {
            face in 1..6 -> DiceFace(face, Modifier.size(size))

            kept -> Box(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "–",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            else -> DiceFace(6, Modifier.graphicsLayer { alpha = 0.38f }.size(size))
        }
    }
}

/**
 * Player score cards: banked score toward 1000 on the shared [Plaque],
 * the live turn total in the active player's detail line, and a beating
 * marigold underline under the active card.
 */
@Composable
private fun FarklePlaques(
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
                active && turnTotal > 0 -> stringResource(R.string.farkle_plaque_turn_total, turnTotal)
                isAi -> farkleDifficultyLabel(setup.difficulty)
                active -> stringResource(R.string.common_a11y_to_move)
                else -> setup.seatLabels.getOrNull(seat) ?: stringResource(R.string.default_local_name, seat + 1)
            },
            token = {
                FarkleSeatToken(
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
private fun FarkleSeatToken(label: String, seat: Int) {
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

/** The status line in a pill, announced politely to assistive tech. */
@Composable
private fun FarkleStatus(status: String) {
    if (status.isBlank()) return
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large) {
        Text(
            status,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s)
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

@Composable
private fun farkleCaption(setup: GameSetup): String = when (setup.mode) {
    PlayMode.VS_AI -> stringResource(R.string.farkle_caption_vs_ai, farkleDifficultyLabel(setup.difficulty))
    PlayMode.ONLINE -> stringResource(R.string.farkle_caption_online)
    else -> stringResource(R.string.farkle_caption_offline)
}

@Composable
private fun farkleDifficultyLabel(difficulty: Difficulty): String = when (difficulty) {
    Difficulty.EASY -> stringResource(R.string.difficulty_easy)
    Difficulty.MEDIUM -> stringResource(R.string.difficulty_medium)
    Difficulty.HARD -> stringResource(R.string.difficulty_hard)
}
