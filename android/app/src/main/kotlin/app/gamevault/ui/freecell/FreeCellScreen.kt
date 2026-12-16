package app.gamevault.ui.freecell

import androidx.annotation.StringRes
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.GameOutcome
import app.gamevault.core.PlayerResult
import app.gamevault.feedback.Feedback
import app.gamevault.feedback.GameSfx
import app.gamevault.feedback.LocalGameSfx
import app.gamevault.ui.TurnGameViewModel
import app.gamevault.ui.components.ActionDock
import app.gamevault.ui.components.GameTopBar
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.LocalTactileFeedback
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
import app.gamevault.ui.components.ResultLine as SharedResultLine

/**
 * Packed move codes (the FFI contract, mirroring `games/freecell.rs`):
 * `kind<<13 | fromZone<<9 | toZone<<5 | count<<1`, zones are tableau 0–7,
 * free cells 8–11 and foundations 12–15 (suit); kinds 0 tableau→tableau,
 * 1 tableau→free cell, 2 free cell→tableau, 3 tableau→foundation,
 * 4 free cell→foundation, 5 foundation→tableau. Bit 0 is always 0.
 */
private const val KIND_TABLEAU_TO_TABLEAU = 0
private const val KIND_TABLEAU_TO_FREE_CELL = 1
private const val KIND_FREE_CELL_TO_TABLEAU = 2
private const val KIND_TABLEAU_TO_FOUNDATION = 3
private const val KIND_FREE_CELL_TO_FOUNDATION = 4
private const val KIND_FOUNDATION_TO_TABLEAU = 5

private const val ZONE_FREE_BASE = 8
private const val ZONE_FOUNDATION_BASE = 12

/** Board sentinel for an empty free cell / foundation top. */
private const val EMPTY_CARD = 255

/** Felt-green table surface and card colours (hearts/diamonds red). */
private val FeltGreen = Color(0xFF1E6B4A)
private val FeltDarkText = Color(0xFF173F2C)
private val CardRed = Color(0xFFC62828)
private val CardDark = Color(0xFF212124)
private val SelectedGold = Color(0xFFFFC53D)

private val SuitGlyphs = listOf("♠", "♥", "♦", "♣")
private val SuitNameRes = listOf(
    R.string.common_suit_spades,
    R.string.common_suit_hearts,
    R.string.common_suit_diamonds,
    R.string.common_suit_clubs,
)

/**
 * What the player has tapped to move: a tableau sequence headed at
 * [startIndex] in column [fromIndex] ([count] cards), the card in free cell
 * [fromIndex], or a foundation top ([fromIndex] = suit). [fromZone] is the
 * packed-move zone (tableau 0–7, free cells 8–11, foundations 12–15).
 */
private data class Selection(
    val fromZone: Int,
    val fromIndex: Int,
    val count: Int,
    val startIndex: Int,
)

/** `kind<<13 | fromZone<<9 | toZone<<5 | count<<1` (bit 0 stays 0). */
private fun packedMove(kind: Int, fromZone: Int, toZone: Int, count: Int): Int = (kind shl 13) or (fromZone shl 9) or (toZone shl 5) or (count shl 1)

/** The tableau→tableau / free cell→tableau / foundation→tableau code for moving [sel] onto column [to], if its kind allows it. */
private fun moveToTableauColumn(sel: Selection, to: Int): Int? = when (sel.fromZone) {
    in 0..7 -> packedMove(KIND_TABLEAU_TO_TABLEAU, sel.fromZone, to, sel.count)

    in ZONE_FREE_BASE until ZONE_FREE_BASE + 4 ->
        packedMove(KIND_FREE_CELL_TO_TABLEAU, sel.fromZone, to, 1)

    in ZONE_FOUNDATION_BASE until ZONE_FOUNDATION_BASE + 4 ->
        packedMove(KIND_FOUNDATION_TO_TABLEAU, sel.fromZone, to, 1)

    else -> null
}

/** The tableau→free-cell code for parking [sel] in [cell], or null unless [sel] is a single tableau card. */
private fun moveToFreeCell(sel: Selection, cell: Int): Int? = if (sel.fromZone in 0..7 && sel.count == 1) {
    packedMove(KIND_TABLEAU_TO_FREE_CELL, sel.fromZone, ZONE_FREE_BASE + cell, 1)
} else {
    null
}

/** The →foundation code for sending [sel] to the [suit] foundation, or null for sequences/foundation selections. */
private fun moveToFoundation(sel: Selection, suit: Int): Int? = when (sel.fromZone) {
    in 0..7 -> if (sel.count == 1) {
        packedMove(KIND_TABLEAU_TO_FOUNDATION, sel.fromZone, ZONE_FOUNDATION_BASE + suit, 1)
    } else {
        null
    }

    in ZONE_FREE_BASE until ZONE_FREE_BASE + 4 ->
        packedMove(KIND_FREE_CELL_TO_FOUNDATION, sel.fromZone, ZONE_FOUNDATION_BASE + suit, 1)

    else -> null
}

@Composable
private fun rankName(rank: Int): String = when (rank) {
    1 -> stringResource(R.string.common_rank_ace)
    11 -> stringResource(R.string.common_rank_jack)
    12 -> stringResource(R.string.common_rank_queen)
    13 -> stringResource(R.string.common_rank_king)
    else -> rank.toString()
}

@Composable
private fun rankLabel(rank: Int): String = when (rank) {
    1 -> stringResource(R.string.common_rank_a)
    11 -> stringResource(R.string.common_rank_j)
    12 -> stringResource(R.string.common_rank_q)
    13 -> stringResource(R.string.common_rank_k)
    else -> rank.toString()
}

/** "Ace of hearts" for a card byte (`rank * 4 + suit`); tolerant of padding bytes. */
@Composable
private fun cardName(card: Int): String = if (card in 4..55) {
    stringResource(R.string.common_card_of, rankName(card / 4), stringResource(SuitNameRes[card % 4]))
} else {
    stringResource(R.string.freecell_card_unknown)
}

private fun isRedCard(card: Int): Boolean = card % 4 == 1 || card % 4 == 2

/** The flattened tableau sliced by its column counts into exactly 8 columns (defensively zero-padded). */
private fun columnsOf(board: BoardView.FreeCell): List<List<Int>> {
    // `and 0xFF` recovers the unsigned byte whether the generated board
    // type is Byte (255 arrives as -1) or UByte (Reversi/Mancala pattern).
    val flat = board.tableau.map { it.toInt() and 0xFF }
    val columns = mutableListOf<List<Int>>()
    var offset = 0
    for (col in 0 until 8) {
        val count = board.tableauCounts.getOrNull(col)?.toInt()?.and(0xFF) ?: 0
        val end = (offset + count).coerceAtMost(flat.size)
        columns += flat.subList(offset.coerceAtMost(end), end).toList()
        offset = end
    }
    return columns
}

/** A status hint as a string resource plus args, resolved at composition ([suit] >= 0 appends that suit-name arg). */
private data class FreecellHint(@StringRes val resId: Int, val args: List<Any> = emptyList(), val suit: Int = -1)

/** Short label for the current selection, used by the status line. */
@Composable
private fun selectionLabel(
    sel: Selection,
    columns: List<List<Int>>,
    freeCells: List<Int>,
    foundations: List<Int>,
): String = when (sel.fromZone) {
    in 0..7 -> {
        val head = columns.getOrNull(sel.fromIndex)?.getOrNull(sel.startIndex)
        val name = head?.let { cardName(it) } ?: stringResource(R.string.freecell_a11y_card_fallback)
        if (sel.count == 1) name else stringResource(R.string.freecell_a11y_sequence_headed, sel.count, name)
    }

    in ZONE_FREE_BASE until ZONE_FREE_BASE + 4 -> cardName(freeCells.getOrElse(sel.fromIndex) { EMPTY_CARD })

    else -> cardName(foundations.getOrElse(sel.fromIndex) { EMPTY_CARD })
}

/**
 * FreeCell screen: a felt-green table (Blackjack anatomy) with the four
 * free cells on the top-left, the four suit foundations on the top-right,
 * and the eight tableau columns stacked below, all cards face-up.
 *
 * Tap a card (or the movable sequence headed by it) to select it — the
 * selected cards get a gold border — then tap a free cell, foundation or
 * column to move there. Double-tapping a tableau top card or a parked
 * free-cell card sends it straight home to its foundation (a silent
 * no-op when that move is illegal). A tap that the core's legal-move list rejects
 * explains itself in the status line and keeps the selection. Card bytes
 * decode as `rank * 4 + suit` (rank 1–13, suit 0–3 spades/hearts/diamonds/
 * clubs); 255 marks an empty free cell or foundation. Renders both the
 * local [FreeCellViewModel] and an online VM through [TurnGameViewModel].
 */
@Composable
fun FreeCellScreen(vm: TurnGameViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val scores by vm.scores.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    val gameSfx = LocalGameSfx.current
    LaunchedEffect(vm) { vm.feedback.collect { feedback.play(it, view) } }
    val tactile = LocalTactileFeedback.current

    val board = snapshot.board as? BoardView.FreeCell
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    val over = snapshot.result != null
    val columns = columnsOf(board)
    val freeCells = List(4) { board.freeCells.getOrNull(it)?.toInt()?.and(0xFF) ?: EMPTY_CARD }
    val foundations = List(4) { board.foundations.getOrNull(it)?.toInt()?.and(0xFF) ?: EMPTY_CARD }
    val foundationCounts = List(4) { board.foundationCounts.getOrNull(it)?.toInt()?.and(0xFF) ?: 0 }
    val foundationTotal = foundationCounts.sum()
    val legalMoves = snapshot.legalMoves.toSet()
    // The movable-sequence capacity, mirrored from the core for the
    // selection hint only — Rust's legal-move list stays authoritative.
    val capacity = (freeCells.count { it == EMPTY_CARD } + 1) * (1 shl columns.count { it.isEmpty() })

    var selection by remember { mutableStateOf<Selection?>(null) }
    var hint by remember { mutableStateOf<FreecellHint?>(null) }
    LaunchedEffect(snapshot.revision) {
        selection = null
        hint = null
    }
    val currentSelection = selection
    val currentHint = hint

    fun tryPlay(code: Int?, failHint: FreecellHint) {
        if (code != null && code.toUInt() in legalMoves) {
            hint = null
            vm.play(code)
            gameSfx?.play(GameSfx.CardPlace)
        } else {
            hint = failHint
            tactile.reject()
        }
    }

    /** Auto-home variant of [tryPlay]: same legal-move check, but an
     * illegal double-tap fires only the reject cue (no hint, selection kept). */
    fun tryPlaySilent(code: Int?) {
        if (code != null && code.toUInt() in legalMoves) {
            hint = null
            vm.play(code)
            gameSfx?.play(GameSfx.CardPlace)
        } else {
            tactile.reject()
        }
    }

    fun selectFromTableau(column: Int, tappedIndex: Int) {
        val cards = columns[column]
        if (tappedIndex !in cards.indices) {
            selection = null
            hint = FreecellHint(R.string.freecell_hint_column_empty, listOf(column + 1))
            tactile.reject()
            return
        }
        val suffix = cards.subList(tappedIndex, cards.size)
        val validSequence = suffix.zipWithNext().all { (a, b) ->
            a / 4 == b / 4 + 1 && isRedCard(a) != isRedCard(b)
        }
        when {
            tappedIndex == cards.lastIndex -> {
                selection = Selection(column, column, 1, tappedIndex)
                hint = null
                tactile.select()
            }

            !validSequence -> {
                selection = null
                hint = FreecellHint(R.string.freecell_hint_not_descending)
                tactile.reject()
            }

            suffix.size > capacity -> {
                selection = null
                hint = FreecellHint(R.string.freecell_hint_sequence_too_long, listOf(suffix.size, capacity))
                tactile.reject()
            }

            else -> {
                selection = Selection(column, column, suffix.size, tappedIndex)
                hint = null
                tactile.select()
            }
        }
    }

    fun onTableauCardTap(column: Int, index: Int) {
        if (over) return
        val sel = selection
        if (sel != null && sel.fromZone in 0..7 && sel.fromIndex == column) {
            // Tapping the selected column again reselects from there;
            // tapping the very card that heads the selection clears it.
            if (index == sel.startIndex) {
                selection = null
                hint = null
                tactile.select()
            } else {
                selectFromTableau(column, index)
            }
            return
        }
        if (sel != null) {
            tryPlay(moveToTableauColumn(sel, column), FreecellHint(R.string.freecell_hint_cant_go_column, listOf(column + 1)))
            return
        }
        selectFromTableau(column, index)
    }

    fun onTableauColumnTap(column: Int) {
        if (over) return
        val sel = selection
        if (sel != null) {
            if (sel.fromZone in 0..7 && sel.fromIndex == column) return
            tryPlay(moveToTableauColumn(sel, column), FreecellHint(R.string.freecell_hint_cant_go_column, listOf(column + 1)))
            return
        }
        val cards = columns[column]
        if (cards.isEmpty()) {
            hint = FreecellHint(R.string.freecell_hint_column_empty, listOf(column + 1))
        } else {
            selectFromTableau(column, cards.lastIndex)
        }
    }

    fun onFreeCellTap(cell: Int) {
        if (over) return
        val sel = selection
        if (sel != null) {
            if (sel.fromZone in ZONE_FREE_BASE until ZONE_FREE_BASE + 4 && sel.fromIndex == cell) {
                selection = null
                hint = null
                tactile.select()
                return
            }
            val code = moveToFreeCell(sel, cell)
            tryPlay(
                code,
                if (code == null) {
                    FreecellHint(R.string.freecell_hint_single_top_card)
                } else {
                    FreecellHint(R.string.freecell_hint_free_cell_occupied, listOf(cell + 1))
                },
            )
            return
        }
        if (freeCells[cell] == EMPTY_CARD) {
            hint = FreecellHint(R.string.freecell_hint_free_cell_empty, listOf(cell + 1))
            tactile.reject()
        } else {
            selection = Selection(ZONE_FREE_BASE + cell, cell, 1, -1)
            hint = null
            tactile.select()
        }
    }

    fun onFoundationTap(suit: Int) {
        if (over) return
        val sel = selection
        if (sel != null) {
            if (sel.fromZone in ZONE_FOUNDATION_BASE until ZONE_FOUNDATION_BASE + 4) {
                if (sel.fromIndex == suit) {
                    selection = null
                    hint = null
                    tactile.select()
                } else {
                    hint = null
                    tactile.reject()
                }
                return
            }
            tryPlay(
                moveToFoundation(sel, suit),
                FreecellHint(R.string.freecell_hint_cant_go_foundation, suit = suit),
            )
            return
        }
        if (foundationCounts[suit] == 0) {
            hint = FreecellHint(R.string.freecell_hint_foundation_empty, suit = suit)
            tactile.reject()
        } else {
            selection = Selection(ZONE_FOUNDATION_BASE + suit, suit, 1, -1)
            hint = null
            tactile.select()
        }
    }

    // Auto-home (double-tap): build the same single-card selection the
    // tap-tap path would, then reuse moveToFoundation + the legal-move
    // check. Works regardless of any current selection.
    fun onTableauTopDoubleTap(column: Int) {
        if (over) return
        val cards = columns.getOrNull(column) ?: return
        val card = cards.lastOrNull() ?: return
        val sel = Selection(column, column, 1, cards.lastIndex)
        tryPlaySilent(moveToFoundation(sel, card % 4))
    }

    fun onFreeCellDoubleTap(cell: Int) {
        if (over) return
        val card = freeCells.getOrNull(cell) ?: return
        if (card == EMPTY_CARD) return
        val sel = Selection(ZONE_FREE_BASE + cell, cell, 1, -1)
        tryPlaySilent(moveToFoundation(sel, card % 4))
    }

    val status = when {
        over && snapshot.outcome is GameOutcome.Won -> stringResource(R.string.freecell_status_solved)

        over -> stringResource(R.string.common_game_over)

        currentHint != null -> if (currentHint.suit >= 0) {
            stringResource(currentHint.resId, stringResource(SuitNameRes[currentHint.suit]))
        } else {
            stringResource(currentHint.resId, *currentHint.args.toTypedArray())
        }

        currentSelection != null ->
            stringResource(R.string.freecell_status_selected, selectionLabel(currentSelection, columns, freeCells, foundations))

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
        FreeCellTable(
            columns = columns,
            freeCells = freeCells,
            foundations = foundations,
            foundationCounts = foundationCounts,
            selection = currentSelection,
            legalMoves = legalMoves,
            onTableauCardTap = { column, index -> onTableauCardTap(column, index) },
            onTableauTopDoubleTap = { column -> onTableauTopDoubleTap(column) },
            onTableauColumnTap = { column -> onTableauColumnTap(column) },
            onFreeCellTap = { cell -> onFreeCellTap(cell) },
            onFreeCellDoubleTap = { cell -> onFreeCellDoubleTap(cell) },
            onFoundationTap = { suit -> onFoundationTap(suit) },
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
                    stringResource(R.string.freecell_caption_solo_home, foundationTotal),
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
            line = resultLine ?: SharedResultLine.Record(R.string.result_solved_moves, snapshot.moveCount.toInt()),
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

/** The felt table: free cells + foundations on top, the eight columns below. */
@Composable
private fun FreeCellTable(
    columns: List<List<Int>>,
    freeCells: List<Int>,
    foundations: List<Int>,
    foundationCounts: List<Int>,
    selection: Selection?,
    legalMoves: Set<UInt>,
    onTableauCardTap: (Int, Int) -> Unit,
    onTableauTopDoubleTap: (Int) -> Unit,
    onTableauColumnTap: (Int) -> Unit,
    onFreeCellTap: (Int) -> Unit,
    onFreeCellDoubleTap: (Int) -> Unit,
    onFoundationTap: (Int) -> Unit,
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
            Modifier.fillMaxSize().padding(Tokens.Space.m),
        ) {
            // Eight cells across: 7 gaps of 6dp plus a wider 10dp gap
            // between the free cells and the foundations.
            val widthCellWidth = ((maxWidth - (7 * 6 + 10).dp) / 8).coerceAtLeast(24.dp)
            // Dynamic fan overlap (Klondike short-height pattern): the
            // buried-card strip is recomputed from this felt's real
            // height and the longest live column, so every column fits
            // without scrolling on fold/portrait heights:
            //   overlapY = clamp(
            //     (availH - topSectionH - cardH) / (maxColumnLen - 1),
            //     minOverlap, defaultOverlap = 0.75 * cellWidth)
            // where topSectionH = cardH + the Space.m spacer below the
            // top row. When even minOverlap cannot fit a short felt
            // (landscape phones), the card width itself shrinks first —
            // solving cardH(top) + spacer + cardH + (len-1)*minOverlap
            // <= maxHeight for the width, i.e.
            // w <= (maxHeight - spacer - (len-1)*minOverlap) / 2.8 —
            // and the tableau scrolls only if the 24dp width floor
            // still cannot fit (last resort, short landscape only).
            val minOverlap = 20.dp
            val maxColumnLen = columns.maxOfOrNull { it.size } ?: 0
            val widthForHeight = if (maxColumnLen <= 1) {
                (maxHeight - Tokens.Space.m) / 2.8f
            } else {
                (maxHeight - Tokens.Space.m - minOverlap * (maxColumnLen - 1).toFloat()) / 2.8f
            }
            val cellWidth = minOf(widthCellWidth, widthForHeight).coerceAtLeast(24.dp)
            val cardHeight = cellWidth * 1.4f
            val defaultOverlap = cellWidth * 0.75f
            val tableauAvail = maxHeight - cardHeight - Tokens.Space.m
            val overlapY = if (maxColumnLen > 1) {
                val fitOverlap = (tableauAvail - cardHeight) / (maxColumnLen - 1).toFloat()
                fitOverlap.coerceIn(minOf(minOverlap, defaultOverlap), defaultOverlap)
            } else {
                defaultOverlap
            }
            val scrollState = rememberScrollState()

            fun isDestination(code: Int?): Boolean = code != null && code.toUInt() in legalMoves

            Column(Modifier.fillMaxSize()) {
                // Top row: four free cells (left), four foundations (right).
                // Centred so a height-shrunk card width (short landscape
                // felts) stays centred instead of huddling at the left;
                // full-width rows are unaffected.
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    freeCells.forEachIndexed { cell, card ->
                        val selected = selection?.fromZone == ZONE_FREE_BASE + cell
                        val destination = !selected &&
                            isDestination(selection?.let { moveToFreeCell(it, cell) })
                        FreeCellSlot(
                            card = card,
                            cellIndex = cell,
                            width = cellWidth,
                            selected = selected,
                            destination = destination,
                            onClick = { onFreeCellTap(cell) },
                            onDoubleClick = if (card != EMPTY_CARD) ({ onFreeCellDoubleTap(cell) }) else null,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    foundations.forEachIndexed { suit, topCard ->
                        val selected = selection?.fromZone == ZONE_FOUNDATION_BASE + suit
                        val destination = !selected &&
                            isDestination(selection?.let { moveToFoundation(it, suit) })
                        FoundationSlot(
                            suit = suit,
                            topCard = topCard,
                            count = foundationCounts.getOrElse(suit) { 0 },
                            width = cellWidth,
                            selected = selected,
                            destination = destination,
                            onClick = { onFoundationTap(suit) },
                        )
                    }
                }

                Spacer(Modifier.height(Tokens.Space.m))

                // Tableau: eight stacked columns. Each buried card peeks
                // out by the dynamic [overlapY] above, sized so the
                // longest column fits this felt; the area scrolls only
                // when even the minimum overlap at the minimum card
                // width cannot fit a short landscape felt.
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(scrollState),
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                        ) {
                            columns.forEachIndexed { column, cards ->
                                if (column == 4) {
                                    // Same wider middle gap as the top row.
                                    Spacer(Modifier.width(10.dp))
                                }
                                val selectedHere = selection?.fromZone == column
                                val destination = selection != null && !selectedHere &&
                                    isDestination(moveToTableauColumn(selection, column))
                                val columnHeight = if (cards.isEmpty()) {
                                    cardHeight
                                } else {
                                    cardHeight + overlapY * (cards.size - 1)
                                }
                                // Only an empty column needs the column-level
                                // tap target: a non-empty column's clickable
                                // Box was an extra unlabeled button stop for
                                // TalkBack (every card in it is already a
                                // button that routes the same tap).
                                val emptyColumnDesc = stringResource(R.string.freecell_a11y_column_empty, column + 1)
                                val columnModifier = Modifier
                                    .width(cellWidth)
                                    .height(columnHeight)
                                    .then(
                                        if (cards.isEmpty()) {
                                            Modifier
                                                .clickable(role = Role.Button) { onTableauColumnTap(column) }
                                                .semantics(mergeDescendants = true) {
                                                    contentDescription = emptyColumnDesc
                                                }
                                        } else {
                                            Modifier
                                        },
                                    )
                                Box(columnModifier) {
                                    if (cards.isEmpty()) {
                                        EmptySlot(width = cellWidth, highlighted = destination)
                                    } else {
                                        cards.forEachIndexed { index, card ->
                                            val cardSelected = selectedHere &&
                                                selection != null && index >= selection.startIndex
                                            val description = if (index == cards.lastIndex) {
                                                stringResource(R.string.freecell_a11y_column_top_card, column + 1, cardName(card))
                                            } else {
                                                stringResource(R.string.freecell_a11y_column_card, column + 1, cardName(card))
                                            }
                                            Box(Modifier.offset(y = overlapY * index)) {
                                                PlayingCard(
                                                    card = card,
                                                    width = cellWidth,
                                                    selected = cardSelected,
                                                    description = description,
                                                    onClick = { onTableauCardTap(column, index) },
                                                    // Only the top card can auto-home;
                                                    // buried cards keep plain tap
                                                    // (sequence selection).
                                                    onDoubleClick = if (index == cards.lastIndex) {
                                                        ({ onTableauTopDoubleTap(column) })
                                                    } else {
                                                        null
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Border colours shared by the free-cell and foundation slots. */
private fun slotBorderColor(selected: Boolean, destination: Boolean): Color = when {
    selected -> SelectedGold
    destination -> Color.White.copy(alpha = 0.95f)
    else -> Color.White.copy(alpha = 0.45f)
}

/** One free cell: the parked card, or an empty outline awaiting a tap.
 * With [onDoubleClick] (non-empty cell) a double-tap — and the TalkBack
 * custom action — sends the parked card home. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FreeCellSlot(
    card: Int,
    cellIndex: Int,
    width: Dp,
    selected: Boolean,
    destination: Boolean,
    onClick: () -> Unit,
    onDoubleClick: (() -> Unit)? = null,
) {
    // Numbered: four identical "Free cell, empty" stops told the user
    // nothing about which cell they had parked a card in.
    val description = if (card == EMPTY_CARD) {
        stringResource(R.string.freecell_a11y_free_cell_empty, cellIndex + 1)
    } else {
        stringResource(R.string.freecell_a11y_free_cell_card, cellIndex + 1, cardName(card))
    }
    val selectedState = if (selected) stringResource(R.string.common_selected) else ""
    val moveToFoundationLabel = stringResource(R.string.freecell_a11y_move_to_foundation)
    Box(
        Modifier
            .size(width, width * 1.4f)
            .then(
                if (onDoubleClick != null) {
                    Modifier.combinedClickable(
                        role = Role.Button,
                        onClick = onClick,
                        onDoubleClick = onDoubleClick,
                    )
                } else {
                    Modifier.clickable(role = Role.Button, onClick = onClick)
                },
            )
            .semantics(mergeDescendants = true) {
                contentDescription = description
                stateDescription = selectedState
                if (onDoubleClick != null) {
                    customActions =
                        listOf(
                            CustomAccessibilityAction(moveToFoundationLabel) {
                                onDoubleClick.invoke()
                                true
                            },
                        )
                }
            }
            .border(
                width = if (selected) 3.dp else 1.5.dp,
                color = slotBorderColor(selected, destination),
                shape = RoundedCornerShape(4.dp),
            )
            .background(
                if (card == EMPTY_CARD) Color.White.copy(alpha = 0.08f) else Color.Transparent,
                RoundedCornerShape(4.dp),
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (card != EMPTY_CARD) {
            PlayingCard(card = card, width = width, selected = selected, description = null)
        }
    }
}

/** One foundation pile (by suit): top card over a suit well, count badge. */
@Composable
private fun FoundationSlot(
    suit: Int,
    topCard: Int,
    count: Int,
    width: Dp,
    selected: Boolean,
    destination: Boolean,
    onClick: () -> Unit,
) {
    val description = if (topCard == EMPTY_CARD) {
        stringResource(R.string.freecell_a11y_foundation_empty, stringResource(SuitNameRes[suit]))
    } else {
        val countLabel = pluralStringResource(R.plurals.freecell_cards, count, count)
        stringResource(R.string.freecell_a11y_foundation_top_card, stringResource(SuitNameRes[suit]), cardName(topCard), countLabel)
    }
    val selectedState = if (selected) stringResource(R.string.common_selected) else ""
    Box(
        Modifier
            .size(width, width * 1.4f)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = description
                stateDescription = selectedState
            }
            .border(
                width = if (selected) 3.dp else 1.5.dp,
                color = slotBorderColor(selected, destination),
                shape = RoundedCornerShape(4.dp),
            )
            .background(
                if (topCard == EMPTY_CARD) Color.White.copy(alpha = 0.08f) else Color.Transparent,
                RoundedCornerShape(4.dp),
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (topCard != EMPTY_CARD) {
            PlayingCard(card = topCard, width = width, selected = selected, description = null)
        } else {
            Text(
                SuitGlyphs[suit],
                color = Color.White.copy(alpha = 0.55f),
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontSize = (width.value * 0.55f).sp,
                ),
                modifier = Modifier.clearAndSetSemantics {},
            )
        }
        if (count > 0) {
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = Color.White.copy(alpha = 0.92f),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(3.dp)
                    .clearAndSetSemantics {},
            ) {
                Text(
                    count.toString(),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = (width.value * 0.3f).sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = FeltDarkText,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
        }
    }
}

/** The hollow slot shown for an empty tableau column. */
@Composable
private fun EmptySlot(width: Dp, highlighted: Boolean) {
    Box(
        Modifier
            .size(width, width * 1.4f)
            .border(
                width = if (highlighted) 2.5.dp else 1.5.dp,
                color = if (highlighted) {
                    Color.White.copy(alpha = 0.95f)
                } else {
                    Color.White.copy(alpha = 0.45f)
                },
                shape = RoundedCornerShape(4.dp),
            )
            .background(Color.White.copy(alpha = 0.08f), RoundedCornerShape(4.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "—",
            color = Color.White.copy(alpha = 0.55f),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.clearAndSetSemantics {},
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
 * One face-up card: rank/suit corners around a big suit glyph. Clickable
 * tableau cards merge their [description] into one button node; cards shown
 * inside a slot pass `description = null` and are hidden from assistive
 * tech (the slot carries the label). With [onDoubleClick] (tableau top
 * card) a double-tap — and the TalkBack custom action — sends it home.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlayingCard(
    card: Int,
    width: Dp,
    selected: Boolean = false,
    description: String? = null,
    onClick: (() -> Unit)? = null,
    onDoubleClick: (() -> Unit)? = null,
) {
    val rank = (card / 4).coerceIn(1, 13)
    val suit = (card % 4).coerceIn(0, 3)
    val label = rankLabel(rank)
    val color = if (suit == 1 || suit == 2) CardRed else CardDark
    val glyph = SuitGlyphs[suit]
    // Scale pip and corner labels with the face so small cards stay legible.
    // so the corner indices stay clear at every card size.
    val cardHeight = width * 1.4f
    val centerGlyphFontSize = minOf(width.value * 0.38f, cardHeight.value * 0.28f).sp
    val cornerFontSize = (width.value * 0.3f).coerceIn(7f, 15f).sp
    val selectedState = if (selected) stringResource(R.string.common_selected) else ""
    val moveToFoundationLabel = stringResource(R.string.freecell_a11y_move_to_foundation)
    val defaultDescription = stringResource(R.string.common_card_of, rankName(rank), stringResource(SuitNameRes[suit]))
    val cardModifier = Modifier
        .size(width, width * 1.4f)
        .settlePop(card, lifted = selected)
        .then(
            if (onClick != null) {
                Modifier
                    .then(
                        if (onDoubleClick != null) {
                            Modifier.combinedClickable(
                                role = Role.Button,
                                onClick = onClick,
                                onDoubleClick = onDoubleClick,
                            )
                        } else {
                            Modifier.clickable(role = Role.Button, onClick = onClick)
                        },
                    )
                    .semantics(mergeDescendants = true) {
                        contentDescription = description ?: defaultDescription
                        stateDescription = selectedState
                        if (onDoubleClick != null) {
                            customActions =
                                listOf(
                                    CustomAccessibilityAction(moveToFoundationLabel) {
                                        onDoubleClick.invoke()
                                        true
                                    },
                                )
                        }
                    }
            } else if (description != null) {
                Modifier.clearAndSetSemantics { contentDescription = description }
            } else {
                Modifier.clearAndSetSemantics {}
            },
        )
    Surface(
        modifier = cardModifier,
        shape = RoundedCornerShape(4.dp),
        color = Color.White,
        border = BorderStroke(
            width = if (selected) 3.dp else 1.dp,
            color = if (selected) SelectedGold else Color(0xFFD8D8D8),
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

/** The status line in a pill, announced politely to assistive tech. */
@Composable
private fun FreeCellStatus(status: String) {
    if (status.isNotEmpty()) {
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
}
