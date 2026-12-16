package app.gamevault.ui.videopoker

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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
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
import app.gamevault.core.PlayerResult
import app.gamevault.feedback.Feedback
import app.gamevault.ui.TurnGameViewModel
import app.gamevault.ui.components.ActionDock
import app.gamevault.ui.components.BackPattern
import app.gamevault.ui.components.GameTopBar
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.Plaques
import app.gamevault.ui.components.ResultLine
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.VaultButton
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.VaultTonalButton
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.delay

/** Move codes (the FFI contract): 0–4 toggle hold, 10 = Draw, 20 = Deal,
 *  100 + n = Bet(n). Mirrors the core's `VideoPokerMove` encoding. */
private const val MOVE_TOGGLE_HOLD_BASE = 0
private const val MOVE_DRAW = 10
private const val MOVE_DEAL = 20
private const val MOVE_BET_BASE = 100

/** Board phases (the core's `PHASE_*`): betting / holding / drew. */
private const val PHASE_BETTING = 0
private const val PHASE_HOLDING = 1
private const val PHASE_DREW = 2

/** Hand category names by id (0–9) — the core's display names, in index order. */
private val CATEGORY_RES = listOf(
    R.string.videopoker_cat_no_win,
    R.string.videopoker_cat_jacks_or_better,
    R.string.videopoker_cat_two_pair,
    R.string.videopoker_cat_three_of_a_kind,
    R.string.videopoker_cat_straight,
    R.string.videopoker_cat_flush,
    R.string.videopoker_cat_full_house,
    R.string.videopoker_cat_four_of_a_kind,
    R.string.videopoker_cat_straight_flush,
    R.string.videopoker_cat_royal_flush,
)

/** The 9/6 paytable as chips, strongest first (per-coin payouts; the royal
 *  at the maximum bet of 5 pays 800 per coin, 4000 total). */
private val PAYTABLE_RES = listOf(
    R.string.videopoker_pay_royal,
    R.string.videopoker_pay_royal_max,
    R.string.videopoker_pay_straight_flush,
    R.string.videopoker_pay_four_of_a_kind,
    R.string.videopoker_pay_full_house,
    R.string.videopoker_pay_flush,
    R.string.videopoker_pay_straight,
    R.string.videopoker_pay_three_of_a_kind,
    R.string.videopoker_pay_two_pair,
    R.string.videopoker_pay_jacks_or_better,
)

/** Felt-green table surface and card colours (hearts/diamonds red). */
private val FeltGreen = Color(0xFF1E6B4A)
private val FeltDarkText = Color(0xFF173F2C)
private val CardRed = Color(0xFFC62828)
private val CardDark = Color(0xFF212124)
private val CardBackBlue = Color(0xFF24457E)
private val HeldGold = Color(0xFFFFC61A)

private val SuitGlyphs = listOf("♠", "♥", "♦", "♣")
private val SuitRes = listOf(
    R.string.common_suit_spades,
    R.string.common_suit_hearts,
    R.string.common_suit_diamonds,
    R.string.common_suit_clubs,
)

/**
 * Video Poker (Jacks or Better) screen: a felt-green table with the five
 * cards centre-stage. While holding, tapping a card toggles its HELD
 * state; Draw replaces the rest and pays per the table. Between hands the
 * bet selector (1–5) and Deal button sit where Draw was.
 *
 * Card bytes decode as `rank * 4 + suit`: rank 1–13 (Ace…King), suit 0–3
 * (spades, hearts, diamonds, clubs). Before the first deal the hand list
 * is empty and five card backs are shown.
 */
@Composable
fun VideoPokerScreen(vm: TurnGameViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val scores by vm.scores.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    LaunchedEffect(vm) { vm.feedback.collect { feedback.play(it, view) } }

    val board = snapshot.board as? BoardView.VideoPoker
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    val over = snapshot.result != null
    val humanTurn = !over && !snapshot.aiToMove
    val cards = board.hand.map { it.toInt() }
    val heldMask = board.heldMask.toInt()
    val credits = board.credits.toInt()
    val bet = board.bet.toInt()
    val phase = board.phase.toInt()
    val lastCategory = board.lastCategory.toInt()
    val lastPayout = board.lastPayout.toInt()
    val holding = phase == PHASE_HOLDING && humanTurn
    val betting = (phase == PHASE_BETTING || phase == PHASE_DREW) && humanTurn
    val heldCount = (0..4).count { index -> heldMask and (1 shl index) != 0 }

    fun canToggle(index: Int): Boolean = holding && (MOVE_TOGGLE_HOLD_BASE + index).toUInt() in snapshot.legalMoves
    val canDraw = holding && MOVE_DRAW.toUInt() in snapshot.legalMoves
    val canDeal = betting && MOVE_DEAL.toUInt() in snapshot.legalMoves
    fun canBet(amount: Int): Boolean = betting && (MOVE_BET_BASE + amount).toUInt() in snapshot.legalMoves

    val categoryRes = CATEGORY_RES.getOrNull(lastCategory)
    val categoryName = if (categoryRes != null) stringResource(categoryRes) else ""
    val status = when {
        over -> stringResource(R.string.result_broke_out_of_credits)
        phase == PHASE_HOLDING -> stringResource(R.string.videopoker_status_held, heldCount)
        phase == PHASE_DREW && lastPayout > 0 -> stringResource(R.string.videopoker_status_payout, categoryName, lastPayout)
        phase == PHASE_DREW -> stringResource(R.string.videopoker_cat_no_win)
        else -> stringResource(R.string.videopoker_status_bet_credits, bet, credits)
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

    val table: @Composable (Modifier) -> Unit = { tableModifier ->
        VideoPokerTable(
            cards = cards,
            heldMask = heldMask,
            holding = holding,
            credits = credits,
            bet = bet,
            betting = betting,
            canToggle = ::canToggle,
            canDraw = canDraw,
            heldCount = heldCount,
            canDeal = canDeal,
            canBet = ::canBet,
            onToggle = { index -> vm.play(MOVE_TOGGLE_HOLD_BASE + index) },
            onDraw = { vm.play(MOVE_DRAW) },
            onDeal = { vm.play(MOVE_DEAL) },
            onBet = { amount -> vm.play(MOVE_BET_BASE + amount) },
            modifier = tableModifier,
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
                    stringResource(R.string.videopoker_caption_solo),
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
                        // Phones (portrait): wins plaque, status, paytable,
                        // table, dock. Compact paytable chips and tighter
                        // gaps keep the weighted table tall enough for its
                        // fixed rows (see VideoPokerTable's hand budget).
                        Column(
                            Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                        ) {
                            Plaques(snapshot, setup, scores, stacked = false)
                            VideoPokerPaytable()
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
                        // plaque + status + paytable + dock in the side column.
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
                                VideoPokerPaytable()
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
                            VideoPokerPaytable()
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
            line = resultLine ?: ResultLine.Record(R.string.result_broke_out_of_credits),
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

/** The felt table: balance pills, the hand, and Draw or Bet+Deal. */
@Composable
private fun VideoPokerTable(
    cards: List<Int>,
    heldMask: Int,
    holding: Boolean,
    credits: Int,
    bet: Int,
    betting: Boolean,
    canToggle: (Int) -> Boolean,
    canDraw: Boolean,
    heldCount: Int,
    canDeal: Boolean,
    canBet: (Int) -> Boolean,
    onToggle: (Int) -> Unit,
    onDraw: () -> Unit,
    onDeal: () -> Unit,
    onBet: (Int) -> Unit,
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
            // The felt is a weighted slice of a column that also holds the
            // plaques, paytable and dock, so on short/portrait screens it
            // can be allocated less height than its content needs, and the
            // last row (Deal, taller than Draw by the bet row) spilled past
            // the Surface's clip. Budget the hand from the height left after
            // the fixed rows (vertical padding, badge row, column gaps and
            // Bet+Deal / Draw) and shrink the cards to fit that budget
            // instead; on tall screens the cap never engages.
            val controlsHeight =
                if (betting) 48.dp + Tokens.Space.s + 56.dp else 56.dp
            val handBudget =
                maxHeight - Tokens.Space.m * 2 - 32.dp - Tokens.Space.s * 4 - controlsHeight
            // HandRow height is cardWidth * 1.4 plus its 18.dp label box.
            val maxCardWidth = ((handBudget - 18.dp) / 1.4f).coerceAtLeast(28.dp)
            Column(
                Modifier.fillMaxSize()
                    .padding(horizontal = Tokens.Space.l, vertical = Tokens.Space.m),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
            ) {
                Row(
                    Modifier.fillMaxWidth().widthIn(max = 480.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    ValueBadge(pluralStringResource(R.plurals.videopoker_credits, credits, credits))
                    ValueBadge(stringResource(R.string.videopoker_bet_value, bet))
                }
                Spacer(Modifier.weight(1f))
                HandRow(
                    cards = cards,
                    heldMask = heldMask,
                    holding = holding,
                    maxCardWidth = maxCardWidth,
                    canToggle = canToggle,
                    onToggle = onToggle,
                )
                Spacer(Modifier.weight(1f))
                if (betting) {
                    BetControls(
                        bet = bet,
                        canBet = canBet,
                        canDeal = canDeal,
                        onBet = onBet,
                        onDeal = onDeal,
                    )
                } else {
                    val replacements = 5 - heldCount
                    VaultButton(
                        onClick = onDraw,
                        enabled = canDraw,
                        modifier = Modifier.fillMaxWidth().widthIn(max = 480.dp).height(56.dp),
                    ) {
                        Text(
                            if (replacements == 0) stringResource(R.string.videopoker_draw_keep_all) else stringResource(R.string.videopoker_draw_replace, replacements),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/** Between hands: the 1–5 bet selector and the Deal button. */
@Composable
private fun BetControls(
    bet: Int,
    canBet: (Int) -> Boolean,
    canDeal: Boolean,
    onBet: (Int) -> Unit,
    onDeal: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().widthIn(max = 480.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
    ) {
        // Exact heights, not heightIn(min = …): this Row sits in nested
        // Columns (with weighted Spacer siblings) that offer it the felt's
        // full height as maxHeight, so a min-only height left the selected
        // pill's fillMaxSize content free to take all of it — a giant
        // vertical pill that pushed Deal past the Surface clip.
        Row(
            Modifier.fillMaxWidth().height(48.dp),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s),
        ) {
            (1..5).forEach { amount ->
                val betSelectedDescription = stringResource(R.string.videopoker_a11y_bet_selected, amount)
                val betDescription = stringResource(R.string.videopoker_a11y_bet, amount)
                if (amount == bet) {
                    Surface(
                        shape = RoundedCornerShape(Tokens.Radius.pill),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .settlePop(amount)
                            .semantics { contentDescription = betSelectedDescription },
                    ) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                "$amount",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = MaterialTheme.colorScheme.onPrimary,
                                maxLines = 1,
                            )
                        }
                    }
                } else {
                    VaultTonalButton(
                        onClick = { onBet(amount) },
                        enabled = canBet(amount),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .semantics { contentDescription = betDescription },
                    ) {
                        Text(amount.toString(), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    }
                }
            }
        }
        VaultButton(
            onClick = onDeal,
            enabled = canDeal,
            modifier = Modifier.fillMaxWidth().height(56.dp),
        ) {
            Text(stringResource(R.string.videopoker_deal_bet, bet), style = MaterialTheme.typography.titleMedium, maxLines = 1)
        }
    }
}

/** The five card slots, each with its HELD/HOLD label beneath. */
@Composable
private fun HandRow(
    cards: List<Int>,
    heldMask: Int,
    holding: Boolean,
    maxCardWidth: Dp = 64.dp,
    canToggle: (Int) -> Boolean,
    onToggle: (Int) -> Unit,
) {
    BoxWithConstraints(
        Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        val available = (maxWidth - 8.dp * 4) / 5
        val cardWidth = minOf(64.dp, available, maxCardWidth).coerceAtLeast(28.dp)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.Top,
        ) {
            (0..4).forEach { index ->
                val held = heldMask and (1 shl index) != 0
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (index < cards.size) {
                        PlayingCard(
                            card = cards[index],
                            width = cardWidth,
                            held = held,
                            enabled = canToggle(index),
                            onClick = { onToggle(index) },
                        )
                    } else {
                        CardBack(width = cardWidth)
                    }
                    Box(Modifier.height(18.dp), contentAlignment = Alignment.Center) {
                        val label = when {
                            held && index < cards.size -> stringResource(R.string.videopoker_held_label)
                            holding && index < cards.size -> stringResource(R.string.videopoker_hold_label)
                            else -> ""
                        }
                        if (label.isNotEmpty()) {
                            Text(
                                label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = if (held) HeldGold else Color.White.copy(alpha = 0.8f),
                                maxLines = 1,
                            )
                        }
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

/** One face-up card: rank/suit corners around a big suit glyph. Held cards
 *  get a gold border (the HELD label beneath carries the same meaning). */
@Composable
private fun PlayingCard(card: Int, width: Dp, held: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val rank = (card / 4).coerceIn(1, 13)
    val suit = (card % 4).coerceIn(0, 3)
    val label = when (rank) {
        1 -> "A"
        11 -> "J"
        12 -> "Q"
        13 -> "K"
        else -> rank.toString()
    }
    val rankName = when (rank) {
        1 -> stringResource(R.string.common_rank_ace)
        11 -> stringResource(R.string.common_rank_jack)
        12 -> stringResource(R.string.common_rank_queen)
        13 -> stringResource(R.string.common_rank_king)
        else -> rank.toString()
    }
    val color = if (suit == 1 || suit == 2) CardRed else CardDark
    val glyph = SuitGlyphs[suit]
    // Center pip scales with the measured face (<=45% width, <=32% height)
    // so the corner indices stay clear at every card size.
    val cardHeight = width * 1.4f
    val centerGlyphFontSize = minOf(width.value * 0.45f, cardHeight.value * 0.32f).sp
    val cardDescription = stringResource(
        if (held) R.string.videopoker_a11y_card_held else R.string.videopoker_a11y_card_not_held,
        rankName,
        stringResource(SuitRes[suit]),
    )
    val heldState = stringResource(if (held) R.string.videopoker_a11y_held else R.string.videopoker_a11y_not_held)
    Surface(
        modifier = Modifier
            .size(width, width * 1.4f)
            .settlePop(card, lifted = held)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = cardDescription
                stateDescription = heldState
            },
        shape = RoundedCornerShape(6.dp),
        color = Color.White,
        border = BorderStroke(
            if (held) 3.dp else 1.dp,
            if (held) HeldGold else Color(0xFFD8D8D8),
        ),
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

/** A face-down card (shown before the first deal). */
@Composable
private fun CardBack(width: Dp) {
    val faceDownDescription = stringResource(R.string.common_face_down_card)
    Surface(
        modifier = Modifier
            .size(width, width * 1.4f)
            .settlePop(0)
            .clearAndSetSemantics { contentDescription = faceDownDescription },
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

/** A white pill badge on the felt showing balance or stake. */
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
private fun VideoPokerStatus(status: String) {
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

/** The static 9/6 paytable as chips, from the screen-local table copy.
 *  Chips stay compact (labelMedium, tight padding): in portrait they sit
 *  above the weighted felt, and at labelLarge they wrapped to ~5 rows
 *  (~196.dp on a 360.dp-wide screen), starving the felt of height. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VideoPokerPaytable() {
    FlowRow(
        Modifier.fillMaxWidth().widthIn(max = 480.dp),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xs, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(Tokens.Space.xs),
    ) {
        PAYTABLE_RES.forEach { resId ->
            Surface(
                shape = RoundedCornerShape(Tokens.Radius.pill),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Text(
                    stringResource(resId),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = Tokens.Space.s, vertical = Tokens.Space.xs),
                )
            }
        }
    }
}
