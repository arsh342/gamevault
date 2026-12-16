package app.gamevault.ui.onitama

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.PlayMode
import app.gamevault.core.PlayerResult
import app.gamevault.feedback.Feedback
import app.gamevault.ui.TurnGameViewModel
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.LocalTactileFeedback
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.TurnGameLayout
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.WideFooterPlacement
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.finishedStatusText
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.delay

private const val BOARD_SIZE = 5
private const val CELL_COUNT = 25
private const val PASS_BASE = 10_000
private const val SEAT1_SHRINE = 2
private const val SEAT0_SHRINE = 22

/** Seat 0's stone: dark slate. Seat 1's stone: cream, with this outline. */
private val DarkStone = Color(0xFF2E3440)
private val CreamStone = Color(0xFFF7F0DD)
private val StoneOutline = Color(0xFF4A4035)

/** Card id (0-15) to name resource, mirroring the core card table. */
private val CardNameRes = listOf(
    R.string.onitama_card_boar, R.string.onitama_card_cobra, R.string.onitama_card_crab,
    R.string.onitama_card_crane, R.string.onitama_card_dragon, R.string.onitama_card_eel,
    R.string.onitama_card_elephant, R.string.onitama_card_frog,
    R.string.onitama_card_goose, R.string.onitama_card_horse, R.string.onitama_card_mantis,
    R.string.onitama_card_monkey, R.string.onitama_card_ox, R.string.onitama_card_rabbit,
    R.string.onitama_card_rooster, R.string.onitama_card_tiger,
)

@Composable
private fun onitamaCardName(cardId: Int): String = CardNameRes.getOrNull(cardId)?.let { stringResource(it) }
    ?: stringResource(R.string.onitama_card_fallback, cardId + 1)

/**
 * Card id to its `(d_row, d_col)` offsets from seat 0's point of view,
 * mirroring the core card table. Only used to draw each card's move
 * diagram; move legality always comes from the snapshot's legal codes.
 */
private val CardMoves: List<List<Pair<Int, Int>>> = listOf(
    listOf(0 to -1, -1 to 0, 0 to 1), // Boar
    listOf(0 to -1, 1 to 1, -1 to 1), // Cobra
    listOf(0 to -2, -1 to 0, 0 to 2), // Crab
    listOf(1 to -1, -1 to 0, 1 to 1), // Crane
    listOf(-1 to -2, 1 to -1, -1 to 2, 1 to 1), // Dragon
    listOf(1 to -1, -1 to -1, 0 to 1), // Eel
    listOf(0 to -1, -1 to -1, 0 to 1, -1 to 1), // Elephant
    listOf(0 to -2, -1 to -1, 1 to 1), // Frog
    listOf(0 to -1, -1 to -1, 1 to 1, 0 to 1), // Goose
    listOf(0 to -1, 1 to 0, -1 to 0), // Horse
    listOf(-1 to -1, 1 to 0, -1 to 1), // Mantis
    listOf(1 to -1, -1 to -1, 1 to 1, -1 to 1), // Monkey
    listOf(1 to 0, -1 to 0, 0 to 1), // Ox
    listOf(1 to -1, -1 to 1, 0 to 2), // Rabbit
    listOf(1 to -1, 0 to -1, 0 to 1, -1 to 1), // Rooster
    listOf(1 to 0, -2 to 0), // Tiger
)

/** A decoded move code: `from`/`to` are null for a pass (card swap only). */
private data class DecodedMove(val code: Int, val from: Int?, val to: Int?, val card: Int)

/** Moves reaching one destination with different cards; the player picks which card to use. */
private data class PendingChoice(val moves: List<DecodedMove>)

private fun decodeMove(code: Int): DecodedMove? = if (code >= PASS_BASE) {
    val card = code - PASS_BASE
    if (card in 0..15) DecodedMove(code, null, null, card) else null
} else {
    val card = code % 16
    val pair = code / 16
    val from = pair / CELL_COUNT
    val to = pair % CELL_COUNT
    if (from in 0 until CELL_COUNT) DecodedMove(code, from, to, card) else null
}

@Composable
fun OnitamaScreen(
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
    val tactile = LocalTactileFeedback.current
    LaunchedEffect(vm) {
        vm.feedback.collect { feedback.play(it, view) }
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

    // Tap flow state: pick a card, then one of its pieces, then a square
    // (a piece-first tap auto-selects the card when only one card moves
    // that piece). Cleared whenever the position changes.
    var selectedCard by remember { mutableStateOf<Int?>(null) }
    var selectedFrom by remember { mutableStateOf<Int?>(null) }
    // A tapped destination two cards both reach: play waits for a card tap.
    var pendingChoice by remember { mutableStateOf<PendingChoice?>(null) }
    LaunchedEffect(snapshot.revision) {
        selectedCard = null
        selectedFrom = null
        pendingChoice = null
    }

    val board = snapshot.board as? BoardView.Onitama
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }
    // FFI contract: cells are signed piece codes (25, row-major; 1/2 seat
    // 0 pawn/king, -1/-2 seat 1 pawn/king); cards are the 5 card ids
    // [seat0, seat0, seat1, seat1, neutral]; lastMove is [from, to, card]
    // (255, 255, card for a pass), empty before the first move.
    val cells = board.cells.map { it.toInt() }
    val cards = board.cards.map { it.toInt() and 0xFF }
    val lastParts = board.lastMove.map { it.toInt() and 0xFF }
    val lastFrom = lastParts.getOrNull(0)?.takeIf { it in 0 until CELL_COUNT }
    val lastTo = lastParts.getOrNull(1)?.takeIf { it in 0 until CELL_COUNT }
    val toMoveSeat = snapshot.toMove.toInt()
    val toMoveName = snapshot.seats.getOrNull(toMoveSeat)?.name ?: stringResource(R.string.common_player)

    val legalCodes = remember(snapshot.legalMoves) { snapshot.legalMoves.map { it.toInt() } }
    val decoded = remember(legalCodes) { legalCodes.mapNotNull(::decodeMove) }
    val pieceMoves = decoded.filter { it.from != null }
    val passMoves = decoded.filter { it.from == null }
    val moverHand = if (toMoveSeat == 0) cards.take(2) else cards.drop(2).take(2)

    val movablePieces = pieceMoves
        .filter { selectedCard == null || it.card == selectedCard }
        .filter { selectedFrom == null || it.from == selectedFrom }
        .mapNotNull { it.from }
        .toSet()
    val destinations = pieceMoves
        .filter { selectedCard == null || it.card == selectedCard }
        .filter { selectedFrom == null || it.from == selectedFrom }
        .mapNotNull { it.to }
        .toSet()

    fun playMove(move: DecodedMove) {
        selectedCard = null
        selectedFrom = null
        pendingChoice = null
        vm.play(move.code)
    }

    fun onCardTap(card: Int) {
        if (!humanTurn || card !in moverHand) return
        pendingChoice?.let { pending ->
            pending.moves.firstOrNull { it.card == card }?.let {
                playMove(it)
                return
            }
            pendingChoice = null
        }
        // With no piece move available, tapping a card passes by
        // swapping it with the neutral card.
        passMoves.firstOrNull { it.card == card }?.let {
            playMove(it)
            return
        }
        if (selectedCard == card) {
            selectedCard = null
            selectedFrom = null
        } else {
            selectedCard = card
            val from = selectedFrom
            if (from != null && pieceMoves.none { it.card == card && it.from == from }) {
                selectedFrom = null
            }
        }
        // Card (de)selection is a local tap with no VM move behind it:
        // one Select tick. Card taps that play a move returned above and
        // take the VM's Move cue instead.
        tactile.select()
    }

    fun onCellTap(cellIndex: Int) {
        if (!humanTurn) return
        // Any board tap dismisses a pending card choice and returns to the
        // previous selection (the picked piece stays picked, if any).
        if (pendingChoice != null) {
            pendingChoice = null
            tactile.select()
            return
        }
        val card = selectedCard
        val from = selectedFrom
        // Both a card and a piece are picked: the square completes the move.
        if (card != null && from != null) {
            pieceMoves.firstOrNull { it.card == card && it.from == from && it.to == cellIndex }
                ?.let {
                    playMove(it)
                    return
                }
        }
        val piece = cells.getOrElse(cellIndex) { 0 }
        val isMoverPiece = (toMoveSeat == 0 && piece > 0) || (toMoveSeat == 1 && piece < 0)
        if (isMoverPiece) {
            if (card != null) {
                selectedFrom =
                    if (pieceMoves.any { it.card == card && it.from == cellIndex }) cellIndex else null
            } else {
                selectedFrom = cellIndex
                // Piece-first tap: auto-select its card when only one fits.
                val cardsForPiece = pieceMoves.filter { it.from == cellIndex }.map { it.card }.distinct()
                if (cardsForPiece.size == 1) selectedCard = cardsForPiece.single()
            }
            tactile.select()
            return
        }
        // Only a card (or only a piece) is picked: a square that exactly
        // one remaining move lands on completes that move.
        val completing = pieceMoves.filter {
            it.to == cellIndex &&
                (card == null || it.card == card) &&
                (from == null || it.from == from)
        }
        when {
            completing.size == 1 -> playMove(completing.single())

            completing.size > 1 -> {
                // Two different cards reach this square. If each card maps
                // to exactly one move, let the player choose between them
                // instead of dropping the tap.
                val byCard = completing.groupBy { it.card }
                if (byCard.size > 1 && byCard.values.all { it.size == 1 }) {
                    pendingChoice = PendingChoice(
                        byCard.values.map { it.single() }.sortedBy { moverHand.indexOf(it.card) },
                    )
                    tactile.select()
                } else if (from != null && cellIndex !in destinations) {
                    selectedFrom = null
                    tactile.reject()
                }
            }

            from != null && cellIndex !in destinations -> {
                selectedFrom = null
                tactile.reject()
            }

            // A board tap that completes nothing and is not a legal
            // destination for the current selection is an illegal move.
            else -> tactile.reject()
        }
    }

    val playerFallbacks = listOf(
        stringResource(R.string.onitama_player_number, 1),
        stringResource(R.string.onitama_player_number, 2),
    )
    val seatName = { seat: Int ->
        snapshot.seats.getOrNull(seat)?.name ?: playerFallbacks.getOrElse(seat) { playerFallbacks[0] }
    }

    // Last-move narration for the status live region. The board view
    // exposes [from, to, card] (255, 255, card for a pass), and the piece
    // now at the destination names the mover and pawn/king, so the label
    // needs no inference. A pass is the previous seat (turns alternate).
    val lastCardRes = lastParts.getOrNull(2)
        ?.takeIf { it in CardNameRes.indices }
        ?.let { CardNameRes[it] }
    val lastCardName = lastCardRes?.let { stringResource(it) }
    val lastEventLabel: String? = when {
        lastTo != null -> {
            val toCell = lastTo
            val piece = cells.getOrElse(toCell) { 0 }
            val actorSeat = when {
                piece > 0 -> 0
                piece < 0 -> 1
                else -> 1 - toMoveSeat
            }
            val pieceLabelRes = when (kotlin.math.abs(piece)) {
                2 -> R.string.onitama_a11y_king
                1 -> R.string.onitama_a11y_pawn
                else -> null
            }
            buildString {
                append(stringResource(R.string.onitama_a11y_moved, seatName(actorSeat)))
                if (pieceLabelRes != null) append(" ").append(stringResource(pieceLabelRes))
                append(" ").append(
                    stringResource(
                        R.string.onitama_a11y_moved_to,
                        toCell / BOARD_SIZE + 1,
                        toCell % BOARD_SIZE + 1,
                    ),
                )
                if (lastCardName != null) {
                    append(" ").append(stringResource(R.string.onitama_a11y_moved_with, lastCardName))
                }
            }
        }

        lastCardName != null -> stringResource(
            R.string.onitama_a11y_passed_with,
            seatName(1 - toMoveSeat),
            lastCardName,
        )

        else -> null
    }

    TurnGameLayout(
        snapshot = snapshot,
        setup = setup,
        scores = scores,
        status = when {
            over -> finishedStatusText(snapshot, setup.mode == PlayMode.VS_AI, setup.humanSeat)

            snapshot.aiToMove -> stringResource(R.string.common_ai_thinking)

            pendingChoice != null -> stringResource(R.string.onitama_status_choose_card)

            else -> listOfNotNull(
                if (passMoves.isNotEmpty()) {
                    stringResource(R.string.onitama_status_to_move_no_move, toMoveName)
                } else {
                    stringResource(R.string.common_status_to_move, toMoveName)
                },
                lastEventLabel,
            ).joinToString(" · ")
        },
        boardAspectRatio = 1f,
        // Wide hybrid: plaques are fully redundant (both card bars label
        // their hands with seat names), so no identity chips. The hands
        // flank the centred board (opponent above, own below); in short
        // wide windows the own hand moves to a side-column bottom (see
        // WideFooterPlacement.FLANKING). Reserves: opponent bar 54dp
        // tiles + 6dp bottom padding, own hand 54dp tiles.
        wideShowChips = false,
        showStatus = false,
        wideFooterPlacement = WideFooterPlacement.FLANKING,
        wideHeaderReserve = 60.dp,
        wideFooterReserve = 54.dp,
        onClose = onClose,
        onUndo = vm::undo,
        onRestart = vm::restart,
        onNewSetup = onNewSetup,
        header = {
            OnitamaCardBar(
                cards = cards,
                seatNames = listOf(seatName(0), seatName(1)),
                toMoveSeat = toMoveSeat,
                selectedCard = selectedCard,
                humanTurn = humanTurn,
                passCards = passMoves.map { it.card }.toSet(),
                choosing = humanTurn && pendingChoice != null && toMoveSeat == 1,
                chooserCards = pendingChoice?.moves?.map { it.card }?.toSet().orEmpty(),
                onCard = ::onCardTap,
            )
        },
        footer = {
            OnitamaOwnHand(
                cards = cards,
                seatNames = listOf(seatName(0), seatName(1)),
                toMoveSeat = toMoveSeat,
                selectedCard = selectedCard,
                humanTurn = humanTurn,
                passCards = passMoves.map { it.card }.toSet(),
                choosing = humanTurn && pendingChoice != null && toMoveSeat == 0,
                chooserCards = pendingChoice?.moves?.map { it.card }?.toSet().orEmpty(),
                onCard = ::onCardTap,
            )
        },
    ) { modifier ->
        OnitamaBoard(
            cells = cells,
            movablePieces = movablePieces,
            destinations = destinations,
            selectedFrom = selectedFrom,
            lastFrom = lastFrom,
            lastTo = lastTo,
            humanTurn = humanTurn,
            seatNames = listOf(seatName(0), seatName(1)),
            onCell = ::onCellTap,
            modifier = modifier,
        )
    }

    if (showResult) {
        ResultSheet(
            gameId = setup.gameId,
            titleOverride = finishedStatusText(snapshot, setup.mode == PlayMode.VS_AI, setup.humanSeat).ifBlank { null },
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

/** Seat 1's hand (opponent side, stays at the top) plus the spare card. */
@Composable
private fun OnitamaCardBar(
    cards: List<Int>,
    seatNames: List<String>,
    toMoveSeat: Int,
    selectedCard: Int?,
    humanTurn: Boolean,
    passCards: Set<Int>,
    choosing: Boolean,
    chooserCards: Set<Int>,
    onCard: (Int) -> Unit,
) {
    val player2Fallback = stringResource(R.string.onitama_player_number, 2)
    Column(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        CardHandRow(
            seat = 1,
            label = seatNames.getOrElse(1) { player2Fallback },
            cardIds = cards.drop(2).take(2),
            rotate = true,
            enabled = humanTurn && toMoveSeat == 1,
            selectedCard = selectedCard,
            passCards = passCards,
            choosing = choosing,
            chooserCards = chooserCards,
            onCard = onCard,
            trailing = {
                // The neutral ("spare") card the next played card swaps with.
                val spare = cards.getOrElse(4) { 0 }
                CardTile(
                    cardId = spare,
                    label = stringResource(R.string.onitama_a11y_spare_card, onitamaCardName(spare)),
                    rotate = false,
                    selected = false,
                    enabled = false,
                    isPass = false,
                    modifier = Modifier.width(62.dp),
                    onClick = {},
                )
            },
        )
    }
}

/** Seat 0's hand: the primary selection row, anchored below the board. */
@Composable
private fun OnitamaOwnHand(
    cards: List<Int>,
    seatNames: List<String>,
    toMoveSeat: Int,
    selectedCard: Int?,
    humanTurn: Boolean,
    passCards: Set<Int>,
    choosing: Boolean,
    chooserCards: Set<Int>,
    onCard: (Int) -> Unit,
) {
    val player1Fallback = stringResource(R.string.onitama_player_number, 1)
    CardHandRow(
        seat = 0,
        label = seatNames.getOrElse(0) { player1Fallback },
        cardIds = cards.take(2),
        rotate = false,
        enabled = humanTurn && toMoveSeat == 0,
        selectedCard = selectedCard,
        passCards = passCards,
        choosing = choosing,
        chooserCards = chooserCards,
        onCard = onCard,
        trailing = null,
    )
}

@Composable
private fun CardHandRow(
    seat: Int,
    label: String,
    cardIds: List<Int>,
    rotate: Boolean,
    enabled: Boolean,
    selectedCard: Int?,
    passCards: Set<Int>,
    choosing: Boolean,
    chooserCards: Set<Int>,
    onCard: (Int) -> Unit,
    trailing: (@Composable () -> Unit)?,
) {
    val chooseCardA11y = stringResource(R.string.onitama_a11y_choose_card)
    val chooserSemantics = if (choosing) {
        Modifier.semantics {
            contentDescription = chooseCardA11y
            liveRegion = LiveRegionMode.Polite
        }
    } else {
        Modifier
    }
    Row(
        Modifier.fillMaxWidth().then(chooserSemantics),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(56.dp),
        )
        for (cardId in cardIds) {
            val name = onitamaCardName(cardId)
            val isPicked = selectedCard == cardId
            val isChoice = choosing && cardId in chooserCards
            val isPass = cardId in passCards && enabled
            val cardDesc = stringResource(R.string.onitama_a11y_card_label, label, name) +
                (
                    if (isPicked) {
                        ", " + stringResource(R.string.common_a11y_selected)
                    } else {
                        ""
                    }
                    ) +
                (if (isPass) ", " + stringResource(R.string.onitama_a11y_pass) else "")
            CardTile(
                cardId = cardId,
                label = cardDesc,
                rotate = rotate,
                selected = isPicked || isChoice,
                enabled = enabled,
                isPass = isPass,
                modifier = Modifier.weight(1f),
                onClick = { onCard(cardId) },
            )
        }
        trailing?.invoke()
    }
}

@Composable
private fun CardTile(
    cardId: Int,
    label: String,
    rotate: Boolean,
    selected: Boolean,
    enabled: Boolean,
    isPass: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val name = onitamaCardName(cardId)
    // Pulse once when this card becomes the selection (Tangram pickup);
    // snap flat with Reduce Motion.
    val cardReduceMotion = LocalReduceMotion.current
    val cardScale = remember { Animatable(1f) }
    var prevCardSelected by remember { mutableStateOf(selected) }
    LaunchedEffect(selected) {
        val was = prevCardSelected
        prevCardSelected = selected
        if (cardReduceMotion || !selected || was) {
            cardScale.snapTo(1f)
        } else {
            cardScale.snapTo(1.06f)
            cardScale.animateTo(1f, tween(Tokens.Motion.quickMs))
        }
    }
    Surface(
        modifier = modifier
            .height(54.dp)
            .graphicsLayer {
                scaleX = cardScale.value
                scaleY = cardScale.value
            }
            .semantics { contentDescription = label }
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = if (selected) scheme.primaryContainer else scheme.surfaceContainerHighest,
        border = androidx.compose.foundation.BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) scheme.primary else scheme.outlineVariant.copy(alpha = 0.55f),
        ),
    ) {
        Column(
            Modifier.fillMaxSize().padding(4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                if (isPass) stringResource(R.string.onitama_card_pass, name) else name,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            CardMiniGrid(cardId = cardId, rotate = rotate)
        }
    }
}

/** A card's move diagram on a 5x5 dot grid, centre dot = the moving piece. */
@Composable
private fun CardMiniGrid(cardId: Int, rotate: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val dotColor = scheme.onSurfaceVariant.copy(alpha = 0.45f)
    val moveColor = scheme.primary
    val centreColor = scheme.onSurface
    Canvas(Modifier.size(30.dp)) {
        val step = size.minDimension / 5f
        fun centre(row: Int, col: Int): Offset = Offset((col + 0.5f) * step, (row + 0.5f) * step)
        for (r in 0 until 5) {
            for (c in 0 until 5) {
                drawCircle(dotColor, radius = step * 0.09f, center = centre(r, c))
            }
        }
        for ((dr, dc) in CardMoves.getOrElse(cardId) { emptyList() }) {
            val r = if (rotate) -dr else dr
            val c = if (rotate) -dc else dc
            drawCircle(moveColor, radius = step * 0.18f, center = centre(2 + r, 2 + c))
        }
        drawCircle(centreColor, radius = step * 0.14f, center = centre(2, 2))
    }
}

/** The 5x5 board: a well of tiles, pieces as discs, dots on destinations. */
@Composable
private fun OnitamaBoard(
    cells: List<Int>,
    movablePieces: Set<Int>,
    destinations: Set<Int>,
    selectedFrom: Int?,
    lastFrom: Int?,
    lastTo: Int?,
    humanTurn: Boolean,
    seatNames: List<String>,
    onCell: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        for (r in 0 until BOARD_SIZE) {
            Row(
                Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                for (c in 0 until BOARD_SIZE) {
                    val index = r * BOARD_SIZE + c
                    BoardTile(
                        index = index,
                        seatNames = seatNames,
                        piece = cells.getOrElse(index) { 0 },
                        isShrine = index == SEAT1_SHRINE || index == SEAT0_SHRINE,
                        movable = index in movablePieces,
                        destination = index in destinations,
                        selected = index == selectedFrom,
                        isLastFrom = index == lastFrom,
                        isLastTo = index == lastTo,
                        clickableCell = humanTurn && (index in movablePieces || index in destinations),
                        humanTurn = humanTurn,
                        onClick = { onCell(index) },
                        modifier = Modifier.weight(1f).aspectRatio(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun BoardTile(
    index: Int,
    seatNames: List<String>,
    piece: Int,
    isShrine: Boolean,
    movable: Boolean,
    destination: Boolean,
    selected: Boolean,
    isLastFrom: Boolean,
    isLastTo: Boolean,
    clickableCell: Boolean,
    humanTurn: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val tactile = LocalTactileFeedback.current
    // One bounded scale per tile (Tangram pattern): pop-settle when a
    // piece lands here, pulse once on selection. Settle wins; both snap
    // with Reduce Motion.
    val reduceMotion = LocalReduceMotion.current
    val reduceMotionNow = rememberUpdatedState(reduceMotion)
    val pieceScale = remember { Animatable(1f) }
    var prevPiece by remember { mutableStateOf(piece) }
    var prevTileSelected by remember { mutableStateOf(selected) }
    LaunchedEffect(piece, selected) {
        val wasPiece = prevPiece
        val wasSelected = prevTileSelected
        prevPiece = piece
        prevTileSelected = selected
        if (reduceMotionNow.value) {
            pieceScale.snapTo(1f)
        } else if (piece != 0 && wasPiece != piece) {
            pieceScale.snapTo(0.72f)
            pieceScale.animateTo(1f, VaultMotion.piece())
        } else if (selected && !wasSelected) {
            pieceScale.snapTo(1.07f)
            pieceScale.animateTo(1f, tween(Tokens.Motion.quickMs))
        }
    }
    val row = index / BOARD_SIZE
    val col = index % BOARD_SIZE
    val seat = when {
        piece > 0 -> 0
        piece < 0 -> 1
        else -> null
    }
    val isKing = piece == 2 || piece == -2
    val seatNumberFallback = stringResource(R.string.common_seat_number, (seat ?: 0) + 1)
    val stateWord = if (seat == null) {
        stringResource(R.string.cell_empty)
    } else {
        stringResource(
            R.string.onitama_a11y_seat_piece,
            seatNames.getOrElse(seat) { seatNumberFallback },
            stringResource(if (isKing) R.string.onitama_a11y_king else R.string.onitama_a11y_pawn),
        )
    }
    val labelSuffixes = listOfNotNull(
        when {
            index == SEAT1_SHRINE -> stringResource(R.string.onitama_a11y_seat_2_shrine)
            index == SEAT0_SHRINE -> stringResource(R.string.onitama_a11y_seat_1_shrine)
            else -> null
        },
        when {
            selected -> stringResource(R.string.common_a11y_selected)
            movable -> stringResource(R.string.onitama_a11y_can_move)
            else -> null
        },
        if (destination) stringResource(R.string.onitama_a11y_can_move_here) else null,
        when {
            isLastTo -> stringResource(R.string.onitama_a11y_last_move)
            isLastFrom -> stringResource(R.string.onitama_a11y_moved_from_here)
            else -> null
        },
    )
    val label = (
        listOf(stringResource(R.string.cell_description, row + 1, col + 1, stateWord)) +
            labelSuffixes
        ).joinToString(", ")
    Surface(
        modifier = modifier
            .semantics { contentDescription = label }
            .clip(RoundedCornerShape(8.dp))
            .then(
                when {
                    clickableCell -> Modifier.clickable(role = Role.Button, onClick = onClick)

                    // A tap on a tile that is neither movable nor a
                    // destination buzzes Reject on the human's turn.
                    humanTurn -> Modifier.pointerInput(Unit) {
                        detectTapGestures { tactile.reject() }
                    }

                    else -> Modifier.clickable(enabled = false, role = Role.Button, onClick = onClick)
                },
            ),
        shape = RoundedCornerShape(8.dp),
        color = if (isShrine) scheme.secondaryContainer.copy(alpha = 0.55f) else scheme.surfaceContainerHighest,
        border = androidx.compose.foundation.BorderStroke(
            width = when {
                selected -> 3.dp
                isLastTo -> 2.dp
                else -> 1.dp
            },
            color = when {
                selected || isLastTo -> scheme.primary
                movable -> scheme.primary.copy(alpha = 0.65f)
                else -> scheme.outlineVariant.copy(alpha = 0.55f)
            },
        ),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (isShrine) {
                // The shrine arch: a ring on the temple cell.
                Box(
                    Modifier
                        .fillMaxSize(0.62f)
                        .clip(CircleShape)
                        .border(2.dp, scheme.onSurfaceVariant.copy(alpha = 0.8f), CircleShape),
                )
            }
            if (seat == null && destination) {
                Box(
                    Modifier
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(scheme.primary.copy(alpha = 0.7f)),
                )
            } else if (seat == null && isLastFrom) {
                Box(
                    Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .border(2.dp, scheme.primary.copy(alpha = 0.8f), CircleShape),
                )
            }
            if (seat != null) {
                val fill = if (seat == 0) DarkStone else CreamStone
                Box(
                    Modifier
                        .fillMaxSize(if (isKing) 0.82f else 0.74f)
                        .graphicsLayer {
                            scaleX = pieceScale.value
                            scaleY = pieceScale.value
                        }
                        .clip(CircleShape)
                        .background(fill)
                        .border(
                            width = if (destination) 3.dp else 1.dp,
                            color = if (destination) scheme.primary else StoneOutline,
                            shape = CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isKing) {
                        // The king's inner mark, so it reads apart from pawns.
                        Box(
                            Modifier
                                .fillMaxSize(0.42f)
                                .clip(CircleShape)
                                .background(if (seat == 0) CreamStone else DarkStone),
                        )
                    }
                }
            }
        }
    }
}
