package app.gamevault.ui.battleship

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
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
import app.gamevault.ui.components.VaultTextButton
import app.gamevault.ui.components.VaultTonalButton
import app.gamevault.ui.components.finishedStatusText
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme
import kotlinx.coroutines.delay
import kotlin.random.Random

/** Move codes (the FFI contract): 0–99 = Fire(cell); 1000–1999 = Place (see below). */
private const val MOVE_PLACE_BASE = 1000

/** Board phase bytes: 0 placing seat 0, 1 placing seat 1, 2 firing, 3 over. */
private const val PHASE_PLACING0 = 0
private const val PHASE_PLACING1 = 1
private const val PHASE_FIRING = 2

/** Shot record bytes: 0 unfired, 1 miss, 2 hit. */
private const val SHOT_MISS = 1
private const val SHOT_HIT = 2

/** Last-shot result bytes: 0 none, 1 miss, 2 hit, 3 sunk. */
private const val RESULT_MISS = 1
private const val RESULT_HIT = 2
private const val RESULT_SUNK = 3

/** Fleet cell flag for a hit ship cell: hit reads `shipId | HIT_FLAG`. */
private const val HIT_FLAG = 128

/** Ship ids 1–5 in fleet order, with their lengths (index = shipId - 1). */
private val SHIP_LEN = listOf(5, 4, 3, 3, 2)

/** Sea palette: pale water, slate ships, red hits (fixed like Go Fish's felt). */
private val DeepSea = Color(0xFF14425F)
private val DeepSeaEdge = Color(0xFF0D2E42)
private val WaterCell = Color(0xFFA8C6DD)
private val WaterReadyCell = Color(0xFF8FB8D8)
private val MissWaterCell = Color(0xFF7E9BB2)
private val ShipCell = Color(0xFF4A6B84)
private val HitCell = Color(0xFFC62828)
private val PreviewOkCell = Color(0xFFFFB300)
private val PreviewBadCell = Color(0xFFE05252)
private val GlyphDark = Color(0xFF1B2A36)
private val GlyphLight = Color.White

/**
 * Battleship screen: your fleet at the bottom, enemy waters at the top.
 *
 * The board carries both fleets and both shot records (§C8), but they are
 * never rendered the same way twice:
 *
 * - VsAi: the AI fleet is masked — the target board is drawn only from your
 *   shot record (misses/hits) plus the public sunk-ship lists; the AI fleet
 *   bytes are not read for rendering until the game is over, when the fleet
 *   is revealed. Your own fleet is always face-up for you.
 * - Local pass-and-play: a "pass the device" cover hides the boards whenever
 *   the active seat changes (placement seat, then each firing turn), so the
 *   next player taps to reveal only their own fleet and target board.
 *
 * Placement is tap-based: pick a ship chip, tap your board to aim it
 * (preview highlighted, red when it cannot fit), toggle orientation if
 * needed, then tap Place — or use Random to fill the remaining ships.
 * Firing is a single tap on enemy waters.
 */
@Composable
fun BattleshipScreen(vm: TurnGameViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val scores by vm.scores.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    val tactile = LocalTactileFeedback.current
    LaunchedEffect(vm) { vm.feedback.collect { feedback.play(it, view) } }

    val board = snapshot.board as? BoardView.Battleship
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    val over = snapshot.result != null
    val isVsAi = setup.mode == PlayMode.VS_AI
    val phase = board.phase.toInt().coerceIn(0, 3)
    val placing = phase == PHASE_PLACING0 || phase == PHASE_PLACING1
    val firing = phase == PHASE_FIRING
    val toMoveSeat = snapshot.toMove.toInt().coerceIn(0, 1)
    // The seat whose boards are on the table: the placing seat while fleets
    // are going down, otherwise whoever is to move. In VsAi the human's own
    // boards stay up during the AI's placement/firing turns.
    val activeSeat = if (placing) phase else toMoveSeat
    val mySeat = if (isVsAi) setup.humanSeat.coerceIn(0, 1) else activeSeat
    val opponentSeat = 1 - mySeat

    val fleet0 = board.fleet0.ints100()
    val fleet1 = board.fleet1.ints100()
    val shots0 = board.shots0.ints100()
    val shots1 = board.shots1.ints100()
    val myFleet = if (mySeat == 0) fleet0 else fleet1
    val opponentFleet = if (opponentSeat == 0) fleet0 else fleet1
    val myShots = if (mySeat == 0) shots0 else shots1
    val opponentShots = if (opponentSeat == 0) shots0 else shots1
    // Ships sunk *by* me (the opponent's losses) and sunk *by* the opponent
    // (my losses): public information in both modes.
    val sunkByMe = (if (mySeat == 0) board.sunk1 else board.sunk0).map { it.toInt() }
    val sunkLost = (if (mySeat == 0) board.sunk0 else board.sunk1).map { it.toInt() }

    // Local pass-and-play cover: shown whenever the active seat has not yet
    // tapped to reveal after becoming active, so boards are never composed
    // for the wrong pair of eyes. Local all-human seats only: VsAi and
    // solo/online games never cover.
    val isLocalHumanGame = setup.mode == PlayMode.LOCAL &&
        snapshot.seats.size >= 2 &&
        snapshot.seats.all { it.controller is Controller.Human }
    var revealedSeat by remember { mutableIntStateOf(-1) }
    val covered = isLocalHumanGame && !over && revealedSeat != activeSeat

    // ---- Placement UI state (preview only; legality comes from the core) ----
    val placedShips = (1..5).filter { ship -> myFleet.any { (it and HIT_FLAG.inv()) == ship } }.toSet()
    var selectedShip by remember { mutableIntStateOf(1) }
    var anchor by remember { mutableIntStateOf(-1) }
    var vertical by remember { mutableStateOf(false) }
    LaunchedEffect(placedShips) {
        if (selectedShip in placedShips) {
            (1..5).firstOrNull { it !in placedShips }?.let { selectedShip = it }
            anchor = -1
        }
    }
    // Cells of the ship(s) placed by the latest move, for the OceanGrid
    // settle pop when a placed ship lands on the board.
    var prevPlacedShips by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var settleShipCells by remember { mutableStateOf<Set<Int>>(emptySet()) }
    LaunchedEffect(placedShips) {
        val newShips = placedShips - prevPlacedShips
        settleShipCells = if (newShips.isEmpty()) {
            emptySet()
        } else {
            myFleet.indices.filter { (myFleet[it] and HIT_FLAG.inv()) in newShips }.toSet()
        }
        prevPlacedShips = placedShips
    }
    LaunchedEffect(activeSeat, phase) { anchor = -1 }
    LaunchedEffect(snapshot.moveCount) {
        if (snapshot.moveCount == 0u) {
            anchor = -1
            // Fresh game (or undo to the start): the first placing seat must
            // tap through the cover again, even if it was the last seat to
            // reveal in the previous game.
            revealedSeat = -1
        }
    }

    val humanActionTurn = !over && !covered && !snapshot.aiToMove
    val placingHuman = humanActionTurn && placing && activeSeat == mySeat
    val previewCells: List<Int> =
        if (placingHuman && anchor >= 0) placementCells(selectedShip, anchor, vertical) else emptyList()
    val previewLegal = placingHuman && anchor >= 0 &&
        placeCode(selectedShip, anchor, vertical).toUInt() in snapshot.legalMoves
    val previewSet = previewCells.toSet()

    val canFire: (Int) -> Boolean = { cell ->
        humanActionTurn && firing && cell.toUInt() in snapshot.legalMoves
    }

    @Composable
    fun seatName(seat: Int): String = snapshot.seats.getOrNull(seat)?.name ?: stringResource(R.string.default_local_name, seat + 1)

    // ---- Status line ----
    val lastShooter = board.lastShooter.toInt()
    val lastResult = board.lastResult.toInt()
    val lastEvent: String? = if (!placing && lastResult != 0 && lastShooter in 0..1) {
        val label = when {
            !isVsAi -> seatName(lastShooter)
            lastShooter == mySeat -> stringResource(R.string.default_player_name)
            else -> stringResource(R.string.ai_name)
        }
        val coord = coordLabel(board.lastCell.toInt())
        when (lastResult) {
            RESULT_MISS -> stringResource(R.string.battleship_status_missed, label, coord)
            RESULT_HIT -> stringResource(R.string.battleship_status_hit, label, coord)
            RESULT_SUNK -> stringResource(R.string.battleship_status_sank, label, shipName(board.lastSunkShip.toInt()), coord)
            else -> null
        }
    } else {
        null
    }
    // The cell the latest shot landed on, per board, for the OceanGrid
    // settle pop (my shot on the target board, the opponent's on mine).
    val myLastShotCell = if (!placing && lastResult != 0 && lastShooter == mySeat) {
        board.lastCell.toInt().takeIf { it in 0..99 }
    } else {
        null
    }
    val opponentLastShotCell = if (!placing && lastResult != 0 && lastShooter == opponentSeat) {
        board.lastCell.toInt().takeIf { it in 0..99 }
    } else {
        null
    }
    val status = when {
        over -> finishedStatusText(snapshot, isVsAi, setup.humanSeat).ifBlank { stringResource(R.string.common_game_over) }

        placing && snapshot.aiToMove -> stringResource(R.string.battleship_status_placing, seatName(activeSeat))

        placing && placingHuman -> when {
            anchor < 0 -> stringResource(R.string.battleship_status_place_fleet)
            previewLegal -> stringResource(R.string.battleship_status_ship_preview, shipName(selectedShip))
            else -> stringResource(R.string.battleship_status_no_fit)
        }

        placing -> stringResource(R.string.battleship_status_placing, seatName(activeSeat))

        lastEvent != null -> lastEvent

        snapshot.aiToMove -> ""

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

    // ---- Cell rendering (colours/glyphs/descriptions per board, 100 cells) ----
    val ownColors = List(100) { cell -> ownCellColor(myFleet[cell], opponentShots[cell], cell in previewSet, previewLegal) }
    val ownGlyphs = List(100) { cell -> ownCellGlyph(myFleet[cell], opponentShots[cell], cell in previewSet, cell == anchor) }
    val ownDescriptions = mutableListOf<String>()
    for (cell in 0 until 100) {
        val base = myFleet[cell] and HIT_FLAG.inv()
        val where = coordLabel(cell)
        ownDescriptions.add(
            when {
                cell in previewSet && previewLegal -> stringResource(R.string.battleship_a11y_ship_preview, where, shipName(selectedShip))
                cell in previewSet -> stringResource(R.string.battleship_a11y_preview_no_fit, where)
                (myFleet[cell] and HIT_FLAG) != 0 -> stringResource(R.string.battleship_a11y_own_hit, where, shipName(base))
                base != 0 -> stringResource(R.string.battleship_a11y_own_ship, where, shipName(base))
                opponentShots[cell] == SHOT_MISS -> stringResource(R.string.battleship_a11y_open_water_missed, where)
                else -> stringResource(R.string.battleship_a11y_open_water, where)
            },
        )
    }

    // The opponent fleet is passed only once the game is over (reveal); while
    // playing, the target board is drawn exclusively from my shot record.
    val revealedOpponentFleet: List<Int>? = if (over) opponentFleet else null
    val targetColors = List(100) { cell ->
        targetCellColor(myShots[cell], revealedOpponentFleet?.getOrElse(cell) { 0 } ?: 0, revealedOpponentFleet != null, canFire(cell))
    }
    val targetGlyphs = List(100) { cell ->
        val fleetCell = revealedOpponentFleet?.getOrElse(cell) { 0 } ?: 0
        targetCellGlyph(myShots[cell], fleetCell, revealedOpponentFleet != null)
    }
    val targetDescriptions = mutableListOf<String>()
    for (cell in 0 until 100) {
        val where = coordLabel(cell)
        val fleetCell = revealedOpponentFleet?.getOrElse(cell) { 0 } ?: 0
        val base = fleetCell and HIT_FLAG.inv()
        targetDescriptions.add(
            when {
                revealedOpponentFleet != null && base != 0 && (fleetCell and HIT_FLAG) != 0 ->
                    stringResource(R.string.battleship_a11y_enemy_hit, where, shipName(base))

                revealedOpponentFleet != null && base != 0 ->
                    stringResource(R.string.battleship_a11y_enemy_ship, where, shipName(base))

                myShots[cell] == SHOT_HIT -> stringResource(R.string.battleship_a11y_hit, where)

                myShots[cell] == SHOT_MISS -> stringResource(R.string.battleship_a11y_miss, where)

                else -> stringResource(R.string.battleship_a11y_unexplored, where)
            },
        )
    }

    val configuration = LocalConfiguration.current
    val wide600 = configuration.screenWidthDp >= 600
    val shortLandscapeConfig = configuration.screenHeightDp < 500 && configuration.screenWidthDp > configuration.screenHeightDp
    val stage: @Composable (Modifier) -> Unit = { stageModifier ->
        if (covered) {
            PassDeviceCover(
                playerName = seatName(activeSeat),
                onReady = { revealedSeat = activeSeat },
            )
        } else if (placing) {
            Column(
                stageModifier.fillMaxSize().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
            ) {
                if (placingHuman) {
                    PlacementControls(
                        placedShips = placedShips,
                        selectedShip = selectedShip,
                        onSelectShip = { ship -> selectedShip = ship },
                        vertical = vertical,
                        onToggleOrient = { vertical = !vertical },
                        canPlace = previewLegal,
                        onPlace = {
                            vm.play(placeCode(selectedShip, anchor, vertical))
                            anchor = -1
                        },
                        onRandom = { battleshipRandomFill(vm) },
                    )
                } else if (isVsAi) {
                    BattleshipBadge(stringResource(R.string.battleship_status_placing, seatName(activeSeat)))
                }
                BattleshipBadge(stringResource(R.string.battleship_caption_your_fleet))
                OceanGrid(
                    descriptions = ownDescriptions,
                    colors = ownColors,
                    glyphs = ownGlyphs,
                    interactive = placingHuman,
                    settleCells = settleShipCells,
                    onCellTap = { cell ->
                        // Aiming is a local preview change (no VM move
                        // until Place, whose VaultButton ticks itself).
                        if (cell != anchor) tactile.select()
                        anchor = cell
                    },
                    modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth().aspectRatio(1f),
                )
            }
        } else {
            // Firing: size both boards from the stage height so they fit
            // without scrolling on normal phones. When the stage is too
            // short for usable cells, fall back to the scrollable boards.
            BoxWithConstraints(stageModifier.fillMaxSize()) {
                val optionalBadges = (if (sunkByMe.isNotEmpty()) 1 else 0) +
                    (if (sunkLost.isNotEmpty()) 1 else 0)
                // Two fleet badges (plus any sunk badges) at ~40dp each,
                // plus the spacedBy gaps between the stacked items.
                val badgeAllowance = 40.dp * (2 + optionalBadges) +
                    Tokens.Space.s * (3 + optionalBadges)
                val gridSpace = (maxHeight - badgeAllowance).coerceAtLeast(0.dp)
                val targetGridSize = minOf(maxWidth, gridSpace * 0.62f)
                val ownGridSize = minOf(maxWidth, gridSpace * 0.38f)
                val fitsWithoutScroll = ownGridSize >= 150.dp
                val targetGridModifier = if (fitsWithoutScroll) {
                    Modifier.size(targetGridSize)
                } else {
                    Modifier.fillMaxWidth().aspectRatio(1f)
                }
                val ownGridModifier = if (fitsWithoutScroll) {
                    Modifier.size(ownGridSize)
                } else {
                    Modifier.fillMaxWidth().aspectRatio(1f)
                }
                // Wide landscape-ish slots: boards side by side (enemy
                // left, own right) instead of stacked — portrait-aspect
                // slots keep the stacked pair below.
                val sideBySide = wide600 && maxWidth > maxHeight * 0.9f
                val sideGridSize = if (sideBySide) {
                    minOf(maxWidth / 2 - Tokens.Space.s, maxHeight - badgeAllowance).coerceAtLeast(0.dp)
                } else {
                    0.dp
                }
                if (sideBySide) {
                    Row(
                        Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
                            BattleshipBadge(if (isVsAi) stringResource(R.string.battleship_caption_enemy_waters) else stringResource(R.string.battleship_caption_seat_waters, seatName(opponentSeat)))
                            OceanGrid(
                                descriptions = targetDescriptions,
                                colors = targetColors,
                                glyphs = targetGlyphs,
                                interactive = firing && humanActionTurn && !snapshot.aiToMove,
                                settleCells = myLastShotCell?.let { setOf(it) } ?: emptySet(),
                                legalCell = canFire,
                                onIllegalTap = { tactile.reject() },
                                onCellTap = { cell -> vm.play(cell) },
                                modifier = Modifier.size(sideGridSize),
                            )
                            if (sunkByMe.isNotEmpty()) {
                                val sunkNames = mutableListOf<String>()
                                for (sunkShip in sunkByMe) {
                                    sunkNames.add(shipName(sunkShip))
                                }
                                BattleshipBadge(
                                    if (isVsAi) {
                                        stringResource(R.string.battleship_caption_sunk_by_you, sunkNames.joinToString(", "))
                                    } else {
                                        stringResource(R.string.battleship_caption_sunk_by_seat, seatName(mySeat), sunkNames.joinToString(", "))
                                    },
                                )
                            }
                        }
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
                            BattleshipBadge(if (isVsAi) stringResource(R.string.battleship_caption_your_fleet) else stringResource(R.string.battleship_caption_seat_fleet, seatName(mySeat)))
                            OceanGrid(
                                descriptions = ownDescriptions,
                                colors = ownColors,
                                glyphs = ownGlyphs,
                                interactive = false,
                                settleCells = opponentLastShotCell?.let { setOf(it) } ?: emptySet(),
                                onCellTap = {},
                                modifier = Modifier.size(sideGridSize),
                            )
                            if (sunkLost.isNotEmpty()) {
                                val lostNames = mutableListOf<String>()
                                for (lostShip in sunkLost) {
                                    lostNames.add(shipName(lostShip))
                                }
                                BattleshipBadge(stringResource(R.string.battleship_caption_lost, lostNames.joinToString(", ")))
                            }
                        }
                    }
                } else {
                    Column(
                        if (fitsWithoutScroll) {
                            Modifier.fillMaxSize()
                        } else {
                            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                        },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = if (fitsWithoutScroll) {
                            Arrangement.spacedBy(Tokens.Space.s, Alignment.CenterVertically)
                        } else {
                            Arrangement.spacedBy(Tokens.Space.s)
                        },
                    ) {
                        BattleshipBadge(if (isVsAi) stringResource(R.string.battleship_caption_enemy_waters) else stringResource(R.string.battleship_caption_seat_waters, seatName(opponentSeat)))
                        OceanGrid(
                            descriptions = targetDescriptions,
                            colors = targetColors,
                            glyphs = targetGlyphs,
                            interactive = firing && humanActionTurn && !snapshot.aiToMove,
                            settleCells = myLastShotCell?.let { setOf(it) } ?: emptySet(),
                            legalCell = canFire,
                            onIllegalTap = { tactile.reject() },
                            onCellTap = { cell -> vm.play(cell) },
                            modifier = targetGridModifier,
                        )
                        if (sunkByMe.isNotEmpty()) {
                            val sunkNames = mutableListOf<String>()
                            for (sunkShip in sunkByMe) {
                                sunkNames.add(shipName(sunkShip))
                            }
                            BattleshipBadge(
                                if (isVsAi) {
                                    stringResource(R.string.battleship_caption_sunk_by_you, sunkNames.joinToString(", "))
                                } else {
                                    stringResource(R.string.battleship_caption_sunk_by_seat, seatName(mySeat), sunkNames.joinToString(", "))
                                },
                            )
                        }
                        BattleshipBadge(if (isVsAi) stringResource(R.string.battleship_caption_your_fleet) else stringResource(R.string.battleship_caption_seat_fleet, seatName(mySeat)))
                        OceanGrid(
                            descriptions = ownDescriptions,
                            colors = ownColors,
                            glyphs = ownGlyphs,
                            interactive = false,
                            settleCells = opponentLastShotCell?.let { setOf(it) } ?: emptySet(),
                            onCellTap = {},
                            modifier = ownGridModifier,
                        )
                        if (sunkLost.isNotEmpty()) {
                            val lostNames = mutableListOf<String>()
                            for (lostShip in sunkLost) {
                                lostNames.add(shipName(lostShip))
                            }
                            BattleshipBadge(stringResource(R.string.battleship_caption_lost, lostNames.joinToString(", ")))
                        }
                    }
                }
            }
        }
    }
    val dock: @Composable () -> Unit = {
        ActionDock(snapshot.canUndo, snapshot.moveCount > 0u, vm::undo, vm::restart, onNewSetup)
    }
    // One device, both fleets in the core: the cover screen is the veil (§C8).
    val localNote: @Composable () -> Unit = {
        if (isLocalHumanGame && !over) {
            Text(
                stringResource(R.string.battleship_hint_pass_play),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    val reduceMotion = LocalReduceMotion.current
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                GameTopBar(
                    localizedGameName(setup.gameId, setup.gameName),
                    battleshipCaption(setup),
                    onClose,
                    vm::restart,
                    onNewSetup,
                    showActions = false,
                    actions = { if (wide600 || shortLandscapeConfig) dock() },
                )
                BoxWithConstraints(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .windowInsetsPadding(
                            WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
                        )
                        .padding(horizontal = Tokens.Space.s, vertical = Tokens.Space.s),
                ) {
                    val wide = maxWidth >= 600.dp || maxHeight < 520.dp
                    val wideRow = maxWidth >= 600.dp || (maxHeight < 500.dp && maxWidth > maxHeight)
                    val shortWideRow = maxHeight < 500.dp
                    if (!wide) {
                        // Phones (portrait): plaques, status, boards, dock.
                        Column(
                            Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                        ) {
                            Plaques(snapshot, setup, scores, stacked = false)
                            localNote()
                            Box(
                                Modifier.weight(1f).fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                stage(Modifier.fillMaxSize())
                            }
                            if (!wide600) dock()
                        }
                    } else if (wideRow) {
                        // Wide / short-landscape layout (H75 revision of
                        // H58, per owner): score plaques share a slim
                        // full-width top row directly under the top bar
                        // with the single status/last-shot pill (the
                        // retained wide600 band pattern — that pill is
                        // the "Place your fleet" / last-shot text for
                        // the column below, composed once so assistive
                        // tech never hears it twice). Below the band, a
                        // flexible board column sits left and a narrow
                        // 264dp column right: while placing it carries
                        // the ship controls, while firing the smaller
                        // own-fleet board. Boards are sized from the
                        // below-band constraints actually available, so
                        // nothing scrolls: the left board is square at
                        // min(leftColumnWidth, belowHeight - badge
                        // allowance) in both phases — the enemy board
                        // when firing occupies the same geometry and
                        // position as the placement board — and the own
                        // board when firing takes the exact height left
                        // in the right column, capped by its width.
                        // Short slots (<500dp) keep the compact
                        // single-row chip strip and drop the local-note
                        // hint. Covered (pass-and-play) keeps the left
                        // slot for the cover, exactly as in portrait;
                        // only the public plaques/status band above it
                        // is composed, no boards.
                        val rightColumnWidth = 264.dp
                        val dockInSideColumn = !wide600 && !shortLandscapeConfig
                        Column(
                            Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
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
                            BoxWithConstraints(
                                Modifier.fillMaxWidth().weight(1f),
                            ) {
                                val leftColumnWidth = maxWidth - rightColumnWidth - Tokens.Space.l
                                if (covered) {
                                    Row(
                                        Modifier.fillMaxSize(),
                                        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.l),
                                    ) {
                                        Box(
                                            Modifier.weight(1f).fillMaxHeight(),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            PassDeviceCover(
                                                playerName = seatName(activeSeat),
                                                onReady = { revealedSeat = activeSeat },
                                            )
                                        }
                                        Column(
                                            Modifier.width(rightColumnWidth).fillMaxHeight(),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(Tokens.Space.s, Alignment.CenterVertically),
                                        ) {
                                            if (!shortWideRow) localNote()
                                            if (dockInSideColumn) dock()
                                        }
                                    }
                                } else if (placing) {
                                    val leftBoardSize = minOf(
                                        leftColumnWidth,
                                        maxHeight - 48.dp,
                                    ).coerceAtLeast(0.dp)
                                    Row(
                                        Modifier.fillMaxSize(),
                                        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.l),
                                    ) {
                                        Column(
                                            Modifier.weight(1f).fillMaxHeight(),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(Tokens.Space.s, Alignment.CenterVertically),
                                        ) {
                                            BattleshipBadge(stringResource(R.string.battleship_caption_your_fleet))
                                            OceanGrid(
                                                descriptions = ownDescriptions,
                                                colors = ownColors,
                                                glyphs = ownGlyphs,
                                                interactive = placingHuman,
                                                settleCells = settleShipCells,
                                                onCellTap = { cell ->
                                                    // Aiming is a local preview change (no VM move
                                                    // until Place, whose VaultButton ticks itself).
                                                    if (cell != anchor) tactile.select()
                                                    anchor = cell
                                                },
                                                modifier = Modifier.size(leftBoardSize),
                                            )
                                        }
                                        Column(
                                            Modifier.width(rightColumnWidth).fillMaxHeight(),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(Tokens.Space.s, Alignment.CenterVertically),
                                        ) {
                                            if (!shortWideRow) localNote()
                                            if (placingHuman) {
                                                PlacementControls(
                                                    placedShips = placedShips,
                                                    selectedShip = selectedShip,
                                                    onSelectShip = { ship -> selectedShip = ship },
                                                    vertical = vertical,
                                                    onToggleOrient = { vertical = !vertical },
                                                    canPlace = previewLegal,
                                                    onPlace = {
                                                        vm.play(placeCode(selectedShip, anchor, vertical))
                                                        anchor = -1
                                                    },
                                                    onRandom = { battleshipRandomFill(vm) },
                                                    wide = true,
                                                    wrapChips = !shortWideRow,
                                                )
                                            }
                                            if (dockInSideColumn) dock()
                                        }
                                    }
                                } else {
                                    val leftBoardSize = minOf(
                                        leftColumnWidth,
                                        maxHeight - 48.dp * (1 + if (sunkByMe.isNotEmpty()) 1 else 0),
                                    ).coerceAtLeast(0.dp)
                                    Row(
                                        Modifier.fillMaxSize(),
                                        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.l),
                                    ) {
                                        Column(
                                            Modifier.weight(1f).fillMaxHeight(),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(Tokens.Space.s, Alignment.CenterVertically),
                                        ) {
                                            BattleshipBadge(if (isVsAi) stringResource(R.string.battleship_caption_enemy_waters) else stringResource(R.string.battleship_caption_seat_waters, seatName(opponentSeat)))
                                            OceanGrid(
                                                descriptions = targetDescriptions,
                                                colors = targetColors,
                                                glyphs = targetGlyphs,
                                                interactive = firing && humanActionTurn && !snapshot.aiToMove,
                                                settleCells = myLastShotCell?.let { setOf(it) } ?: emptySet(),
                                                legalCell = canFire,
                                                onIllegalTap = { tactile.reject() },
                                                onCellTap = { cell -> vm.play(cell) },
                                                modifier = Modifier.size(leftBoardSize),
                                            )
                                            if (sunkByMe.isNotEmpty()) {
                                                val sunkNames = mutableListOf<String>()
                                                for (sunkShip in sunkByMe) {
                                                    sunkNames.add(shipName(sunkShip))
                                                }
                                                BattleshipBadge(
                                                    if (isVsAi) {
                                                        stringResource(R.string.battleship_caption_sunk_by_you, sunkNames.joinToString(", "))
                                                    } else {
                                                        stringResource(R.string.battleship_caption_sunk_by_seat, seatName(mySeat), sunkNames.joinToString(", "))
                                                    },
                                                )
                                            }
                                        }
                                        Column(
                                            Modifier.width(rightColumnWidth).fillMaxHeight(),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(Tokens.Space.s, Alignment.CenterVertically),
                                        ) {
                                            if (!shortWideRow) localNote()
                                            BattleshipBadge(if (isVsAi) stringResource(R.string.battleship_caption_your_fleet) else stringResource(R.string.battleship_caption_seat_fleet, seatName(mySeat)))
                                            Box(
                                                Modifier.weight(1f).fillMaxWidth(),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                BoxWithConstraints {
                                                    val ownBoardSize = minOf(maxWidth, maxHeight).coerceAtLeast(0.dp)
                                                    OceanGrid(
                                                        descriptions = ownDescriptions,
                                                        colors = ownColors,
                                                        glyphs = ownGlyphs,
                                                        interactive = false,
                                                        settleCells = opponentLastShotCell?.let { setOf(it) } ?: emptySet(),
                                                        onCellTap = {},
                                                        modifier = Modifier.size(ownBoardSize),
                                                    )
                                                }
                                            }
                                            if (sunkLost.isNotEmpty()) {
                                                val lostNames = mutableListOf<String>()
                                                for (lostShip in sunkLost) {
                                                    lostNames.add(shipName(lostShip))
                                                }
                                                BattleshipBadge(stringResource(R.string.battleship_caption_lost, lostNames.joinToString(", ")))
                                            }
                                            if (dockInSideColumn) dock()
                                        }
                                    }
                                }
                            }
                        }
                    } else if (!wide600) {
                        // Foldables / tablets / short windows: boards left,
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
                                stage(Modifier.fillMaxSize())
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
                                if (!shortLandscapeConfig) dock()
                            }
                        }
                    } else {
                        // Wide windows (>=600dp): dock in the top-bar pill,
                        // plaques/status on a slim top band, boards full width below.
                        Column(
                            Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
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
                                stage(Modifier.fillMaxSize())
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

/** One ship chip: selection pulse, placed/select semantics, reject buzz. */
@Composable
private fun BattleshipShipChip(
    ship: Int,
    placed: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val tactile = LocalTactileFeedback.current
    val reduceMotion = LocalReduceMotion.current
    // Pulse once when this chip becomes the selection
    // (Onitama card pattern); snap flat with Reduce Motion.
    val chipScale = remember { Animatable(1f) }
    var prevChipSelected by remember { mutableStateOf(selected) }
    LaunchedEffect(selected) {
        val was = prevChipSelected
        prevChipSelected = selected
        if (reduceMotion || !selected || was) {
            chipScale.snapTo(1f)
        } else {
            chipScale.snapTo(1.06f)
            chipScale.animateTo(1f, tween(Tokens.Motion.quickMs))
        }
    }
    val chipDesc = if (placed) {
        stringResource(R.string.battleship_a11y_ship_placed, shipName(ship), SHIP_LEN[ship - 1])
    } else if (selected) {
        stringResource(R.string.battleship_a11y_ship_select_selected, shipName(ship), SHIP_LEN[ship - 1])
    } else {
        stringResource(R.string.battleship_a11y_ship_select, shipName(ship), SHIP_LEN[ship - 1])
    }
    Surface(
        modifier = Modifier
            .widthIn(min = 112.dp)
            .heightIn(min = 48.dp)
            .graphicsLayer {
                scaleX = chipScale.value
                scaleY = chipScale.value
            }
            .semantics {
                contentDescription = chipDesc
            }
            .clip(RoundedCornerShape(18.dp))
            .then(
                when {
                    !placed -> Modifier.clickable(role = Role.Button, onClick = {
                        // Chip (de)selection is screen-local
                        // state with no VM move behind it.
                        tactile.select()
                        onClick()
                    })

                    // A placed chip cannot be picked again:
                    // tapping it buzzes Reject.
                    else -> Modifier.pointerInput(ship) {
                        detectTapGestures { tactile.reject() }
                    }
                },
            ),
        shape = RoundedCornerShape(18.dp),
        color = Color.White,
        border = BorderStroke(
            if (selected) 3.dp else 1.dp,
            if (selected) MaterialTheme.colorScheme.primary else Color(0xFFD8D8D8),
        ),
        shadowElevation = 2.dp,
    ) {
        Box(
            Modifier.fillMaxWidth().padding(horizontal = Tokens.Space.s, vertical = Tokens.Space.m),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (placed) stringResource(R.string.battleship_caption_ship_placed, shipName(ship)) else stringResource(R.string.battleship_caption_ship_length, shipName(ship), SHIP_LEN[ship - 1]),
                color = if (placed) Color(0xFF6B6B6B) else GlyphDark,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                maxLines = 1,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Ship chips plus Orient / Place / Random controls for the placement phase. */
@Composable
private fun PlacementControls(
    placedShips: Set<Int>,
    selectedShip: Int,
    onSelectShip: (Int) -> Unit,
    vertical: Boolean,
    onToggleOrient: () -> Unit,
    canPlace: Boolean,
    onPlace: () -> Unit,
    onRandom: () -> Unit,
    wide: Boolean = false,
    wrapChips: Boolean = false,
) {
    Column(
        modifier = if (wide) Modifier.fillMaxWidth() else Modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
    ) {
        if (wrapChips) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
            ) {
                (1..5).chunked(2).forEach { rowShips ->
                    Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
                        rowShips.forEach { ship ->
                            BattleshipShipChip(
                                ship = ship,
                                placed = ship in placedShips,
                                selected = ship == selectedShip && ship !in placedShips,
                                onClick = { onSelectShip(ship) },
                            )
                        }
                    }
                }
            }
        } else {
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s),
        ) {
            (1..5).forEach { ship ->
                BattleshipShipChip(
                    ship = ship,
                    placed = ship in placedShips,
                    selected = ship == selectedShip && ship !in placedShips,
                    onClick = { onSelectShip(ship) },
                )
            }
        }
        }
        if (wide) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    VaultTonalButton(onClick = onToggleOrient) {
                        Text(stringResource(if (vertical) R.string.battleship_action_vertical else R.string.battleship_action_horizontal))
                    }
                    VaultTextButton(onClick = onRandom) {
                        Text(stringResource(R.string.battleship_action_random))
                    }
                }
                VaultButton(
                    onClick = onPlace,
                    enabled = canPlace,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.battleship_action_place))
                }
            }
        } else {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            VaultTonalButton(onClick = onToggleOrient) {
                Text(stringResource(if (vertical) R.string.battleship_action_vertical else R.string.battleship_action_horizontal))
            }
            VaultButton(onClick = onPlace, enabled = canPlace) {
                Text(stringResource(R.string.battleship_action_place))
            }
            VaultTextButton(onClick = onRandom) {
                Text(stringResource(R.string.battleship_action_random))
            }
        }
        }
    }
}

/** One 10×10 ocean board: uniform cells, per-cell colours, glyphs and labels. */
@Composable
private fun OceanGrid(
    descriptions: List<String>,
    colors: List<Color>,
    glyphs: List<String>,
    interactive: Boolean,
    settleCells: Set<Int> = emptySet(),
    legalCell: (Int) -> Boolean = { true },
    onIllegalTap: ((Int) -> Unit)? = null,
    onCellTap: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    // One bounded pop for the cells that just changed (a landed shot or
    // a placed ship); snap with Reduce Motion. Cells outside the set
    // are never scaled.
    val reduceMotion = LocalReduceMotion.current
    val cellPop = remember { Animatable(1f) }
    var prevSettleCells by remember { mutableStateOf(settleCells) }
    LaunchedEffect(settleCells) {
        val was = prevSettleCells
        prevSettleCells = settleCells
        if (settleCells.isNotEmpty() && was != settleCells && !reduceMotion) {
            cellPop.snapTo(0.7f)
            cellPop.animateTo(1f, VaultMotion.piece())
        } else {
            cellPop.snapTo(1f)
        }
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = DeepSea,
        border = BorderStroke(1.dp, DeepSeaEdge),
        shadowElevation = 3.dp,
    ) {
        Column(Modifier.fillMaxSize().padding(4.dp)) {
            for (row in 0..9) {
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    for (col in 0..9) {
                        val cell = row * 10 + col
                        val bg = colors.getOrElse(cell) { WaterCell }
                        val glyph = glyphs.getOrElse(cell) { "" }
                        Box(
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .padding(1.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(bg)
                                .border(
                                    0.5.dp,
                                    Color.White.copy(alpha = 0.35f),
                                    RoundedCornerShape(3.dp),
                                )
                                .semantics {
                                    contentDescription = descriptions.getOrElse(cell) { coordLabel(cell) }
                                }
                                .then(
                                    if (cell in settleCells) {
                                        Modifier.graphicsLayer {
                                            scaleX = cellPop.value
                                            scaleY = cellPop.value
                                        }
                                    } else {
                                        Modifier
                                    },
                                )
                                .then(
                                    when {
                                        interactive && legalCell(cell) ->
                                            Modifier.clickable(role = Role.Button, onClick = { onCellTap(cell) })

                                        // e.g. firing on an already-shot
                                        // cell: illegal attempt buzzes.
                                        interactive && onIllegalTap != null ->
                                            Modifier.pointerInput(cell) {
                                                detectTapGestures { onIllegalTap?.invoke(cell) }
                                            }

                                        else -> Modifier
                                    },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (glyph.isNotEmpty()) {
                                Text(
                                    glyph,
                                    color = if (bg == ShipCell || bg == HitCell || bg == PreviewBadCell) {
                                        GlyphLight
                                    } else {
                                        GlyphDark
                                    },
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A white pill badge over the sea showing whose waters these are. */
@Composable
private fun BattleshipBadge(text: String) {
    // Pop-settle when the badge text changes (a ship sunk/fleet lost);
    // snap with Reduce Motion. Static badges never retrigger.
    val reduceMotion = LocalReduceMotion.current
    val badgePop = remember { Animatable(1f) }
    var prevText by remember { mutableStateOf(text) }
    LaunchedEffect(text) {
        val was = prevText
        prevText = text
        if (was != text && !reduceMotion) {
            badgePop.snapTo(0.85f)
            badgePop.animateTo(1f, VaultMotion.piece())
        } else {
            badgePop.snapTo(1f)
        }
    }
    Surface(
        modifier = Modifier.graphicsLayer {
            scaleX = badgePop.value
            scaleY = badgePop.value
        },
        shape = RoundedCornerShape(8.dp),
        color = Color.White.copy(alpha = 0.94f),
        shadowElevation = 2.dp,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = GlyphDark,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

/** The status line in a pill, announced politely to assistive tech. */
@Composable
private fun BattleshipStatus(status: String) {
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

private fun ownCellColor(fleetCell: Int, incomingShot: Int, inPreview: Boolean, previewLegal: Boolean): Color = when {
    inPreview -> if (previewLegal) PreviewOkCell else PreviewBadCell
    (fleetCell and HIT_FLAG) != 0 -> HitCell
    (fleetCell and HIT_FLAG.inv()) != 0 -> ShipCell
    incomingShot == SHOT_MISS -> MissWaterCell
    else -> WaterCell
}

private fun ownCellGlyph(fleetCell: Int, incomingShot: Int, inPreview: Boolean, isAnchor: Boolean): String = when {
    (fleetCell and HIT_FLAG) != 0 -> "✕"
    (fleetCell and HIT_FLAG.inv()) != 0 -> "■"
    isAnchor && inPreview -> "◎"
    inPreview -> "•"
    incomingShot == SHOT_MISS -> "○"
    else -> ""
}

/**
 * Target-board colour. While playing ([revealed] false) only [myShot] is
 * consulted — the masked opponent fleet byte is deliberately never read.
 */
private fun targetCellColor(myShot: Int, fleetCell: Int, revealed: Boolean, canFire: Boolean): Color = when {
    revealed && (fleetCell and HIT_FLAG) != 0 -> HitCell
    revealed && (fleetCell and HIT_FLAG.inv()) != 0 -> ShipCell
    myShot == SHOT_HIT -> HitCell
    myShot == SHOT_MISS -> MissWaterCell
    canFire -> WaterReadyCell
    else -> WaterCell
}

private fun targetCellGlyph(myShot: Int, fleetCell: Int, revealed: Boolean): String = when {
    revealed && (fleetCell and HIT_FLAG) != 0 -> "✕"
    revealed && (fleetCell and HIT_FLAG.inv()) != 0 -> "■"
    myShot == SHOT_HIT -> "✕"
    myShot == SHOT_MISS -> "○"
    else -> ""
}

@Composable
private fun shipName(ship: Int): String = stringResource(
    when (ship.coerceIn(1, 5)) {
        1 -> R.string.battleship_ship_carrier
        2 -> R.string.battleship_ship_battleship
        3 -> R.string.battleship_ship_cruiser
        4 -> R.string.battleship_ship_submarine
        else -> R.string.battleship_ship_destroyer
    },
)

/** Chess-style coordinate for a cell: column letter A–J, row 1–10 ("B4"). */
private fun coordLabel(cell: Int): String {
    if (cell !in 0..99) return "?"
    val col = ('A' + cell % 10)
    return "$col${cell / 10 + 1}"
}

/** `1000 + (ship - 1) * 200 + anchor * 2 + vertical` — the FFI place code. */
private fun placeCode(ship: Int, anchor: Int, vertical: Boolean): Int = MOVE_PLACE_BASE + (ship - 1) * 200 + anchor * 2 + if (vertical) 1 else 0

/**
 * Cells a preview would occupy, for highlighting only (legality is decided
 * by the core codes). An out-of-bounds run highlights just the anchor.
 */
private fun placementCells(ship: Int, anchor: Int, vertical: Boolean): List<Int> {
    if (anchor !in 0..99 || ship !in 1..5) return emptyList()
    val len = SHIP_LEN[ship - 1]
    val row = anchor / 10
    val col = anchor % 10
    val fits = if (vertical) row + len <= 10 else col + len <= 10
    if (!fits) return listOf(anchor)
    return (0 until len).map { i -> if (vertical) (row + i) * 10 + col else row * 10 + (col + i) }
}

/** The ship a place code belongs to (1–5), or null for non-place codes. */
private fun decodePlaceShip(code: Int): Int? = if (code in MOVE_PLACE_BASE..1999) (code - MOVE_PLACE_BASE) / 200 + 1 else null

/**
 * Fill every unplaced ship at a random legal spot, largest first. Reads the
 * live snapshot before each play (the VM publishes synchronously), so each
 * ship is placed against the up-to-date fleet. Stops per-ship if no legal
 * spot remains (undo can take a ship back).
 */
private fun battleshipRandomFill(vm: TurnGameViewModel) {
    val largestFirst = (1..5).sortedByDescending { SHIP_LEN[it - 1] }
    for (ship in largestFirst) {
        val moves = vm.snapshot.value.legalMoves.filter { decodePlaceShip(it.toInt()) == ship }
        if (moves.isEmpty()) continue
        vm.play(moves.random(Random).toInt())
    }
}

/** Board bytes as ints 0–99-indexed, zero-padded/truncated to the 100 cells. */
private fun ByteArray.ints100(): List<Int> = List(100) { cell -> getOrElse(cell) { 0 }.toInt() and 0xFF }

@Composable
private fun battleshipCaption(setup: GameSetup): String = when (setup.mode) {
    PlayMode.VS_AI -> stringResource(R.string.common_caption_vs_ai, battleshipDifficultyLabel(setup.difficulty))
    PlayMode.ONLINE -> stringResource(R.string.common_caption_online_two_players)
    PlayMode.SOLO -> stringResource(R.string.mode_solo)
    else -> stringResource(R.string.common_caption_offline_pass_and_play)
}

@Composable
private fun battleshipDifficultyLabel(difficulty: Difficulty): String = when (difficulty) {
    Difficulty.EASY -> stringResource(R.string.difficulty_easy)
    Difficulty.MEDIUM -> stringResource(R.string.difficulty_medium)
    Difficulty.HARD -> stringResource(R.string.difficulty_hard)
}
