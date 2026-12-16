package app.gamevault.ui.backgammon

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.PlayMode
import app.gamevault.core.PlayerResult
import app.gamevault.feedback.Feedback
import app.gamevault.feedback.GameSfx
import app.gamevault.feedback.LocalGameSfx
import app.gamevault.ui.TurnGameViewModel
import app.gamevault.ui.components.DiceFace
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.LocalTactileFeedback
import app.gamevault.ui.components.ResultLine
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.TurnGameLayout
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.WideFooterPlacement
import app.gamevault.ui.components.finishedStatusText
import app.gamevault.ui.components.resultLineText
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme
import kotlinx.coroutines.delay

/** Move code for rolling the dice at the start of a turn. */
private const val MOVE_ROLL = 0

/** `from` value for a checker entering from the bar (move-code contract). */
private const val BAR_FROM = 24

/** `to` value for a checker borne off (move-code contract). */
private const val OFF_TO = 24

/** Tap targets in this screen: points are 0..23, the bar is 24, and the
 *  borne-off trays are 25 (seat 0) and 26 (seat 1). */
private const val TAP_BAR = 24
private const val TAP_OFF_SEAT0 = 25
private const val TAP_OFF_SEAT1 = 26

/** Board columns: 6 points, the bar, 6 points, the borne-off tray. */
private const val BOARD_COLUMNS = 14

private const val MAX_DRAWN_CHECKERS = 5

// Display order (the same continuous track the core moves along):
// top row left-to-right is 12..17 then 18..23; the bottom row is
// 11..6 then 5..0, so seat 1 travels 0 -> 23 around the board and
// seat 0 travels 23 -> 0, bearing off at the bottom-right tray.
private val TOP_LEFT_POINTS = listOf(12, 13, 14, 15, 16, 17)
private val TOP_RIGHT_POINTS = listOf(18, 19, 20, 21, 22, 23)
private val BOTTOM_LEFT_POINTS = listOf(11, 10, 9, 8, 7, 6)
private val BOTTOM_RIGHT_POINTS = listOf(5, 4, 3, 2, 1, 0)

@Composable
fun BackgammonScreen(
    vm: TurnGameViewModel,
    feedback: Feedback,
    onClose: () -> Unit,
    onNewSetup: () -> Unit,
) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val scores by vm.scores.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val setup = vm.setup
    val over = snapshot.result != null
    val humanTurn = !snapshot.aiToMove && !over

    val view = LocalView.current
    val gameSfx = LocalGameSfx.current
    val tactile = LocalTactileFeedback.current
    LaunchedEffect(vm) {
        vm.feedback.collect { feedback.play(it, view) }
    }

    // The result sheet rises a moment after the last move lands.
    var showResult by remember { mutableStateOf(false) }
    LaunchedEffect(over, snapshot.revision) {
        if (over) {
            delay(Tokens.Motion.resultDelayMs.toLong())
            showResult = true
        } else {
            showResult = false
        }
    }

    // The selected source checker (point 0..23 or TAP_BAR), reset whenever
    // the board changes (after every played move, roll, undo, ...).
    var selectedFrom by remember(snapshot.revision) { mutableStateOf<Int?>(null) }
    val selected = selectedFrom

    val board = snapshot.board as? BoardView.Backgammon
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    // FFI contract: points are signed counts (seat 0 positive, seat 1
    // negative); bar and borneOff are per-seat counts; dice are the
    // remaining dice values; lastMove is a move code.
    val legalCodes = snapshot.legalMoves.map { it.toInt() }
    val checkerMoves = legalCodes
        .filter { it != MOVE_ROLL }
        .map { code -> ((code / 32) - 1) to ((code % 32) - 1) }
    val movableSources = checkerMoves.map { it.first }.toSet()
    val destinations = selected?.let { sel ->
        checkerMoves.filter { it.first == sel }.map { it.second }.toSet()
    } ?: emptySet()
    val diceValues = board.dice.map { it.toInt() }
    val rollPending = MOVE_ROLL in legalCodes
    val toMoveSeat = snapshot.toMove.toInt()
    val seatName = snapshot.seats.getOrNull(toMoveSeat)?.name ?: stringResource(R.string.common_player)
    val seatNames = snapshot.seats.map { it.name }
    val lastMoveCode = board.lastMove?.toInt()

    val onTapTarget: (Int) -> Unit = { target ->
        if (humanTurn) {
            val traySeat = when (target) {
                TAP_OFF_SEAT0 -> 0
                TAP_OFF_SEAT1 -> 1
                else -> -1
            }
            val isOff = traySeat >= 0
            val destination = if (isOff) OFF_TO else target
            val currentSelection = selectedFrom
            if (currentSelection != null) {
                if (isOff && traySeat != toMoveSeat) {
                    // the opponent's tray is not a bear-off destination
                    tactile.reject()
                } else {
                    val code = ((currentSelection + 1) * 32) + (destination + 1)
                    when {
                        // A played checker move takes the VM's Move cue.
                        code in legalCodes -> {
                            vm.play(code)
                            selectedFrom = null
                        }

                        // (De)selection is screen-local state: one tick.
                        target == currentSelection -> {
                            selectedFrom = null
                            tactile.select()
                        }

                        !isOff && target in movableSources -> {
                            selectedFrom = target
                            tactile.select()
                        }

                        // Own tray tapped with no bear-off available:
                        // keep the selection, buzz Reject.
                        isOff -> tactile.reject()

                        // A tap that is neither this checker's legal
                        // destination nor another movable source clears
                        // the selection and buzzes Reject.
                        else -> {
                            selectedFrom = null
                            tactile.reject()
                        }
                    }
                }
            } else if (!isOff && target in movableSources) {
                selectedFrom = target
                tactile.select()
            } else {
                // Nothing here can move (wrong point, empty bar/tray,
                // or a point tapped before rolling): illegal attempt.
                tactile.reject()
            }
        }
    }

    val statusText = when {
        over -> finishedStatusText(snapshot, setup.mode == PlayMode.VS_AI, setup.humanSeat)

        snapshot.aiToMove -> stringResource(R.string.status_ai_thinking, stringResource(R.string.ai_name))

        selected == TAP_BAR -> stringResource(R.string.backgammon_status_bar_selected)

        selected != null -> stringResource(R.string.backgammon_status_point_selected, selected + 1)

        // diceValues are the *remaining* dice: phrasing this as "rolled X"
        // would re-announce a wrong, shorter roll after each checker spent.
        diceValues.isNotEmpty() ->
            stringResource(
                R.string.backgammon_status_dice_left,
                seatName,
                diceValues.joinToString(", "),
            )

        else -> ""
    }

    TurnGameLayout(
        snapshot = snapshot,
        setup = setup,
        scores = scores,
        status = statusText,
        boardAspectRatio = BOARD_COLUMNS / 11.5f,
        // Wide: dice sit in a reserved row below the board, never over
        // the centre divider. Reserve = DiceHeader height (56dp die + 8dp
        // bottom padding); TurnGameLayout's spacingReserve accounts the
        // 8dp board/footer gap separately. No wide header (empty slot),
        // so wideShowHeader = false keeps that count to the one real gap.
        wideShowHeader = false,
        wideFooterPlacement = WideFooterPlacement.BELOW_BOARD,
        wideFooterReserve = 64.dp,
        onClose = onClose,
        onUndo = vm::undo,
        onRestart = vm::restart,
        onNewSetup = onNewSetup,
        footer = {
            DiceHeader(
                dice = diceValues,
                rollPending = rollPending,
                canRoll = humanTurn && rollPending,
                status = statusText,
                onRoll = { gameSfx?.play(GameSfx.DiceRoll); vm.play(MOVE_ROLL) },
            )
        },
    ) { modifier ->
        // Board geometry is absolute (Canvas points + tap overlay): force LTR so they stay aligned in RTL locales.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            BackgammonBoard(
                points = board.points,
                barCounts = board.bar.toList(),
                borneOff = board.borneOff.toList(),
                selectedFrom = selected,
                movableSources = movableSources,
                destinations = destinations,
                lastMoveCode = lastMoveCode,
                toMoveSeat = toMoveSeat,
                humanTurn = humanTurn,
                seatNames = seatNames,
                onTap = onTapTarget,
                modifier = modifier,
            )
        }
    }

    if (showResult) {
        val marginRes = when (backgammonWinKind(snapshot)) {
            BackgammonWinKind.GAMMON -> R.string.backgammon_result_gammon
            BackgammonWinKind.BACKGAMMON -> R.string.backgammon_result_backgammon
            BackgammonWinKind.SINGLE -> null
        }
        val baseLineText = resultLineText(resultLine)
        val sheetLine = when {
            marginRes == null -> resultLine

            baseLineText.isBlank() -> ResultLine.Record(marginRes)

            else -> ResultLine.Record(
                R.string.backgammon_result_with_type,
                baseLineText,
                stringResource(marginRes),
            )
        }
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
            line = sheetLine,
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

/** The dice to roll at the start of a turn (tap either die, Ludo-style,
 *  pulsing while the roll is legal), then the remaining dice as
 *  non-tappable indicators while they are spent. The only dice UI. */
@Composable
private fun DiceHeader(
    dice: List<Int>,
    rollPending: Boolean,
    canRoll: Boolean,
    status: String,
    onRoll: () -> Unit,
) {
    // Ludo precedent: keep showing the last rolled faces while the next
    // roll is due (two sixes before the first roll of the game).
    var lastFaces by remember { mutableStateOf(listOf(6, 6)) }
    LaunchedEffect(dice) {
        if (dice.isNotEmpty()) lastFaces = dice
    }
    val pulse by rememberInfiniteTransition(label = "dicePulse").animateFloat(
        initialValue = 1f,
        targetValue = 1.07f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
        label = "dicePulse",
    )
    val diceShowingDesc = stringResource(
        R.string.backgammon_a11y_dice_showing_moves,
        dice.joinToString(", "),
        dice.size,
    )
    val rollDiceDesc = stringResource(R.string.backgammon_a11y_roll_dice)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(bottom = Tokens.Space.s)) {
        val dieSize = minOf(56.dp, (maxWidth - Tokens.Space.s) / 2f)
        // Doubles can leave up to four dice to spend; keep all four compact.
        val remainingDieSize = if (dice.size > 2) minOf(44.dp, dieSize) else dieSize
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (dice.isNotEmpty()) {
                Row(
                    Modifier
                        .settlePop(dice)
                        .semantics {
                            contentDescription = diceShowingDesc
                        },
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xs),
                ) {
                    dice.forEach { face ->
                        DiceFace(face, Modifier.size(remainingDieSize))
                    }
                }
            } else if (rollPending) {
                val placeholderFaces = List(2) { index -> lastFaces.getOrElse(index) { 6 } }
                val placeholderDesc = stringResource(
                    R.string.backgammon_a11y_dice_showing_status,
                    placeholderFaces.joinToString(", "),
                    status,
                )
                Row(
                    Modifier
                        .graphicsLayer {
                            val sc = if (canRoll) pulse else 1f
                            scaleX = sc
                            scaleY = sc
                        }
                        .clickable(
                            enabled = canRoll,
                            indication = null,
                            interactionSource = remember { MutableInteractionSource() },
                        ) { onRoll() }
                        .semantics(mergeDescendants = true) {
                            role = Role.Button
                            contentDescription =
                                if (canRoll) {
                                    rollDiceDesc
                                } else {
                                    placeholderDesc
                                }
                            liveRegion = LiveRegionMode.Polite
                        },
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                ) {
                    placeholderFaces.forEach { face ->
                        DiceFace(face, Modifier.size(dieSize))
                    }
                }
            }
        }
    }
}

/** The board: one [Canvas] for points, bar, trays and checkers, with a
 *  transparent tap/semantics grid laid exactly over it. */
@Composable
private fun BackgammonBoard(
    points: List<Byte>,
    barCounts: List<Byte>,
    borneOff: List<Byte>,
    selectedFrom: Int?,
    movableSources: Set<Int>,
    destinations: Set<Int>,
    lastMoveCode: Int?,
    toMoveSeat: Int,
    humanTurn: Boolean,
    seatNames: List<String>,
    onTap: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val seatColors = listOf(VaultTheme.colors.seat(0), VaultTheme.colors.seat(1))
    val selectedStroke = VaultTheme.colors.brand
    val lastFrom = lastMoveCode?.takeIf { it > MOVE_ROLL }?.let { (it / 32) - 1 }
    val lastTo = lastMoveCode?.takeIf { it > MOVE_ROLL }?.let { (it % 32) - 1 }
    // Bounded Canvas pops: the checkers that just landed pop-settle, and
    // a newly selected source pulses once (on top of its sustained
    // selected stroke). Both snap with Reduce Motion.
    val reduceMotion = LocalReduceMotion.current
    val lastPop = remember { Animatable(1f) }
    var prevLastTo by remember { mutableStateOf(lastTo) }
    LaunchedEffect(lastTo) {
        val was = prevLastTo
        prevLastTo = lastTo
        if (lastTo != null && was != lastTo && !reduceMotion) {
            lastPop.snapTo(0.7f)
            lastPop.animateTo(1f, VaultMotion.piece())
        } else {
            lastPop.snapTo(1f)
        }
    }
    val selPop = remember { Animatable(1f) }
    LaunchedEffect(selectedFrom) {
        if (selectedFrom != null && !reduceMotion) {
            selPop.snapTo(1.09f)
            selPop.animateTo(1f, tween(Tokens.Motion.quickMs))
        } else {
            selPop.snapTo(1f)
        }
    }

    @Composable
    fun seatName(seat: Int): String = seatNames.getOrElse(seat) { stringResource(R.string.default_local_name, seat + 1) }

    @Composable
    fun pointLabel(point: Int): String {
        val value = points.getOrElse(point) { 0.toByte() }.toInt()
        val count = if (value < 0) -value else value
        val base = if (count == 0) {
            stringResource(R.string.backgammon_a11y_point_empty, point + 1)
        } else {
            val owner = seatName(if (value > 0) 0 else 1)
            stringResource(
                R.string.backgammon_a11y_point_occupied,
                point + 1,
                pluralStringResource(R.plurals.backgammon_checker, count, count),
                owner,
            )
        }
        return base + buildString {
            if (point == selectedFrom) append(stringResource(R.string.common_selected_suffix))
            if (point in destinations) {
                append(stringResource(R.string.backgammon_a11y_suffix_can_move_here))
            } else if (selectedFrom == null && point in movableSources) {
                append(stringResource(R.string.backgammon_a11y_suffix_can_move))
            }
            if (point == lastFrom || point == lastTo) append(stringResource(R.string.backgammon_a11y_suffix_last_move))
        }
    }

    @Composable
    fun barLabel(seat: Int): String {
        val count = barCounts.getOrNull(seat)?.toInt() ?: 0
        val base = if (count == 0) {
            stringResource(R.string.backgammon_a11y_bar_empty, seatName(seat))
        } else {
            stringResource(
                R.string.backgammon_a11y_bar_count,
                pluralStringResource(R.plurals.backgammon_checker, count, count),
                seatName(seat),
            )
        }
        return base + buildString {
            if (selectedFrom == TAP_BAR && seat == toMoveSeat) {
                append(stringResource(R.string.common_selected_suffix))
            } else if (
                selectedFrom == null && TAP_BAR in movableSources && seat == toMoveSeat
            ) {
                append(stringResource(R.string.backgammon_a11y_suffix_can_move))
            }
        }
    }

    @Composable
    fun offLabel(seat: Int): String {
        val count = borneOff.getOrNull(seat)?.toInt() ?: 0
        val base = stringResource(R.string.backgammon_a11y_off_tray, count, seatName(seat))
        return base + if (OFF_TO in destinations && seat == toMoveSeat) stringResource(R.string.backgammon_a11y_suffix_bear_off) else ""
    }

    fun pointCount(point: Int): Int {
        val value = points.getOrElse(point) { 0.toByte() }.toInt()
        return if (value < 0) -value else value
    }

    Box(modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            drawBackgammonBoard(
                points = points,
                barCounts = barCounts,
                borneOff = borneOff,
                movableSources = movableSources,
                destinations = destinations,
                selectedFrom = selectedFrom,
                lastFrom = lastFrom,
                lastTo = lastTo,
                lastPop = lastPop.value,
                selPop = selPop.value,
                toMoveSeat = toMoveSeat,
                seatColors = seatColors,
                boardFill = scheme.surfaceContainerLow,
                barFill = scheme.surfaceContainerHighest,
                trayFill = scheme.surfaceContainerHighest,
                dividerFill = scheme.surfaceContainerHighest,
                pointFillA = scheme.primaryContainer,
                pointFillB = scheme.tertiaryContainer,
                accent = scheme.primary,
                selectedStroke = selectedStroke,
                movableStroke = scheme.primary.copy(alpha = 0.75f),
                lastStroke = scheme.onSurfaceVariant.copy(alpha = 0.8f),
                checkerOutline = scheme.onSurface.copy(alpha = 0.55f),
            )
        }
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.weight(1f).fillMaxWidth()) {
                TOP_LEFT_POINTS.forEach { point ->
                    PointCell(
                        label = pointLabel(point),
                        point = point,
                        isTop = true,
                        count = pointCount(point),
                        humanTurn = humanTurn,
                        onTap = { onTap(point) },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
                BarCell(
                    label = barLabel(1),
                    isTop = true,
                    count = barCounts.getOrNull(1)?.toInt() ?: 0,
                    humanTurn = humanTurn,
                    onTap = { onTap(TAP_BAR) },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
                TOP_RIGHT_POINTS.forEach { point ->
                    PointCell(
                        label = pointLabel(point),
                        point = point,
                        isTop = true,
                        count = pointCount(point),
                        humanTurn = humanTurn,
                        onTap = { onTap(point) },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
                OffCell(
                    label = offLabel(1),
                    isTop = true,
                    count = borneOff.getOrNull(1)?.toInt() ?: 0,
                    humanTurn = humanTurn,
                    onTap = { onTap(TAP_OFF_SEAT1) },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
            Box(Modifier.weight(0.15f).fillMaxWidth())
            Row(Modifier.weight(1f).fillMaxWidth()) {
                BOTTOM_LEFT_POINTS.forEach { point ->
                    PointCell(
                        label = pointLabel(point),
                        point = point,
                        isTop = false,
                        count = pointCount(point),
                        humanTurn = humanTurn,
                        onTap = { onTap(point) },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
                BarCell(
                    label = barLabel(0),
                    isTop = false,
                    count = barCounts.getOrNull(0)?.toInt() ?: 0,
                    humanTurn = humanTurn,
                    onTap = { onTap(TAP_BAR) },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
                BOTTOM_RIGHT_POINTS.forEach { point ->
                    PointCell(
                        label = pointLabel(point),
                        point = point,
                        isTop = false,
                        count = pointCount(point),
                        humanTurn = humanTurn,
                        onTap = { onTap(point) },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
                OffCell(
                    label = offLabel(0),
                    isTop = false,
                    count = borneOff.getOrNull(0)?.toInt() ?: 0,
                    humanTurn = humanTurn,
                    onTap = { onTap(TAP_OFF_SEAT0) },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
        }
    }
}

@Composable
private fun PointCell(
    label: String,
    point: Int,
    isTop: Boolean,
    count: Int,
    humanTurn: Boolean,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .semantics(mergeDescendants = true) { contentDescription = label }
            .clickable(enabled = humanTurn, role = Role.Button, onClick = onTap),
        contentAlignment = if (isTop) Alignment.BottomCenter else Alignment.TopCenter,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                "${point + 1}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
            )
            if (count > MAX_DRAWN_CHECKERS) {
                Text(
                    "×$count",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun BarCell(
    label: String,
    isTop: Boolean,
    count: Int,
    humanTurn: Boolean,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .semantics(mergeDescendants = true) { contentDescription = label }
            .clickable(enabled = humanTurn, role = Role.Button, onClick = onTap),
        contentAlignment = if (isTop) Alignment.BottomCenter else Alignment.TopCenter,
    ) {
        Text(
            if (count > 0) "×$count" else stringResource(R.string.backgammon_caption_bar),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = if (count > 0) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun OffCell(
    label: String,
    isTop: Boolean,
    count: Int,
    humanTurn: Boolean,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .semantics(mergeDescendants = true) { contentDescription = label }
            .clickable(enabled = humanTurn, role = Role.Button, onClick = onTap),
        contentAlignment = if (isTop) Alignment.BottomCenter else Alignment.TopCenter,
    ) {
        Text(
            if (count > 0) count.toString() else stringResource(R.string.backgammon_caption_off),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = if (count > 0) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** Display column (0..13, bar and tray included) of a point. */
private fun displayColumn(point: Int): Int = when (point) {
    in 12..17 -> point - 12
    in 18..23 -> point - 11
    in 6..11 -> 11 - point
    else -> 12 - point // points 0..5
}

private fun DrawScope.drawBackgammonBoard(
    points: List<Byte>,
    barCounts: List<Byte>,
    borneOff: List<Byte>,
    movableSources: Set<Int>,
    destinations: Set<Int>,
    selectedFrom: Int?,
    lastFrom: Int?,
    lastTo: Int?,
    lastPop: Float = 1f,
    selPop: Float = 1f,
    toMoveSeat: Int,
    seatColors: List<Color>,
    boardFill: Color,
    barFill: Color,
    trayFill: Color,
    dividerFill: Color,
    pointFillA: Color,
    pointFillB: Color,
    accent: Color,
    selectedStroke: Color,
    movableStroke: Color,
    lastStroke: Color,
    checkerOutline: Color,
) {
    val cellW = size.width / BOARD_COLUMNS
    val dividerH = size.height * 0.07f
    val rowH = (size.height - dividerH) / 2f
    val topY = 0f
    val bottomY = rowH + dividerH
    val barX = 6 * cellW
    val trayX = 13 * cellW
    val diameter = cellW * 0.92f
    val radius = diameter / 2f

    drawRoundRect(
        color = boardFill,
        topLeft = Offset.Zero,
        size = size,
        cornerRadius = CornerRadius(cellW * 0.4f),
    )
    // Bar (full height) and the two borne-off trays.
    drawRect(barFill, Offset(barX, 0f), Size(cellW, size.height))
    drawRect(trayFill, Offset(trayX, topY), Size(cellW, rowH))
    drawRect(trayFill, Offset(trayX, bottomY), Size(cellW, rowH))
    // Middle band between the two rows of points.
    drawRect(dividerFill, Offset(0f, rowH), Size(barX, dividerH))
    drawRect(dividerFill, Offset(barX + cellW, rowH), Size(trayX - barX - cellW, dividerH))

    // Points: alternating triangles, highlights, then stacked checkers
    // (at most MAX_DRAWN_CHECKERS drawn; the overlay labels the full count).
    for (point in 0 until 24) {
        val isTop = point >= 12
        val col = displayColumn(point)
        val x0 = col * cellW
        val midX = x0 + cellW / 2f
        val cellTop = if (isTop) topY else bottomY
        val triangle = Path().apply {
            if (isTop) {
                moveTo(x0, cellTop)
                lineTo(x0 + cellW, cellTop)
                lineTo(midX, cellTop + rowH * 0.98f)
            } else {
                moveTo(x0, cellTop + rowH)
                lineTo(x0 + cellW, cellTop + rowH)
                lineTo(midX, cellTop + rowH * 0.02f)
            }
            close()
        }
        drawPath(triangle, if (point % 2 == 0) pointFillA else pointFillB)

        val strokeColor = when {
            point == selectedFrom -> selectedStroke
            point in destinations -> accent
            point in movableSources -> movableStroke
            point == lastFrom || point == lastTo -> lastStroke
            else -> null
        }
        if (strokeColor != null) {
            drawRect(
                strokeColor,
                Offset(x0, cellTop),
                Size(cellW, rowH),
                style = Stroke(width = if (point == selectedFrom) cellW * 0.12f else cellW * 0.07f),
            )
        }
        if (point in destinations) {
            val dotY = if (isTop) cellTop + rowH - cellW * 0.35f else cellTop + cellW * 0.35f
            drawCircle(accent.copy(alpha = 0.85f), radius = cellW * 0.18f, center = Offset(midX, dotY))
        }

        val value = points.getOrElse(point) { 0.toByte() }.toInt()
        val count = if (value < 0) -value else value
        if (count > 0) {
            val seat = if (value > 0) 0 else 1
            val drawn = minOf(count, MAX_DRAWN_CHECKERS)
            // Just-landed checkers pop-settle; the selected source pulses
            // once. Selection wins if both apply.
            val checkerScale = when {
                point == selectedFrom -> selPop
                point == lastTo -> lastPop
                else -> 1f
            }
            for (i in 0 until drawn) {
                val centerY = if (isTop) {
                    cellTop + radius + i * diameter
                } else {
                    cellTop + rowH - radius - i * diameter
                }
                drawCheckerCircle(Offset(midX, centerY), seat, seatColors, radius * checkerScale, cellW, checkerOutline)
            }
        }
    }

    // Bar checkers: seat 1 stacks from the top of the bar, seat 0 from the bottom.
    for (seat in 0..1) {
        val count = barCounts.getOrNull(seat)?.toInt() ?: 0
        if (count == 0) continue
        val isTop = seat == 1
        val drawn = minOf(count, MAX_DRAWN_CHECKERS)
        val barScale = if (selectedFrom == TAP_BAR && seat == toMoveSeat) selPop else 1f
        for (i in 0 until drawn) {
            val centerY = if (isTop) {
                topY + radius + i * diameter
            } else {
                size.height - radius - i * diameter
            }
            drawCheckerCircle(Offset(barX + cellW / 2f, centerY), seat, seatColors, radius * barScale, cellW, checkerOutline)
        }
    }
    val barStroke = when {
        selectedFrom == TAP_BAR && toMoveSeat in 0..1 -> selectedStroke
        TAP_BAR in movableSources -> movableStroke
        else -> null
    }
    if (barStroke != null) {
        val halfTop = if (toMoveSeat == 1) topY else bottomY
        drawRect(
            barStroke,
            Offset(barX, halfTop),
            Size(cellW, rowH),
            style = Stroke(width = cellW * 0.08f),
        )
    }

    // Borne-off trays: seat 1 at the top, seat 0 at the bottom.
    for (seat in 0..1) {
        val count = borneOff.getOrNull(seat)?.toInt() ?: 0
        if (count == 0) continue
        val isTop = seat == 1
        val drawn = minOf(count, MAX_DRAWN_CHECKERS)
        // A just borne-off checker pop-settles in its tray (while the
        // mover is still the seat to move; a turn-ending bear-off has
        // already passed the turn).
        val trayScale = if (lastTo == OFF_TO && seat == toMoveSeat) lastPop else 1f
        for (i in 0 until drawn) {
            val centerY = if (isTop) {
                topY + radius + i * diameter
            } else {
                size.height - radius - i * diameter
            }
            drawCheckerCircle(Offset(trayX + cellW / 2f, centerY), seat, seatColors, radius * trayScale, cellW, checkerOutline)
        }
    }
    if (OFF_TO in destinations && toMoveSeat in 0..1) {
        val halfTop = if (toMoveSeat == 1) topY else bottomY
        drawRect(
            accent,
            Offset(trayX, halfTop),
            Size(cellW, rowH),
            style = Stroke(width = cellW * 0.1f),
        )
    }
}

/** One checker: seat-coloured disc, dark outline, small top-left highlight. */
private fun DrawScope.drawCheckerCircle(
    center: Offset,
    seat: Int,
    seatColors: List<Color>,
    radius: Float,
    cellW: Float,
    checkerOutline: Color,
) {
    drawCircle(seatColors[seat % seatColors.size], radius = radius, center = center)
    drawCircle(
        checkerOutline,
        radius = radius,
        center = center,
        style = Stroke(width = cellW * 0.05f),
    )
    drawCircle(
        Color.White.copy(alpha = 0.18f),
        radius = radius * 0.38f,
        center = Offset(center.x - radius * 0.3f, center.y - radius * 0.3f),
    )
}

/**
 * Screen-local settle/lift (the cards-partition pattern): pop-settles
 * when [settleKey] changes — a new roll, a die spent — and lifts while
 * [lifted]. Reduce Motion snaps to scale 1 with no lift.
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
