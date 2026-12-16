package app.gamevault.ui.tripeaks

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.Difficulty
import app.gamevault.core.GameOutcome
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
import app.gamevault.ui.components.PaperBurst
import app.gamevault.ui.components.Plaques
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme
import kotlinx.coroutines.delay

/**
 * Move codes (the FFI contract): 0 = Draw, `1 + pos` = Play(pos) for
 * tableau position 0–17, where pos = peak * 6 + offset (peak 0–2;
 * offset 0 = top, 1 = mid-left, 2 = mid-right, 3 = base-left,
 * 4 = base-middle, 5 = base-right).
 */
private const val MOVE_DRAW = 0
private const val TABLEAU_COUNT = 18
private const val PEAK_COUNT = 3
private const val CARDS_PER_PEAK = 6

/** Felt-green table surface and card colours (hearts/diamonds red). */
private val FeltGreen = Color(0xFF1E6B4A)
private val FeltDarkText = Color(0xFF173F2C)
private val CardRed = Color(0xFFC62828)
private val CardDark = Color(0xFF212124)
private val CardBackBlue = Color(0xFF24457E)

private val SuitGlyphs = listOf("♠", "♥", "♦", "♣")
private val SuitRes = listOf(
    R.string.common_suit_spades,
    R.string.common_suit_hearts,
    R.string.common_suit_diamonds,
    R.string.common_suit_clubs,
)

/** Slot names by offset within a peak: top, mids, bases. */
private val OffsetRes = listOf(
    R.string.tripeaks_offset_top_card,
    R.string.tripeaks_offset_middle_left,
    R.string.tripeaks_offset_middle_right,
    R.string.tripeaks_offset_base_left,
    R.string.tripeaks_offset_base_middle,
    R.string.tripeaks_offset_base_right,
)

/**
 * TriPeaks screen (18-card variant): a felt-green table with the stock
 * and waste along the top and three overlapping pyramids below.
 *
 * Card bytes decode as `rank * 4 + suit`: rank 1–13 (Ace…King), suit
 * 0–3 (spades, hearts, diamonds, clubs). The board's `tableau` carries
 * all 18 cards by position; face-down ones are rendered as backs (via
 * `faceUp`) and removed ones as empty slots, so a hidden card's face
 * is never drawn. A face-up card whose play code is in the snapshot's
 * legal moves is lifted slightly (offset + shadow only, no coloured
 * ring) and is tappable (`1 + pos`); the
 * stock pile tap draws (`0`). Everything renders as a static
 * post-move frame — there is no card animation to disable under
 * Reduce Motion (the win burst is gated on it, like Klondike's).
 */
@Composable
fun TriPeaksScreen(vm: TurnGameViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val scores by vm.scores.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    val gameSfx = LocalGameSfx.current
    LaunchedEffect(vm) { vm.feedback.collect { feedback.play(it, view) } }

    val board = snapshot.board as? BoardView.TriPeaks
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    val over = snapshot.result != null
    val canPlay = !over && !snapshot.aiToMove
    val legalMoves = snapshot.legalMoves

    // Board lists, padded defensively to the 18 tableau positions.
    val tableauCards = List(TABLEAU_COUNT) { pos ->
        board.tableau.getOrElse(pos) { 0.toByte() }.toInt()
    }
    val removed = List(TABLEAU_COUNT) { pos -> board.removed.getOrElse(pos) { false } }
    val faceUp = List(TABLEAU_COUNT) { pos -> board.faceUp.getOrElse(pos) { false } }
    val wasteCards = board.waste.map { it.toInt() }
    val wasteTop = wasteCards.lastOrNull()
    val wasteRankName = wasteTop?.let { rankName(it / 4) }
    val stockCount = board.stockCount.toInt().coerceAtLeast(0)
    val score = board.score.toInt().coerceAtLeast(0)
    val removedCount = board.removedCount.toInt().coerceIn(0, TABLEAU_COUNT)

    fun isPlayable(pos: Int): Boolean = (1 + pos).toUInt() in legalMoves
    val anyPlayable = (0 until TABLEAU_COUNT).any(::isPlayable)
    val canDraw = canPlay && MOVE_DRAW.toUInt() in legalMoves

    fun tryPlay(code: Int) {
        if (canPlay && code.toUInt() in legalMoves) vm.play(code)
    }

    val status = when {
        over && snapshot.outcome is GameOutcome.Won -> stringResource(R.string.tripeaks_status_won, score)

        over && snapshot.outcome is GameOutcome.Lost ->
            stringResource(R.string.tripeaks_status_no_moves, removedCount, score)

        over -> stringResource(R.string.tripeaks_status_game_over, removedCount, score)

        anyPlayable -> stringResource(R.string.tripeaks_status_play_card)

        stockCount > 0 -> stringResource(R.string.tripeaks_status_draw_stock)

        else -> stringResource(R.string.tripeaks_stock_empty)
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
        // Board geometry is absolute (offset-positioned children): force LTR so it does not mirror in RTL locales.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            TriPeaksTable(
                stockCount = stockCount,
                canDraw = canDraw,
                wasteCards = wasteCards,
                wasteTop = wasteTop,
                score = score,
                removedCount = removedCount,
                tableau = tableauCards,
                removed = removed,
                faceUp = faceUp,
                wasteRankName = wasteRankName,
                isPlayable = { pos -> isPlayable(pos) },
                canPlay = canPlay,
                onDraw = { if (canDraw) { gameSfx?.play(GameSfx.CardFlip); tryPlay(MOVE_DRAW) } },
                onPlay = { pos -> tryPlay(1 + pos) },
                modifier = tableModifier,
            )
        }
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
                    tripeaksCaption(setup),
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
                        // Phones (portrait): wins plaque, status, table, dock.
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
                            if (!wide600) dock()
                        }
                    } else if (!wide600) {
                        // Foldables / tablets / short windows: table left,
                        // plaque + status + dock in the side column.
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

/** The felt table: stock/waste header on top, three pyramids below. */
@Composable
private fun TriPeaksTable(
    stockCount: Int,
    canDraw: Boolean,
    wasteCards: List<Int>,
    wasteTop: Int?,
    score: Int,
    removedCount: Int,
    tableau: List<Int>,
    removed: List<Boolean>,
    faceUp: List<Boolean>,
    wasteRankName: String?,
    isPlayable: (Int) -> Boolean,
    canPlay: Boolean,
    onDraw: () -> Unit,
    onPlay: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(28.dp),
        color = FeltGreen,
        border = BorderStroke(1.dp, FeltDarkText.copy(alpha = 0.45f)),
        shadowElevation = 4.dp,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(Tokens.Space.l)) {
            val peakGap = 8.dp
            // One pyramid spans two card widths (its three bases step by
            // half a card), so three pyramids fit the width of six
            // cards plus the two peak gaps between them.
            //
            // Card width is bound by the felt itself, in both dimensions:
            //   width  = (feltWidth - 2 * peakGap) / 6 — six card widths
            //            fill the inner felt width.
            //   height = feltHeight / 4.4. The stacked height inside the
            //            felt is the stock/waste header pile (1.4 * W)
            //            plus the pyramid block (1.9 card heights =
            //            2.66 * W), i.e. 4.06 * W of variable height,
            //            plus ~40dp of fixed chrome (the pile label:
            //            4dp top padding + ~20dp label line, and the
            //            16dp spacer below the header). At the ~118dp
            //            widths where this term binds on large felts
            //            that fixed 40dp is ~0.34 * W, so 4.06 + 0.34 =
            //            4.4 is the honest single divisor. The
            //            score/cleared pills sit in the same header row
            //            as the piles, so their column height takes a
            //            max() with the pile column, not a sum.
            // The 150dp cap replaces the old 56dp cap, which pinned
            // cards at 56dp on wide felts and left ~430dp of empty felt
            // around the pyramids on a foldable. Phone inner felt is
            // ~355dp wide, so the width term gives (355 - 16) / 6 =
            // ~56.5dp there and the height term (~140dp) never binds:
            // phone sizing is unchanged.
            val cardWidth = minOf(
                (maxWidth - peakGap * (PEAK_COUNT - 1)) / (PEAK_COUNT * 2),
                maxHeight / 4.4f,
                150.dp,
            ).coerceAtLeast(30.dp)
            val cardHeight = cardWidth * 1.4f

            Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Header: stock pile and waste, score pills at the right.
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (stockCount > 0) {
                            CardBack(
                                width = cardWidth,
                                description = stringResource(R.string.tripeaks_a11y_stock, pluralStringResource(R.plurals.tripeaks_stock_cards, stockCount, stockCount)),
                                centerText = stockCount.toString(),
                                onClick = onDraw,
                                enabled = canDraw,
                            )
                        } else {
                            EmptySlot(
                                width = cardWidth,
                                glyph = "",
                                description = stringResource(R.string.tripeaks_stock_empty),
                                onClick = null,
                                enabled = false,
                            )
                        }
                        TableLabel(stringResource(R.string.tripeaks_stock_label))
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box {
                            if (wasteCards.size > 1) {
                                // Greyed under-stack edge peeking out
                                // from behind the waste top card.
                                Surface(
                                    modifier = Modifier
                                        .offset(x = 4.dp, y = 4.dp)
                                        .size(cardWidth, cardHeight),
                                    shape = RoundedCornerShape(6.dp),
                                    color = Color.White.copy(alpha = 0.35f),
                                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.4f)),
                                ) {}
                            }
                            if (wasteTop != null) {
                                PlayingCard(
                                    card = wasteTop,
                                    width = cardWidth,
                                    description = stringResource(R.string.tripeaks_a11y_waste_top, cardName(wasteTop)),
                                )
                            } else {
                                EmptySlot(
                                    width = cardWidth,
                                    glyph = "",
                                    description = stringResource(R.string.tripeaks_a11y_waste_empty),
                                    onClick = null,
                                    enabled = false,
                                )
                            }
                        }
                        TableLabel(stringResource(R.string.tripeaks_waste_label))
                    }
                    Spacer(Modifier.weight(1f))
                    Column(
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                    ) {
                        ValueBadge(stringResource(R.string.common_score_value, score))
                        ValueBadge(stringResource(R.string.tripeaks_cleared_value, removedCount))
                    }
                }

                Spacer(Modifier.height(Tokens.Space.l))

                // Pyramids fit on phones as-is; centre them in the
                // felt slack below the stock/waste header.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(peakGap, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.Top,
                    ) {
                        for (peak in 0 until PEAK_COUNT) {
                            Pyramid(
                                peak = peak,
                                tableau = tableau,
                                removed = removed,
                                faceUp = faceUp,
                                wasteRankName = wasteRankName,
                                isPlayable = isPlayable,
                                canPlay = canPlay,
                                cardWidth = cardWidth,
                                onPlay = onPlay,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * One peak: 6 slots at vertical offsets (top 0, mids +0.45·h, bases
 * +0.9·h — overlapping cards like real TriPeaks). Horizontally the
 * mids sit at x = 0 and x = one card width, the three bases step by
 * half a card, and the top is centred. Draw order (bases, then mids,
 * then top) puts each upper card on top of the one it overlaps.
 */
@Composable
private fun Pyramid(
    peak: Int,
    tableau: List<Int>,
    removed: List<Boolean>,
    faceUp: List<Boolean>,
    wasteRankName: String?,
    isPlayable: (Int) -> Boolean,
    canPlay: Boolean,
    cardWidth: Dp,
    onPlay: (Int) -> Unit,
) {
    val cardHeight = cardWidth * 1.4f
    // (x in card widths, y in card heights) per offset 0..5.
    val slots = listOf(
        0.5f to 0f, // 0 top
        0f to 0.45f, // 1 mid-left
        1f to 0.45f, // 2 mid-right
        0f to 0.9f, // 3 base-left
        0.5f to 0.9f, // 4 base-middle
        1f to 0.9f, // 5 base-right
    )
    val peakDescription = stringResource(R.string.tripeaks_a11y_peak, peak + 1)
    Box(
        Modifier
            .width(cardWidth * 2f)
            .height(cardHeight * 1.9f)
            .semantics { contentDescription = peakDescription },
    ) {
        // Bases first (middle last, covering both neighbours), then
        // mids, then the top — the classic overlap stacking.
        for (offset in listOf(3, 5, 4, 1, 2, 0)) {
            val pos = peak * CARDS_PER_PEAK + offset
            val (xf, yf) = slots[offset]
            val playable = isPlayable(pos)
            // Playable cards get only a slight lift — no coloured
            // outline/ring, which would give the moves away visually.
            // Animated, so a card becoming playable lifts smoothly
            // instead of teleporting; Reduce Motion snaps to the lift.
            val reduceMotion = LocalReduceMotion.current
            val lift by animateDpAsState(
                targetValue = if (playable) (-3).dp else 0.dp,
                animationSpec = if (reduceMotion) VaultMotion.reduced() else tween(Tokens.Motion.quickMs),
                label = "tripeaksPlayableLift",
            )
            Box(
                Modifier.offset(
                    x = cardWidth * xf,
                    y = cardHeight * yf + lift,
                ),
            ) {
                val isRemoved = removed.getOrElse(pos) { false }
                val isFaceUp = faceUp.getOrElse(pos) { false }
                val card = tableau.getOrElse(pos) { 0 }
                val slotName = stringResource(R.string.tripeaks_a11y_slot, peak + 1, stringResource(OffsetRes[offset]))
                when {
                    isRemoved -> RemovedSlot(
                        width = cardWidth,
                        description = stringResource(R.string.tripeaks_a11y_slot_removed, slotName),
                    )

                    !isFaceUp -> CardBack(
                        width = cardWidth,
                        description = stringResource(R.string.tripeaks_a11y_slot_face_down, slotName),
                        onClick = null,
                        enabled = false,
                    )

                    else -> {
                        val description = if (playable) {
                            if (wasteRankName != null) {
                                stringResource(R.string.tripeaks_a11y_card_can_play_on, slotName, cardName(card), wasteRankName)
                            } else {
                                stringResource(R.string.tripeaks_a11y_card_can_play, slotName, cardName(card))
                            }
                        } else {
                            stringResource(R.string.tripeaks_a11y_card_face_up, slotName, cardName(card))
                        }
                        PlayingCard(
                            card = card,
                            width = cardWidth,
                            description = description,
                            onClick = if (playable) ({ onPlay(pos) }) else null,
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

/** One face-up card: rank/suit corners around a big suit glyph. */
@Composable
private fun PlayingCard(
    card: Int,
    width: Dp,
    description: String,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
) {
    val rank = (card / 4).coerceIn(1, 13)
    val suit = (card % 4).coerceIn(0, 3)
    val label = rankLabel(rank)
    val color = if (suit == 1 || suit == 2) CardRed else CardDark
    val glyph = SuitGlyphs[suit]
    // Center pip scales with the measured face (<=45% width, <=32% height)
    // so the corner indices stay clear at every card size.
    val cardHeight = width * 1.4f
    val centerGlyphFontSize = minOf(width.value * 0.45f, cardHeight.value * 0.32f).sp
    var cardModifier = Modifier
        .size(width, width * 1.4f)
        .settlePop(card)
        .clearAndSetSemantics { contentDescription = description }
    if (onClick != null) {
        cardModifier = cardModifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    }
    Surface(
        modifier = cardModifier,
        shape = RoundedCornerShape(6.dp),
        color = Color.White,
        // Uniform neutral edge for every face-up card: playable cards are
        // indicated only by the slight lift in Pyramid (and press feedback
        // via clickable), never by a coloured outline/ring.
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

/** A face-down card back; [centerText] is the stock count for the stock
 * pile (whose card bytes are never rendered), or null for a plain patterned
 * tableau back. */
@Composable
private fun CardBack(
    width: Dp,
    description: String,
    centerText: String? = null,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
) {
    var backModifier = Modifier
        .size(width, width * 1.4f)
        .settlePop(centerText ?: "")
        .clearAndSetSemantics { contentDescription = description }
    if (onClick != null) {
        backModifier = backModifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    }
    Surface(
        modifier = backModifier,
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

/** The dashed-outline empty slot a removed tableau card leaves behind. */
@Composable
private fun RemovedSlot(width: Dp, description: String) {
    Surface(
        modifier = Modifier
            .size(width, width * 1.4f)
            .clearAndSetSemantics { contentDescription = description },
        shape = RoundedCornerShape(6.dp),
        color = Color.Transparent,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.55f)),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                "—",
                color = Color.White.copy(alpha = 0.7f),
                style = MaterialTheme.typography.titleMedium,
            )
        }
    }
}

/** An outlined empty slot (empty stock or waste). */
@Composable
private fun EmptySlot(
    width: Dp,
    glyph: String,
    description: String,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
) {
    var slotModifier = Modifier
        .size(width, width * 1.4f)
        .clearAndSetSemantics { contentDescription = description }
    if (onClick != null) {
        slotModifier = slotModifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    }
    Surface(
        modifier = slotModifier,
        shape = RoundedCornerShape(6.dp),
        color = Color.Transparent,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.55f)),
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

/** A small white caption under a header pile on the felt. */
@Composable
private fun TableLabel(text: String) {
    Text(
        text,
        color = Color.White.copy(alpha = 0.9f),
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.padding(top = 4.dp),
    )
}

/** A white pill badge on the felt showing the score or progress. */
@Composable
private fun ValueBadge(text: String) {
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
private fun TriPeaksStatus(status: String) {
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

private fun rankLabel(rank: Int): String = when (rank.coerceIn(1, 13)) {
    1 -> "A"
    11 -> "J"
    12 -> "Q"
    13 -> "K"
    else -> rank.toString()
}

@Composable
private fun rankName(rank: Int): String = when (val r = rank.coerceIn(1, 13)) {
    1 -> stringResource(R.string.common_rank_ace)
    11 -> stringResource(R.string.common_rank_jack)
    12 -> stringResource(R.string.common_rank_queen)
    13 -> stringResource(R.string.common_rank_king)
    else -> r.toString()
}

/** A card byte as a noun phrase: "King of hearts", "7 of spades". */
@Composable
private fun cardName(card: Int): String {
    val rank = (card / 4).coerceIn(1, 13)
    val suit = (card % 4).coerceIn(0, 3)
    return stringResource(R.string.common_card_of, rankName(rank), stringResource(SuitRes[suit]))
}

@Composable
private fun tripeaksCaption(setup: GameSetup): String = when (setup.mode) {
    PlayMode.VS_AI -> stringResource(R.string.common_caption_vs_ai, tripeaksDifficultyLabel(setup.difficulty))
    PlayMode.ONLINE -> stringResource(R.string.common_caption_online_solo)
    PlayMode.SOLO -> stringResource(R.string.tripeaks_caption_solo)
    else -> stringResource(R.string.tripeaks_caption_solo)
}

@Composable
private fun tripeaksDifficultyLabel(difficulty: Difficulty): String = stringResource(
    when (difficulty) {
        Difficulty.EASY -> R.string.difficulty_easy
        Difficulty.MEDIUM -> R.string.difficulty_medium
        Difficulty.HARD -> R.string.difficulty_hard
    },
)
