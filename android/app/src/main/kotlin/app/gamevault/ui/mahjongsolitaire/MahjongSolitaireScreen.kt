package app.gamevault.ui.mahjongsolitaire

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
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
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.PlayerResult
import app.gamevault.feedback.Feedback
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
import app.gamevault.ui.components.VaultTonalButton
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme
import kotlinx.coroutines.delay

/** Felt-green table surface (Klondike precedent) and ivory tile faces. */
private val FeltGreen = Color(0xFF1E6B4A)
private val FeltDarkText = Color(0xFF173F2C)
private val TileIvory = Color(0xFFFFFFFF)
private val TileIvoryDim = Color(0xFFD9D5C9)

/** Layout names by index, mirroring the core's layout tables. */
private val LayoutNameRes = listOf(
    R.string.mahjongsolitaire_layout_turtle,
    R.string.mahjongsolitaire_layout_fortress,
    R.string.mahjongsolitaire_layout_temple,
)

/** Suited glyphs by suit: dots, bamboo, characters (shape glyphs, not
 * Unicode mahjong tiles — the face byte alone drives the rendering). */
private val SuitGlyphs = listOf("●", "▮", "萬")
private val WindGlyphs = listOf("E", "S", "W", "N")
private val DragonGlyphs = listOf("◆", "▲", "□")

/**
 * Mahjong Solitaire screen: a felt table with the stacked layout.
 *
 * The board view carries positions in half-tile units (`xs`/`ys`),
 * layer (`zs`), `faces`, the `removed` mask, core-computed `free`
 * flags and the `selected` tile (−1 = none), so this screen never
 * reimplements the geometry: free tiles are bright and tappable,
 * blocked tiles are dimmed, and only ids in the snapshot's legal
 * moves accept taps (select a free tile, then tap its matching free
 * mate — or tap the selection again to deselect).
 *
 * Tiles draw back-to-front (layer, then row) with each layer lifted,
 * so stacks read as piles. A Hint button highlights one free
 * matching pair derived from `free` + `faces` (the pairing solution
 * itself never leaves the core).
 */
@Composable
fun MahjongSolitaireScreen(vm: TurnGameViewModel, feedback: Feedback, onClose: () -> Unit, onNewSetup: () -> Unit) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val scores by vm.scores.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    LaunchedEffect(vm) { vm.feedback.collect { feedback.play(it, view) } }

    val board = snapshot.board as? BoardView.MahjongSolitaire
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    val over = snapshot.result != null
    val canPlay = !over && !snapshot.aiToMove
    val legalMoves = remember(snapshot.legalMoves) { snapshot.legalMoves.map { it.toInt() }.toSet() }

    val xs = board.xs.map { it.toInt() }
    val ys = board.ys.map { it.toInt() }
    val zs = board.zs.map { it.toInt() }
    val faces = board.faces.map { it.toInt() }
    val removed = board.removed
    val free = board.free
    val selectedId = board.selected.toInt()
    val tileCount = listOf(xs.size, ys.size, zs.size, faces.size, removed.size, free.size).minOrNull() ?: 0
    val pairsCleared = (0 until tileCount).count { removed[it] } / 2

    // Hint: one free matching pair, derived UI-side from the view's
    // free flags and faces. Cleared whenever the board revises.
    var hintIds by remember { mutableStateOf<List<Int>>(emptyList()) }
    LaunchedEffect(snapshot.revision) { hintIds = emptyList() }

    fun findHintPair(): List<Int> {
        val byFace = mutableMapOf<Int, Int>()
        for (id in 0 until tileCount) {
            if (removed.getOrElse(id) { true } || !free.getOrElse(id) { false }) continue
            val face = faces.getOrElse(id) { 0 }
            val prior = byFace[face]
            if (prior != null) return listOf(prior, id)
            byFace[face] = id
        }
        return emptyList()
    }

    val tactile = LocalTactileFeedback.current

    fun onTileTap(id: Int) {
        if (!canPlay) return
        if (id !in legalMoves) {
            // Tapping a buried/blocked tile is a screen-detected illegal
            // tap (tiles stay clickable so the buzz can fire).
            tactile.reject()
            return
        }
        hintIds = emptyList()
        vm.play(id)
    }

    val won = snapshot.result == PlayerResult.WON
    val status = when {
        over && won -> stringResource(R.string.mahjongsolitaire_status_board_cleared)

        over -> stringResource(R.string.mahjongsolitaire_status_no_moves)

        selectedId >= 0 ->
            stringResource(R.string.mahjongsolitaire_tile_selected, faceName(faces.getOrElse(selectedId) { 0 }))

        hintIds.isNotEmpty() -> stringResource(R.string.mahjongsolitaire_status_hint_match)

        else -> stringResource(R.string.mahjongsolitaire_status_pairs_cleared, pairsCleared)
    }
    val layoutName = stringResource(LayoutNameRes.getOrElse(board.layout.toInt()) { R.string.mahjongsolitaire_layout_turtle })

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
            MahjongTable(
                tileCount = tileCount,
                xs = xs,
                ys = ys,
                zs = zs,
                faces = faces,
                removed = removed,
                free = free,
                selectedId = selectedId,
                hintIds = hintIds,
                legalMoves = legalMoves,
                canPlay = canPlay,
                onTileTap = { id -> onTileTap(id) },
                modifier = tableModifier,
            )
        }
    }
    val wide600 = LocalConfiguration.current.screenWidthDp >= 600
    val dock: @Composable () -> Unit = {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            VaultTonalButton(
                onClick = { hintIds = findHintPair() },
                enabled = canPlay && hintIds.isEmpty(),
            ) {
                Text(stringResource(R.string.mahjongsolitaire_hint_button))
            }
            ActionDock(snapshot.canUndo, snapshot.moveCount > 0u, vm::undo, vm::restart, onNewSetup)
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                GameTopBar(
                    localizedGameName(setup.gameId, setup.gameName),
                    stringResource(R.string.mahjongsolitaire_caption_layout, layoutName),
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
                            MahjongStatus(status)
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
                                MahjongStatus(status)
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
                                MahjongStatus(status)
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

            if (showResult && won && !reduceMotion) {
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

/** The felt table with the stacked layout, back tiles first. */
@Composable
private fun MahjongTable(
    tileCount: Int,
    xs: List<Int>,
    ys: List<Int>,
    zs: List<Int>,
    faces: List<Int>,
    removed: List<Boolean>,
    free: List<Boolean>,
    selectedId: Int,
    hintIds: List<Int>,
    legalMoves: Set<Int>,
    canPlay: Boolean,
    onTileTap: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(28.dp),
        color = FeltGreen,
        border = BorderStroke(1.dp, FeltDarkText.copy(alpha = 0.45f)),
        shadowElevation = 4.dp,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(Tokens.Space.m)) {
            if (tileCount <= 0) return@BoxWithConstraints
            // Actual layout bounds in half-tile units, tile footprint (2)
            // included, over every tile (removed tiles included, so the
            // board does not drift as pairs clear). Layouts do not all
            // start at x = 0 (Fortress starts at x = 2), so centring the
            // nominal 0-based box left a phantom tile column on the left.
            val minX = (0 until tileCount).minOf { xs.getOrElse(it) { 0 } }
            val maxXEdge = (0 until tileCount).maxOf { xs.getOrElse(it) { 0 } + 2 }
            val minY = (0 until tileCount).minOf { ys.getOrElse(it) { 0 } }
            val maxZ = (0 until tileCount).maxOf { zs.getOrElse(it) { 0 } }
            val contentCols = ((maxXEdge - minX) / 2f).coerceAtLeast(1f)
            // Visual rows including the per-layer lift (0.22 tile heights
            // per layer): a tile's top in tile-height units is
            // (y - minY) / 2 - 0.22 * z. Sizing and padding from the
            // drawn extent centres the tiles, not a nominal box padded
            // by lift * maxZ (the base layer defines the extremes here).
            val minTop = (0 until tileCount).minOf { id ->
                (ys.getOrElse(id) { 0 } - minY) / 2f - 0.22f * zs.getOrElse(id) { 0 }
            }
            val maxBottom = (0 until tileCount).maxOf { id ->
                (ys.getOrElse(id) { 0 } - minY) / 2f - 0.22f * zs.getOrElse(id) { 0 } + 1f
            }
            val contentRows = (maxBottom - minTop).coerceAtLeast(1f)
            val tileW = minOf(
                maxWidth / contentCols,
                (maxHeight - maxZ.coerceAtLeast(0).dp * 6) / (contentRows * 1.35f),
            ).coerceIn(16.dp, 72.dp)
            val tileH = tileW * 1.35f
            val stepX = tileW / 2f
            val stepY = tileH / 2f
            val lift = tileH * 0.22f
            val boardW = tileW * contentCols
            val boardH = tileH * contentRows
            val padX = ((maxWidth - boardW) / 2f).coerceAtLeast(0.dp)
            val padY = ((maxHeight - boardH) / 2f).coerceAtLeast(0.dp)

            // Painter's order: lower layers and back rows first, so
            // upper/front tiles draw over the ones they cover.
            val drawOrder = (0 until tileCount)
                .filter { !removed.getOrElse(it) { true } }
                .sortedWith(
                    compareBy(
                        { zs.getOrElse(it) { 0 } },
                        { ys.getOrElse(it) { 0 } },
                        { xs.getOrElse(it) { 0 } },
                    ),
                )

            Box(Modifier.fillMaxSize()) {
                for (id in drawOrder) {
                    val x = xs.getOrElse(id) { 0 }
                    val y = ys.getOrElse(id) { 0 }
                    val z = zs.getOrElse(id) { 0 }
                    val face = faces.getOrElse(id) { 0 }
                    val isFree = free.getOrElse(id) { false }
                    val isSelected = id == selectedId
                    val isHint = id in hintIds
                    val tappable = canPlay && id in legalMoves
                    val description = faceName(face) +
                        (if (isSelected) stringResource(R.string.common_selected_suffix) else "") +
                        (if (isHint) stringResource(R.string.mahjongsolitaire_hint_suffix) else "") +
                        stringResource(
                            if (isFree) R.string.mahjongsolitaire_free_suffix else R.string.mahjongsolitaire_blocked_suffix,
                        )
                    MahjongTile(
                        face = face,
                        width = tileW,
                        height = tileH,
                        free = isFree,
                        selected = isSelected,
                        hint = isHint,
                        accent = accent,
                        muted = onSurfaceVariant,
                        description = description,
                        onClick = if (tappable) ({ onTileTap(id) }) else null,
                        modifier = Modifier.offset(
                            x = padX + stepX * (x - minX),
                            y = padY + stepY * (y - minY) - lift * z - tileH * minTop -
                                if (isSelected) 3.dp else 0.dp,
                        ),
                    )
                }
            }
        }
    }
}

/** One ivory tile: corner rank + big centre glyph, in suit colour. */
@Composable
private fun MahjongTile(
    face: Int,
    width: Dp,
    height: Dp,
    free: Boolean,
    selected: Boolean,
    hint: Boolean,
    accent: Color,
    muted: Color,
    description: String,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val glyphStyle = when {
        width >= 44.dp -> MaterialTheme.typography.headlineMedium
        width >= 34.dp -> MaterialTheme.typography.titleLarge
        width >= 26.dp -> MaterialTheme.typography.titleMedium
        else -> MaterialTheme.typography.labelLarge
    }
    val cornerStyle = MaterialTheme.typography.labelSmall
    val ink = faceColor(face).copy(alpha = if (free) 1f else 0.45f)
    val borderColor = when {
        selected -> accent
        hint -> Color(0xFFF2B418)
        free -> muted.copy(alpha = 0.5f)
        else -> Color.Transparent
    }
    // Highlight pulse: pop when this tile becomes the selection or a
    // hint target (seeded so a dealt/revealed board does not pop).
    val highlighted = selected || hint
    val reduceMotionNow = rememberUpdatedState(LocalReduceMotion.current)
    val tilePop = remember { Animatable(1f) }
    var prevHighlighted by remember { mutableStateOf(highlighted) }
    LaunchedEffect(highlighted) {
        val wasHighlighted = prevHighlighted
        prevHighlighted = highlighted
        if (!wasHighlighted && highlighted && !reduceMotionNow.value) {
            tilePop.snapTo(0.88f)
            tilePop.animateTo(1f, VaultMotion.piece())
        }
    }
    // Select lift: the chosen tile rises a touch while selected
    // (Reduce Motion keeps it flat at 1f).
    val lift by animateFloatAsState(
        targetValue = if (selected && !reduceMotionNow.value) 1f else 0f,
        animationSpec = tween(Tokens.Motion.quickMs),
        label = "mahjongTileLift",
    )
    val liftPx = with(LocalDensity.current) { (-4).dp.toPx() } * lift
    var tileModifier = modifier
        .size(width, height)
        .graphicsLayer {
            scaleX = tilePop.value
            scaleY = tilePop.value
            translationY = liftPx
        }
        .clearAndSetSemantics { contentDescription = description }
    if (onClick != null) {
        tileModifier = tileModifier.clickable(enabled = true, role = Role.Button, onClick = onClick)
    }
    Surface(
        modifier = tileModifier,
        shape = RoundedCornerShape((width * 0.16f).coerceAtLeast(4.dp)),
        color = if (free) TileIvory else TileIvoryDim,
        border = BorderStroke(if (selected || hint) 3.dp else 1.dp, borderColor),
        shadowElevation = if (selected) {
            6.dp
        } else if (free) {
            2.dp
        } else {
            0.dp
        },
    ) {
        Box(Modifier.fillMaxSize().padding(3.dp)) {
            val corner = faceCornerLabel(face)
            if (corner.isNotEmpty()) {
                Text(
                    corner,
                    color = ink,
                    style = cornerStyle,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.TopStart),
                )
            }
            Text(
                faceGlyph(face),
                color = ink,
                style = glyphStyle,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.Center),
            )
        }
    }
}

/** The status line in a pill, announced politely to assistive tech. */
@Composable
private fun MahjongStatus(status: String) {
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

// ---------------------------------------------------------------------
// Face decoding — mirrors the core's face-byte table exactly:
// 0–8 dots (ranks 1–9), 9–17 bamboo, 18–26 characters, 27–30 winds
// (E/S/W/N), 31–33 dragons (red/green/white), 34 flowers, 35 seasons.
// ---------------------------------------------------------------------

/** Centre glyph for a face byte (shape glyphs, never mahjong Unicode). */
private fun faceGlyph(face: Int): String = when (face) {
    in 0..8 -> SuitGlyphs[0]
    in 9..17 -> SuitGlyphs[1]
    in 18..26 -> SuitGlyphs[2]
    in 27..30 -> WindGlyphs[(face - 27).coerceIn(0, 3)]
    in 31..33 -> DragonGlyphs[(face - 31).coerceIn(0, 2)]
    34 -> "✿"
    35 -> "❅"
    else -> "?"
}

/** Small corner label: the rank digit for suited faces, else empty. */
private fun faceCornerLabel(face: Int): String = when (face) {
    in 0..26 -> (face % 9 + 1).toString()
    else -> ""
}

/** Ink colour per suit (dragons keep their classic colours). */
private fun faceColor(face: Int): Color = when (face) {
    in 0..8 -> Color(0xFF1565C0)
    in 9..17 -> Color(0xFF2E7D32)
    in 18..26 -> Color(0xFFB71C1C)
    in 27..30 -> Color(0xFF37474F)
    31 -> Color(0xFFC62828)
    32 -> Color(0xFF2E7D32)
    33 -> Color(0xFF263238)
    34 -> Color(0xFFAD1457)
    35 -> Color(0xFF00838F)
    else -> Color(0xFF212124)
}

/** A face byte as a noun phrase, mirroring the core's `face_name`. */
@Composable
private fun faceName(face: Int): String = when (face) {
    in 0..8 -> stringResource(R.string.mahjongsolitaire_face_dot, face + 1)
    in 9..17 -> stringResource(R.string.mahjongsolitaire_face_bamboo, face - 8)
    in 18..26 -> stringResource(R.string.mahjongsolitaire_face_character, face - 17)
    27 -> stringResource(R.string.mahjongsolitaire_face_east_wind)
    28 -> stringResource(R.string.mahjongsolitaire_face_south_wind)
    29 -> stringResource(R.string.mahjongsolitaire_face_west_wind)
    30 -> stringResource(R.string.mahjongsolitaire_face_north_wind)
    31 -> stringResource(R.string.mahjongsolitaire_face_red_dragon)
    32 -> stringResource(R.string.mahjongsolitaire_face_green_dragon)
    33 -> stringResource(R.string.mahjongsolitaire_face_white_dragon)
    34 -> stringResource(R.string.mahjongsolitaire_face_flower)
    35 -> stringResource(R.string.mahjongsolitaire_face_season)
    else -> stringResource(R.string.mahjongsolitaire_face_unknown)
}
