package app.gamevault.ui.ludo

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.Difficulty
import app.gamevault.core.GameSnapshot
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
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.TopDockPill
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.VaultIconButton
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.finishedStatusText
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.random.Random
import dev.oneuiproject.oneui.R as OneUiR

/**
 * Ludo screen — board-first layout.
 *
 * The 15×15 board is the dominant component: it sizes to the full available
 * width (portrait) or height (landscape/short windows), framed in a raised
 * surface. Player names sit around their colour yards (board-anchored
 * overlays) in both orientations. The controls pill sits beside Back on
 * every width; wide windows collapse everything into one row (back + status
 * + controls pill) above a centred
 * full-screen board, with the die parked outside the active yard (left or
 * right of its colour box) when the window has room beside the board, and
 * inside the active yard corner otherwise.
 * This same screen renders online games (4 seats) via the shared
 * [TurnGameViewModel] contract.
 *
 * Interaction: tap the die to roll (face cycles while "rolling"), then tap
 * a glowing pawn. With several legal pawns the first tap selects and shows
 * the destination ring; tap the destination (or the pawn again) to move.
 * A single legal pawn moves on a direct tap. Pawns animate step-by-step
 * along the track, including captures.
 */
@Composable
fun LudoScreen(vm: TurnGameViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val view = LocalView.current
    val gameSfx = LocalGameSfx.current
    LaunchedEffect(vm) { vm.feedback.collect { feedback.play(it, view) } }
    val board = snapshot.board as? BoardView.Ludo
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }
    val over = snapshot.result != null
    val pending = board.rollPending
    val toMove = board.toMove.toInt()
    val seatName = snapshot.seats.getOrNull(toMove)?.name ?: stringResource(R.string.common_player)
    val humanTurn = !snapshot.aiToMove && !over
    val touchExploration = rememberTouchExplorationEnabled()

    // Dice reveal animation: while a fresh roll is pending, cycle faces for
    // a few frames, then settle on the rolled value. Input waits for it.
    var displayedDice by remember { mutableStateOf(board.dice.toInt()) }
    var rolling by remember { mutableStateOf(false) }
    LaunchedEffect(snapshot.revision) {
        val b = snapshot.board as? BoardView.Ludo ?: return@LaunchedEffect
        if (b.rollPending && b.dice.toInt() in 1..6) {
            rolling = true
            // Tumble through every face (one shuffled round), then settle.
            for (face in (1..6).shuffled(Random)) {
                displayedDice = face
                delay(45)
            }
            displayedDice = b.dice.toInt()
            rolling = false
        } else {
            displayedDice = b.dice.toInt()
            rolling = false
        }
    }

    val status = when {
        over -> stringResource(R.string.common_game_over)

        snapshot.aiToMove -> ""

        rolling -> stringResource(R.string.ludo_status_rolling, seatName)

        // With touch exploration the forced move is not auto-played: announce
        // it through the die's status live region and let the player move.
        pending && touchExploration && hasForcedMove(board, snapshot.legalMoves, toMove) ->
            MOVE_READY_ANNOUNCEMENT

        pending -> stringResource(R.string.ludo_status_rolled, seatName, board.dice.toInt())

        else -> stringResource(R.string.ludo_status_to_roll, seatName)
    }
    val canRoll = humanTurn && !pending && !rolling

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
    Box(Modifier.fillMaxSize()) {
        LudoScaffold(
            snapshot = snapshot,
            setup = vm.setup,
            board = board,
            displayedDice = displayedDice,
            rolling = rolling,
            canRoll = canRoll,
            status = status,
            boardEnabled = humanTurn && !rolling,
            onRoll = { gameSfx?.play(GameSfx.DiceRoll); vm.roll() },
            onMove = { code -> vm.play(code) },
            onClose = onClose,
            onUndo = vm::undo,
            onRestart = vm::restart,
            onNewSetup = onNewSetup,
        )
        if (showResult && snapshot.result == PlayerResult.WON && !reduceMotion) {
            PaperBurst(
                colors = listOf(
                    VaultTheme.colors.gameAccent(vm.setup.gameId),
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

    if (showResult) {
        ResultSheet(
            gameId = vm.setup.gameId,
            titleOverride = finishedStatusText(snapshot, vm.setup.mode == app.gamevault.core.PlayMode.VS_AI, vm.setup.humanSeat).ifBlank { null },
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

@Composable
private fun LudoScaffold(
    snapshot: GameSnapshot,
    setup: GameSetup,
    board: BoardView.Ludo,
    displayedDice: Int,
    rolling: Boolean,
    canRoll: Boolean,
    status: String,
    boardEnabled: Boolean,
    onRoll: () -> Unit,
    onMove: (Int) -> Unit,
    onClose: () -> Unit,
    onUndo: () -> Unit,
    onRestart: () -> Unit,
    onNewSetup: () -> Unit,
) {
    val nSeats = snapshot.seats.size.coerceIn(2, 4)
    val caption = (
        when (setup.mode) {
            app.gamevault.core.PlayMode.VS_AI ->
                stringResource(
                    R.string.common_caption_vs_ai,
                    when (setup.difficulty) {
                        Difficulty.EASY -> stringResource(R.string.difficulty_easy)
                        Difficulty.MEDIUM -> stringResource(R.string.difficulty_medium)
                        Difficulty.HARD -> stringResource(R.string.difficulty_hard)
                    },
                )

            app.gamevault.core.PlayMode.ONLINE -> stringResource(R.string.mode_online)

            else -> stringResource(R.string.common_offline)
        }
        )
    var boardLeftDp by remember { mutableFloatStateOf(0f) }
    var boardTopDp by remember { mutableFloatStateOf(0f) }
    var boardSizeDp by remember { mutableFloatStateOf(360f) }
    // Short portrait windows park the die in a footer row under the board
    // instead of at the board corners (see portrait branch below).
    var portraitFooterDice by remember { mutableStateOf(false) }
    val boardContent: @Composable () -> Unit = {
        // Board geometry is absolute (offset-positioned children): force LTR so it does not mirror in RTL locales.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            LudoBoard(
                onBoardRect = { left, top, size ->
                    boardLeftDp = left
                    boardTopDp = top
                    boardSizeDp = size
                },
                board = board,
                nSeats = nSeats,
                legalMoves = snapshot.legalMoves,
                revision = snapshot.revision,
                enabled = boardEnabled,
                over = snapshot.result != null,
                onMove = onMove,
            )
        }
    }
    val dock: @Composable () -> Unit = {
        ActionDock(snapshot.canUndo, snapshot.moveCount > 0u, onUndo, onRestart, onNewSetup)
    }

    val density = LocalDensity.current.density
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // Wide ⟺ stage width >= 600.dp at any height (the old inner
            // formula's tall/short clauses union to exactly this).
            // Computed once here from the outer width minus horizontal
            // safe-drawing insets so the top row and the stage branch
            // always agree; the board itself sizes from the stage's
            // measured constraints below.
            val layoutDirection = LocalLayoutDirection.current
            val currentDensity = LocalDensity.current
            val horizInset = with(currentDensity) {
                (
                    WindowInsets.safeDrawing.getLeft(currentDensity, layoutDirection) +
                        WindowInsets.safeDrawing.getRight(currentDensity, layoutDirection)
                    ).toDp()
            }
            val wide = (maxWidth - horizInset) >= 600.dp
            Column(Modifier.fillMaxSize()) {
                if (wide) {
                    // One horizontal row: back + game name + ellipsised
                    // status + controls pill. No separate status row.
                    LudoWideTopRow(
                        status = status,
                        snapshot = snapshot,
                        onClose = onClose,
                        onUndo = onUndo,
                        onRestart = onRestart,
                        onNewSetup = onNewSetup,
                    )
                } else {
                    GameTopBar(
                        localizedGameName(setup.gameId, setup.gameName),
                        caption,
                        onClose,
                        onRestart,
                        onNewSetup,
                        showActions = false,
                        actions = { dock() },
                    )
                }
                BoxWithConstraints(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                        .padding(vertical = Tokens.Space.s),
                ) {
                    if (!wide) {
                        // This BoxWithConstraints is the stage
                        // below GameTopBar (64dp + status inset, already excluded
                        // from maxHeight) and the vertical Tokens.Space.s padding
                        // on it, so maxHeight is exactly the space left for
                        // names + board + dice. The dock has moved to the top
                        // bar, so it no longer competes with the board height.
                        // Reserve the ACTUAL overlay heights:
                        //  - player names: 24dp above the board (boardTop-24),
                        //    28dp below (+8 offset + ~20dp text line);
                        //  - corner die (84dp, DiceOverlay): centre at
                        //    boardTop-72 above (spans -114..-30) or at
                        //    boardBottom+78 below (spans +36..+120);
                        // If corner reserves do not fit, shrink the square
                        // board to available height before using a compact
                        // footer die on exceptionally short windows.
                        val topNameReserve = 24.dp
                        val bottomNameReserve = 28.dp
                        val footerDieSize = 64.dp
                        val gap = Tokens.Space.s
                        val cornerTopReserve = 114.dp
                        val cornerBottomReserve = 120.dp
                        val cornerNonBoard = cornerTopReserve + cornerBottomReserve + gap * 2
                        val cornerBoardSize = (maxHeight - cornerNonBoard).coerceIn(0.dp, maxWidth)
                        val footerNonBoard = topNameReserve + bottomNameReserve + footerDieSize + gap * 3
                        val footerMode = cornerBoardSize < minOf(240.dp, maxWidth)
                        val boardSize = if (footerMode) {
                            (maxHeight - footerNonBoard).coerceIn(0.dp, maxWidth)
                        } else {
                            cornerBoardSize
                        }
                        SideEffect { portraitFooterDice = footerMode }
                        Column(
                            Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(gap),
                        ) {
                            Spacer(Modifier.weight(0.5f))
                            // Board zone includes the reserved name/dice bands
                            // above and below the board; the board itself is
                            // offset below the top band, so the name overlays
                            // (anchored to the board rect) sit inside the zone.
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(
                                        (if (footerMode) topNameReserve else cornerTopReserve) +
                                            boardSize +
                                            (if (footerMode) bottomNameReserve else cornerBottomReserve),
                                    ),
                                contentAlignment = Alignment.TopCenter,
                            ) {
                                Box(Modifier.padding(top = if (footerMode) topNameReserve else cornerTopReserve)) {
                                    LudoBoardFrame(boardSize) { boardContent() }
                                }
                            }
                            if (footerMode) {
                                // Dice footer row: in-flow placeholder for the
                                // band the DiceOverlay die is parked in (centred
                                // at boardBottom+68 by DiceOverlay).
                                Spacer(Modifier.height(footerDieSize))
                            }
                            Spacer(Modifier.weight(0.5f))
                        }
                    } else {
                        SideEffect { portraitFooterDice = false }
                        // Wide windows: no side column. The board is centred
                        // full-screen below the top row, sized by the height
                        // left under it (width is ample once plaques are
                        // gone). Player names render around the yards via
                        // the shared board-anchored overlay below, so only
                        // the name bands are reserved (24dp above the board,
                        // 28dp below). The die parks outside the board beside
                        // the active yard when that side has >= 32dp of root
                        // space (DiceOverlay wide placement: fully outside
                        // when it fits, otherwise clamped to the board edge
                        // at the capped wide die size, provided it still
                        // clears the yard tokens), otherwise inside the
                        // yard corner as before: at short heights the board is
                        // height-limited and leaves wide side margins,
                        // while near-full-width boards (e.g. tablet
                        // portrait, ~12dp margins) keep the inside die.
                        val topNameReserve = 24.dp
                        val bottomNameReserve = 28.dp
                        val wideBoardSize = (maxHeight - topNameReserve - bottomNameReserve)
                            .coerceAtLeast(0.dp)
                            .coerceAtMost(maxWidth)
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Box(
                                Modifier.height(topNameReserve + wideBoardSize + bottomNameReserve),
                                contentAlignment = Alignment.TopCenter,
                            ) {
                                Box(Modifier.padding(top = topNameReserve)) {
                                    LudoBoardFrame(wideBoardSize) { boardContent() }
                                }
                            }
                        }
                    }
                }
            }
            // Player names above/below their respective colour boxes.
            if (boardSizeDp > 0f) {
                // Names are anchored to absolute board-rect coordinates: force LTR so they stay at their board corners in RTL locales.
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    val half = boardSizeDp / 2f
                    snapshot.seats.indices.forEach { seat ->
                        val name = snapshot.seats.getOrNull(seat)?.name ?: stringResource(R.string.default_local_name, seat + 1)
                        val (isLeftYard, isBottomYard) = SEAT_CORNERS[seat]
                        val nameX = if (isLeftYard) boardLeftDp + 8f else boardLeftDp + half
                        val nameY = if (isBottomYard) boardTopDp + boardSizeDp + 8f else boardTopDp - 24f
                        val alignEnd = !isLeftYard
                        Text(
                            text = name,
                            color = TOKEN_SEAT_COLORS[seat % TOKEN_SEAT_COLORS.size],
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = if (alignEnd) TextAlign.End else TextAlign.Start,
                            modifier = Modifier
                                .offset(x = nameX.dp, y = nameY.dp)
                                .width(half.dp),
                        )
                    }
                }
            }
            // Dice sits outside the active player's colour box (corner),
            // sliding between corners as the turn changes.
            // Die is parked at an absolute board corner: force LTR so it stays at that corner in RTL locales.
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                DiceOverlay(
                    boardLeftDp = boardLeftDp,
                    boardTopDp = boardTopDp,
                    boardSizeDp = boardSizeDp,
                    rootWidthDp = maxWidth.value,
                    rootHeightDp = maxHeight.value,
                    seat = board.toMove.toInt(),
                    displayedDice = displayedDice,
                    rolling = rolling,
                    canRoll = canRoll,
                    pendingMove = boardEnabled && board.rollPending,
                    status = status,
                    footerMode = portraitFooterDice,
                    wide = wide,
                    onRoll = onRoll,
                )
            }
        }
    }
}

@Composable
private fun LudoBoardFrame(side: androidx.compose.ui.unit.Dp, content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.size(side),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 0.dp,
    ) {
        Box(Modifier.fillMaxSize().padding(3.dp)) { content() }
    }
}

/**
 * Wide-window row: back button + ellipsised status +
 * controls pill on one horizontal line (replaces GameTopBar + side
 * column). The status is plain text — no live region here, because the
 * dice overlay already announces this same status through the single
 * polite live region the portrait layout uses.
 */
@Composable
private fun LudoWideTopRow(
    status: String,
    snapshot: GameSnapshot,
    onClose: () -> Unit,
    onUndo: () -> Unit,
    onRestart: () -> Unit,
    onNewSetup: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m),
    ) {
        // Same raised chrome as GameTopBar's nav icon.
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            shadowElevation = 6.dp,
        ) {
            VaultIconButton(onClick = onClose, tonal = false, contentDescription = stringResource(R.string.back)) {
                Icon(
                    painterResource(id = OneUiR.drawable.ic_oui_back),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        Text(
            status,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        TopDockPill(snapshot.canUndo, snapshot.moveCount > 0u, onUndo, onRestart, onNewSetup)
    }
}

/** The die alone, parked at the active player's colour-box corner
 *  (outside the board in portrait; on wide windows outside the board beside
 *  the active yard when that side has room, otherwise inside the yard
 *  corner), sliding between corners as the turn changes. */
@Composable
private fun DiceOverlay(
    boardLeftDp: Float,
    boardTopDp: Float,
    boardSizeDp: Float,
    rootWidthDp: Float = 0f,
    rootHeightDp: Float = 0f,
    seat: Int,
    displayedDice: Int,
    rolling: Boolean,
    canRoll: Boolean,
    pendingMove: Boolean = false,
    status: String,
    footerMode: Boolean = false,
    wide: Boolean = false,
    onRoll: () -> Unit,
) {
    var lastFace by remember { mutableIntStateOf(6) }
    val rollAnim = remember { Animatable(0f) }
    // Settle pop when the settled face changes (the roll tumble above
    // ends flat): pop once on the new face. Snap with Reduce Motion.
    val reduceMotion = LocalReduceMotion.current
    val faceSettle = remember { Animatable(1f) }
    var prevFace by remember { mutableIntStateOf(lastFace) }
    val diceGameSfx = LocalGameSfx.current
    LaunchedEffect(lastFace) {
        val was = prevFace
        prevFace = lastFace
        if (lastFace in 1..6 && was != lastFace) diceGameSfx?.play(GameSfx.DiceLand)
        if (lastFace in 1..6 && was != lastFace && !reduceMotion) {
            faceSettle.snapTo(0.88f)
            faceSettle.animateTo(1f, VaultMotion.piece())
        } else {
            faceSettle.snapTo(1f)
        }
    }
    val tactile = LocalTactileFeedback.current
    val dieInteraction = remember { MutableInteractionSource() }
    LaunchedEffect(rolling) {
        if (rolling) {
            rollAnim.snapTo(0f)
            rollAnim.animateTo(
                1f,
                tween(450, easing = CubicBezierEasing(0.25f, 0.46f, 0.45f, 0.94f)),
            )
        }
    }
    val rollProgress = rollAnim.value
    // Same 8-step timing and crossfade as the old PNG frame cycle, but the
    // tumbling faces are the shared vector DiceFace cycling 1..6.
    val frameFloat = rollProgress * 8f
    val rollStep = kotlin.math.floor(frameFloat).toInt()
    val rollFace = (rollStep % 6) + 1
    val nextRollFace = ((rollStep + 1) % 6) + 1
    val frameBlend = (frameFloat - kotlin.math.floor(frameFloat)).coerceIn(0f, 1f)
    LaunchedEffect(displayedDice, rolling) {
        if (!rolling && displayedDice in 1..6) lastFace = displayedDice
    }
    val pulse by rememberInfiniteTransition(label = "dicePulse").animateFloat(
        initialValue = 1f,
        targetValue = 1.07f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
        label = "dicePulse",
    )
    // The board is rotated counter-clockwise: blue/seat 0 is now bottom-left.
    val (isLeftYard, isBottomYard) = SEAT_CORNERS.getOrElse(seat) { false to false }
    // Footer mode (short portrait only): compact die parked in the reserved
    // row below the board for every seat, so it can never climb into the
    // top bar; X still slides to the active side's corner.
    // Wide outside placement: die beside the active yard whenever that
    // side has >= 32dp of root space. Fully outside (board-facing edge
    // 12dp clear of the board) when that fits; otherwise clamped as far
    // toward the root edge as possible (12dp root padding), straddling
    // the board edge, provided its board-facing edge still clears the
    // nearest yard token ring; otherwise the inside-corner fallback at
    // the same visual size is kept. Near-full-width boards (< 32dp side
    // space, e.g. tablet portrait) also keep the inside-corner die.
    // Dice visual size by width class, one formula for every placement:
    // phone (<600dp): min(48dp, cell*1.7); fold (600-999dp): min(64dp,
    // cell*1.6); tablet (>=1000dp): min(72dp, cell*1.6). Only fold/tablet
    // keep the big die. Interactive bounds are max(48dp, visual) so the
    // clickable/semantics box stays >=48dp; placement and the token-clear
    // check below use the visual size.
    // Token geometry (drawBoard; boardAxis is identity, cell = board/15):
    // spot centres sit at yard origin + 2.05 cells, ring radius 0.68 cells
    // with 0.07-cell stroke, so the nearest ring edge is 1.335 cells
    // (~0.089 * board) inside the board edge. Yard pawns (1.3-cell
    // diameter) start 1.40 cells in, so the ring governs. The white
    // panel starts 0.8 cells (~0.053 * board) inside the yard edge; the
    // clamped die may overlap that empty panel margin, never the tokens.
    val outsideGapDp = 12f
    val rootPadDp = 12f
    val boardRightDp = boardLeftDp + boardSizeDp
    val sideSpaceDp = if (isLeftYard) {
        boardLeftDp
    } else if (rootWidthDp > 0f) {
        rootWidthDp - boardRightDp
    } else {
        0f
    }
    val tokenEdgeXDp = if (isLeftYard) {
        boardLeftDp + 1.335f * boardSizeDp / 15f
    } else {
        boardRightDp - 1.335f * boardSizeDp / 15f
    }
    // Centre X for an outside die of [dieSizeDp]: ideally outsideGapDp
    // clear of the board edge, clamped to rootPadDp from the root edge.
    fun clampedOutsideCentreX(dieSizeDp: Float): Float = if (isLeftYard) {
        (boardLeftDp - outsideGapDp - dieSizeDp / 2f).coerceAtLeast(rootPadDp + dieSizeDp / 2f)
    } else {
        val desired = boardRightDp + outsideGapDp + dieSizeDp / 2f
        if (rootWidthDp > 0f) {
            desired.coerceAtMost(rootWidthDp - rootPadDp - dieSizeDp / 2f)
        } else {
            desired
        }
    }
    val boardCellDp = if (boardSizeDp > 0f) boardSizeDp / 15f else 0f
    val (diceCapDp, diceCellFactor) = when {
        rootWidthDp >= 1000f -> 72f to 1.6f

        wide -> 64f to 1.6f

        else -> 48f to 1.7f
    }
    val diceVisualDp =
        if (boardCellDp > 0f) minOf(diceCapDp, boardCellDp * diceCellFactor) else diceCapDp
    val outsideClearsTokens = run {
        val centre = clampedOutsideCentreX(diceVisualDp)
        if (isLeftYard) {
            centre + diceVisualDp / 2f <= tokenEdgeXDp
        } else {
            centre - diceVisualDp / 2f >= tokenEdgeXDp
        }
    }
    val useOutside = wide && !footerMode && sideSpaceDp >= 32f && outsideClearsTokens
    // Interactive box: at least 48dp even when the visual die is smaller
    // (phone visual ~44dp); the visual die is centred inside it below.
    val dieSize = maxOf(48f, diceVisualDp).dp
    val visualDieSize = diceVisualDp.dp
    // Outside the active yard box: above the top yards, below the bottom
    // yards, near the corner — never covering tokens. (Inside-board
    // mode sits on the yard corner by necessity; see above.)
    val cornerInset = if (footerMode) {
        36f
    } else if (wide) {
        48f
    } else {
        46f
    }
    // Centres (the Box below offsets by centre - dieSize/2). Outside, the
    // centre sits outsideGapDp + half the die beyond the board edge when
    // that fits in the root, otherwise clamped toward the root edge (see
    // clampedOutsideCentreX above).
    val rawCentreX = if (useOutside) {
        clampedOutsideCentreX(diceVisualDp)
    } else if (isLeftYard) {
        boardLeftDp + cornerInset
    } else {
        boardLeftDp + boardSizeDp - cornerInset
    }
    val rawCentreY = if (footerMode) {
        // Centre of the footer row: bottom names end at +28, then an 8dp
        // gap, then half the reserved 64dp band -> boardBottom + 68 (the
        // <=48dp visual/touch die stays centred inside that band).
        boardTopDp + boardSizeDp + 68f
    } else if (useOutside) {
        // Yard centre: yards span 6 of 15 cells, so the top yard centres
        // at 3 cells (0.2 of the board) and the bottom yard at 12 (0.8).
        if (isBottomYard) boardTopDp + boardSizeDp * 0.8f else boardTopDp + boardSizeDp * 0.2f
    } else if (wide) {
        // Yard-corner centre inside the board: top seats near the top
        // edge, bottom seats near the bottom edge, so the die never
        // reaches the wide top row or the bottom names.
        if (isBottomYard) {
            boardTopDp + boardSizeDp - cornerInset
        } else {
            boardTopDp + cornerInset
        }
    } else if (isBottomYard) {
        boardTopDp + boardSizeDp + 78f
    } else {
        boardTopDp - 72f
    }
    // Outside placement only: X is already clamped rootPadDp inside the
    // root (see clampedOutsideCentreX, so the die is never off-screen);
    // Y is kept at/below the board top, which itself sits below the wide
    // top row. Portrait/footer centres stay untouched (their bands are
    // reserved by the portrait branch).
    // Placement clamps use the visual half-size; the touch box is centred
    // on the same centre, so it may extend a few dp beyond the visual.
    val halfDie = diceVisualDp / 2f
    val centreX = if (useOutside && rootWidthDp > 0f) {
        rawCentreX.coerceIn(halfDie, (rootWidthDp - halfDie).coerceAtLeast(halfDie))
    } else {
        rawCentreX
    }
    val centreY = if (useOutside) {
        val belowBoardTop = rawCentreY.coerceAtLeast(boardTopDp + halfDie)
        if (rootHeightDp > 0f) {
            belowBoardTop.coerceIn(halfDie, (rootHeightDp - halfDie).coerceAtLeast(halfDie))
        } else {
            belowBoardTop
        }
    } else {
        rawCentreY
    }
    val targetX = centreX.dp
    val targetY = centreY.dp
    val animX by animateDpAsState(
        targetX,
        spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessLow),
        label = "diceX",
    )
    val animY by animateDpAsState(
        targetY,
        spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessLow),
        label = "diceY",
    )
    val diceDescription = when {
        canRoll -> stringResource(R.string.ludo_roll_die)

        // Keep the label stable while faces tumble: cycling the
        // numbers here would make the live region announce every
        // intermediate face instead of just the settled roll.
        rolling -> stringResource(R.string.ludo_die_rolling_status, status)

        displayedDice in 1..6 -> stringResource(R.string.ludo_die_showing_status, displayedDice, status)

        else -> stringResource(R.string.ludo_die_status, status)
    }
    Box(
        Modifier
            .offset(x = animX - dieSize / 2, y = animY - dieSize / 2)
            .size(dieSize)
            .graphicsLayer {
                val rollScale = if (rolling) {
                    1f + 0.14f * kotlin.math.sin(rollProgress * PI.toFloat())
                } else {
                    1f
                }
                val sc = (if (canRoll) pulse else 1f) * rollScale * faceSettle.value
                rotationZ = if (rolling) {
                    kotlin.math.sin(rollProgress * PI.toFloat() * 2f) * (1f - rollProgress) * 6f
                } else {
                    0f
                }
                scaleX = sc
                scaleY = sc
            }
            .then(
                when {
                    canRoll -> Modifier.clickable(
                        indication = null,
                        interactionSource = dieInteraction,
                    ) { onRoll() }

                    // Tapping the die while a pawn move is owed is an
                    // illegal attempt (the die only rolls on an empty
                    // turn): buzz Reject. No tick on the roll itself.
                    pendingMove -> Modifier.pointerInput(Unit) {
                        detectTapGestures { tactile.reject() }
                    }

                    else -> Modifier.clickable(
                        enabled = false,
                        indication = null,
                        interactionSource = dieInteraction,
                    ) { onRoll() }
                },
            )
            .semantics {
                role = Role.Button
                contentDescription = diceDescription
                liveRegion = LiveRegionMode.Polite
                if (pendingMove && !canRoll) {
                    onClick {
                        tactile.reject()
                        true
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (rolling) {
            // Tumbling vector faces crossfading on the same 8-step cycle
            // (and the same outer-box wobble above) as the old PNG frames.
            // Both faces use the visual size (centred in the >=48dp touch
            // box), so the die no longer shrinks while rolling.
            DiceFace(rollFace, Modifier.size(visualDieSize))
            DiceFace(
                nextRollFace,
                Modifier
                    .size(visualDieSize)
                    .graphicsLayer { alpha = frameBlend },
            )
        } else {
            DiceFace(lastFace, Modifier.size(visualDieSize))
        }
    }
}

@Composable
fun LudoBoard(
    onBoardRect: (Float, Float, Float) -> Unit = { _, _, _ -> },
    modifier: Modifier = Modifier,
    board: BoardView.Ludo,
    nSeats: Int,
    legalMoves: List<UInt>,
    revision: ULong,
    enabled: Boolean,
    over: Boolean = false,
    onMove: (Int) -> Unit,
) {
    val targetPositions = board.pawns.map { it.toInt() }
    val dice = board.dice.toInt()
    val toMove = board.toMove.toInt()
    val reduceMotion = LocalReduceMotion.current
    val tactile = LocalTactileFeedback.current

    // Rendered pawn positions; animate the mover step-by-step on change.
    var displayPositions by remember(nSeats) { mutableStateOf(targetPositions) }
    fun centersFor(positions: List<Int>): Map<Int, Pair<Float, Float>> {
        val byCoord = positions.withIndex()
            .filter { (i, _) -> i / 4 < nSeats }
            .groupBy { (i, pos) -> groupKey(i, pos, nSeats) }
        val out = mutableMapOf<Int, Pair<Float, Float>>()
        byCoord.forEach { (_, occupants) ->
            occupants.forEachIndexed { stackIdx, (globalIndex, pos) ->
                out[globalIndex] = pawnDisplay(globalIndex, pos, occupants.size, stackIdx, nSeats).first
            }
        }
        return out
    }
    var smoothCenters by remember(nSeats) { mutableStateOf(centersFor(targetPositions)) }
    var animating by remember { mutableStateOf(false) }
    LaunchedEffect(revision, nSeats) {
        val target = board.pawns.map { it.toInt() }
        val current = displayPositions
        if (current == target) {
            animating = false
            return@LaunchedEffect
        }
        if (reduceMotion) {
            displayPositions = target
            smoothCenters = centersFor(target)
            animating = false
            return@LaunchedEffect
        }
        val changed = target.indices.filter { target[it] != current[it] }
        if (changed.size > 2 || changed.isEmpty()) {
            displayPositions = target
            smoothCenters = centersFor(target)
            animating = false
            return@LaunchedEffect
        }
        val mover = chooseMover(current, target, changed, nSeats)
        val sequence = progressSequence(mover / 4, current[mover], target[mover], nSeats)
        if (sequence.size <= 1) {
            displayPositions = target
            smoothCenters = centersFor(target)
            animating = false
            return@LaunchedEffect
        }
        // Cap the whole move at 400ms so it settles before the 450ms result
        // reveal: per-step budget min(80ms, 400ms / steps), split over 5 hop frames.
        val frameDelayMs = (minOf(80L, 400L / sequence.size) / 5).coerceAtLeast(1L)
        animating = true
        for (step in sequence) {
            val updated = displayPositions.mapIndexed { i, p -> if (i == mover) step else p }
            val fromCenter = smoothCenters[mover]
                ?: pawnDisplay(mover, displayPositions[mover], 1, 0, nSeats).first
            val toCenter = centersFor(updated)[mover] ?: fromCenter
            // Glide + hop arc between cells (repo token hop feel).
            for (f in 1..5) {
                val frac = f / 5f
                val hop = -kotlin.math.sin(frac * PI.toFloat()) * 0.3f
                val c = (fromCenter.first * (1f - frac) + toCenter.first * frac + hop) to
                    (fromCenter.second * (1f - frac) + toCenter.second * frac)
                smoothCenters = smoothCenters + (mover to c)
                delay(frameDelayMs)
            }
            displayPositions = updated
        }
        displayPositions = target
        smoothCenters = centersFor(target)
        animating = false
    }

    fun codeFor(pawn: Int): UInt = pawn.toUInt() or (dice.toUInt() shl 8)
    val inputEnabled = enabled && !animating
    fun legalPawn(pawn: Int): Boolean = inputEnabled && board.rollPending && codeFor(pawn) in legalMoves

    fun destCoord(pawn: Int): Pair<Int, Int>? {
        val seat = toMove
        val pos = targetPositions.getOrElse(seat * 4 + pawn) { -1 }
        val start = (STARTS[nSeats]?.getOrNull(seat) ?: 0)
        return when {
            pos == -1 -> TRACK_PATH[start]

            pos in 0..51 -> {
                val progress = (pos + 52 - start) % 52
                val raw = progress + dice
                when {
                    raw < 52 -> TRACK_PATH[(pos + dice) % 52]
                    raw == 52 -> HOME_COLUMNS[seat][0]
                    raw <= 56 -> HOME_COLUMNS[seat][raw - 52]
                    else -> null
                }
            }

            pos in 52..55 -> if (pos + dice >= 56) null else HOME_COLUMNS[seat][pos + dice - 52]

            else -> null
        }
    }

    val allDestCoords: Set<Pair<Int, Int>> =
        (0..3).filter { legalPawn(it) }.mapNotNull { destCoord(it) }.toSet()

    fun doMove(pawn: Int) {
        onMove(codeFor(pawn).toInt())
    }
    fun onPawnTap(pawn: Int) {
        // Direct move on tap (repo-style): legal pawns pulse; tap to move.
        // A tap on a pawn that cannot move with this roll (or before any
        // roll) is an illegal attempt: buzz Reject; a played move itself
        // is left to the VM's Move cue.
        if (legalPawn(pawn)) {
            doMove(pawn)
        } else {
            tactile.reject()
        }
    }
    val touchExploration = rememberTouchExplorationEnabled()
    // Auto-play when there is no real choice: a single legal pawn, or every
    // legal pawn standing on the same square (e.g. all four still in the
    // yard on a six). Brief beat so the roll reads first. With touch
    // exploration the player keeps agency: the status live region announces
    // the available move and the pawn tap performs it instead.
    LaunchedEffect(revision, board.rollPending, inputEnabled, touchExploration) {
        if (touchExploration) return@LaunchedEffect
        if (!inputEnabled || !board.rollPending) return@LaunchedEffect
        if (!hasForcedMove(board, legalMoves, toMove)) return@LaunchedEffect
        val legal = (0..3).filter { legalPawn(it) }
        if (legal.isEmpty()) return@LaunchedEffect
        delay(450)
        if (legalPawn(legal[0])) doMove(legal[0])
    }

    fun pawnAtCell(cellCoord: Pair<Int, Int>): Int? = displayPositions.indices.firstOrNull {
        it / 4 == toMove && cellOf(it, displayPositions.getOrElse(it) { -1 }, nSeats) == cellCoord
    }?.let { it % 4 }

    /** Any seat's pawn on this cell (for illegal-tap detection). */
    fun anyPawnAtCell(cellCoord: Pair<Int, Int>): Boolean = displayPositions.indices.any {
        it / 4 < nSeats && cellOf(it, displayPositions.getOrElse(it) { -1 }, nSeats) == cellCoord
    }

    val pulse by rememberInfiniteTransition(label = "destPulse").animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
        label = "destPulse",
    )

    val boardDensity = LocalDensity.current.density
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val side = minOf(maxWidth, maxHeight)
        val cell = side / 15
        Box(
            Modifier
                .size(side)
                .graphicsLayer { rotationZ = -90f }
                .onGloballyPositioned { coords ->
                    val center = coords.localToRoot(
                        Offset(coords.size.width / 2f, coords.size.height / 2f),
                    )
                    val topLeft = boardTopLeftFromCenter(center, coords.size.width.toFloat())
                    onBoardRect(
                        topLeft.x / boardDensity,
                        topLeft.y / boardDensity,
                        side.value,
                    )
                },
        ) {
            val seatColors = TOKEN_SEAT_COLORS
            // Real 3D pawns render on the libGDX overlay (below the tap
            // layers); the overlay Boxes further down carry taps+semantics.
            val byCoord = displayPositions.withIndex()
                .filter { (i, _) -> i / 4 < nSeats }
                .groupBy { (i, pos) -> groupKey(i, pos, nSeats) }
            val tokenDraws = mutableListOf<TokenDraw>()
            byCoord.forEach { (_, occupants) ->
                occupants.forEachIndexed { stackIdx, (globalIndex, pos) ->
                    val seat = globalIndex / 4
                    val piece = globalIndex % 4
                    val (logicalCenter, diameter) =
                        pawnDisplay(globalIndex, pos, occupants.size, stackIdx, nSeats)
                    tokenDraws += TokenDraw(
                        center = smoothCenters[globalIndex] ?: logicalCenter,
                        diameter = diameter,
                        seat = seat,
                        selectable = legalPawn(piece) && seat == toMove,
                    )
                }
            }
            val tokenPainters = listOf(
                painterResource(R.drawable.ludo_token_blue),
                painterResource(R.drawable.ludo_token_red),
                painterResource(R.drawable.ludo_token_yellow),
                painterResource(R.drawable.ludo_token_green),
            )
            val primaryColor = MaterialTheme.colorScheme.primary
            Canvas(Modifier.fillMaxSize()) {
                drawBoard(seatColors, allDestCoords, pulse, tokenDraws, tokenPainters, primaryColor, activeSeat = if (over) -1 else toMove)
            }
            // Board tap layer above the Canvas: resolves a cell tap to the
            // active seat's pawn there (direct tap-to-move).
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(inputEnabled, board.rollPending, displayPositions) {
                        if (!inputEnabled) return@pointerInput
                        detectTapGestures { offset ->
                            val unitPx = minOf(size.width, size.height) / 15f
                            if (unitPx <= 0f) return@detectTapGestures
                            val col = floor(boardAxisInverse(offset.x / unitPx)).toInt().coerceIn(0, 14)
                            val row = floor(boardAxisInverse(offset.y / unitPx)).toInt().coerceIn(0, 14)
                            val cell = row to col
                            val pawn = pawnAtCell(cell)
                            if (pawn != null) {
                                onPawnTap(pawn)
                            } else if (anyPawnAtCell(cell)) {
                                // An opponent pawn cannot be moved on your
                                // turn: illegal attempt. Empty cells
                                // (including destination-ring cells) and
                                // yard/track scenery get no cue.
                                tactile.reject()
                            }
                        }
                    },
            )
            // Pawn tap targets + accessibility (visuals are on the Canvas).
            byCoord.forEach { (_, occupants) ->
                occupants.forEachIndexed { stackIdx, (globalIndex, pos) ->
                    val seat = globalIndex / 4
                    val piece = globalIndex % 4
                    val selectable = legalPawn(piece) && seat == toMove
                    val (displayCenter, diameter) =
                        pawnDisplay(globalIndex, pos, occupants.size, stackIdx, nSeats)
                    val pawnSize = cell * diameter
                    val seatColorName = SEAT_COLOR_RES.getOrNull(seat)?.let { stringResource(it) }
                        ?: stringResource(R.string.common_seat_number, seat + 1)
                    val pawnDescription = stringResource(
                        R.string.ludo_pawn_description,
                        piece + 1,
                        seat + 1,
                        seatColorName,
                        pawnPosition(pos, seat, nSeats),
                    ) + if (selectable) stringResource(R.string.ludo_can_move_suffix) else ""
                    Box(
                        Modifier
                            .offset(x = cell * displayCenter.second - pawnSize / 2, y = cell * displayCenter.first - pawnSize / 2)
                            .size(pawnSize)
                            .then(
                                if (selectable) {
                                    Modifier.clickable { onPawnTap(piece) }
                                } else {
                                    Modifier
                                },
                            )
                            .semantics {
                                role = Role.Button
                                contentDescription = pawnDescription
                                // TalkBack activation on an own pawn that
                                // cannot move right now is an illegal
                                // attempt (mirrors the pointer tap layer).
                                if (!selectable && seat == toMove && inputEnabled) {
                                    onClick {
                                        tactile.reject()
                                        true
                                    }
                                }
                            },
                    )
                }
            }
        }
    }
}

private const val MOVE_READY_ANNOUNCEMENT = "Your pawn can move — double-tap it"

/** Tracks whether touch exploration (e.g. TalkBack) is enabled. */
@Composable
private fun rememberTouchExplorationEnabled(): Boolean {
    val context = LocalView.current.context
    val manager = remember(context) {
        context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
    }
    var enabled by remember(manager) { mutableStateOf(manager?.isTouchExplorationEnabled == true) }
    DisposableEffect(manager) {
        if (manager == null) {
            onDispose {}
        } else {
            val touchListener =
                AccessibilityManager.TouchExplorationStateChangeListener { exploration ->
                    enabled = exploration
                }
            val stateListener = AccessibilityManager.AccessibilityStateChangeListener {
                enabled = manager.isTouchExplorationEnabled
            }
            manager.addTouchExplorationStateChangeListener(touchListener)
            manager.addAccessibilityStateChangeListener(stateListener)
            enabled = manager.isTouchExplorationEnabled
            onDispose {
                manager.removeTouchExplorationStateChangeListener(touchListener)
                manager.removeAccessibilityStateChangeListener(stateListener)
            }
        }
    }
    return enabled
}

/** True when the current roll leaves no real choice: one legal pawn, or every
 *  legal pawn on the same square (e.g. all four still in the yard on a six). */
private fun hasForcedMove(board: BoardView.Ludo, legalMoves: List<UInt>, toMove: Int): Boolean {
    if (!board.rollPending) return false
    val dice = board.dice.toUInt()
    val legal = (0..3).filter { pawn ->
        (pawn.toUInt() or (dice shl 8)) in legalMoves
    }
    if (legal.isEmpty()) return false
    val positions = board.pawns.map { it.toInt() }
    val sameStart = legal.map { positions.getOrElse(toMove * 4 + it) { -1 } }.distinct().size == 1
    return legal.size == 1 || sameStart
}

// region Board geometry

private val TRACK_PATH: List<Pair<Int, Int>> = buildList {
    for (c in 0..5) add(6 to c)
    for (r in 5 downTo 0) add(r to 6)
    add(0 to 7)
    add(0 to 8)
    for (r in 1..5) add(r to 8)
    for (c in 9..14) add(6 to c)
    add(7 to 14)
    add(8 to 14)
    for (c in 13 downTo 9) add(8 to c)
    for (r in 9..14) add(r to 8)
    add(14 to 7)
    add(14 to 6)
    for (r in 13 downTo 9) add(r to 6)
    for (c in 5 downTo 0) add(8 to c)
    add(7 to 0)
}

private val HOME_COLUMNS: List<List<Pair<Int, Int>>> = listOf(
    listOf(7 to 1, 7 to 2, 7 to 3, 7 to 4),
    listOf(1 to 7, 2 to 7, 3 to 7, 4 to 7),
    listOf(7 to 13, 7 to 12, 7 to 11, 7 to 10),
    listOf(13 to 7, 12 to 7, 11 to 7, 10 to 7),
)

/** Final coloured cell of each lane, touching the house centre. */
private val HOME_EXTENSION = listOf(7 to 5, 5 to 7, 7 to 9, 9 to 7)

private val YARD_ORIGINS = listOf(0 to 0, 0 to 9, 9 to 9, 9 to 0)

/** Physical corners after rotating the board counter-clockwise: (left, bottom). */
private val SEAT_CORNERS = listOf(
    true to true,
    true to false,
    false to false,
    false to true,
)

internal fun boardTopLeftFromCenter(center: Offset, sidePx: Float): Offset =
    Offset(center.x - sidePx / 2f, center.y - sidePx / 2f)

/** Yard spot centres (row, col) in cell units — kept close together so
 * the four pieces cluster big inside the box. */
private val YARD_CENTERS: List<List<Pair<Float, Float>>> = YARD_ORIGINS.map { (or_, oc) ->
    listOf(
        (or_ + 2.05f) to (oc + 2.05f),
        (or_ + 2.05f) to (oc + 3.95f),
        (or_ + 3.95f) to (oc + 2.05f),
        (or_ + 3.95f) to (oc + 3.95f),
    )
}

/** Finished-pawn centres inside each centre triangle (row, col). */
private val FINISHED_CENTERS: List<List<Pair<Float, Float>>> = listOf(
    listOf(6.45f to 6.5f, 7.5f to 6.4f, 8.55f to 6.5f, 7.5f to 7.05f),
    listOf(6.5f to 6.45f, 6.4f to 7.5f, 6.5f to 8.55f, 7.05f to 7.5f),
    listOf(6.45f to 8.5f, 7.5f to 8.6f, 8.55f to 8.5f, 7.5f to 7.95f),
    listOf(8.55f to 6.5f, 8.6f to 7.5f, 8.55f to 8.5f, 7.95f to 7.5f),
)

private val STARTS: Map<Int, List<Int>> = mapOf(
    2 to listOf(1, 27),
    3 to listOf(1, 14, 27),
    4 to listOf(1, 14, 27, 40),
)
private const val FINISHED = 56
private val START_SET = setOf(1, 14, 27, 40)
private val SAFE_SET = setOf(1, 9, 14, 22, 27, 35, 40, 48)
private val START_SEAT = mapOf(1 to 0, 14 to 1, 27 to 2, 40 to 3)

private val SEAT_COLOR_RES = listOf(
    R.string.common_color_blue,
    R.string.common_color_red,
    R.string.common_color_yellow,
    R.string.common_color_green,
)

/** TalkBack position: relative progress for the seat, not the absolute
 *  track index (which differs per seat start and means little aloud). */
@Composable
private fun pawnPosition(position: Int, seat: Int, nSeats: Int): String = when (position) {
    -1 -> stringResource(R.string.ludo_position_yard)
    56 -> stringResource(R.string.ludo_position_home)
    in 52..55 -> stringResource(R.string.ludo_position_home_lane, position - 51)
    else -> stringResource(R.string.ludo_position_track, progressOf(position, seat, nSeats) + 1)
}

@Composable
private fun seatColor(seat: Int): Color = VaultTheme.colors.seat(seat)

/** Board cell (row, col) a pawn logically occupies, for grouping/taps. */
private fun cellOf(globalIndex: Int, pos: Int, nSeats: Int): Pair<Int, Int>? {
    val seat = globalIndex / 4
    val piece = globalIndex % 4
    return when (pos) {
        -1 -> {
            val c = YARD_CENTERS[seat][piece]
            floor(c.first).toInt() to floor(c.second).toInt()
        }

        in 0..51 -> TRACK_PATH[pos]

        in 52..55 -> HOME_COLUMNS[seat][pos - 52]

        else -> null
    }
}

private fun groupKey(globalIndex: Int, pos: Int, nSeats: Int): String = when (pos) {
    -1, FINISHED -> "pawn-$globalIndex"
    else -> "cell-${cellOf(globalIndex, pos, nSeats)}"
}

/**
 * Display axis for logical board coordinates. Cells are square (identity
 * mapping); the yard colour boxes stay visually small via their thin
 * frames, so the track/centre cells get the full board width.
 */
private fun boardAxis(u: Float): Float = u

private fun boardAxisInverse(d: Float): Float = d

private fun axisCellSize(cell: Int): Float = boardAxis((cell + 1).toFloat()) - boardAxis(cell.toFloat())

/**
 * Pawn display centre (row, col in display units) + diameter in display
 * units. Diameter follows the smaller display dimension of its logical
 * cell so tokens stay un-distorted on rectangular arm cells; stacked
 * pawns fan into quadrants.
 */
private fun pawnDisplay(
    globalIndex: Int,
    pos: Int,
    occupants: Int,
    stackIdx: Int,
    nSeats: Int,
): Pair<Pair<Float, Float>, Float> {
    val seat = globalIndex / 4
    val piece = globalIndex % 4
    val logical = when (pos) {
        -1 -> YARD_CENTERS[seat][piece]
        in 0..51 -> TRACK_PATH[pos].let { (r, c) -> (r + 0.5f) to (c + 0.5f) }
        in 52..55 -> HOME_COLUMNS[seat][pos - 52].let { (r, c) -> (r + 0.5f) to (c + 0.5f) }
        else -> FINISHED_CENTERS[seat][piece]
    }
    val cellRow = floor(logical.first).toInt().coerceIn(0, 14)
    val cellCol = floor(logical.second).toInt().coerceIn(0, 14)
    val minDim = minOf(axisCellSize(cellRow), axisCellSize(cellCol))
    val diameter = minDim * when {
        pos == FINISHED -> 0.62f
        occupants > 1 -> 0.66f
        pos == -1 -> 1.3f
        else -> 0.92f
    }
    var display = boardAxis(logical.first) to boardAxis(logical.second)
    if (occupants > 1 && pos != -1 && pos != FINISHED) {
        val (dr, dc) = when (stackIdx % 4) {
            0 -> -0.24f to -0.24f
            1 -> -0.24f to 0.24f
            2 -> 0.24f to -0.24f
            else -> 0.24f to 0.24f
        }
        display = (display.first + dr * minDim) to (display.second + dc * minDim)
    }
    return display to diameter
}

/** Progress along a seat's journey: yard −1, track 0–51, home lane 52–55, home 56. */
private fun progressOf(pos: Int, seat: Int, nSeats: Int): Int {
    val start = (STARTS[nSeats]?.getOrNull(seat) ?: 0)
    return when (pos) {
        -1 -> -1
        in 0..51 -> (pos + 52 - start) % 52
        else -> pos
    }
}

private fun logicalOfProgress(progress: Int, seat: Int, nSeats: Int): Int {
    val start = (STARTS[nSeats]?.getOrNull(seat) ?: 0)
    return if (progress < 52) (start + progress) % 52 else progress
}

/** Logical positions visited after the current one, ending at [to]. */
private fun progressSequence(seat: Int, from: Int, to: Int, nSeats: Int): List<Int> {
    val p0 = progressOf(from, seat, nSeats)
    val p1 = progressOf(to, seat, nSeats)
    if (p0 == p1) return emptyList()
    val range = if (p1 > p0) (p0 + 1)..p1 else (p0 - 1) downTo p1
    return range.map { logicalOfProgress(it, seat, nSeats) }
}

private fun chooseMover(current: List<Int>, target: List<Int>, changed: List<Int>, nSeats: Int): Int {
    fun prog(i: Int, positions: List<Int>) = progressOf(positions[i], i / 4, nSeats)
    return changed.firstOrNull { prog(it, target) > prog(it, current) }
        ?: changed.firstOrNull { target[it] != -1 && prog(it, target) < prog(it, current) }
        ?: changed.first()
}

private fun DrawScope.drawStar(center: Offset, radius: Float, color: Color) {
    val path = Path()
    for (i in 0..9) {
        val angle = -PI / 2 + i * PI / 5
        val r = if (i % 2 == 0) radius else radius * 0.45f
        val x = center.x + (r * cos(angle)).toFloat()
        val y = center.y + (r * sin(angle)).toFloat()
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    drawPath(path, color)
}

/** Board shades matched to the token palette (blue, red, yellow, green). */
private val TOKEN_SEAT_COLORS = listOf(
    Color(0xFF1565C0),
    Color(0xFFC62828),
    Color(0xFFF9A825),
    Color(0xFF2E7D32),
)

data class TokenDraw(
    val center: Pair<Float, Float>,
    val diameter: Float,
    val seat: Int,
    val selectable: Boolean,
)

private fun DrawScope.drawBoard(
    seatColors: List<Color>,
    allDestCoords: Set<Pair<Int, Int>>,
    pulse: Float,
    tokens: List<TokenDraw>,
    tokenPainters: List<Painter>,
    primaryColor: Color,
    activeSeat: Int = -1,
) {
    val cell = size.minDimension / 15f
    fun cellRect(row: Int, col: Int, inset: Float): Pair<Offset, Size> {
        val x0 = boardAxis(col.toFloat()) * cell
        val y0 = boardAxis(row.toFloat()) * cell
        val wdt = axisCellSize(col) * cell
        val hgt = axisCellSize(row) * cell
        return Offset(x0 + inset, y0 + inset) to Size(wdt - inset * 2, hgt - inset * 2)
    }
    fun cellCenter(row: Int, col: Int) = Offset(
        (boardAxis(col.toFloat()) + axisCellSize(col) / 2f) * cell,
        (boardAxis(row.toFloat()) + axisCellSize(row) / 2f) * cell,
    )

    // Board background.
    drawRoundRect(
        color = Color.White,
        topLeft = Offset.Zero,
        size = size,
        cornerRadius = CornerRadius(cell * 0.45f),
    )

    // Yards: colour box fills its whole zone edge-to-edge (touching the
    // track cells — no gap), white panel inside a slim coloured frame,
    // pawn spots clustered close in the middle.
    YARD_ORIGINS.forEachIndexed { seat, (or_, oc) ->
        val color = seatColors[seat]
        val yardX = boardAxis(oc.toFloat()) * cell
        val yardY = boardAxis(or_.toFloat()) * cell
        val yardW = (boardAxis((oc + 6).toFloat()) - boardAxis(oc.toFloat())) * cell
        val yardH = (boardAxis((or_ + 6).toFloat()) - boardAxis(or_.toFloat())) * cell
        drawRoundRect(color, Offset(yardX, yardY), Size(yardW, yardH), CornerRadius(cell * 0.18f))
        drawRoundRect(
            Color.White,
            Offset(yardX + cell * 0.8f, yardY + cell * 0.8f),
            Size(yardW - cell * 1.6f, yardH - cell * 1.6f),
            CornerRadius(cell * 0.3f),
        )
        YARD_CENTERS[seat].forEach { (r, c) ->
            val center = Offset(boardAxis(c) * cell, boardAxis(r) * cell)
            val ringR = minOf(axisCellSize(floor(r).toInt()), axisCellSize(floor(c).toInt())) * cell * 0.68f
            drawCircle(color, radius = ringR, center = center, style = Stroke(width = cell * 0.07f))
        }
        // Turn highlight: the active player's colour box border beats
        // (pulsing stroke in the box's own colour, like the dice pulse).
        if (seat == activeSeat) {
            drawRoundRect(
                color.copy(alpha = 0.55f + 0.45f * pulse),
                Offset(yardX + cell * 0.08f, yardY + cell * 0.08f),
                Size(yardW - cell * 0.16f, yardH - cell * 0.16f),
                CornerRadius(cell * 0.18f),
                style = Stroke(width = cell * (0.08f + 0.07f * pulse)),
            )
        }
    }

    val lineColor = Color(0xFFC9C2B0)
    fun drawCell(row: Int, col: Int, fill: Color) {
        // No inset: cells touch each other and the colour boxes edge-to-edge.
        val (tl, sz) = cellRect(row, col, 0f)
        drawRoundRect(fill, tl, sz, CornerRadius(cell * 0.04f))
        drawRoundRect(lineColor, tl, sz, CornerRadius(cell * 0.04f), style = Stroke(width = cell * 0.04f))
    }

    // Track.
    TRACK_PATH.forEachIndexed { index, (row, col) ->
        val isStart = index in START_SET
        val isSafe = index in SAFE_SET
        drawCell(
            row,
            col,
            when {
                isStart -> seatColors[START_SEAT[index] ?: 0]
                else -> Color(0xFFF3EFE6)
            },
        )
        if (isSafe && !isStart) {
            val starR = minOf(axisCellSize(row), axisCellSize(col)) * cell * 0.3f
            drawStar(cellCenter(row, col), starR, Color(0xFF8A8474).copy(alpha = 0.8f))
        }
    }

    // Home columns, plus the final coloured cell into the house centre.
    HOME_COLUMNS.forEachIndexed { seat, cells ->
        cells.forEach { (row, col) -> drawCell(row, col, seatColors[seat]) }
    }
    HOME_EXTENSION.forEachIndexed { seat, (row, col) -> drawCell(row, col, seatColors[seat]) }

    // Centre triangles (display corners of the expanded centre zone).
    val c0 = boardAxis(6f) * cell
    val c1 = boardAxis(9f) * cell
    val centre = Offset(7.5f * cell, 7.5f * cell)
    val corners = listOf(
        Offset(c0, c0),
        Offset(c1, c0),
        Offset(c1, c1),
        Offset(c0, c1),
    )
    // seat0 left, seat1 top, seat2 right, seat3 bottom.
    val triangles = listOf(
        listOf(corners[0], corners[3], centre),
        listOf(corners[0], corners[1], centre),
        listOf(corners[1], corners[2], centre),
        listOf(corners[3], corners[2], centre),
    )
    triangles.forEachIndexed { seat, pts ->
        val path = Path().apply {
            moveTo(pts[0].x, pts[0].y)
            lineTo(pts[1].x, pts[1].y)
            lineTo(pts[2].x, pts[2].y)
            close()
        }
        drawPath(path, seatColors[seat])
    }
    drawRect(lineColor, topLeft = Offset(c0, c0), size = Size(c1 - c0, c1 - c0), style = Stroke(width = cell * 0.05f))

    // Destination hints: dots on every legal destination.
    allDestCoords.forEach { (row, col) ->
        drawCircle(
            Color(0xFF2E5BD4).copy(alpha = 0.35f + 0.4f * pulse),
            radius = minOf(axisCellSize(row), axisCellSize(col)) * cell * 0.18f,
            center = cellCenter(row, col),
        )
    }

    // Pawns: tokens (below).
    tokens.forEach { token ->
        val c = Offset(token.center.second * cell, token.center.first * cell)
        // Movable tokens beat (pulse) like the dice; no ring/border.
        val beat = if (token.selectable) 0.93f + 0.18f * pulse else 1f
        val d = token.diameter * cell * beat
        // Active seat's tokens glow on their turn (pulsing halo behind
        // the sprite, in the seat colour).
        if (token.seat == activeSeat) {
            val glowR = d * 0.85f * (0.92f + 0.18f * pulse)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        seatColors[token.seat % seatColors.size].copy(alpha = 0.25f + 0.4f * pulse),
                        Color.Transparent,
                    ),
                    center = c,
                    radius = glowR,
                ),
                radius = glowR,
                center = c,
            )
        }
        withTransform({ translate(c.x - d * 0.51f, c.y - d * 0.51f) }) {
            with(tokenPainters[token.seat % tokenPainters.size]) {
                draw(Size(d * 1.02f, d * 1.02f))
            }
        }
    }
}
