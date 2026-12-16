package app.gamevault.ui.tangram

import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.GameOutcome
import app.gamevault.feedback.Feedback
import app.gamevault.ui.TurnGameViewModel
import app.gamevault.ui.components.ActionDock
import app.gamevault.ui.components.GameBoardSurface
import app.gamevault.ui.components.GameTopBar
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.VaultButton
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.VaultTonalButton
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.delay
import app.gamevault.ui.components.ResultLine as SharedResultLine

/** Nudge direction codes, mirroring the core packing (action = 2 + dir). */
private const val DIR_UP = 0
private const val DIR_RIGHT = 1
private const val DIR_DOWN = 2
private const val DIR_LEFT = 3

private const val BOARD_WIDTH = 10
private const val BOARD_HEIGHT = 8
private const val PIECE_COUNT = 7

/** Generic-op move code for the selected piece (core packing, §11). */
private fun rotateCode(piece: Int) = piece * 8

private fun flipCode(piece: Int) = piece * 8 + 1

private fun nudgeCode(piece: Int, dir: Int) = piece * 8 + 2 + dir

private fun placeAtCode(piece: Int, cell: Int) = 100 + piece * 80 + cell

/** One tan's tray/board identity: display name, colour word, palette colour. */
private data class PieceStyle(@StringRes val nameRes: Int, @StringRes val colorNameRes: Int, val color: Color)

/** Fixed 7-colour palette (screen-local per spec). */
private val PieceStyles = listOf(
    PieceStyle(R.string.tangram_piece_large_triangle_a, R.string.common_color_red, Color(0xFFE85447)),
    PieceStyle(R.string.tangram_piece_large_triangle_b, R.string.common_color_orange, Color(0xFFF08A3C)),
    PieceStyle(R.string.tangram_piece_medium_triangle, R.string.common_color_yellow, Color(0xFFF2B418)),
    PieceStyle(R.string.tangram_piece_small_triangle_a, R.string.common_color_green, Color(0xFF43A047)),
    PieceStyle(R.string.tangram_piece_small_triangle_b, R.string.common_color_blue, Color(0xFF3E7CB1)),
    PieceStyle(R.string.tangram_piece_square, R.string.common_color_purple, Color(0xFF8E6BC8)),
    PieceStyle(R.string.tangram_piece_parallelogram, R.string.common_color_pink, Color(0xFFE86AA8)),
)

/** Screen-local copy of the core `PIECE_CELLS` offsets (see tangram.rs). */
private val PieceCells: List<List<Pair<Int, Int>>> = listOf(
    listOf(0 to 0, 1 to 0, 2 to 0, 3 to 0, 0 to 1, 1 to 1, 2 to 1, 0 to 2, 1 to 2, 0 to 3),
    listOf(0 to 0, 1 to 0, 2 to 0, 3 to 0, 0 to 1, 1 to 1, 2 to 1, 0 to 2, 1 to 2, 0 to 3),
    listOf(0 to 0, 1 to 0, 2 to 0, 0 to 1, 1 to 1, 0 to 2),
    listOf(0 to 0, 1 to 0, 0 to 1),
    listOf(0 to 0, 1 to 0, 0 to 1),
    listOf(0 to 0, 1 to 0, 0 to 1, 1 to 1),
    listOf(1 to 0, 2 to 0, 0 to 1, 1 to 1),
)

/**
 * The tray mini-shape transform, mirroring the core `cells_for`: flip
 * (`x -> -x`) first, then `rot` clockwise quarter-turns `(x, y) -> (-y, x)`,
 * normalised so the minimum x and y are 0.
 */
private fun transformedPieceCells(piece: Int, rot: Int, flip: Boolean): List<Pair<Int, Int>> {
    var cells = PieceCells.getOrElse(piece) { emptyList() }.map { (x, y) ->
        if (flip) -x to y else x to y
    }
    repeat((rot % 4 + 4) % 4) {
        cells = cells.map { (x, y) -> -y to x }
    }
    if (cells.isEmpty()) return cells
    val minX = cells.minOf { it.first }
    val minY = cells.minOf { it.second }
    return cells.map { (x, y) -> (x - minX) to (y - minY) }
}

/**
 * Tangram (one-seat turn game): fit the seven tans into the outlined
 * silhouette. Tap a tray piece (or a piece on the board) to select it,
 * tap an empty/target cell to place the selected tan there, and use
 * Rotate/Flip on the selection (hardware arrow keys still nudge it, and
 * tapping any empty cell repositions it there). All move codes are the
 * packed codes from the core (see [rotateCode] etc.).
 *
 * Pickup/settle feedback: selecting a tray piece lifts and scales it,
 * selecting a placed piece pulses its cells, and placing/rotating/
 * flipping/nudging pop-settles the moved cells. Reduce Motion snaps
 * every animation to its final state (scale 1f, no lift or shadow).
 */
@Composable
fun TangramScreen(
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

    val board = snapshot.board as? BoardView.Tangram
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    val boardWidth = board.width.toInt().takeIf { it > 0 } ?: BOARD_WIDTH
    val boardHeight = board.height.toInt().takeIf { it > 0 } ?: BOARD_HEIGHT
    val over = snapshot.result != null
    val legal = remember(snapshot.legalMoves) { snapshot.legalMoves.map { it.toInt() }.toSet() }
    val moves = board.moves.toInt()

    // Covered outline cells: in the target, covered, and not overlapped.
    var covered = 0
    var outlineCount = 0
    for (cell in 0 until BOARD_WIDTH * BOARD_HEIGHT) {
        val isTarget = board.target.getOrElse(cell) { false }
        if (isTarget) {
            outlineCount += 1
            if (board.owner.getOrElse(cell) { -1 }.toInt() >= 0 &&
                !board.overlap.getOrElse(cell) { false }
            ) {
                covered += 1
            }
        }
    }
    var selectedPiece by remember { mutableIntStateOf(0) }
    val selected = selectedPiece.coerceIn(0, PIECE_COUNT - 1)
    var placementRejected by remember(snapshot.revision) { mutableStateOf(false) }
    val statusText = if (placementRejected) {
        stringResource(R.string.tangram_status_no_fit)
    } else {
        stringResource(R.string.tangram_status_covered, covered, outlineCount.takeIf { it > 0 } ?: 40)
    }

    val send: (Int) -> Unit = { code -> if (!over) vm.play(code) }
    val rotate: () -> Unit = { send(rotateCode(selected)) }
    val flip: () -> Unit = { send(flipCode(selected)) }
    val nudge: (Int) -> Unit = { dir -> send(nudgeCode(selected, dir)) }

    // Input precedence (spec §11): tap tray piece selects; tap a play cell
    // with an owner selects that piece; tap an empty/target play cell
    // places the selected piece there. An illegal placement is rejected by
    // the VM's feedback and surfaced as a polite status hint here.
    val onCellTap: (Int) -> Unit = { cell ->
        if (!over) {
            val owner = board.owner.getOrElse(cell) { -1 }.toInt()
            if (owner >= 0) {
                selectedPiece = owner.coerceIn(0, PIECE_COUNT - 1)
                placementRejected = false
            } else {
                val code = placeAtCode(selected, cell)
                placementRejected = code !in legal
                vm.play(code)
            }
        }
    }

    // The result sheet rises a moment after the final placement lands.
    var showResult by remember { mutableStateOf(false) }
    LaunchedEffect(over, snapshot.revision) {
        if (over) {
            delay(Tokens.Motion.resultDelayMs.toLong())
            showResult = true
        } else {
            showResult = false
        }
    }

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    val statusPill: @Composable () -> Unit = {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusPill(statusText)
            StatusPill(pluralStringResource(R.plurals.tangram_moves, moves, moves), announce = false)
        }
    }
    val boardStage: @Composable (Modifier) -> Unit = { modifier ->
        TangramBoard(
            target = board.target,
            owner = board.owner,
            overlap = board.overlap,
            pieceX = board.pieceX,
            pieceY = board.pieceY,
            pieceRot = board.pieceRot.toList(),
            pieceFlip = board.pieceFlip,
            width = boardWidth,
            height = boardHeight,
            selectedPiece = selected,
            enabled = !over,
            onCell = onCellTap,
            modifier = modifier,
        )
    }
    val trayStrip: @Composable () -> Unit = {
        TrayStrip(
            pieceRot = board.pieceRot.map { it.toUByte() },
            pieceFlip = board.pieceFlip,
            pieceY = board.pieceY,
            selectedPiece = selected,
            enabled = !over,
            onSelect = { piece ->
                selectedPiece = piece
                placementRejected = false
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
    val controls: @Composable () -> Unit = {
        TangramControls(
            selectedPiece = selected,
            legal = legal,
            enabled = !over,
            onRotate = rotate,
            onFlip = flip,
            modifier = Modifier.fillMaxWidth(),
        )
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || over) {
                    false
                } else {
                    when {
                        event.isCtrlPressed && event.key == Key.Z -> {
                            vm.undo()
                            true
                        }

                        event.key == Key.DirectionUp -> {
                            nudge(DIR_UP)
                            true
                        }

                        event.key == Key.DirectionRight -> {
                            nudge(DIR_RIGHT)
                            true
                        }

                        event.key == Key.DirectionDown -> {
                            nudge(DIR_DOWN)
                            true
                        }

                        event.key == Key.DirectionLeft -> {
                            nudge(DIR_LEFT)
                            true
                        }

                        event.key == Key.R -> {
                            rotate()
                            true
                        }

                        event.key == Key.F -> {
                            flip()
                            true
                        }

                        else -> false
                    }
                }
            },
    ) {
        val wide600 = LocalConfiguration.current.screenWidthDp >= 600
        GameTopBar(
            title = localizedGameName(setup.gameId, setup.gameName),
            caption = stringResource(R.string.tangram_caption_solo, pluralStringResource(R.plurals.tangram_moves, moves, moves)),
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
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            if (maxHeight < 520.dp) {
                // Short windows (landscape phones, foldable half-open):
                // board left, status/tray/controls right.
                Row(
                    Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                        BoxWithConstraints(contentAlignment = Alignment.Center) {
                            val boardWidthDp = minOf(maxWidth, maxHeight * 1.25f)
                            boardStage(Modifier.width(boardWidthDp).aspectRatio(10f / 8f))
                        }
                    }
                    Column(
                        Modifier
                            .widthIn(max = 340.dp)
                            .fillMaxWidth()
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                    ) {
                        statusPill()
                        trayStrip()
                        controls()
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    statusPill()
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        BoxWithConstraints(contentAlignment = Alignment.Center) {
                            val boardWidthDp = minOf(maxWidth, maxHeight * 1.25f)
                            boardStage(Modifier.width(boardWidthDp).aspectRatio(10f / 8f))
                        }
                    }
                    trayStrip()
                    controls()
                    Spacer(Modifier.height(Tokens.Space.l))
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

    if (showResult) {
        ResultSheet(
            gameId = setup.gameId,
            status = when (snapshot.outcome) {
                is GameOutcome.Won -> ResultStatus.WON
                is GameOutcome.Lost -> ResultStatus.LOST
                GameOutcome.Draw -> ResultStatus.DRAW
                GameOutcome.Ongoing -> ResultStatus.GAME_OVER
            },
            line = resultLine ?: if (snapshot.outcome is GameOutcome.Won) {
                SharedResultLine.Record(R.string.result_picture_complete_moves, moves)
            } else {
                SharedResultLine.Record(R.string.result_game_complete_moves, moves)
            },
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

/** The "`$covered` of 40 outline cells covered" pill, announced politely. */
@Composable
private fun StatusPill(text: String, announce: Boolean = true) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large) {
        Text(
            text,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s)
                .then(if (announce) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier),
        )
    }
}

/** The 10×8 play grid: outline wells, piece cells, hatched overlaps. */
@Composable
private fun TangramBoard(
    target: List<Boolean>,
    owner: List<Byte>,
    overlap: List<Boolean>,
    pieceX: List<Byte>,
    pieceY: List<Byte>,
    pieceRot: List<Byte>,
    pieceFlip: List<Boolean>,
    width: Int,
    height: Int,
    selectedPiece: Int,
    enabled: Boolean,
    onCell: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    GameBoardSurface(modifier) {
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            repeat(height) { row ->
                Row(
                    Modifier.weight(1f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    repeat(width) { col ->
                        val cell = row * width + col
                        val cellOwner = owner.getOrElse(cell) { -1 }.toInt()
                        // Per-piece transform snapshot: any change to this
                        // piece's anchor/rotation/flip bumps its version, so
                        // its cells can pop-settle on rotate/flip/nudge/place.
                        val pieceVersion = if (cellOwner >= 0) {
                            val rot = pieceRot.getOrElse(cellOwner) { 0 }.toInt()
                            val px = pieceX.getOrElse(cellOwner) { 0 }.toInt()
                            val py = pieceY.getOrElse(cellOwner) { 0 }.toInt()
                            val flipBit = if (pieceFlip.getOrElse(cellOwner) { false }) 1 else 0
                            (((rot * 31 + px) * 31 + py) * 31 + flipBit)
                        } else {
                            0
                        }
                        TangramCell(
                            isTarget = target.getOrElse(cell) { false },
                            owner = cellOwner,
                            overlapped = overlap.getOrElse(cell) { false },
                            pieceVersion = pieceVersion,
                            row = row + 1,
                            col = col + 1,
                            isSelected = owner.getOrElse(cell) { -1 }.toInt() == selectedPiece &&
                                owner.getOrElse(cell) { -1 }.toInt() >= 0,
                            enabled = enabled,
                            onClick = { onCell(cell) },
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TangramCell(
    isTarget: Boolean,
    owner: Int,
    overlapped: Boolean,
    pieceVersion: Int,
    row: Int,
    col: Int,
    isSelected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val style = PieceStyles.getOrNull(owner)
    val background = when {
        style != null -> style.color
        isTarget -> scheme.secondaryContainer
        else -> scheme.surfaceContainerHighest
    }
    val description = stringResource(R.string.tangram_a11y_cell_position, row, col) +
        stringResource(if (isTarget) R.string.tangram_a11y_cell_outline_suffix else R.string.tangram_a11y_cell_empty_suffix) +
        (style?.let { stringResource(R.string.tangram_a11y_cell_piece_suffix, stringResource(it.colorNameRes), stringResource(it.nameRes)) } ?: "") +
        (if (overlapped) stringResource(R.string.tangram_a11y_cell_overlapping_suffix) else "")
    val cellState = stringResource(if (isSelected) R.string.tangram_a11y_selected_piece else R.string.common_a11y_not_selected)
    // One bounded scale animation per cell drives both cues: pickup pulse
    // on selection, pop-settle when this cell gains its piece (owner or
    // that piece's transform version changed). Settle wins when a placed
    // piece is also the selection. Reduce Motion snaps to 1f.
    val reduceMotion = LocalReduceMotion.current
    val reduceMotionNow = rememberUpdatedState(reduceMotion)
    val cellScale = remember { Animatable(1f) }
    var prevOwner by remember { mutableIntStateOf(owner) }
    var prevVersion by remember { mutableIntStateOf(pieceVersion) }
    var prevSelected by remember { mutableStateOf(isSelected) }
    LaunchedEffect(owner, pieceVersion, isSelected) {
        val wasOwner = prevOwner
        val wasVersion = prevVersion
        val wasSelected = prevSelected
        prevOwner = owner
        prevVersion = pieceVersion
        prevSelected = isSelected
        if (reduceMotionNow.value) {
            cellScale.snapTo(1f)
        } else if (owner >= 0 && (wasOwner != owner || wasVersion != pieceVersion)) {
            cellScale.snapTo(0.75f)
            cellScale.animateTo(1f, VaultMotion.piece())
        } else if (isSelected && !wasSelected) {
            cellScale.snapTo(1.07f)
            cellScale.animateTo(1f, tween(Tokens.Motion.quickMs))
        }
    }
    var cellModifier = modifier
        .clip(RoundedCornerShape(4.dp))
        .background(background)
    if (overlapped) {
        cellModifier = cellModifier.border(2.dp, scheme.error, RoundedCornerShape(4.dp))
    }
    if (isSelected) {
        cellModifier = cellModifier.border(2.dp, scheme.onSurface, RoundedCornerShape(4.dp))
    }
    if (!overlapped && !isSelected && style == null) {
        cellModifier = cellModifier.border(1.dp, scheme.outlineVariant, RoundedCornerShape(4.dp))
    }
    // Draw-only scale (brief neighbour overlap, no layout/hit-area change).
    cellModifier = cellModifier.graphicsLayer {
        scaleX = cellScale.value
        scaleY = cellScale.value
    }
    Box(
        cellModifier
            .semantics {
                contentDescription = description
                role = Role.Button
                if (style != null) {
                    stateDescription = cellState
                }
            }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        // Empty outline cells carry a dashed outline (shape, not colour alone).
        if (isTarget && owner < 0) {
            Canvas(Modifier.fillMaxSize()) {
                drawRect(
                    color = scheme.onSurfaceVariant,
                    topLeft = Offset(2f, 2f),
                    size = Size((size.width - 4f).coerceAtLeast(1f), (size.height - 4f).coerceAtLeast(1f)),
                    style = Stroke(
                        width = 2f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f),
                    ),
                )
            }
        }
        // Overlaps carry a diagonal hatch + the error ring above.
        if (overlapped) {
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val hatch = scheme.onSurface.copy(alpha = 0.55f)
                drawLine(hatch, Offset(0f, h * 0.5f), Offset(w * 0.5f, h), strokeWidth = 2f)
                drawLine(hatch, Offset(0f, h * 0.25f), Offset(w * 0.75f, h), strokeWidth = 2f)
                drawLine(hatch, Offset(0f, 0f), Offset(w, h), strokeWidth = 2f)
                drawLine(hatch, Offset(w * 0.25f, 0f), Offset(w, h * 0.75f), strokeWidth = 2f)
            }
        }
    }
}

/** The tray strip: every tan's mini-shape, tappable to select it. */
@Composable
private fun TrayStrip(
    pieceRot: List<UByte>,
    pieceFlip: List<Boolean>,
    pieceY: List<Byte>,
    selectedPiece: Int,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val reduceMotion = LocalReduceMotion.current
    val liftUnitPx = with(LocalDensity.current) { (-4).dp.toPx() }
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val gap = 4.dp
        val minItemWidth = 48.dp
        val itemWidth = maxOf(minItemWidth, (maxWidth - gap * (PIECE_COUNT - 1).toFloat()) / PIECE_COUNT.toFloat())
        val contentWidth = itemWidth * PIECE_COUNT.toFloat() + gap * (PIECE_COUNT - 1).toFloat()
        val scrollState = rememberScrollState()
        Row(
            modifier = if (contentWidth > maxWidth) {
                Modifier.fillMaxWidth().horizontalScroll(scrollState)
            } else {
                Modifier.fillMaxWidth()
            },
            horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
        ) {
            for (piece in 0 until PIECE_COUNT) {
                val style = PieceStyles.getOrElse(piece) { PieceStyles[0] }
                val rot = pieceRot.getOrElse(piece) { 0.toUByte() }.toInt()
                val flip = pieceFlip.getOrElse(piece) { false }
                val inTray = pieceY.getOrElse(piece) { 8 }.toInt() >= BOARD_HEIGHT
                val isSelected = piece == selectedPiece
                // Pickup cue: the selected tray piece scales/lifts/shadows
                // up; deselect (or Reduce Motion) returns it flat at 1f.
                val pickup by animateFloatAsState(
                    targetValue = if (isSelected && !reduceMotion) 1f else 0f,
                    animationSpec = tween(Tokens.Motion.quickMs),
                    label = "tangramTrayPickup",
                )
                val cells = transformedPieceCells(piece, rot, flip)
                val pieceName = stringResource(style.nameRes)
                val trayState = stringResource(
                    R.string.tangram_a11y_tray_state,
                    stringResource(if (isSelected) R.string.common_a11y_selected else R.string.common_a11y_not_selected),
                    stringResource(if (inTray) R.string.tangram_a11y_in_tray else R.string.tangram_a11y_on_board),
                )
                Box(
                    Modifier
                        .width(itemWidth)
                        .height(64.dp)
                        .shadow(8.dp * pickup, RoundedCornerShape(8.dp))
                        .graphicsLayer {
                            scaleX = 1f + 0.12f * pickup
                            scaleY = 1f + 0.12f * pickup
                            translationY = liftUnitPx * pickup
                        }
                        .clip(RoundedCornerShape(8.dp))
                        .background(scheme.surfaceContainerHigh)
                        .semantics {
                            contentDescription = pieceName
                            role = Role.Button
                            stateDescription = trayState
                        }
                        .clickable(enabled = enabled, role = Role.Button) { onSelect(piece) },
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.fillMaxSize().padding(6.dp)) {
                        if (cells.isNotEmpty()) {
                            val cellW = (cells.maxOf { it.first } + 1).toFloat()
                            val cellH = (cells.maxOf { it.second } + 1).toFloat()
                            val cellPx = minOf(size.width / cellW, size.height / cellH)
                            val originX = (size.width - cellPx * cellW) / 2f
                            val originY = (size.height - cellPx * cellH) / 2f
                            val inset = (cellPx * 0.08f).coerceAtMost(3f)
                            for ((cx, cy) in cells) {
                                drawRect(
                                    color = style.color.copy(alpha = if (inTray) 1f else 0.75f),
                                    topLeft = Offset(originX + cx * cellPx + inset, originY + cy * cellPx + inset),
                                    size = Size(
                                        (cellPx - inset * 2f).coerceAtLeast(1f),
                                        (cellPx - inset * 2f).coerceAtLeast(1f),
                                    ),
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
 * Compact centred Rotate/Flip row acting on the selection. The on-screen
 * nudge pad was removed: tapping any empty cell repositions the selected
 * piece there, and hardware arrow keys still nudge (see the screen's key
 * handler). The freed height goes to the weighted board slot.
 */
@Composable
private fun TangramControls(
    selectedPiece: Int,
    legal: Set<Int>,
    enabled: Boolean,
    onRotate: () -> Unit,
    onFlip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.widthIn(max = 360.dp),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s, Alignment.CenterHorizontally),
    ) {
        VaultButton(
            onClick = onRotate,
            enabled = enabled && rotateCode(selectedPiece) in legal,
            modifier = Modifier.weight(1f).heightIn(min = 56.dp),
        ) { Text(stringResource(R.string.tangram_rotate)) }
        VaultTonalButton(
            onClick = onFlip,
            enabled = enabled && flipCode(selectedPiece) in legal,
            modifier = Modifier.weight(1f).heightIn(min = 56.dp),
        ) { Text(stringResource(R.string.tangram_flip)) }
    }
}
