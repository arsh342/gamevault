package app.gamevault.ui.klondike

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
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
import app.gamevault.ui.components.GameTopBar
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.LocalTactileFeedback
import app.gamevault.ui.components.PaperBurst
import app.gamevault.ui.components.Plaques
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.RulesInfoButton
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.VaultIconButton
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme
import kotlinx.coroutines.delay
import dev.oneuiproject.oneui.R as OneUiR

/**
 * Move codes (the FFI contract): 0 = DrawRecycle, 100 + col =
 * WasteToTableau(col), 200 = WasteToFoundation, 300 + col =
 * TableauToFoundation(col), 1000 + (from * cols + to) * 16 + count =
 * TableauToTableau, 4000 + suit * cols + to = FoundationToTableau.
 * The core deals [TABLEAU_COUNT] columns (cols is read back from the board's
 * `tableauCounts` size below, so the codes always match the deal).
 */
private const val TABLEAU_COUNT = 7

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

/** What the player has tapped to move next; null = nothing selected. */
private sealed class KlondikeSelection {
    object Waste : KlondikeSelection()
    data class Tableau(val col: Int, val count: Int) : KlondikeSelection()
    data class Foundation(val suit: Int) : KlondikeSelection()
}

/**
 * Klondike screen (draw-1): a felt-green table with the stock, waste and the
 * four foundations along the top and the tableau columns below.
 *
 * Card bytes decode as `rank * 4 + suit`: rank 1–13 (Ace…King), suit
 * 0–3 (spades, hearts, diamonds, clubs). The board's `tableau` is the piles
 * concatenated bottom → top in pile order, split back apart here with
 * `tableauCounts`/`faceUp`. The stock's card bytes are in the view but only
 * its count is ever drawn — a card back, never a face.
 *
 * Interaction is the classic tap-tap: tap the stock to draw (or recycle),
 * tap a waste/tableau/foundation card (or face-up stack) to select it
 * (highlighted), then tap a destination pile to move it there — the code is
 * sent only when it is in the snapshot's legal moves. Tapping a foundation
 * pile with a waste/tableau selection sends it to that foundation.
 * Double-tapping the waste or a tableau top card sends it straight to its
 * foundation (a silent no-op when that move is illegal).
 */
@Composable
fun KlondikeScreen(vm: TurnGameViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val scores by vm.scores.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    val gameSfx = LocalGameSfx.current
    LaunchedEffect(vm) { vm.feedback.collect { feedback.play(it, view) } }
    val tactile = LocalTactileFeedback.current

    val board = snapshot.board as? BoardView.Klondike
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    val over = snapshot.result != null
    val canPlay = !over && !snapshot.aiToMove
    val legalMoves = snapshot.legalMoves

    // Board piles, split back out of the flattened tableau (bottom → top per
    // pile). Counts are trusted only as far as they slice the flat list.
    val tableauFlat = board.tableau.map { it.toInt() }
    val tableauCounts = board.tableauCounts.map { it.toInt().coerceAtLeast(0) }
    val faceUpCounts = board.faceUp.map { it.toInt().coerceAtLeast(0) }
    val cols = tableauCounts.size.coerceIn(1, TABLEAU_COUNT)
    val piles: List<List<Int>> = run {
        val out = mutableListOf<List<Int>>()
        var start = 0
        for (count in tableauCounts) {
            val end = (start + count).coerceAtMost(tableauFlat.size)
            out += if (end > start) tableauFlat.subList(start, end).toList() else emptyList()
            start = end
        }
        out
    }
    val faceUpList = tableauCounts.mapIndexed { col, count ->
        faceUpCounts.getOrElse(col) { 0 }.coerceIn(0, count)
    }

    val stockCount = board.stock.size
    val wasteCards = board.waste.map { it.toInt() }
    val wasteTop = wasteCards.lastOrNull()
    // 4 foundation top cards by suit; 255 (a -1 Byte here) marks an empty pile.
    val foundationTops = board.foundations.map { it.toInt() }
    val foundationCounts = board.foundationCounts.map { it.toInt().coerceAtLeast(0) }
    val foundationTotal = foundationCounts.sum().coerceIn(0, 52)

    var selection by remember { mutableStateOf<KlondikeSelection?>(null) }
    // A new revision (move, undo, restart) invalidates any tap selection.
    LaunchedEffect(snapshot.revision) { selection = null }

    fun tryPlay(code: Int): Boolean {
        if (!canPlay || code.toUInt() !in legalMoves) return false
        vm.play(code)
        if (code != 0) gameSfx?.play(GameSfx.CardPlace) // code 0 = stock (CardFlip)
        selection = null
        return true
    }

    fun onStockTap() {
        // Draw when the stock has cards; recycle the waste when it does not
        // (the same code 0 in the core).
        if (tryPlay(0)) {
            gameSfx?.play(GameSfx.CardFlip)
        } else {
            selection = null
            tactile.reject()
        }
    }

    fun onWasteTap() {
        when (selection) {
            null -> if (wasteTop != null) {
                selection = KlondikeSelection.Waste
                tactile.select()
            } else {
                tactile.reject()
            }

            else -> {
                selection = null
                tactile.select()
            }
        }
    }

    fun onFoundationTap(suit: Int) {
        when (val sel = selection) {
            null -> {
                // Select a non-empty foundation to move its top card back
                // onto a tableau pile.
                if (foundationCounts.getOrElse(suit) { 0 } > 0) {
                    selection = KlondikeSelection.Foundation(suit)
                    tactile.select()
                } else {
                    tactile.reject()
                }
            }

            is KlondikeSelection.Foundation -> {
                selection = null
                tactile.select()
            }

            KlondikeSelection.Waste -> if (!tryPlay(200)) {
                selection = null
                tactile.reject()
            }

            is KlondikeSelection.Tableau -> {
                // Only the top card can go to a foundation.
                val code = if (sel.count == 1) 300 + sel.col else -1
                if (code < 0 || !tryPlay(code)) {
                    selection = null
                    tactile.reject()
                }
            }
        }
    }

    fun moveSelectionToTableau(to: Int) {
        val code = when (val sel = selection) {
            is KlondikeSelection.Waste -> 100 + to

            is KlondikeSelection.Tableau ->
                1000 + (sel.col * cols + to) * 16 + sel.count

            is KlondikeSelection.Foundation -> 4000 + sel.suit * cols + to

            null -> -1
        }
        if (code < 0 || !tryPlay(code)) {
            selection = null
            tactile.reject()
        }
    }

    fun onTableauTap(col: Int, cardIndex: Int) {
        if (selection != null) {
            // Any tap inside a pile with a selection active is a move
            // attempt onto that pile (the tapped card does not matter).
            moveSelectionToTableau(col)
            return
        }
        val pile = piles.getOrElse(col) { emptyList() }
        val faceDown = (pile.size - faceUpList.getOrElse(col) { 0 }).coerceAtLeast(0)
        if (cardIndex >= faceDown && cardIndex < pile.size) {
            selection = KlondikeSelection.Tableau(col, pile.size - cardIndex)
            tactile.select()
        }
    }

    // Auto-home (double-tap): reuse the same codes tryPlay has always
    // legality-checked (200 waste->foundation, 300+col tableau top->
    // foundation). Illegal moves fire the reject cue and leave any
    // selection untouched, exactly as a rejected destination tap does.
    fun onWasteDoubleTap() {
        if (wasteTop != null && !tryPlay(200)) tactile.reject()
    }

    fun onTableauTopDoubleTap(col: Int) {
        if (!tryPlay(300 + col)) tactile.reject()
    }

    val selectionText = when (val sel = selection) {
        null -> null

        KlondikeSelection.Waste -> {
            val wasteName = wasteTop?.let { cardName(it) } ?: ""
            stringResource(R.string.klondike_waste_selected, wasteName)
        }

        is KlondikeSelection.Tableau ->
            stringResource(
                R.string.klondike_tableau_selected,
                sel.col + 1,
                pluralStringResource(R.plurals.klondike_cards, sel.count, sel.count),
            )

        is KlondikeSelection.Foundation -> stringResource(
            R.string.klondike_foundation_selected,
            SuitNameRes.getOrNull(sel.suit)?.let { stringResource(it) } ?: "",
        )
    }

    val status = when {
        over -> stringResource(R.string.klondike_status_solved)
        selectionText != null -> selectionText
        else -> stringResource(R.string.klondike_status_foundations, foundationTotal)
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
    val table: @Composable (Modifier, Boolean) -> Unit = { tableModifier, compactShort ->
        KlondikeTable(
            stockCount = stockCount,
            wasteCount = wasteCards.size,
            wasteTop = wasteTop,
            foundationTops = foundationTops,
            foundationCounts = foundationCounts,
            piles = piles,
            faceUpCounts = faceUpList,
            selection = selection,
            canPlay = canPlay,
            onStockTap = { onStockTap() },
            onWasteTap = { onWasteTap() },
            onWasteDoubleTap = { onWasteDoubleTap() },
            onFoundationTap = { suit -> onFoundationTap(suit) },
            onTableauTap = { col, index -> onTableauTap(col, index) },
            onTableauTopDoubleTap = { col -> onTableauTopDoubleTap(col) },
            compactShort = compactShort,
            modifier = tableModifier,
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
                    klondikeCaption(setup),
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
                        .padding(horizontal = Tokens.Space.m),
                ) {
                    // Vertical padding (Tokens.Space.s top/bottom; xs in
                    // compact portrait) is applied inside each branch below,
                    // so the wide thresholds use the same effective height
                    // as the previous outer padding (maxHeight - 2*s).
                    val contentHeight = (maxHeight - Tokens.Space.s * 2).coerceAtLeast(0.dp)
                    // Side-by-side only when the width affords it: tall
                    // windows need >=600.dp, short windows need the 360.dp
                    // side column + a 280.dp minimum board (>=640.dp).
                    // Narrow short windows use the stacked layout below.
                    val wide = (maxWidth >= 600.dp && contentHeight >= 520.dp) ||
                        (contentHeight < 520.dp && maxWidth >= 640.dp)
                    val compactPortrait = !wide && contentHeight < 520.dp
                    val sideColMaxWidth = maxWidth
                    if (!wide && compactPortrait) {
                        // Short portrait windows: the stacked plaque (64dp) +
                        // status pill + 12dp gaps left the felt
                        // ~100dp tall, so its internal stock row + padding
                        // consumed the whole table and zero tableau cards
                        // composed at 411x457dp. Compact chrome here: plaque
                        // and status share one header row, xs spacings, a
                        // compact felt (see
                        // KlondikeTable). The weighted felt Box takes all
                        // remaining stage height via fillMaxSize.
                        Column(
                            Modifier.fillMaxSize().padding(vertical = Tokens.Space.xs),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(Tokens.Space.xs),
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xs),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.weight(1f)) {
                                    KlondikeCompactPlaques(snapshot, setup, scores)
                                }
                                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                }
                            }
                            Box(
                                Modifier.weight(1f).fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                table(Modifier.fillMaxSize(), true)
                            }
                        }
                    } else if (!wide) {
                        // Phones (portrait): wins plaque, status, and table.
                        Column(
                            Modifier.fillMaxSize().padding(vertical = Tokens.Space.s),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                        ) {
                            Plaques(snapshot, setup, scores, stacked = false)
                            Box(
                                Modifier.weight(1f).fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                table(Modifier.fillMaxSize(), false)
                            }
                        }
                    } else {
                        // Wide windows: side column deleted — plaque/status on a
                        // slim top band, tableau felt at full width below (its
                        // internal vertical scroll is content scroll, kept).
                        Column(
                            Modifier.fillMaxSize().padding(vertical = Tokens.Space.s),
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
                                table(Modifier.fillMaxSize(), false)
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
            titleOverride = if (over) status else null,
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

/** The felt table: stock/waste/foundations on top, tableau columns below. */
@Composable
private fun KlondikeTable(
    stockCount: Int,
    wasteCount: Int,
    wasteTop: Int?,
    foundationTops: List<Int>,
    foundationCounts: List<Int>,
    piles: List<List<Int>>,
    faceUpCounts: List<Int>,
    selection: KlondikeSelection?,
    canPlay: Boolean,
    onStockTap: () -> Unit,
    onWasteTap: () -> Unit,
    onWasteDoubleTap: () -> Unit,
    onFoundationTap: (Int) -> Unit,
    onTableauTap: (Int, Int) -> Unit,
    onTableauTopDoubleTap: (Int) -> Unit,
    compactShort: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(28.dp),
        color = FeltGreen,
        border = BorderStroke(1.dp, FeltDarkText.copy(alpha = 0.45f)),
        shadowElevation = 4.dp,
    ) {
        BoxWithConstraints(
            Modifier.fillMaxSize().padding(if (compactShort) Tokens.Space.xs else Tokens.Space.m),
        ) {
            val cols = piles.size.coerceIn(1, TABLEAU_COUNT)
            val gap = 4.dp
            // One card width shared by the top row and every tableau column,
            // so the foundations sit over the last tableau columns.
            //
            // Width term: the felt-wide fill ((maxWidth - gaps) / cols, where
            // maxWidth is already inside the felt padding) — at 411dp phone
            // width that is (363 - 24) / 7 = 48.4dp, so phone portrait is
            // unchanged. Height term: feltHeight / 2.2 — i.e. the felt holds
            // ~2.2 card widths ≈ 1.6 card heights (card height = 1.4 x width)
            // when it binds, so the stock row (one card height) fits and the
            // start of the tableau shows, with the rest scrolling. The
            // absolute cap rises from 60dp to 140dp: on wide windows the old
            // 60dp cap confined the cards to ~37% of a 1280dp tablet's width,
            // while the width term alone now fills the felt (~118dp cards
            // there). In short portrait windows the width stays capped
            // tighter (44dp) so the stock row leaves real height for the
            // tableau below it, as before.
            val cardWidth = minOf(
                (maxWidth - gap * (cols - 1)) / cols,
                maxHeight / 2.2f,
                if (compactShort) 44.dp else 180.dp,
            ).coerceAtLeast(30.dp)
            // Stock-row cards only: 0.8x the usual 1.4 aspect in compact
            // short portrait (tableau cards keep their full height inside
            // the scrolling tableau box below).
            val stockHeightFactor = if (compactShort) 1.12f else 1.4f

            Column(Modifier.fillMaxSize()) {
                // Top row slots (left to right): stock, waste, one empty
                // slot, then the four foundations.
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                    verticalAlignment = Alignment.Top,
                ) {
                    // Stock: always a back (its bytes are never rendered);
                    // with an empty stock the slot offers the recycle.
                    when {
                        stockCount > 0 -> CardBack(
                            width = cardWidth,
                            heightFactor = stockHeightFactor,
                            description = stringResource(R.string.klondike_stock_description, stockCount),
                            centerText = stockCount.toString(),
                            onClick = onStockTap,
                            enabled = canPlay,
                        )

                        wasteCount > 0 -> EmptySlot(
                            width = cardWidth,
                            heightFactor = stockHeightFactor,
                            glyph = "↻",
                            description = stringResource(R.string.klondike_stock_empty_recycle, wasteCount),
                            onClick = onStockTap,
                            enabled = canPlay,
                        )

                        else -> EmptySlot(
                            width = cardWidth,
                            heightFactor = stockHeightFactor,
                            glyph = "",
                            description = stringResource(R.string.klondike_stock_empty),
                            onClick = null,
                            enabled = false,
                        )
                    }

                    // Waste: only the top card is playable in draw-1.
                    if (wasteTop != null) {
                        val selected = selection is KlondikeSelection.Waste
                        PlayingCard(
                            card = wasteTop,
                            width = cardWidth,
                            heightFactor = stockHeightFactor,
                            description = stringResource(R.string.klondike_waste_card, cardName(wasteTop)) +
                                if (selected) stringResource(R.string.common_selected_suffix) else "",
                            selected = selected,
                            onClick = onWasteTap,
                            onDoubleClick = onWasteDoubleTap,
                            enabled = canPlay,
                        )
                    } else {
                        EmptySlot(
                            width = cardWidth,
                            heightFactor = stockHeightFactor,
                            glyph = "",
                            description = stringResource(R.string.klondike_waste_empty),
                            onClick = null,
                            enabled = false,
                        )
                    }

                    Spacer(Modifier.width(cardWidth))

                    for (suit in 0..3) {
                        val count = foundationCounts.getOrElse(suit) { 0 }
                        val topRaw = foundationTops.getOrElse(suit) { -1 }
                        val top = topRaw.takeIf { it in 0..55 }
                        val selected = selection is KlondikeSelection.Foundation &&
                            selection.suit == suit
                        val suitName = stringResource(SuitNameRes[suit])
                        val description = if (top != null) {
                            stringResource(
                                R.string.klondike_foundation_top,
                                suitName,
                                pluralStringResource(R.plurals.klondike_cards, count, count),
                                cardName(top),
                            ) + if (selected) stringResource(R.string.common_selected_suffix) else ""
                        } else {
                            stringResource(R.string.klondike_foundation_empty, suitName)
                        }
                        if (top != null) {
                            PlayingCard(
                                card = top,
                                width = cardWidth,
                                heightFactor = stockHeightFactor,
                                description = description,
                                selected = selected,
                                onClick = { onFoundationTap(suit) },
                                enabled = canPlay,
                            )
                        } else {
                            EmptySlot(
                                width = cardWidth,
                                heightFactor = stockHeightFactor,
                                glyph = SuitGlyphs[suit],
                                description = description,
                                selected = selected,
                                onClick = { onFoundationTap(suit) },
                                enabled = canPlay,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(if (compactShort) Tokens.Space.xs else Tokens.Space.m))

                // Tableau: scrolls when tall piles outgrow the table
                // (landscape windows in particular). The weighted box takes
                // every dp the felt Column has after the fixed stock row —
                // in compact short portrait the upstream chrome and the
                // 0.8x stock row above guarantee it a real viewport instead
                // of the ~0dp it measured at 411x457dp before.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                        verticalAlignment = Alignment.Top,
                    ) {
                        for (col in 0 until cols) {
                            TableauColumn(
                                col = col,
                                cards = piles.getOrElse(col) { emptyList() },
                                faceUp = faceUpCounts.getOrElse(col) { 0 },
                                selection = selection,
                                canPlay = canPlay,
                                cardWidth = cardWidth,
                                onCardTap = { index -> onTableauTap(col, index) },
                                onTopCardDoubleTap = { onTableauTopDoubleTap(col) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** One tableau column: stacked cards, face-down backs under the face-up run. */
@Composable
private fun TableauColumn(
    col: Int,
    cards: List<Int>,
    faceUp: Int,
    selection: KlondikeSelection?,
    canPlay: Boolean,
    cardWidth: Dp,
    onCardTap: (Int) -> Unit,
    onTopCardDoubleTap: () -> Unit,
) {
    val faceDown = (cards.size - faceUp).coerceAtLeast(0)
    val top = cards.lastOrNull()
    val columnDescription = if (top != null) {
        stringResource(
            R.string.klondike_tableau_top,
            col + 1,
            pluralStringResource(R.plurals.klondike_cards, cards.size, cards.size),
            cardName(top),
        )
    } else {
        stringResource(R.string.klondike_tableau_empty, col + 1)
    }
    val cardHeight = cardWidth * 1.4f
    // Vertical strip each card leaves visible: taller for face-up cards so
    // their rank corner stays readable, shallow for face-down backs.
    val stripFaceUp = 30.dp
    val stripFaceDown = 12.dp

    val offsets = mutableListOf<Dp>()
    var y = 0.dp
    cards.forEachIndexed { index, _ ->
        offsets += y
        y += if (index >= faceDown) stripFaceUp else stripFaceDown
    }
    val totalHeight = if (cards.isEmpty()) cardHeight else offsets.last() + cardHeight

    Box(
        Modifier
            .width(cardWidth)
            .height(totalHeight)
            .semantics { contentDescription = columnDescription },
    ) {
        if (cards.isEmpty()) {
            EmptySlotInColumn(
                width = cardWidth,
                glyph = "K",
                selected = false,
                onClickVisible = canPlay,
                onTap = { onCardTap(-1) },
            )
        } else {
            cards.forEachIndexed { index, card ->
                val isFaceUp = index >= faceDown
                val sel = selection as? KlondikeSelection.Tableau
                val isSelected = sel != null && sel.col == col &&
                    index >= cards.size - sel.count
                Box(Modifier.offset(y = offsets[index])) {
                    if (isFaceUp) {
                        PlayingCard(
                            card = card,
                            width = cardWidth,
                            description = cardName(card) +
                                if (isSelected) stringResource(R.string.common_selected_suffix) else "",
                            selected = isSelected,
                            onClick = { onCardTap(index) },
                            // Only the top card can auto-home (to its
                            // foundation); buried cards keep plain tap.
                            onDoubleClick = if (index == cards.lastIndex) onTopCardDoubleTap else null,
                            enabled = canPlay,
                        )
                    } else {
                        CardBack(
                            width = cardWidth,
                            description = stringResource(R.string.common_face_down_card),
                            onClick = if (selection != null) ({ onCardTap(index) }) else null,
                            enabled = canPlay,
                        )
                    }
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

/** One face-up card: rank/suit corners around a big suit glyph. When
 * [onDoubleClick] is set (waste / tableau top card), a double-tap — and
 * the equivalent TalkBack custom action — sends the card home; plain
 * clicks keep the immediate tap-tap behaviour. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlayingCard(
    card: Int,
    width: Dp,
    heightFactor: Float = 1.4f,
    description: String,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    onDoubleClick: (() -> Unit)? = null,
    enabled: Boolean = true,
) {
    val rank = (card / 4).coerceIn(1, 13)
    val suit = (card % 4).coerceIn(0, 3)
    val label = rankLabel(rank)
    val color = if (suit == 1 || suit == 2) CardRed else CardDark
    val glyph = SuitGlyphs[suit]
    // Scale pip and corner labels with the face so small cards stay legible.
    // so the corner indices stay clear at every card size.
    val cardHeight = width * heightFactor
    val centerGlyphFontSize = minOf(width.value * 0.38f, cardHeight.value * 0.28f).sp
    val cornerFontSize = (width.value * 0.3f).coerceIn(7f, 15f).sp
    val accent = MaterialTheme.colorScheme.primary
    val moveToFoundationLabel = stringResource(R.string.klondike_move_to_foundation)
    var cardModifier = Modifier
        .size(width, width * heightFactor)
        .settlePop(card, lifted = selected)
        .clearAndSetSemantics {
            contentDescription = description
            // TalkBack's double-tap fires onClick, not onDoubleClick, so
            // expose auto-home as a custom action on the same node.
            if (onDoubleClick != null && enabled) {
                customActions =
                    listOf(
                        CustomAccessibilityAction(moveToFoundationLabel) {
                            onDoubleClick.invoke()
                            true
                        },
                    )
            }
        }
    if (onClick != null) {
        cardModifier = cardModifier
            .clip(RoundedCornerShape(4.dp))
            .then(
                if (onDoubleClick != null) {
                    Modifier.combinedClickable(
                        enabled = enabled,
                        role = Role.Button,
                        onClick = onClick,
                        onDoubleClick = onDoubleClick,
                    )
                } else {
                    Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                },
            )
    }
    Surface(
        modifier = cardModifier,
        shape = RoundedCornerShape(4.dp),
        color = Color.White,
        border = BorderStroke(
            if (selected) 3.dp else 1.dp,
            if (selected) accent else Color(0xFFD8D8D8),
        ),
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

/** A face-down card back; [centerText] is the stock count for the stock
 * pile (whose card bytes are never rendered), or null for a plain patterned
 * tableau back. */
@Composable
private fun CardBack(
    width: Dp,
    heightFactor: Float = 1.4f,
    description: String,
    centerText: String? = null,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
) {
    var backModifier = Modifier
        .size(width, width * heightFactor)
        .settlePop(centerText ?: "")
        .clearAndSetSemantics { contentDescription = description }
    if (onClick != null) {
        backModifier = backModifier
            .clip(RoundedCornerShape(4.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    }
    Surface(
        modifier = backModifier,
        shape = RoundedCornerShape(4.dp),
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
                    RoundedCornerShape(4.dp),
                ),
            contentAlignment = Alignment.Center,
        ) {
            BackPattern(
                modifier = Modifier.fillMaxSize(),
                showEmblem = centerText == null,
            )
            if (centerText != null) {
                Text(
                    centerText,
                    color = Color.White,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                )
            }
        }
    }
}

/** An outlined empty slot (empty waste/foundation, or the recycle offer). */
@Composable
private fun EmptySlot(
    width: Dp,
    heightFactor: Float = 1.4f,
    glyph: String,
    description: String,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
) {
    var slotModifier = Modifier
        .size(width, width * heightFactor)
        .clearAndSetSemantics { contentDescription = description }
    if (onClick != null) {
        slotModifier = slotModifier
            .clip(RoundedCornerShape(4.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    }
    Surface(
        modifier = slotModifier,
        shape = RoundedCornerShape(4.dp),
        color = Color.Transparent,
        border = BorderStroke(
            if (selected) 3.dp else 1.dp,
            if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                Color.White.copy(alpha = 0.55f)
            },
        ),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (glyph.isNotEmpty()) {
                Text(
                    glyph,
                    color = Color.White.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.headlineMedium,
                )
            }
        }
    }
}

/** The empty tableau slot: tappable as a destination when a move is live. */
@Composable
private fun EmptySlotInColumn(
    width: Dp,
    glyph: String,
    selected: Boolean,
    onClickVisible: Boolean,
    onTap: () -> Unit,
) {
    EmptySlot(
        width = width,
        glyph = glyph,
        description = stringResource(R.string.klondike_empty_tableau_column),
        selected = selected,
        onClick = if (onClickVisible) onTap else null,
        enabled = onClickVisible,
    )
}

/**
 * Short-portrait seat plaques: the same seat name/detail/score the shared
 * [Plaques] row shows (and the same merged semantics + "To move" state),
 * but one compact pill (~44dp: 4dp vertical padding around a two-line
 * name/detail column and score) instead of the 64dp card, so plaque +
 * status fit a single header row in short windows. Klondike is one-seat
 * solo, so the AI thinking indicator the shared plaque can show never
 * applies here.
 */
@Composable
private fun KlondikeCompactPlaques(
    snapshot: app.gamevault.core.GameSnapshot,
    setup: GameSetup,
    scores: List<Int>,
) {
    val over = snapshot.result != null
    val toMoveLabel = stringResource(R.string.common_a11y_to_move)
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xs),
    ) {
        snapshot.seats.indices.forEach { seat ->
            val player = snapshot.seats.getOrNull(seat)
            val isAi = player?.controller is app.gamevault.core.Controller.Ai
            val active = !over && snapshot.toMove.toInt() == seat
            val scheme = MaterialTheme.colorScheme
            val content = if (active) scheme.onSecondaryContainer else scheme.onSurface
            val tokenColor = VaultTheme.colors.seat(seat)
            Surface(
                shape = CircleShape,
                color = if (active) scheme.secondaryContainer else scheme.surfaceContainerHigh,
                modifier = Modifier
                    .weight(1f)
                    .semantics(mergeDescendants = true) { if (active) stateDescription = toMoveLabel },
            ) {
                Row(
                    Modifier.padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                ) {
                    Box(
                        Modifier.size(28.dp).clip(CircleShape).background(tokenColor),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            (setup.seatLabels.getOrNull(seat) ?: "${seat + 1}").take(1),
                            style = MaterialTheme.typography.labelLarge,
                            color = if (tokenColor.luminance() > 0.45f) Color(0xFF1C1A16) else Color.White,
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            player?.name.orEmpty(),
                            style = MaterialTheme.typography.titleSmall,
                            color = content,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            softWrap = false,
                        )
                        Text(
                            if (isAi) {
                                klondikeDifficultyLabel(setup.difficulty)
                            } else {
                                setup.seatLabels.getOrNull(seat) ?: stringResource(R.string.default_local_name, seat + 1)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (active) content else scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            softWrap = false,
                        )
                    }
                    Text(
                        scores.getOrElse(seat) { 0 }.toString(),
                        style = MaterialTheme.typography.titleLarge,
                        color = content,
                    )
                }
            }
        }
    }
}

/**
 * Short-portrait dock: the same rules/undo/restart/new-setup actions (and
 * content descriptions) as the shared [ActionDock], at 36dp icons in a
 * 4dp-padded pill (44dp tall instead of 60dp) so the felt keeps the height.
 */
@Composable
private fun KlondikeCompactDock(
    canUndo: Boolean,
    canRestart: Boolean,
    onUndo: () -> Unit,
    onRestart: () -> Unit,
    onNewSetup: () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shadowElevation = 6.dp,
    ) {
        Row(
            Modifier.padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RulesInfoButton(Modifier.size(36.dp))
            VaultIconButton(
                onClick = onUndo,
                modifier = Modifier.size(36.dp),
                enabled = canUndo,
                tonal = false,
                contentDescription = stringResource(R.string.undo),
            ) {
                Icon(
                    painterResource(OneUiR.drawable.ic_oui_undo),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            VaultIconButton(
                onClick = onRestart,
                modifier = Modifier.size(36.dp),
                enabled = canRestart,
                tonal = false,
                contentDescription = stringResource(R.string.restart),
            ) {
                Icon(
                    painterResource(OneUiR.drawable.ic_oui_restart),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            VaultIconButton(
                onClick = onNewSetup,
                modifier = Modifier.size(36.dp),
                tonal = false,
                contentDescription = stringResource(R.string.menu_new_setup),
            ) {
                Icon(
                    painterResource(R.drawable.ic_tune),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

/** The status line in a pill, announced politely to assistive tech. */
@Composable
private fun KlondikeStatus(status: String, compact: Boolean = false) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large) {
        Text(
            status,
            style = if (compact) {
                MaterialTheme.typography.bodyMedium
            } else {
                MaterialTheme.typography.titleMedium
            },
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            modifier = Modifier
                .padding(
                    horizontal = Tokens.Space.m,
                    vertical = if (compact) Tokens.Space.xs else Tokens.Space.s,
                )
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

private fun rankLabel(rank: Int): String = when (rank.coerceIn(1, 13)) {
    1 -> "A"
    11 -> "J"
    12 -> "Q"
    13 -> "K"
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

/** A card byte as a noun phrase: "King of hearts", "7 of spades". */
@Composable
private fun cardName(card: Int): String {
    val rank = (card / 4).coerceIn(1, 13)
    val suit = (card % 4).coerceIn(0, 3)
    return stringResource(R.string.common_card_of, rankName(rank), stringResource(SuitNameRes[suit]))
}

@Composable
private fun klondikeCaption(setup: GameSetup): String = when (setup.mode) {
    PlayMode.VS_AI -> stringResource(R.string.common_caption_vs_ai, klondikeDifficultyLabel(setup.difficulty))
    PlayMode.ONLINE -> stringResource(R.string.common_caption_online_solo)
    PlayMode.SOLO -> stringResource(R.string.klondike_caption_solo_draw1)
    else -> stringResource(R.string.klondike_caption_solo_draw1)
}

@Composable
private fun klondikeDifficultyLabel(difficulty: Difficulty): String = when (difficulty) {
    Difficulty.EASY -> stringResource(R.string.difficulty_easy)
    Difficulty.MEDIUM -> stringResource(R.string.difficulty_medium)
    Difficulty.HARD -> stringResource(R.string.difficulty_hard)
}
