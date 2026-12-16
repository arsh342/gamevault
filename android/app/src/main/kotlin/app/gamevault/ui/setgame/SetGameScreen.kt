package app.gamevault.ui.setgame

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.GameOutcome
import app.gamevault.feedback.Feedback
import app.gamevault.ui.TurnGameViewModel
import app.gamevault.ui.components.ActionDock
import app.gamevault.ui.components.GameTopBar
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.PaperBurst
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin
import app.gamevault.ui.components.ResultLine as SharedResultLine

/** Board value for a claimed slot that could not be refilled (deck empty). */
private const val EMPTY_CARD = 255

/** Card tile width:height — the grid sizes rows from the column width. */
private const val CardAspectRatio = 1.15f

/** Card colours by colour digit: 0 red, 1 green, 2 purple. */
private val SetColors = listOf(Color(0xFFC62828), Color(0xFF2E7D32), Color(0xFF7B1FA2))
private val SetColorNameRes = listOf(
    R.string.common_color_red,
    R.string.common_color_green,
    R.string.common_color_purple,
)

/** Shape names by shape digit: 0 diamond, 1 oval, 2 squiggle. */
private val SetShapeNameRes = listOf(
    R.string.setgame_shape_diamond,
    R.string.setgame_shape_oval,
    R.string.setgame_shape_squiggle,
)

/** Shading names by shading digit: 0 filled, 1 striped, 2 outline. */
private val SetShadingNameRes = listOf(
    R.string.setgame_shading_filled,
    R.string.setgame_shading_striped,
    R.string.setgame_shading_outline,
)

/**
 * Set screen (one-seat turn game): a 3-column grid of cards (12–21 slots),
 * each drawn with its shapes, colour and shading. Tapping a card toggles
 * its selection; the third tap resolves a claim in the core (see
 * `games/set_game.rs` for the card encoding and claim rules).
 *
 * Card bytes decode as `(count - 1) * 27 + color * 9 + shape * 3 + shading`
 * with count 1–3; 255 is an empty slot. Renders both the local
 * [SetGameViewModel] and an online VM through [TurnGameViewModel]; taps are board
 * positions 0–20, ordinary play codes.
 */
@Composable
fun SetGameScreen(
    vm: TurnGameViewModel,
    feedback: Feedback,
    onClose: () -> Unit,
    onNewSetup: () -> Unit,
) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    LaunchedEffect(vm) { vm.feedback.collect { feedback.play(it, view) } }

    val board = snapshot.board as? BoardView.SetGame
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    val over = snapshot.result != null
    val setsFound = board.setsFound.toInt()
    val mistakes = board.mistakes.toInt()
    val deckCount = board.deckCount.toInt()
    val reduceMotion = LocalReduceMotion.current

    var showResult by remember { mutableStateOf(false) }
    LaunchedEffect(over, snapshot.revision) {
        if (over) {
            delay(Tokens.Motion.resultDelayMs.toLong())
            showResult = true
        } else {
            showResult = false
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface),
        ) {
            val wide600 = LocalConfiguration.current.screenWidthDp >= 600
            GameTopBar(
                title = localizedGameName(setup.gameId, setup.gameName),
                caption = stringResource(R.string.mode_solo),
                onClose = onClose,
                onRestart = vm::restart,
                onNewSetup = onNewSetup,
                showActions = false,
                actions = {
                    if (wide600) {
                        ActionDock(
                            canUndo = snapshot.canUndo,
                            canRestart = snapshot.moveCount > 0u,
                            onUndo = vm::undo,
                            onRestart = vm::restart,
                            onNewSetup = onNewSetup,
                        )
                    }
                },
            )
            BoxWithConstraints(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(
                            WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
                        ),
                    )
                    .then(if (wide600) Modifier else Modifier.widthIn(max = 600.dp))
                    .padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s),
            ) {
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                ) {
                    StatusPill(
                        pluralStringResource(
                            R.plurals.setgame_status_sets_deck,
                            setsFound,
                            setsFound,
                            deckCount,
                        ),
                    )
                    if (mistakes > 0) {
                        Text(
                            pluralStringResource(R.plurals.setgame_mistakes, mistakes, mistakes),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            // A wrong set changes no pill text; announce the
                            // count where it happens instead of silently.
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                    // Size tiles from this grid viewport's real height/width
                    // so the whole live board fits without scrolling:
                    // rows come from the actual card count (12 initial =
                    // 4 rows, grown boards 15/18/21 = 5/6/7 rows), and
                    // cellHeight budgets every row plus the gaps/padding
                    // inside this measured viewport.
                    //
                    // The tile then takes the binding dimension: on a
                    // tall/narrow slot (portrait phones) the column width
                    // binds and the tile stretches to cellHeight (aspect
                    // below the original 1.15, as before, filling the
                    // viewport). On a wide/short slot (fold, landscape)
                    // the height binds instead: the tile keeps the 1.15
                    // aspect and its width shrinks to
                    // cellHeight * 1.15, centred in the wider grid cell.
                    // (The previous code capped the aspect at 1.15 while
                    // still forcing full column width, so on wide/short
                    // slots each tile's height exceeded its budgeted
                    // cell and the grid scrolled.)
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                        val gap = Tokens.Space.s
                        val rows = ((board.cards.size + 2) / 3).coerceAtLeast(1)
                        val tileAspect: Float
                        val tileWidth: Dp
                        if (maxHeight > gap * (rows - 1).toFloat() + 4.dp && maxWidth > gap * 2f + 4.dp) {
                            val cellHeight = (maxHeight - 4.dp - gap * (rows - 1).toFloat()) / rows.toFloat()
                            val cellWidth = (maxWidth - 4.dp - gap * 2f) / 3f
                            if (cellWidth <= cellHeight * CardAspectRatio) {
                                tileWidth = cellWidth
                                tileAspect = cellWidth.value / cellHeight.value
                            } else {
                                tileWidth = cellHeight * CardAspectRatio
                                tileAspect = CardAspectRatio
                            }
                        } else {
                            tileAspect = CardAspectRatio
                            tileWidth = ((maxWidth - 4.dp - gap * 2f) / 3f).coerceAtLeast(1.dp)
                        }
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(3),
                            modifier = Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.spacedBy(gap),
                            verticalArrangement = Arrangement.spacedBy(gap),
                            contentPadding = PaddingValues(2.dp),
                        ) {
                            itemsIndexed(board.cards.map { it.toUByte() }, key = { index, _ -> index }) { position, card ->
                                val cardId = card.toInt()
                                val enabled =
                                    !over &&
                                        !snapshot.aiToMove &&
                                        position.toUInt() in snapshot.legalMoves
                                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    SetCardTile(
                                        card = cardId,
                                        selected = board.selected.getOrElse(position) { false },
                                        enabled = enabled,
                                        onTap = { vm.play(position) },
                                        aspectRatio = tileAspect,
                                        tileWidth = tileWidth,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (!wide600) {
                Box(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    ActionDock(
                        canUndo = snapshot.canUndo,
                        canRestart = snapshot.moveCount > 0u,
                        onUndo = vm::undo,
                        onRestart = vm::restart,
                        onNewSetup = onNewSetup,
                    )
                }
            }
        }

        if (showResult && snapshot.outcome is GameOutcome.Won && !reduceMotion) {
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

    if (showResult) {
        ResultSheet(
            gameId = setup.gameId,
            status = when (snapshot.outcome) {
                is GameOutcome.Won -> ResultStatus.WON
                is GameOutcome.Lost -> ResultStatus.LOST
                GameOutcome.Draw -> ResultStatus.DRAW
                GameOutcome.Ongoing -> ResultStatus.GAME_OVER
            },
            line = resultLine ?: SharedResultLine.Record(R.string.result_set_sets_mistakes, setsFound, mistakes),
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

/** The "Sets N · Deck M" pill, announced politely to assistive tech. */
@Composable
private fun StatusPill(text: String) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large) {
        Text(
            text,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            modifier = Modifier
                .padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s)
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

/**
 * One card tile: white face, shapes drawn by [SetShapes], lifted with a ring
 * while selected. Empty slots (255) render as a sunken placeholder that
 * cannot be tapped.
 */
@Composable
private fun SetCardTile(
    card: Int,
    selected: Boolean,
    enabled: Boolean,
    onTap: () -> Unit,
    aspectRatio: Float = CardAspectRatio,
    tileWidth: Dp = 120.dp,
) {
    // Deal-in settle: pop when this slot receives a new card (after a
    // set is taken). Hooks run before the empty-slot return so the
    // slot's remembered state survives empty <-> dealt flips.
    val reduceMotionNow = rememberUpdatedState(LocalReduceMotion.current)
    val cardPop = remember { Animatable(1f) }
    var prevCard by remember { mutableIntStateOf(card) }
    LaunchedEffect(card) {
        val wasCard = prevCard
        prevCard = card
        if (wasCard != card && card in 0..80 && !reduceMotionNow.value) {
            cardPop.snapTo(0.85f)
            cardPop.animateTo(1f, VaultMotion.piece())
        }
    }
    if (card == EMPTY_CARD || card !in 0..80) {
        val emptyDesc = stringResource(R.string.setgame_a11y_empty_slot)
        Surface(
            modifier = Modifier
                .width(tileWidth)
                .aspectRatio(aspectRatio)
                .semantics { contentDescription = emptyDesc },
            shape = RoundedCornerShape(Tokens.Radius.s),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Box(Modifier.fillMaxSize())
        }
        return
    }
    val description = setCardDescription(card, selected)
    Surface(
        onClick = onTap,
        enabled = enabled,
        modifier = Modifier
            .width(tileWidth)
            .aspectRatio(aspectRatio)
            .graphicsLayer {
                scaleX = cardPop.value
                scaleY = cardPop.value
            }
            .offset(y = if (selected) (-3).dp else 0.dp)
            .semantics {
                contentDescription = description
                this.selected = selected
            },
        shape = RoundedCornerShape(Tokens.Radius.s),
        color = Color.White,
        border = BorderStroke(
            if (selected) 3.dp else 1.dp,
            if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
            },
        ),
        shadowElevation = if (selected) 6.dp else 2.dp,
    ) {
        // Inner padding scales down on height-shrunk tiles (short
        // landscape slots) so the fixed 6/10dp pads cannot starve the
        // shape canvas; unchanged (6/10dp) at normal tile sizes.
        val cardHeight = tileWidth / aspectRatio
        Box(
            Modifier.fillMaxSize().padding(
                horizontal = minOf(6.dp, tileWidth * 0.06f),
                vertical = minOf(10.dp, cardHeight * 0.14f),
            ),
        ) {
            Canvas(Modifier.fillMaxSize().clearAndSetSemantics {}) {
                SetShapes(card)
            }
        }
    }
}

/** Accessibility label, e.g. "Card, 2 red diamonds, striped, selected". */
@Composable
private fun setCardDescription(card: Int, selected: Boolean): String {
    val count = card / 27 + 1
    val colorName = stringResource(SetColorNameRes[(card / 9) % 3])
    val shapeName = stringResource(SetShapeNameRes[(card / 3) % 3])
    val shadingName = stringResource(SetShadingNameRes[card % 3])
    val base = pluralStringResource(
        R.plurals.setgame_card_description,
        count,
        count,
        colorName,
        shapeName,
        shadingName,
    )
    return base + if (selected) ", " + stringResource(R.string.common_a11y_selected) else ""
}

/**
 * Draws a card's 1–3 shapes in a row, shaded per its shading digit:
 * filled (solid), striped (pale fill, clipped diagonal stripes and an
 * outline) or outline (stroke only). Runs inside a [Canvas] draw scope.
 */
private fun DrawScope.SetShapes(card: Int) {
    val count = card / 27 + 1
    val color = SetColors[(card / 9) % 3]
    val shape = (card / 3) % 3
    val shading = card % 3

    val glyphW = size.width * 0.24f
    val glyphH = size.height * 0.5f
    val gap = size.width * 0.07f
    val rowWidth = count * glyphW + (count - 1) * gap
    var centerX = (size.width - rowWidth) / 2f + glyphW / 2f
    val centerY = size.height / 2f
    val strokeWidth = 2.5.dp.toPx()

    repeat(count) {
        val path = when (shape) {
            0 -> diamondPath(centerX, centerY, glyphW, glyphH)
            1 -> ovalPath(centerX, centerY, glyphW, glyphH)
            else -> squigglePath(centerX, centerY, glyphW, glyphH)
        }
        when (shading) {
            0 -> drawPath(path, color)

            1 -> {
                drawPath(path, color.copy(alpha = 0.22f))
                clipPath(path) {
                    val step = 5.dp.toPx()
                    var stripeX = centerX - glyphW
                    while (stripeX < centerX + glyphW) {
                        drawLine(
                            color = color,
                            start = Offset(stripeX, centerY - glyphH),
                            end = Offset(stripeX + glyphH * 0.5f, centerY + glyphH),
                            strokeWidth = 1.5.dp.toPx(),
                        )
                        stripeX += step
                    }
                }
                drawPath(path, color, style = Stroke(width = strokeWidth))
            }

            else -> drawPath(path, color, style = Stroke(width = strokeWidth))
        }
        centerX += glyphW + gap
    }
}

private fun diamondPath(cx: Float, cy: Float, w: Float, h: Float): Path = Path().apply {
    moveTo(cx, cy - h / 2f)
    lineTo(cx + w / 2f, cy)
    lineTo(cx, cy + h / 2f)
    lineTo(cx - w / 2f, cy)
    close()
}

private fun ovalPath(cx: Float, cy: Float, w: Float, h: Float): Path = Path().apply {
    addOval(Rect(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f))
}

/**
 * A squiggle: a sine-wave band, closed into a bean-like outline by walking
 * the lower edge back from right to left.
 */
private fun squigglePath(cx: Float, cy: Float, w: Float, h: Float): Path = Path().apply {
    val steps = 24
    val amp = h * 0.16f
    val halfThickness = h * 0.26f
    fun waveY(t: Float): Float = cy + amp * sin((2f * PI * t).toFloat())
    // Upper edge, left to right.
    for (i in 0..steps) {
        val t = i.toFloat() / steps
        val x = cx - w / 2f + w * t
        val y = waveY(t) - halfThickness
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
    // Lower edge, right to left.
    for (i in steps downTo 0) {
        val t = i.toFloat() / steps
        val x = cx - w / 2f + w * t
        lineTo(x, waveY(t) + halfThickness)
    }
    close()
}
