package app.gamevault.ui.yahtzee

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.res.pluralStringResource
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
import app.gamevault.feedback.Feedback
import app.gamevault.feedback.GameSfx
import app.gamevault.feedback.LocalGameSfx
import app.gamevault.ui.components.ActionDock
import app.gamevault.ui.components.DiceFace
import app.gamevault.ui.components.GameBoardSurface
import app.gamevault.ui.components.GameTopBar
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.PaperBurst
import app.gamevault.ui.components.Plaques
import app.gamevault.ui.components.ResultLine
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.VaultButton
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme
import kotlinx.coroutines.delay

/**
 * Move codes (the FFI contract): 0 = Roll, 10 + die index = ToggleKeep,
 * 100 + category = Score that category.
 */
private const val MOVE_ROLL = 0
private const val MOVE_TOGGLE_KEEP_BASE = 10
private const val MOVE_SCORE_BASE = 100

/** Scorecard category names, in board order (upper 0–5, then lower 6–12). */
private val CATEGORY_RES = listOf(
    R.string.yahtzee_cat_ones, R.string.yahtzee_cat_twos, R.string.yahtzee_cat_threes,
    R.string.yahtzee_cat_fours, R.string.yahtzee_cat_fives, R.string.yahtzee_cat_sixes,
    R.string.yahtzee_cat_three_of_a_kind, R.string.yahtzee_cat_four_of_a_kind, R.string.yahtzee_cat_full_house,
    R.string.yahtzee_cat_small_straight, R.string.yahtzee_cat_large_straight, R.string.yahtzee_cat_yahtzee, R.string.yahtzee_cat_chance,
)

/**
 * Yahtzee screen — solo scorecard chase.
 *
 * Five dice are the stage: tap a die to keep it for the next roll (kept
 * dice lift above the others). The Roll button shows the rolls left this turn;
 * on tall wide windows it docks below the scorecard as the primary footer,
 * elsewhere (portrait, short-wide) it sits under the dice. The
 * 13-row scorecard scores the current dice into the tapped
 * category. Which rows and dice are tappable comes only from the snapshot's
 * legal moves — this screen never computes what a category would score;
 * open rows just read "open" (shown as "—").
 */
@Composable
fun YahtzeeScreen(vm: YahtzeeViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val scores by vm.scores.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val bestScore by vm.bestScore.collectAsStateWithLifecycle()
    val newBestScore by vm.newBestScore.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    val gameSfx = LocalGameSfx.current
    LaunchedEffect(vm) { vm.feedback.collect { feedback.play(it, view) } }

    val board = snapshot.board as? BoardView.Yahtzee
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    val over = snapshot.result != null
    val humanTurn = !snapshot.aiToMove && !over
    val diceFaces = List(5) { board.dice.getOrElse(it) { 0.toByte() }.toInt() }
    val keptDice = List(5) { board.kept.getOrElse(it) { false } }
    val rollsLeft = board.rollsLeft.toInt()
    val categoryScores = List(CATEGORY_RES.size) { board.scores.getOrElse(it) { (-1).toShort() }.toInt() }
    val total = board.total.toInt()
    // The plaque shows the live total from the board; the VM's scores flow
    // mirrors it and is the fallback if they ever diverge.
    val displayScores = if (scores.size == snapshot.seats.size) scores else listOf(total)

    val hasRolled = diceFaces.any { it in 1..6 }
    val allKept = hasRolled && keptDice.all { it }
    val canRoll = humanTurn && MOVE_ROLL.toUInt() in snapshot.legalMoves
    val canToggle: (Int) -> Boolean = { i ->
        humanTurn && (MOVE_TOGGLE_KEEP_BASE + i).toUInt() in snapshot.legalMoves
    }
    val canScore: (Int) -> Boolean = { category ->
        humanTurn && (MOVE_SCORE_BASE + category).toUInt() in snapshot.legalMoves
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
    val rollLabel = if (over) stringResource(R.string.common_game_over) else rollsLeftLabel(rollsLeft)
    val stage: @Composable (Modifier) -> Unit = { stageModifier ->
        YahtzeeStage(
            diceFaces = diceFaces,
            keptDice = keptDice,
            revision = snapshot.revision,
            canToggle = canToggle,
            onToggleDie = { i -> vm.play(MOVE_TOGGLE_KEEP_BASE + i) },
            modifier = stageModifier,
        )
    }
    val rollButton: @Composable (Modifier) -> Unit = { rollModifier ->
        YahtzeeRollButton(
            rollLabel = rollLabel,
            canRoll = canRoll,
            onRoll = { gameSfx?.play(GameSfx.DiceRoll); vm.play(MOVE_ROLL) },
            modifier = rollModifier,
        )
    }
    val wide600 = LocalConfiguration.current.screenWidthDp >= 600
    val scorecard: @Composable (Modifier) -> Unit = { scorecardModifier ->
        YahtzeeScorecard(
            categoryScores = categoryScores,
            total = total,
            twoColumn = wide600,
            canScore = canScore,
            onScore = { category -> vm.play(MOVE_SCORE_BASE + category) },
            modifier = scorecardModifier,
        )
    }
    val dock: @Composable () -> Unit = {
        ActionDock(snapshot.canUndo, snapshot.moveCount > 0u, vm::undo, vm::restart, onNewSetup)
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                GameTopBar(
                    localizedGameName(setup.gameId, setup.gameName),
                    stringResource(R.string.yahtzee_caption_solo),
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
                        // Phones (portrait): total, status, dice + Roll,
                        // the scrollable scorecard, then the dock.
                        Column(
                            Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                        ) {
                            Plaques(snapshot, setup, displayScores, stacked = false)
                            stage(Modifier.widthIn(max = 480.dp))
                            scorecard(
                                Modifier.weight(1f).fillMaxWidth().widthIn(max = 520.dp),
                            )
                            rollButton(Modifier.fillMaxWidth().widthIn(max = 480.dp))
                        }
                    } else if (!wide600) {
                        // Foldables / tablets / short windows: stage left,
                        // total + status + scorecard + dock on the right.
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
                                Modifier.widthIn(max = 380.dp).fillMaxHeight(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                            ) {
                                Plaques(snapshot, setup, displayScores, stacked = true)
                                scorecard(Modifier.weight(1f).fillMaxWidth())
                                rollButton(Modifier.fillMaxWidth().widthIn(max = 380.dp))
                            }
                        }
                    } else {
                        // Keep the primary action below the scorecard on every
                        // size; the score rows scroll inside their weighted area.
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
                                    Plaques(snapshot, setup, displayScores, stacked = false)
                                }
                            }
                            stage(Modifier.widthIn(max = minOf(this@BoxWithConstraints.maxWidth * 0.66f, 640.dp)))
                            scorecard(
                                Modifier.weight(1f).fillMaxWidth().widthIn(max = 640.dp),
                            )
                            rollButton(Modifier.fillMaxWidth().widthIn(min = 260.dp, max = 640.dp))
                        }
                    }
                }
            }

            if (showResult && newBestScore && !reduceMotion) {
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
        // Solo 13-turn total chase (the core reports Won whatever the
        // total): Score/Best only, never a win title.
        ResultSheet(
            gameId = setup.gameId,
            status = ResultStatus.GAME_OVER,
            titleOverride = if (newBestScore) stringResource(R.string.common_new_best_score) else stringResource(R.string.common_score_value, total),
            line = resultLine ?: ResultLine.Record(R.string.result_score_best, total, bestScore),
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
 * Dice stage. The Roll action is kept below the scorecard on every layout.
 */
@Composable
private fun YahtzeeStage(
    diceFaces: List<Int>,
    keptDice: List<Boolean>,
    revision: ULong,
    canToggle: (Int) -> Boolean,
    onToggleDie: (Int) -> Unit,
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
        modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
    ) {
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
                        YahtzeeDie(
                            face = diceFaces.getOrElse(i) { 0 },
                            kept = keptDice.getOrElse(i) { false },
                            canToggle = canToggle(i),
                            size = dieSize,
                            onClick = { onToggleDie(i) },
                        )
                    }
                }
            }
        }
    }
}

/**
 * The Roll action below the scorecard in every layout, with its rolls-left
 * label and enabled state ([canRoll]).
 */
@Composable
private fun YahtzeeRollButton(
    rollLabel: String,
    canRoll: Boolean,
    onRoll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    VaultButton(
        onClick = onRoll,
        enabled = canRoll,
        modifier = modifier.heightIn(min = 56.dp),
    ) {
        Text(
            rollLabel,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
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
 * One die. A kept die lifts above the others (no border; it stays on
 * the table — it is scoring dice being held back, not set aside). Before
 * the turn's first roll a dimmed 6 shows.
 */
@Composable
private fun YahtzeeDie(
    face: Int,
    kept: Boolean,
    canToggle: Boolean,
    size: Dp,
    onClick: () -> Unit,
) {
    val reduceMotion = LocalReduceMotion.current
    val lift by animateFloatAsState(
        targetValue = if (kept && !reduceMotion) 1f else 0f,
        animationSpec = tween(Tokens.Motion.quickMs),
        label = "yahtzeeDieLift",
    )
    val liftPx = with(LocalDensity.current) { (-10).dp.toPx() } * lift
    val description = when {
        face in 1..6 && kept -> stringResource(R.string.yahtzee_a11y_die_showing_kept, face)
        face in 1..6 -> stringResource(R.string.yahtzee_a11y_die_showing_not_kept, face)
        else -> stringResource(R.string.yahtzee_a11y_die_not_rolled)
    }
    val dieState = when {
        kept -> stringResource(R.string.yahtzee_a11y_kept)
        face in 1..6 -> stringResource(R.string.yahtzee_a11y_not_kept)
        else -> stringResource(R.string.yahtzee_a11y_not_rolled_yet)
    }
    Box(
        Modifier
            .size(size)
            .settlePop(face, fromScale = 0.88f)
            .graphicsLayer { translationY = liftPx }
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = canToggle, role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = description
                stateDescription = dieState
            },
        contentAlignment = Alignment.Center,
    ) {
        if (face in 1..6) {
            DiceFace(face, Modifier.size(size))
        } else {
            DiceFace(6, Modifier.graphicsLayer { alpha = 0.38f }.size(size))
        }
    }
}

/**
 * The 13-row scorecard. Scored rows show their points; open rows show "—".
 * A row is tappable (and highlighted) exactly when scoring that category is
 * a legal move — the points a row would score are never computed here.
 *
 * On wide windows ([twoColumn]) the upper (0–5) and lower (6–12) sections
 * sit side by side and the total spans both as a footer below them, so the
 * card fits its slot without scrolling; the columns keep their own scroll
 * on short heights. Narrow windows keep the stacked single column.
 */
@Composable
private fun YahtzeeScorecard(
    categoryScores: List<Int>,
    total: Int,
    canScore: (Int) -> Boolean,
    onScore: (Int) -> Unit,
    twoColumn: Boolean = false,
    modifier: Modifier = Modifier,
) {
    GameBoardSurface(modifier) {
        if (twoColumn) {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = Tokens.Space.s, vertical = Tokens.Space.s),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                ) {
                    Column(
                        Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        YahtzeeSectionLabel(stringResource(R.string.yahtzee_upper_section))
                        for (category in 0..5) {
                            YahtzeeCategoryRow(
                                name = stringResource(CATEGORY_RES[category]),
                                value = categoryScores.getOrElse(category) { -1 },
                                canScore = canScore(category),
                                onClick = { onScore(category) },
                            )
                        }
                    }
                    Column(
                        Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        YahtzeeSectionLabel(stringResource(R.string.yahtzee_lower_section))
                        for (category in 6..12) {
                            YahtzeeCategoryRow(
                                name = stringResource(CATEGORY_RES[category]),
                                value = categoryScores.getOrElse(category) { -1 },
                                canScore = canScore(category),
                                onClick = { onScore(category) },
                            )
                        }
                    }
                }
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier.padding(vertical = Tokens.Space.s),
                )
                YahtzeeTotalRow(total)
            }
        } else {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = Tokens.Space.s, vertical = Tokens.Space.s),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                YahtzeeSectionLabel(stringResource(R.string.yahtzee_upper_section))
                for (category in 0..5) {
                    YahtzeeCategoryRow(
                        name = stringResource(CATEGORY_RES[category]),
                        value = categoryScores.getOrElse(category) { -1 },
                        canScore = canScore(category),
                        onClick = { onScore(category) },
                    )
                }
                YahtzeeSectionLabel(stringResource(R.string.yahtzee_lower_section))
                for (category in 6..12) {
                    YahtzeeCategoryRow(
                        name = stringResource(CATEGORY_RES[category]),
                        value = categoryScores.getOrElse(category) { -1 },
                        canScore = canScore(category),
                        onClick = { onScore(category) },
                    )
                }
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier.padding(vertical = Tokens.Space.s),
                )
                YahtzeeTotalRow(total)
            }
        }
    }
}

/** The full-width total row, shared by the stacked and two-column cards. */
@Composable
private fun YahtzeeTotalRow(total: Int) {
    val totalDescription = pluralStringResource(R.plurals.yahtzee_total_points, total, total)
    Row(
        Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                contentDescription = totalDescription
            }
            .padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.yahtzee_total_label),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Text(
            total.toString(),
            style = MaterialTheme.typography.titleLarge
                .copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun YahtzeeSectionLabel(text: String) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(
            start = Tokens.Space.m,
            top = Tokens.Space.s,
            bottom = Tokens.Space.s,
        ),
    )
}

@Composable
private fun YahtzeeCategoryRow(
    name: String,
    value: Int,
    canScore: Boolean,
    onClick: () -> Unit,
) {
    val open = value < 0
    val rowDescription = when {
        open && canScore -> stringResource(R.string.yahtzee_a11y_cat_open_score, name)
        open -> stringResource(R.string.yahtzee_a11y_cat_open, name)
        else -> pluralStringResource(R.plurals.yahtzee_cat_points, value, name, value)
    }
    val rowState = if (open) stringResource(R.string.yahtzee_a11y_open) else stringResource(R.string.yahtzee_a11y_scored, value)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (canScore) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                } else {
                    Color.Transparent
                },
            )
            .clickable(enabled = canScore, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = rowDescription
                stateDescription = rowState
            }
            .padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            name,
            style = MaterialTheme.typography.titleSmall,
            color = when {
                canScore -> MaterialTheme.colorScheme.onSurface
                open -> MaterialTheme.colorScheme.onSurfaceVariant
                else -> MaterialTheme.colorScheme.onSurface
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            if (open) "—" else value.toString(),
            style = MaterialTheme.typography.titleMedium
                .copy(fontFeatureSettings = "tnum"),
            color = when {
                canScore -> MaterialTheme.colorScheme.onSurface
                open -> MaterialTheme.colorScheme.onSurfaceVariant
                else -> MaterialTheme.colorScheme.onSurface
            },
        )
    }
}

@Composable
private fun rollsLeftLabel(rollsLeft: Int): String = stringResource(R.string.yahtzee_roll_button, pluralStringResource(R.plurals.yahtzee_rolls_left, rollsLeft, rollsLeft))
