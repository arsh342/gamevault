package app.gamevault.ui.dominoes

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.semantics.stateDescription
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
import app.gamevault.ui.components.LocalTactileFeedback
import app.gamevault.ui.components.PaperBurst
import app.gamevault.ui.components.PassDeviceCover
import app.gamevault.ui.components.Plaques
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.VaultButton
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.VaultTonalButton
import app.gamevault.ui.components.finishedStatusText
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme
import kotlinx.coroutines.delay

/** Move codes (the FFI contract): Play = `tile * 2 + end` (< 110), Draw = 1000, Pass = 1001. */
private const val MOVE_DRAW_CODE = 1000
private const val MOVE_PASS_CODE = 1001

/** Felt-green table surface and tile colours. */
private val FeltGreen = Color(0xFF1E6B4A)
private val FeltDarkText = Color(0xFF173F2C)
private val TileBackBlue = Color(0xFF24457E)
private val TileDivider = Color(0xFFD8D8D8)

/** Last board seen, used to name who made the last move (Farkle PrevBoard pattern). */
private data class PrevBoard(val toMove: Int, val chainSize: Int, val boneyard: Int)

/** Kinds of last move for the status line: 0 = played, 1 = drew, 2 = passed. */
private const val LAST_PLAYED = 0
private const val LAST_DREW = 1
private const val LAST_PASSED = 2

/**
 * Dominoes screen: a felt-green table with the opponent's tiles at the top,
 * the linear chain in the middle, and your hand at the bottom.
 *
 * Packed hand tiles decode as `(min << 3) | max`; chain tiles are oriented
 * `(left << 3) | right`. The board carries both hands (§C8); they are never
 * rendered the same way twice:
 *
 * - VsAi: the AI seat's hand is masked as tile backs — its tile bytes are in
 *   the view but only the count is drawn. Your hand is the bottom row.
 * - Local pass-and-play: both hands are face-up on this one device; the
 *   bottom row always belongs to the seat to move, so passing the device
 *   hands the turn over.
 *
 * Tapping a tile playable at exactly one end sends it immediately; a tile
 * playable at both ends opens a local end picker. On the opening move every
 * tap sends the canonical end 0. Tiles render as static post-move frames
 * (no animation is load-bearing; the chain scroll is an instant snap).
 */
@Composable
fun DominoesScreen(vm: TurnGameViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val scores by vm.scores.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    LaunchedEffect(vm) { vm.feedback.collect { feedback.play(it, view) } }
    val tactile = LocalTactileFeedback.current

    val board = snapshot.board as? BoardView.Dominoes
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
    val boneyardCount = board.boneyardCount.toInt()
    val chain = board.chain.map { it.toInt() }
    val leftEnd = board.leftEnd.toInt()
    val rightEnd = board.rightEnd.toInt()
    val lastPlayed = board.lastPlayed.toInt()
    val lastEnd = board.lastEnd.toInt()

    val humanPlayTurn = !over && !snapshot.aiToMove
    val canDraw = humanPlayTurn && MOVE_DRAW_CODE.toUInt() in snapshot.legalMoves
    val canPass = humanPlayTurn && MOVE_PASS_CODE.toUInt() in snapshot.legalMoves

    // Ends a packed tile can be played on right now, decoded from the legal
    // move codes (< 1000): tile = code / 2, end = code % 2.
    val endsFor: (Int) -> List<Int> = { tile ->
        if (!humanPlayTurn) {
            emptyList()
        } else {
            snapshot.legalMoves
                .filter { it < 1000u }
                .map { it.toInt() }
                .filter { it / 2 == tile }
                .map { it % 2 }
                .distinct()
                .sorted()
        }
    }

    // A tile playable at both ends waits here for the end picker; any
    // applied move (or a turn change) clears it.
    var pendingTile by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(snapshot.moveCount, mySeat) { pendingTile = null }

    fun onTileTap(tile: Int) {
        when (endsFor(tile).size) {
            1 -> vm.play(tile * 2 + endsFor(tile).first())
            2 -> {
                pendingTile = tile
                tactile.select()
            }
        }
    }

    // Who made the last move, and what kind was it? A forward move
    // (moveCount +1) attributes the last event to the previous mover; the
    // kind comes from what changed (chain grew = played, boneyard shrank =
    // drew, neither = passed). Restarts and undos clear the attribution.
    var prevBoard by remember { mutableStateOf<PrevBoard?>(null) }
    var lastActor by remember { mutableStateOf<Int?>(null) }
    var lastKind by remember { mutableStateOf<Int?>(null) }
    var prevMoveCount by remember { mutableIntStateOf(-1) }
    LaunchedEffect(snapshot.revision) {
        val currentMoveCount = snapshot.moveCount.toInt()
        if (currentMoveCount == prevMoveCount + 1) {
            val prev = prevBoard
            lastActor = prev?.toMove
            lastKind = when {
                prev == null -> null
                chain.size > prev.chainSize -> LAST_PLAYED
                boneyardCount < prev.boneyard -> LAST_DREW
                else -> LAST_PASSED
            }
        } else if (currentMoveCount <= prevMoveCount) {
            lastActor = null
            lastKind = null
        }
        prevBoard = PrevBoard(toMoveSeat, chain.size, boneyardCount)
        prevMoveCount = currentMoveCount
    }

    @Composable
    fun actorLabel(seat: Int): String = when {
        !isVsAi -> snapshot.seats.getOrNull(seat)?.name ?: stringResource(R.string.default_local_name, seat + 1)
        seat == setup.humanSeat -> stringResource(R.string.default_player_name)
        else -> stringResource(R.string.ai_name)
    }

    val actor = (lastActor ?: toMoveSeat).coerceIn(0, 1)
    val lastEvent: String? = when (lastKind) {
        LAST_PLAYED -> if (lastPlayed >= 0) {
            val tile = tileLabel(lastPlayed)
            val actorText = actorLabel(actor)
            when {
                chain.size <= 1 -> stringResource(R.string.dominoes_status_played_start, actorText, tile)
                lastEnd == 0 -> stringResource(R.string.dominoes_status_played_left, actorText, tile)
                lastEnd == 1 -> stringResource(R.string.dominoes_status_played_right, actorText, tile)
                else -> stringResource(R.string.dominoes_status_played_plain, actorText, tile)
            }
        } else {
            null
        }

        LAST_DREW -> stringResource(R.string.dominoes_status_drew, actorLabel(actor))

        LAST_PASSED -> stringResource(R.string.dominoes_status_passed, actorLabel(actor))

        else -> null
    }
    val toMoveName = snapshot.seats.getOrNull(toMoveSeat)?.name ?: stringResource(R.string.default_local_name, toMoveSeat + 1)
    val pendingLabel = pendingTile?.let { tileLabel(it) }
    val status = when {
        over -> finishedStatusText(snapshot, isVsAi, setup.humanSeat).ifBlank { stringResource(R.string.common_game_over) }

        lastEvent != null && lastActor != null -> lastEvent

        snapshot.aiToMove -> ""

        pendingTile != null -> stringResource(R.string.dominoes_status_domino_selected, pendingLabel ?: "")

        canDraw -> stringResource(R.string.dominoes_status_no_matching_tile)

        canPass -> stringResource(R.string.dominoes_status_no_matching_tile)

        chain.isEmpty() ->
            if (isVsAi) "" else stringResource(R.string.dominoes_status_to_start, toMoveName)

        isVsAi -> ""

        else -> stringResource(R.string.dominoes_status_to_play, toMoveName)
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
        DominoesTable(
            opponentTiles = opponentHand,
            opponentFaceDown = isVsAi,
            chain = chain,
            leftEnd = leftEnd,
            rightEnd = rightEnd,
            lastEnd = lastEnd,
            boneyardCount = boneyardCount,
            canDraw = canDraw,
            canPass = canPass,
            myHand = myHand,
            endsFor = endsFor,
            pendingTile = pendingTile,
            onTileTap = ::onTileTap,
            onPlayEnd = { tile, end ->
                pendingTile = null
                vm.play(tile * 2 + end)
            },
            onDraw = { vm.play(MOVE_DRAW_CODE) },
            onPass = { vm.play(MOVE_PASS_CODE) },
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
                stringResource(R.string.dominoes_hint_pass_device),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    // Local pass-and-play cover: when the seat to move changes to the other
    // human seat, hide the table until that player taps ready, so the player
    // who just finished cannot peek at the next player's tiles. Drawing
    // keeps the turn (and the pending end picker clears), so only a real
    // turn switch covers. Vs-AI and solo/online games never cover
    // (all-human local seats only).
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
                    dominoesCaption(setup),
                    onClose,
                    vm::restart,
                    onNewSetup,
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

/** The felt table: opponent at the top, chain centre, your hand below. */
@Composable
private fun DominoesTable(
    opponentTiles: List<Int>,
    opponentFaceDown: Boolean,
    chain: List<Int>,
    leftEnd: Int,
    rightEnd: Int,
    lastEnd: Int,
    boneyardCount: Int,
    canDraw: Boolean,
    canPass: Boolean,
    myHand: List<Int>,
    endsFor: (Int) -> List<Int>,
    pendingTile: Int?,
    onTileTap: (Int) -> Unit,
    onPlayEnd: (Int, Int) -> Unit,
    onDraw: () -> Unit,
    onPass: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val chainState = rememberLazyListState()
    // Snap to the newest end whenever the chain grows: the front after a
    // Left play, the back after a Right play (or the opening tile).
    LaunchedEffect(chain.size, lastEnd) {
        if (chain.isNotEmpty()) {
            val target = if (lastEnd == 0) 0 else chain.lastIndex
            try {
                chainState.scrollToItem(target)
            } catch (_: Exception) {
                // Index raced a restart; the next snapshot re-runs this.
            }
        }
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(28.dp),
        color = FeltGreen,
        border = BorderStroke(1.dp, FeltDarkText.copy(alpha = 0.45f)),
        shadowElevation = 4.dp,
    ) {
        // Short-felt guard: fixed felt content at scale 1 is ~600dp (~620dp
        // felt on a 923dp-tall phone, spacer ~0), so on short felts
        // (wide/short branches, felt < ~600dp) the bottom hand row clips
        // below the felt. Scale every tile/row dimension (and the felt
        // gaps/padding) by tileScale, floored at 0.55; the weighted spacer
        // still absorbs any slack, keeping the hand bottom-anchored.
        // 80dp of the 600dp is unscalable text (three badge lines plus the
        // boneyard label), the other 520dp scales, so
        // tileScale = (feltHeight - 80) / 520 clamped to [0.55, 1] — 1 at
        // felt >= 600dp (tall phones unchanged), ~0.81 at a 500dp felt.
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val tileScale = ((maxHeight - 80.dp) / 520.dp).coerceIn(0.55f, 1f)
            // Bottom-hand fit-without-scroll: budget the non-double tile
            // width from the felt width actually available to the hand row
            // (felt padding Space.m on both sides + the LazyRow's 8dp of
            // horizontal content padding), so a full hand fits on screen
            // instead of pushing its last tile past the edge:
            //   tileW = min(currentW, (availW - spacing * (n - 1)) / n)
            // with n the live hand size (worst case: every tile a
            // non-double, so doubles only ever leave slack). Spacing drops
            // 8dp -> 4dp before the tile shrinks below the 34dp readable
            // floor for a non-double; at the floor the row keeps its
            // LazyRow scroll as a last resort (e.g. 9+ tiles at 360dp:
            // (304 - 4*8) / 9 = 30.2dp < floor). Doubles keep the
            // 86/128 width and 115/83 height ratios via handFitScale.
            val minHandTileW = 34.dp
            val handAvailW = (maxWidth - Tokens.Space.m * 2f - 8.dp).coerceAtLeast(1.dp)
            val handCount = myHand.size.coerceAtLeast(1)
            val currentHandTileW = 128.dp * tileScale
            fun fitHandTileW(spacing: Dp): Dp =
                if (handCount <= 1) handAvailW
                else (handAvailW - spacing * (handCount - 1).toFloat()) / handCount.toFloat()

            var handSpacing = 8.dp
            var handTileW = minOf(currentHandTileW, fitHandTileW(handSpacing))
            if (handTileW < minHandTileW && handCount > 1) {
                handSpacing = 4.dp
                handTileW = minOf(currentHandTileW, fitHandTileW(handSpacing))
            }
            handTileW = maxOf(handTileW, minOf(minHandTileW, currentHandTileW))
            val handFitScale = (handTileW.value / currentHandTileW.value).coerceIn(0f, 1f)
            // Phone-portrait grid (H79): on <600dp felts the one-row hand
            // above shrinks a 7-tile hand to ~44dp (9 tiles to ~36dp at the
            // 4dp-spacing fallback). Instead wrap the hand into a grid sized
            // from the felt width: cols = clamp(floor(availW / 72dp), 3, 5),
            // tileW = (availW - gap * (cols - 1)) / cols (67.8dp at 411dp:
            // felt 387, availW 363, cols 5, gap 6). Tiles keep their H64
            // orientations/sizes scaled by tileW / 128 (non-doubles tileW
            // wide, doubles 86/128 of it wide and 115/128 * tileW tall).
            // The grid is used only when everything fits the felt height
            // with no page scroll: required = opponent section (32 badge +
            // 8 gap + backH) + chain minimum (32 + 8 + 116 lazy row) +
            // compact boneyard row (48) + hand section (32 + 8 + rows of
            // max tile height + 8 gaps) + felt padding (24) + section
            // gaps (24, +56 when the end picker shows). At 411x923 (felt
            // ~620) that's ~477dp worst case (a double in every row) for
            // 7 or 9 tiles — fits with slack absorbed by the weighted
            // chain. Landscape/short felts fail the budget and keep the
            // H64 one-row layout below; >=600dp felts never enter here.
            val phoneAvailW = (maxWidth - Tokens.Space.m * 2f).coerceAtLeast(1.dp)
            val phoneCols = (phoneAvailW.value / 72f).toInt().coerceIn(3, 5)
            val phoneGapH = 6.dp
            val phoneTileW = (phoneAvailW - phoneGapH * (phoneCols - 1).toFloat()) / phoneCols.toFloat()
            val phoneFitScale = (phoneTileW.value / 128f).coerceIn(0f, 1f)
            val phoneBackW = phoneTileW * 0.8f
            val phoneBackH = phoneBackW * (67f / 102f)
            val phoneRows: List<List<Int>> = if (myHand.isEmpty()) emptyList() else myHand.chunked(phoneCols)
            val phoneHandH: Dp = if (phoneRows.isEmpty()) {
                24.dp
            } else {
                phoneRows.fold(0.dp) { acc, row ->
                    acc + row.maxOf { packed ->
                        (if ((packed shr 3) == (packed and 7)) 115.dp else 83.dp) * phoneFitScale
                    }
                } + 8.dp * (phoneRows.size - 1).toFloat()
            }
            val phoneRequiredH = 32.dp + 8.dp + phoneBackH +
                (32.dp + 8.dp + 116.dp) + 48.dp + (32.dp + 8.dp + phoneHandH) +
                24.dp + 24.dp + if (pendingTile != null) 56.dp else 0.dp
            val usePhoneGrid = maxWidth < 600.dp && phoneTileW >= 40.dp && phoneRequiredH <= maxHeight
            if (usePhoneGrid) {
                DominoesPhonePortraitTable(
                    opponentTiles = opponentTiles,
                    opponentFaceDown = opponentFaceDown,
                    chain = chain,
                    leftEnd = leftEnd,
                    rightEnd = rightEnd,
                    lastEnd = lastEnd,
                    boneyardCount = boneyardCount,
                    canDraw = canDraw,
                    canPass = canPass,
                    myHand = myHand,
                    endsFor = endsFor,
                    pendingTile = pendingTile,
                    onTileTap = onTileTap,
                    onPlayEnd = onPlayEnd,
                    onDraw = onDraw,
                    onPass = onPass,
                    chainState = chainState,
                    phoneTileW = phoneTileW,
                    phoneCols = phoneCols,
                    phoneAvailW = phoneAvailW,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
            Column(
                Modifier.fillMaxSize().padding(
                    horizontal = Tokens.Space.m,
                    vertical = Tokens.Space.m * tileScale,
                ),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.s * tileScale),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.s * tileScale),
                ) {
                    // In VsAi this hand is masked: the packed tile bytes are in
                    // the view but only the count (backs) is ever drawn. In
                    // local pass-and-play both hands are face-up on this device.
                    TableBadge(stringResource(R.string.dominoes_caption_tiles_count, opponentTiles.size), tileScale)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(vertical = 2.dp * tileScale),
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        opponentTiles.forEachIndexed { index, packed ->
                            if (opponentFaceDown) {
                                DominoBack(
                                    modifier = Modifier
                                        .size(width = 102.dp * tileScale, height = 67.dp * tileScale)
                                        .graphicsLayer { rotationZ = 180f },
                                    description = stringResource(
                                        R.string.common_opponent_tile_of,
                                        index + 1,
                                        opponentTiles.size,
                                    ),
                                )
                            } else {
                                DominoTileDisplay(
                                    left = packed shr 3,
                                    right = packed and 7,
                                    width = 102.dp * tileScale,
                                    height = 67.dp * tileScale,
                                    tileScale = tileScale,
                                    rotationDegrees = 180f,
                                )
                            }
                        }
                    }
                }

                Column(
                    Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.s * tileScale),
                ) {
                    if (chain.isEmpty()) {
                        Box(Modifier.height(116.dp * tileScale), contentAlignment = Alignment.Center) {
                            Text(
                                stringResource(R.string.dominoes_caption_no_tiles_played),
                                color = Color.White,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                    } else {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            TableBadge(stringResource(R.string.dominoes_caption_left_end, leftEnd), tileScale)
                            TableBadge(stringResource(R.string.dominoes_caption_right_end, rightEnd), tileScale)
                        }
                        LazyRow(
                            state = chainState,
                            modifier = Modifier.fillMaxWidth().height(116.dp * tileScale),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // Oriented packed tile as key: unique per physical
                            // tile and fixed once played, so a left-end prepend
                            // keeps every tile's identity (the hand row above
                            // already keys this way) instead of shifting all
                            // compositions by one index.
                            itemsIndexed(chain, key = { _, orientedTile -> orientedTile }) { index, orientedTile ->
                                val left = orientedTile shr 3
                                val right = orientedTile and 7
                                // Only the just-played end tile pop-settles on
                                // landing; settled chain tiles stay static.
                                val isNewestTile = index == if (lastEnd == 0) 0 else chain.lastIndex
                                if (left == right) {
                                    DominoTileDisplay(left, right, width = 74.dp * tileScale, height = 102.dp * tileScale, tileScale = tileScale, settleOnAppear = isNewestTile)
                                } else {
                                    DominoTileDisplay(left, right, width = 109.dp * tileScale, height = 74.dp * tileScale, tileScale = tileScale, settleOnAppear = isNewestTile)
                                }
                            }
                        }
                    }
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(
                        Tokens.Space.m,
                        Alignment.CenterHorizontally,
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(Tokens.Space.s * tileScale),
                    ) {
                        val boneyardDesc = stringResource(R.string.dominoes_a11y_boneyard, boneyardCount)
                        Surface(
                            modifier = Modifier
                                .semantics {
                                    contentDescription = boneyardDesc
                                }
                                .settlePop(boneyardCount)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(enabled = canDraw, role = Role.Button, onClick = onDraw),
                            shape = RoundedCornerShape(12.dp),
                            color = TileBackBlue,
                            border = BorderStroke(
                                if (canDraw) 3.dp else 1.dp,
                                if (canDraw) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.55f),
                            ),
                            shadowElevation = 3.dp,
                        ) {
                            Box(
                                Modifier
                                    .size(width = 122.dp * tileScale, height = 77.dp * tileScale)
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
                                    "$boneyardCount",
                                    color = Color.White,
                                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                                )
                            }
                        }
                        Text(
                            stringResource(R.string.dominoes_caption_boneyard),
                            color = Color.White,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        )
                    }
                    if (canPass) {
                        VaultTonalButton(onClick = onPass) {
                            Text(stringResource(R.string.dominoes_action_pass), maxLines = 1)
                        }
                    }
                }

                Spacer(Modifier.weight(1f))

                if (pendingTile != null) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(
                            Tokens.Space.s,
                            Alignment.CenterHorizontally,
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        VaultButton(onClick = { onPlayEnd(pendingTile, 0) }) {
                            Text(stringResource(R.string.dominoes_action_play_left, leftEnd), maxLines = 1)
                        }
                        VaultButton(onClick = { onPlayEnd(pendingTile, 1) }) {
                            Text(stringResource(R.string.dominoes_action_play_right, rightEnd), maxLines = 1)
                        }
                    }
                }

                Column(
                    Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.s * tileScale),
                ) {
                    TableBadge(stringResource(R.string.dominoes_caption_tiles_count, myHand.size), tileScale)
                    if (myHand.isEmpty()) {
                        Text(
                            stringResource(R.string.dominoes_caption_no_tiles),
                            color = Color.White,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    } else {
                        LazyRow(
                            modifier = Modifier.fillMaxWidth().height(132.dp * tileScale * handFitScale),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(handSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            itemsIndexed(myHand, key = { _, packed -> packed }) { _, packed ->
                                val ends = endsFor(packed)
                                HandDominoTile(
                                    packed = packed,
                                    ends = ends,
                                    selected = pendingTile == packed,
                                    tileScale = tileScale,
                                    fitScale = handFitScale,
                                    onClick = { onTileTap(packed) },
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

/**
 * Phone-portrait felt (H79, <600dp felts that fit the height budget — see
 * [DominoesTable]): opponent backs overlap-fanned so up to 14 fit without
 * scrolling, the chain takes the weighted middle (its LazyRow still
 * scrolls internally when long), the boneyard is a compact 48dp-tall tap
 * target under the chain instead of a centre-stage pile, and your hand
 * wraps into a [phoneCols]-wide grid of [phoneTileW]-wide tiles (row
 * height = the tallest tile in the row; pips scale with the tile via
 * HandDominoTile's fitScale). The end picker and all semantics match the
 * wide layout. Face-up (local) opponent tiles shrink to fit one row
 * instead of fanning, so no pip half is ever covered.
 */
@Composable
private fun DominoesPhonePortraitTable(
    opponentTiles: List<Int>,
    opponentFaceDown: Boolean,
    chain: List<Int>,
    leftEnd: Int,
    rightEnd: Int,
    lastEnd: Int,
    boneyardCount: Int,
    canDraw: Boolean,
    canPass: Boolean,
    myHand: List<Int>,
    endsFor: (Int) -> List<Int>,
    pendingTile: Int?,
    onTileTap: (Int) -> Unit,
    onPlayEnd: (Int, Int) -> Unit,
    onDraw: () -> Unit,
    onPass: () -> Unit,
    chainState: LazyListState,
    phoneTileW: Dp,
    phoneCols: Int,
    phoneAvailW: Dp,
    modifier: Modifier = Modifier,
) {
    val phoneFitScale = (phoneTileW.value / 128f).coerceIn(0f, 1f)
    val phoneBackW = phoneTileW * 0.8f
    val phoneBackH = phoneBackW * (67f / 102f)
    Column(
        modifier.padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.m),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
        ) {
            TableBadge(stringResource(R.string.dominoes_caption_tiles_count, opponentTiles.size), 1f)
            if (opponentFaceDown && opponentTiles.isNotEmpty()) {
                val n = opponentTiles.size
                val stride = if (n <= 1) {
                    phoneBackW
                } else {
                    minOf(phoneBackW + 6.dp, (phoneAvailW - phoneBackW) / (n - 1).toFloat())
                }
                val fanW = if (n <= 1) phoneBackW else phoneBackW + stride * (n - 1).toFloat()
                Box(Modifier.width(fanW).height(phoneBackH)) {
                    opponentTiles.forEachIndexed { index, _ ->
                        Box(Modifier.offset(x = stride * index.toFloat())) {
                            DominoBack(
                                modifier = Modifier
                                    .size(width = phoneBackW, height = phoneBackH)
                                    .graphicsLayer { rotationZ = 180f },
                                description = stringResource(
                                    R.string.common_opponent_tile_of,
                                    index + 1,
                                    opponentTiles.size,
                                ),
                            )
                        }
                    }
                }
            } else if (opponentTiles.isNotEmpty()) {
                val faceW = minOf(
                    phoneBackW,
                    (phoneAvailW - 6.dp * (opponentTiles.size - 1).toFloat()) / opponentTiles.size.toFloat(),
                ).coerceAtLeast(20.dp)
                Row(
                    Modifier.padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    opponentTiles.forEach { packed ->
                        DominoTileDisplay(
                            left = packed shr 3,
                            right = packed and 7,
                            width = faceW,
                            height = faceW * (67f / 102f),
                            tileScale = 1f,
                            rotationDegrees = 180f,
                        )
                    }
                }
            }
        }

        Column(
            Modifier.weight(1f).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
        ) {
            if (chain.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        stringResource(R.string.dominoes_caption_no_tiles_played),
                        color = Color.White,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            } else {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    TableBadge(stringResource(R.string.dominoes_caption_left_end, leftEnd), 1f)
                    TableBadge(stringResource(R.string.dominoes_caption_right_end, rightEnd), 1f)
                }
                LazyRow(
                    state = chainState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    itemsIndexed(chain, key = { _, orientedTile -> orientedTile }) { index, orientedTile ->
                        val left = orientedTile shr 3
                        val right = orientedTile and 7
                        val isNewestTile = index == if (lastEnd == 0) 0 else chain.lastIndex
                        if (left == right) {
                            DominoTileDisplay(left, right, width = 74.dp, height = 102.dp, tileScale = 1f, settleOnAppear = isNewestTile)
                        } else {
                            DominoTileDisplay(left, right, width = 109.dp, height = 74.dp, tileScale = 1f, settleOnAppear = isNewestTile)
                        }
                    }
                }
            }
        }

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(
                Tokens.Space.m,
                Alignment.CenterHorizontally,
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val boneyardDesc = stringResource(R.string.dominoes_a11y_boneyard, boneyardCount)
            Surface(
                modifier = Modifier
                    .semantics {
                        contentDescription = boneyardDesc
                    }
                    .settlePop(boneyardCount)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = canDraw, role = Role.Button, onClick = onDraw),
                shape = RoundedCornerShape(12.dp),
                color = TileBackBlue,
                border = BorderStroke(
                    if (canDraw) 3.dp else 1.dp,
                    if (canDraw) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.55f),
                ),
                shadowElevation = 3.dp,
            ) {
                Box(
                    Modifier
                        .size(width = 104.dp, height = 48.dp)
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
                        "$boneyardCount",
                        color = Color.White,
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                    )
                }
            }
            Text(
                stringResource(R.string.dominoes_caption_boneyard),
                color = Color.White,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            )
            if (canPass) {
                VaultTonalButton(onClick = onPass) {
                    Text(stringResource(R.string.dominoes_action_pass), maxLines = 1)
                }
            }
        }

        if (pendingTile != null) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(
                    Tokens.Space.s,
                    Alignment.CenterHorizontally,
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                VaultButton(onClick = { onPlayEnd(pendingTile, 0) }) {
                    Text(stringResource(R.string.dominoes_action_play_left, leftEnd), maxLines = 1)
                }
                VaultButton(onClick = { onPlayEnd(pendingTile, 1) }) {
                    Text(stringResource(R.string.dominoes_action_play_right, rightEnd), maxLines = 1)
                }
            }
        }

        Column(
            Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
        ) {
            TableBadge(stringResource(R.string.dominoes_caption_tiles_count, myHand.size), 1f)
            if (myHand.isEmpty()) {
                Text(
                    stringResource(R.string.dominoes_caption_no_tiles),
                    color = Color.White,
                    style = MaterialTheme.typography.bodyLarge,
                )
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    myHand.chunked(phoneCols).forEach { rowTiles ->
                        val rowH = rowTiles.maxOf { packed ->
                            (if ((packed shr 3) == (packed and 7)) 115.dp else 83.dp) * phoneFitScale
                        }
                        Row(
                            Modifier.fillMaxWidth().height(rowH),
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            rowTiles.forEach { packed ->
                                HandDominoTile(
                                    packed = packed,
                                    ends = endsFor(packed),
                                    selected = pendingTile == packed,
                                    tileScale = 1f,
                                    fitScale = phoneFitScale,
                                    onClick = { onTileTap(packed) },
                                )
                            }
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

/** One tile in your hand: the selected tile is highlighted for the end picker. */
@Composable
private fun HandDominoTile(packed: Int, ends: List<Int>, selected: Boolean, tileScale: Float = 1f, fitScale: Float = 1f, onClick: () -> Unit) {
    val left = packed shr 3
    val right = packed and 7
    val isDouble = left == right
    val width = (if (isDouble) 86.dp else 128.dp) * tileScale * fitScale
    val height = (if (isDouble) 115.dp else 83.dp) * tileScale * fitScale
    val description = stringResource(
        when {
            isDouble && ends.isNotEmpty() -> R.string.dominoes_a11y_tile_double_can_play
            isDouble -> R.string.dominoes_a11y_tile_double
            ends.isNotEmpty() -> R.string.dominoes_a11y_tile_can_play
            else -> R.string.dominoes_a11y_tile_plain
        },
        left,
        right,
    )
    val selectedStateDesc = stringResource(R.string.common_selected)
    val scheme = MaterialTheme.colorScheme
    val borderColor = if (selected) scheme.tertiary else TileDivider
    val borderWidth = if (selected) 3.dp else 1.dp
    Surface(
        modifier = Modifier
            .size(width, height)
            .settlePop(packed, lifted = selected)
            .semantics {
                contentDescription = description
                if (selected) {
                    stateDescription = selectedStateDesc
                }
            }
            .clip(RoundedCornerShape(6.dp))
            .clickable(enabled = ends.isNotEmpty(), role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(6.dp),
        color = Color.White,
        border = BorderStroke(borderWidth, borderColor),
        shadowElevation = 2.dp,
    ) {
        DominoFaceBody(
            left = left,
            right = right,
            modifier = Modifier.fillMaxSize(),
            tileScale = tileScale * fitScale,
            // Digits/pips shrink with the width-driven fit (floored at
            // half size) so a fitted-down tile's halves are not overrun
            // by full-size pip rows; a pure tileScale shrink (short
            // felt, fitScale = 1) keeps the previous full-size pips.
            contentScale = fitScale.coerceIn(0.5f, 1f),
        )
    }
}

/** A face-up domino for the opponent row (local) and the chain. */
@Composable
private fun DominoTileDisplay(
    left: Int,
    right: Int,
    width: Dp,
    height: Dp,
    tileScale: Float = 1f,
    settleOnAppear: Boolean = false,
    rotationDegrees: Float = 0f,
) {
    val isDouble = left == right
    val tileDesc = stringResource(
        if (isDouble) R.string.dominoes_a11y_tile_double else R.string.dominoes_a11y_tile_plain,
        left,
        right,
    )
    Box(
        Modifier
            .size(width, height)
            .graphicsLayer { rotationZ = rotationDegrees }
            .settlePop("$left-$right", playSettle = settleOnAppear)
            .clearAndSetSemantics {
                contentDescription = tileDesc
            },
    ) {
        DominoFaceBody(left = left, right = right, modifier = Modifier.fillMaxSize(), tileScale = tileScale)
    }
}

/**
 * The body of one domino: two pip halves around a divider. Doubles stand
 * portrait with a divider bar and a "D" notch; the oriented bytes carry the
 * layout, so this reads them directly. Digits are the accessible primary;
 * the pip dots under each digit repeat the count visually.
 */
@Composable
private fun DominoFaceBody(left: Int, right: Int, modifier: Modifier = Modifier, tileScale: Float = 1f, contentScale: Float = 1f) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(6.dp),
        color = Color.White,
        border = BorderStroke(1.dp, TileDivider),
    ) {
        if (left == right) {
            Column(Modifier.fillMaxSize()) {
                PipHalf(value = left, modifier = Modifier.weight(1f).fillMaxWidth(), contentScale = contentScale)
                Box(
                    Modifier.fillMaxWidth().height(18.dp * tileScale),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.fillMaxWidth().height(3.dp * tileScale).background(TileDivider))
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary) {
                        Text(
                            "D",
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 8.sp,
                                lineHeight = 8.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            modifier = Modifier.padding(horizontal = 3.dp),
                        )
                    }
                }
                PipHalf(value = right, modifier = Modifier.weight(1f).fillMaxWidth(), contentScale = contentScale)
            }
        } else {
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                PipHalf(value = left, modifier = Modifier.weight(1f).fillMaxHeight(), contentScale = contentScale)
                Box(Modifier.width(3.dp).fillMaxHeight().background(TileDivider))
                PipHalf(value = right, modifier = Modifier.weight(1f).fillMaxHeight(), contentScale = contentScale)
            }
        }
    }
}

/** One half of a domino: the pip digit over its pip dots. */
@Composable
private fun PipHalf(value: Int, modifier: Modifier = Modifier, contentScale: Float = 1f) {
    val digitStyle = MaterialTheme.typography.titleMedium
    Box(modifier, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                "$value",
                color = FeltDarkText,
                style = digitStyle.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = digitStyle.fontSize * contentScale,
                    lineHeight = digitStyle.lineHeight * contentScale,
                ),
                maxLines = 1,
            )
            if (value > 0) {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp * contentScale)) {
                    repeat(value.coerceIn(0, 6)) {
                        Surface(
                            modifier = Modifier.size(4.dp * contentScale),
                            shape = CircleShape,
                            color = FeltDarkText.copy(alpha = 0.65f),
                        ) {}
                    }
                }
            } else {
                Spacer(Modifier.height(4.dp * contentScale))
            }
        }
    }
}

/** A face-down domino back (the masked opponent hand in VsAi). */
@Composable
private fun DominoBack(modifier: Modifier = Modifier, description: String? = null) {
    val faceDownDesc = description ?: stringResource(R.string.dominoes_a11y_face_down)
    Surface(
        modifier = modifier.clearAndSetSemantics { contentDescription = faceDownDesc },
        shape = RoundedCornerShape(6.dp),
        color = TileBackBlue,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.55f)),
        shadowElevation = 2.dp,
    ) {
        Box(
            Modifier.fillMaxSize().padding(5.dp).border(
                1.5.dp,
                Color.White.copy(alpha = 0.75f),
                RoundedCornerShape(4.dp),
            ),
            contentAlignment = Alignment.Center,
        ) {
            BackPattern(modifier = Modifier.fillMaxSize())
        }
    }
}

/** A white pill badge on the felt showing a count or an open end. */
@Composable
private fun TableBadge(text: String, tileScale: Float = 1f) {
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
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp * tileScale),
        )
    }
}

/** The status line in a pill, announced politely to assistive tech. */
@Composable
private fun DominoesStatus(status: String) {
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

/** A packed tile as a short label: "3–5". */
private fun tileLabel(packed: Int): String = "${packed shr 3}–${packed and 7}"

@Composable
private fun dominoesCaption(setup: GameSetup): String = when (setup.mode) {
    PlayMode.VS_AI -> stringResource(R.string.common_caption_vs_ai, dominoesDifficultyLabel(setup.difficulty))
    PlayMode.ONLINE -> stringResource(R.string.common_caption_online_two_players)
    PlayMode.SOLO -> stringResource(R.string.mode_solo)
    else -> stringResource(R.string.common_caption_offline_pass_and_play)
}

@Composable
private fun dominoesDifficultyLabel(difficulty: Difficulty): String = when (difficulty) {
    Difficulty.EASY -> stringResource(R.string.difficulty_easy)
    Difficulty.MEDIUM -> stringResource(R.string.difficulty_medium)
    Difficulty.HARD -> stringResource(R.string.difficulty_hard)
}
