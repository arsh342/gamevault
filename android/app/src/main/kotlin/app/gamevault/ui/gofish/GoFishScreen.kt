package app.gamevault.ui.gofish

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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.text.font.FontWeight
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
import app.gamevault.ui.components.PaperBurst
import app.gamevault.ui.components.PassDeviceCover
import app.gamevault.ui.components.Plaques
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.finishedStatusText
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme
import kotlinx.coroutines.delay

/** Move codes (the FFI contract): 0 = Draw, 1–13 = Ask(rank). */
private const val MOVE_DRAW = 0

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

/** Last board seen, used to name who made the last ask (Farkle PrevBoard pattern). */
private data class PrevBoard(val toMove: Int)

/**
 * Go Fish screen: a felt-green table with the opponent's hand at the top,
 * the pond in the middle, and your rank chips at the bottom.
 *
 * Card bytes decode as `rank * 4 + suit`: rank 1–13 (Ace…King), suit
 * 0–3 (spades, hearts, diamonds, clubs). The board carries both hands
 * (§C8); they are never rendered the same way twice:
 *
 * - VsAi and local pass-and-play alike: the opponent (non-mover) hand at
 *   the top is always masked as card backs — its card bytes are in the
 *   view but only the count is drawn, so on a shared screen in local play
 *   the other player's cards never leak during your turn. The bottom
 *   chips always belong to the seat to move (local) / the human seat
 *   (VsAi), so passing the device hands the turn over.
 *
 * Tapping a rank chip sends `Ask(rank)` immediately; tapping the pond
 * sends `Draw` (code 0, only legal with an empty hand).
 */
@Composable
fun GoFishScreen(vm: TurnGameViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val scores by vm.scores.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    LaunchedEffect(vm) { vm.feedback.collect { feedback.play(it, view) } }

    val board = snapshot.board as? BoardView.GoFish
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    val over = snapshot.result != null
    val isVsAi = setup.mode == PlayMode.VS_AI
    val toMoveSeat = snapshot.toMove.toInt().coerceIn(0, 1)
    // The hand at the bottom of the table: in VsAi always the human's seat;
    // in local play, whoever is to move (pass-and-play on one device).
    val mySeat = if (isVsAi) setup.humanSeat.coerceIn(0, 1) else toMoveSeat
    val opponentSeat = 1 - mySeat

    val hand0 = board.hand0.map { it.toInt() }
    val hand1 = board.hand1.map { it.toInt() }
    val myHand = if (mySeat == 0) hand0 else hand1
    val opponentHand = if (opponentSeat == 0) hand0 else hand1
    val boardBooks = board.books.map { it.toInt() }
    val myBooks = boardBooks.getOrElse(mySeat) { 0 }
    val opponentBooks = boardBooks.getOrElse(opponentSeat) { 0 }
    val pondCount = board.pondCount.toInt()
    val lastAskRank = board.lastAskRank.toInt().coerceIn(0, 13)
    val lastCaught = board.lastCaught.toInt()
    val lastDrew = board.lastDrew.toInt()

    // Distinct ranks in the bottom hand with counts, ascending — the chips.
    val rankGroups = myHand.groupBy { (it / 4).coerceIn(1, 13) }.entries
        .sortedBy { it.key }
        .map { (rank, cards) -> rank to cards.size }

    // Who made the last ask? The seat to move in *this* snapshot is the asker
    // after a catch (turn kept) but the other seat after a pass, so track
    // the previous snapshot's seat to move, like Farkle's PrevBoard notice.
    // A forward move (moveCount +1) attributes the last event to the
    // previous mover; restarts and undos clear the attribution.
    var prevBoard by remember { mutableStateOf<PrevBoard?>(null) }
    var lastAsker by remember { mutableStateOf<Int?>(null) }
    var prevMoveCount by remember { mutableIntStateOf(-1) }
    LaunchedEffect(snapshot.revision) {
        val currentMoveCount = snapshot.moveCount.toInt()
        if (currentMoveCount == prevMoveCount + 1) {
            lastAsker = prevBoard?.toMove
        } else if (currentMoveCount <= prevMoveCount) {
            lastAsker = null
        }
        prevBoard = PrevBoard(toMoveSeat)
        prevMoveCount = currentMoveCount
    }

    val humanPlayTurn = !over && !snapshot.aiToMove
    val canDraw = humanPlayTurn && MOVE_DRAW.toUInt() in snapshot.legalMoves
    val canAsk: (Int) -> Boolean = { rank ->
        humanPlayTurn && rank.toUInt() in snapshot.legalMoves
    }

    val asker = (lastAsker ?: toMoveSeat).coerceIn(0, 1)
    val askerName = snapshot.seats.getOrNull(asker)?.name ?: stringResource(R.string.default_local_name, asker + 1)
    val askerLabel = when {
        !isVsAi -> askerName
        asker == setup.humanSeat -> stringResource(R.string.default_player_name)
        else -> stringResource(R.string.ai_name)
    }
    val lastEvent: String? = when {
        lastAskRank > 0 && lastCaught > 0 ->
            stringResource(R.string.gofish_status_caught, askerLabel, rankPlural(lastAskRank), lastCaught)

        lastAskRank > 0 && lastDrew >= 0 ->
            stringResource(R.string.gofish_status_go_fish_drew, askerLabel, drawnLabel(lastDrew))

        lastAskRank > 0 ->
            stringResource(R.string.gofish_status_go_fish_nothing, askerLabel, rankPlural(lastAskRank))

        lastDrew >= 0 -> stringResource(R.string.gofish_status_drew, askerLabel, drawnLabel(lastDrew))

        else -> null
    }
    val toMoveName = snapshot.seats.getOrNull(toMoveSeat)?.name ?: stringResource(R.string.default_local_name, toMoveSeat + 1)
    val status = when {
        over -> finishedStatusText(snapshot, isVsAi, setup.humanSeat).ifBlank { stringResource(R.string.common_game_over) }
        lastEvent != null && lastAsker != null -> lastEvent
        snapshot.aiToMove -> ""
        canDraw -> stringResource(R.string.gofish_no_cards)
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
        GoFishTable(
            opponentCards = opponentHand,
            opponentFaceDown = true,
            opponentBooks = opponentBooks,
            myBooks = myBooks,
            pondCount = pondCount,
            canDraw = canDraw,
            rankGroups = rankGroups,
            canAsk = canAsk,
            onDraw = { vm.play(MOVE_DRAW) },
            onAsk = { rank -> vm.play(rank) },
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
                stringResource(R.string.gofish_pass_device_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    // Local pass-and-play cover: when the seat to move changes to the other
    // human seat, hide the table until that player taps ready, so the player
    // who just finished cannot peek at the next player's hand. Vs-AI and
    // solo/online games never cover (all-human local seats only).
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
                    goFishCaption(setup),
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

/** The felt table: opponent at the top, pond centre, your rank chips below. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GoFishTable(
    opponentCards: List<Int>,
    opponentFaceDown: Boolean,
    opponentBooks: Int,
    myBooks: Int,
    pondCount: Int,
    canDraw: Boolean,
    rankGroups: List<Pair<Int, Int>>,
    canAsk: (Int) -> Boolean,
    onDraw: () -> Unit,
    onAsk: (Int) -> Unit,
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
            // allocated less height than the opponent row and the pond
            // need. Scale both by one shared factor when their combined
            // height (each width * 1.4) exceeds the height left after the
            // fixed chrome (felt padding, column/inner gaps, both book
            // badges, the pond label and the 64.dp rank chips); on tall
            // screens the factor is 1 and the nominal widths stand. The
            // two weight spacers absorb any remainder.
            val feltInnerWidth = (maxWidth - Tokens.Space.l * 2).coerceAtLeast(0.dp)
            // Wide600 (same LocalConfiguration detection as the screen):
            // the pond is a single centre card, so at fold/tablet widths
            // scale it up toward the available inner width (height stays
            // pondWidth * 1.4 below); phones keep 128.dp. The width is
            // chosen here, before the heightScale guard, so short felts
            // still shrink the pond and the opponent row together. The
            // opponent hand tiers (shrinkCardWidth) are unchanged.
            val wide600 = LocalConfiguration.current.screenWidthDp >= 600
            val opponentCardWidth =
                if (opponentCards.isEmpty()) 0.dp else shrinkCardWidth(opponentCards.size, feltInnerWidth)
            val pondCardWidth =
                if (wide600) {
                    minOf(200.dp, feltInnerWidth * 0.27f)
                } else {
                    minOf(128.dp, feltInnerWidth)
                }
            // Phone chips (H79 audit): rank chips are ~69-78dp wide, so a
            // 5-group hand already exceeds the 355dp felt inner width and
            // the row scrolled. On <600dp screens they wrap in a FlowRow
            // (below) instead; at most four chips fit per row at 411dp
            // (4 * 78 + 3 * 8 = 336), so budget ceil(n / 4) rows here.
            val phoneChipRows = if (!wide600 && rankGroups.isNotEmpty()) {
                ((rankGroups.size + 3) / 4).coerceAtLeast(1)
            } else {
                1
            }
            val chipsHeight =
                if (rankGroups.isEmpty()) 24.dp else 64.dp * phoneChipRows + 8.dp * (phoneChipRows - 1).toFloat()
            val chromeHeight =
                Tokens.Space.l * 2 + Tokens.Space.m * 4 + Tokens.Space.s * 3 + 32.dp * 2 + 20.dp + chipsHeight
            val desiredCardHeight = (opponentCardWidth + pondCardWidth) * 1.4f
            val cardBudget = (maxHeight - chromeHeight).coerceAtLeast(0.dp)
            val heightScale =
                if (desiredCardHeight > 0.dp && desiredCardHeight > cardBudget) {
                    (cardBudget / desiredCardHeight).coerceIn(0f, 1f)
                } else {
                    1f
                }
            val pondWidth = (pondCardWidth * heightScale).coerceAtLeast(28.dp)
            val opponentMaxCardWidth =
                if (opponentCards.isEmpty()) {
                    Dp.Unspecified
                } else {
                    (opponentCardWidth * heightScale).coerceAtLeast(28.dp)
                }
            Column(
                Modifier.fillMaxSize().padding(Tokens.Space.l),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                ) {
                    // This hand is always masked, in VsAi and local play
                    // alike: the card bytes are in the view but only the
                    // count (backs) is ever drawn, so the non-mover's cards
                    // never leak on a shared screen during your turn.
                    TableBadge(stringResource(R.string.gofish_badge_books, opponentBooks))
                    HandRow(
                        cards = opponentCards,
                        faceDownAll = opponentFaceDown,
                        maxCardWidth = opponentMaxCardWidth,
                    )
                }
                Spacer(Modifier.weight(1f))
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                ) {
                    val pondDescription = stringResource(R.string.gofish_a11y_pond, pondCount)
                    Surface(
                        modifier = Modifier
                            .semantics {
                                contentDescription = pondDescription
                            }
                            .settlePop(pondCount)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = canDraw, role = Role.Button, onClick = onDraw),
                        shape = RoundedCornerShape(12.dp),
                        color = CardBackBlue,
                        border = BorderStroke(
                            if (canDraw) 3.dp else 1.dp,
                            if (canDraw) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.55f),
                        ),
                        shadowElevation = 3.dp,
                    ) {
                        Box(
                            Modifier
                                .size(width = pondWidth, height = pondWidth * 1.4f)
                                .padding(6.dp)
                                .border(
                                    1.5.dp,
                                    Color.White.copy(alpha = 0.75f),
                                    RoundedCornerShape(6.dp),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            BackPattern(
                                modifier = Modifier.fillMaxSize(),
                                cornerRadius = 6.dp,
                                showEmblem = false,
                            )
                            Text(
                                "$pondCount",
                                color = Color.White,
                                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                            )
                        }
                    }
                    Text(
                        stringResource(R.string.gofish_pond_label),
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    )
                }
                Spacer(Modifier.weight(1f))
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                ) {
                    TableBadge(stringResource(R.string.gofish_badge_books, myBooks))
                    if (rankGroups.isEmpty()) {
                        Text(
                            stringResource(R.string.gofish_no_cards),
                            color = Color.White,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    } else if (wide600) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            rankGroups.forEach { (rank, count) ->
                                RankChip(
                                    rank = rank,
                                    count = count,
                                    enabled = canAsk(rank),
                                    onClick = { onAsk(rank) },
                                )
                            }
                        }
                    } else {
                        // Phone wrap (H79): every rank chip reachable
                        // without scrolling; chips keep their full size
                        // (≤4 per row, matching the height budget above).
                        FlowRow(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            maxItemsInEachRow = 4,
                        ) {
                            rankGroups.forEach { (rank, count) ->
                                RankChip(
                                    rank = rank,
                                    count = count,
                                    enabled = canAsk(rank),
                                    onClick = { onAsk(rank) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One tappable rank in your hand: "K ×2" — tap to ask for that rank. */
@Composable
private fun RankChip(rank: Int, count: Int, enabled: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val askDescription = stringResource(R.string.gofish_a11y_ask_for, rankPlural(rank), count)
    // Size to content at a fixed 64.dp height: expanding to fill the
    // root Box made a sole FlowRow chip stretch to the full row.
    Surface(
        modifier = Modifier
            .wrapContentWidth()
            .height(64.dp)
            .settlePop(count)
            .semantics { contentDescription = askDescription }
            .clip(RoundedCornerShape(18.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = Color.White,
        border = BorderStroke(
            if (enabled) 2.dp else 1.dp,
            if (enabled) scheme.primary else Color(0xFFD8D8D8),
        ),
        shadowElevation = 2.dp,
    ) {
        Box(Modifier.fillMaxHeight(), contentAlignment = Alignment.Center) {
            Text(
                stringResource(R.string.gofish_chip_label, rankLabel(rank), count),
                color = if (enabled) FeltDarkText else Color(0xFF6B6B6B),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            )
        }
    }
}

/** Width for a shrinking hand row: cards narrow as the hand grows. */
private fun shrinkCardWidth(count: Int, maxWidth: Dp): Dp {
    val n = count.coerceAtLeast(1)
    val baseWidth = when {
        n <= 3 -> 88.dp
        n <= 5 -> 64.dp
        n <= 7 -> 48.dp
        else -> 40.dp
    }
    val available = (maxWidth - 8.dp * (n - 1)) / n
    return minOf(baseWidth, available).coerceAtLeast(28.dp)
}

/** A hand of cards, shrinking as more cards join so any total fits the table. */
@Composable
private fun HandRow(cards: List<Int>, faceDownAll: Boolean = false, maxCardWidth: Dp = Dp.Unspecified) {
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
                    // Masked opponent hand: draw the back only — the card
                    // byte in the view is deliberately not rendered.
                    CardBack(
                        width = cardWidth,
                        description = stringResource(R.string.gofish_a11y_opponent_card, index + 1, cards.size),
                    )
                } else {
                    PlayingCard(card = card, width = cardWidth)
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

/** One face-up card: rank/suit corners around a big suit glyph. */
@Composable
private fun PlayingCard(card: Int, width: Dp) {
    val rank = (card / 4).coerceIn(1, 13)
    val suit = (card % 4).coerceIn(0, 3)
    val label = rankLabel(rank)
    val rankName = rankName(rank)
    val color = if (suit == 1 || suit == 2) CardRed else CardDark
    val glyph = SuitGlyphs[suit]
    // Center pip scales with the measured face (<=45% width, <=32% height)
    // so the corner indices stay clear at every card size.
    val cardHeight = width * 1.4f
    val centerGlyphFontSize = minOf(width.value * 0.45f, cardHeight.value * 0.32f).sp
    val cardDescription = stringResource(R.string.common_card_of, rankName, stringResource(SuitNameRes[suit]))
    Surface(
        modifier = Modifier
            .size(width, width * 1.4f)
            .settlePop(card)
            .clearAndSetSemantics { contentDescription = cardDescription },
        shape = RoundedCornerShape(6.dp),
        color = Color.White,
        border = BorderStroke(1.dp, Color(0xFFD8D8D8)),
        shadowElevation = 2.dp,
    ) {
        Box(Modifier.fillMaxSize().padding(6.dp)) {
            Text(
                label,
                color = color,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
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
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.BottomEnd),
            )
        }
    }
}

/** A face-down card back (the always-masked opponent hand). */
@Composable
private fun CardBack(width: Dp, description: String? = null) {
    val cardDescription = description ?: stringResource(R.string.common_face_down_card)
    Surface(
        modifier = Modifier
            .size(width, width * 1.4f)
            .settlePop(0)
            .clearAndSetSemantics { contentDescription = cardDescription },
        shape = RoundedCornerShape(6.dp),
        color = CardBackBlue,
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
                    RoundedCornerShape(7.dp),
                ),
            contentAlignment = Alignment.Center,
        ) {
            BackPattern(modifier = Modifier.fillMaxSize())
        }
    }
}

/** A white pill badge on the felt showing a book count. */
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
private fun GoFishStatus(status: String) {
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
private fun rankPlural(rank: Int): String = when (rank.coerceIn(1, 13)) {
    1 -> stringResource(R.string.gofish_rank_aces)
    11 -> stringResource(R.string.gofish_rank_jacks)
    12 -> stringResource(R.string.gofish_rank_queens)
    13 -> stringResource(R.string.gofish_rank_kings)
    else -> stringResource(R.string.gofish_rank_plural_num, rank)
}

/** A drawn card as a short noun phrase: "a 7", "an Ace", "a Queen". */
@Composable
private fun drawnLabel(card: Int): String {
    val rank = (card / 4).coerceIn(1, 13)
    val name = rankName(rank)
    // English article choice: only Ace and 8 take "an".
    val template = if (rank == 1 || rank == 8) R.string.gofish_drawn_an else R.string.gofish_drawn_a
    return stringResource(template, name)
}

@Composable
private fun goFishCaption(setup: GameSetup): String = when (setup.mode) {
    PlayMode.VS_AI -> stringResource(R.string.common_caption_vs_ai, goFishDifficultyLabel(setup.difficulty))
    PlayMode.ONLINE -> stringResource(R.string.common_caption_online_two_players)
    PlayMode.SOLO -> stringResource(R.string.chip_solo)
    else -> stringResource(R.string.common_caption_offline_pass_and_play)
}

@Composable
private fun goFishDifficultyLabel(difficulty: Difficulty): String = when (difficulty) {
    Difficulty.EASY -> stringResource(R.string.difficulty_easy)
    Difficulty.MEDIUM -> stringResource(R.string.difficulty_medium)
    Difficulty.HARD -> stringResource(R.string.difficulty_hard)
}
