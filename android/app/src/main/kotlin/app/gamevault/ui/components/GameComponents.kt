package app.gamevault.ui.components
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.GameSnapshot
import app.gamevault.core.PlayerResult
import app.gamevault.core.RecordUpdate
import app.gamevault.core.StatEntry
import app.gamevault.ui.GameSetup
import app.gamevault.ui.components.VaultButton
import app.gamevault.ui.components.VaultIconButton
import app.gamevault.ui.components.VaultTextButton
import app.gamevault.ui.components.VaultTonalButton
import app.gamevault.ui.home.GameShelf
import app.gamevault.ui.stats.StatLabels
import app.gamevault.ui.stats.resolved
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme
import dev.oneuiproject.oneui.R as OneUiR
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Localised shelf name for [gameId], falling back to the catalog [fallback]. */
@Composable
fun localizedGameName(gameId: String, fallback: String): String = GameShelf.byId(gameId)?.let { stringResource(it.name) } ?: fallback

@Composable
fun RotateGlyph(color: Color) {
    Canvas(Modifier.size(24.dp)) {
        val strokeWidth = 2.dp.toPx()
        val radius = (minOf(size.width, size.height) - strokeWidth * 2) / 2f
        val center = Offset(size.width / 2f, size.height / 2f)
        drawArc(
            color = color,
            startAngle = -25f,
            sweepAngle = 325f,
            useCenter = false,
            topLeft = Offset(center.x - radius, center.y - radius),
            size = Size(radius * 2, radius * 2),
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
        )
        val endAngle = (-60.0 * PI / 180.0).toFloat()
        val endPoint = Offset(
            center.x + radius * cos(endAngle),
            center.y + radius * sin(endAngle),
        )
        val tangent = Offset(-sin(endAngle), cos(endAngle))
        val radial = Offset(cos(endAngle), sin(endAngle))
        val headLength = 7.dp.toPx()
        val headHalfWidth = 3.5.dp.toPx()
        val tip = endPoint + tangent * (headLength * 0.55f)
        val base = endPoint - tangent * (headLength * 0.45f)
        drawPath(
            Path().apply {
                moveTo(tip.x, tip.y)
                lineTo(base.x + radial.x * headHalfWidth, base.y + radial.y * headHalfWidth)
                lineTo(base.x - radial.x * headHalfWidth, base.y - radial.y * headHalfWidth)
                close()
            },
            color,
        )
    }
}

class GameDockRegistration internal constructor() {
    var visible by mutableStateOf(false)
        private set
    var canUndo by mutableStateOf(false)
        private set
    var canRestart by mutableStateOf(false)
        private set
    var onUndo: () -> Unit = {}
        private set
    var onRestart: () -> Unit = {}
        private set
    var onNewSetup: () -> Unit = {}
        private set
    private var owner: Any? = null

    fun register(
        owner: Any,
        canUndo: Boolean,
        canRestart: Boolean,
        onUndo: () -> Unit,
        onRestart: () -> Unit,
        onNewSetup: () -> Unit,
    ) {
        this.owner = owner
        this.canUndo = canUndo
        this.canRestart = canRestart
        this.onUndo = onUndo
        this.onRestart = onRestart
        this.onNewSetup = onNewSetup
        visible = true
    }

    fun unregister(owner: Any) {
        if (this.owner === owner) visible = false
    }
}

val LocalGameDockRegistration = staticCompositionLocalOf<GameDockRegistration?> { null }

@Composable
fun rememberGameDockRegistration(): GameDockRegistration = remember { GameDockRegistration() }

@Suppress("UNUSED_PARAMETER")
@Composable
fun GameTopBar(
    // Deprecated-ignored (S24 shared chrome): the top bar renders ONLY the
    // back button (left) and the actions pill (right), vertically centred
    // against each other — no game title on any game screen. Both text
    // parameters stay in the API so the ~55 existing call sites (and other
    // agents' in-flight screens) compile unchanged; drop them only once no
    // caller passes them.
    title: String,
    caption: String,
    onClose: () -> Unit,
    onRestart: () -> Unit,
    onNewSetup: () -> Unit,
    showActions: Boolean = true,
    actions: (@Composable RowScope.() -> Unit)? = null,
) {
    val dock = LocalGameDockRegistration.current
    // 16dp extra top padding parks the back/action pills fully below the
    // AppRoot top edge-fade zone (status-bar inset + 16dp): the 48dp pills
    // were centred 8dp into that fade and washed into the gradient (owner
    // WordHunch shot). Pill top now sits at status + 16 (this padding) + 8
    // (centring inside the 64dp bar) = fade bottom + 8dp of clear air.
    TopAppBar(
        modifier = Modifier.padding(top = 16.dp),
        title = {},
        navigationIcon = {
            // Same surface + shadow as the actions pill on the right, so the
            // bar's floating chrome reads as one consistent elevation.
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                shadowElevation = 6.dp,
            ) {
                VaultIconButton(onClick = onClose, tonal = false, contentDescription = stringResource(R.string.back)) {
                    Icon(
                        painterResource(id = OneUiR.drawable.ic_oui_back),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        },
        actions = {
            actions?.invoke(this)
            if (dock?.visible == true) {
                TopDockPill(dock.canUndo, dock.canRestart, dock.onUndo, dock.onRestart, dock.onNewSetup)
            } else if (actions == null && showActions) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    shadowElevation = 6.dp,
                ) {
                    Row {
                        VaultIconButton(onClick = onRestart, tonal = false, contentDescription = stringResource(R.string.restart)) {
                            Icon(
                                painterResource(OneUiR.drawable.ic_oui_restart),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        VaultIconButton(onClick = onNewSetup, tonal = false, contentDescription = stringResource(R.string.menu_new_setup)) {
                            Icon(
                                painterResource(R.drawable.ic_tune),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent),
    )
}

@Composable
fun ActionDock(
    canUndo: Boolean,
    canRestart: Boolean,
    onUndo: () -> Unit,
    onRestart: () -> Unit,
    onNewSetup: () -> Unit,
) {
    val gameId = LocalGameId.current
    val registration = LocalGameDockRegistration.current
    if (registration != null) {
        val owner = remember(gameId) { Any() }
        SideEffect {
            registration.register(owner, canUndo, canRestart, onUndo, onRestart, onNewSetup)
        }
        DisposableEffect(registration, owner) {
            onDispose { registration.unregister(owner) }
        }
        Spacer(Modifier.size(0.dp))
    } else {
        var showRules by remember(gameId) { mutableStateOf(false) }
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            shadowElevation = 6.dp,
        ) {
            Row {
                if (gameId != null && GameRules.forId(gameId) != null) {
                    VaultIconButton(onClick = { showRules = true }, tonal = false, contentDescription = stringResource(R.string.menu_how_to_play)) {
                        Icon(painterResource(id = OneUiR.drawable.ic_oui_info), contentDescription = null, tint = MaterialTheme.colorScheme.onSurface)
                    }
                }
                VaultIconButton(onClick = onUndo, enabled = canUndo, tonal = false, contentDescription = stringResource(R.string.undo)) {
                    Icon(painterResource(id = OneUiR.drawable.ic_oui_undo), contentDescription = null, tint = MaterialTheme.colorScheme.onSurface)
                }
                VaultIconButton(onClick = onRestart, enabled = canRestart, tonal = false, contentDescription = stringResource(R.string.restart)) {
                    Icon(painterResource(id = OneUiR.drawable.ic_oui_restart), contentDescription = null, tint = MaterialTheme.colorScheme.onSurface)
                }
                VaultIconButton(onClick = onNewSetup, tonal = false, contentDescription = stringResource(R.string.menu_new_setup)) {
                    Icon(painterResource(id = R.drawable.ic_tune), contentDescription = null, tint = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
        if (showRules && gameId != null) {
            RulesSheet(gameId) { showRules = false }
        }
    }
}

/**
 * Capsule pill surface for a top-bar control cluster, matching the
 * [ActionDock] container shape ([CircleShape]) used on phone portrait.
 */
@Composable
fun ControlPill(content: @Composable RowScope.() -> Unit) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shadowElevation = 6.dp,
    ) {
        Row(content = content)
    }
}

/**
 * The [ActionDock] contents rendered as a top-bar pill (same buttons,
 * same rules sheet), for wide windows where the dock moves into the
 * title-row band via [GameTopBar]'s actions override.
 */
@Composable
fun TopDockPill(
    canUndo: Boolean,
    canRestart: Boolean,
    onUndo: () -> Unit,
    onRestart: () -> Unit,
    onNewSetup: () -> Unit,
) {
    val gameId = LocalGameId.current
    var showRules by remember(gameId) { mutableStateOf(false) }
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shadowElevation = 6.dp,
    ) {
        Row {
            if (gameId != null && GameRules.forId(gameId) != null) {
                VaultIconButton(onClick = { showRules = true }, tonal = false, contentDescription = stringResource(R.string.menu_how_to_play)) {
                    Icon(painterResource(id = OneUiR.drawable.ic_oui_info), contentDescription = null, tint = MaterialTheme.colorScheme.onSurface)
                }
            }
            VaultIconButton(onClick = onUndo, enabled = canUndo, tonal = false, contentDescription = stringResource(R.string.undo)) {
                Icon(painterResource(id = OneUiR.drawable.ic_oui_undo), contentDescription = null, tint = MaterialTheme.colorScheme.onSurface)
            }
            VaultIconButton(onClick = onRestart, enabled = canRestart, tonal = false, contentDescription = stringResource(R.string.restart)) {
                Icon(painterResource(id = OneUiR.drawable.ic_oui_restart), contentDescription = null, tint = MaterialTheme.colorScheme.onSurface)
            }
            VaultIconButton(onClick = onNewSetup, tonal = false, contentDescription = stringResource(R.string.menu_new_setup)) {
                Icon(painterResource(id = R.drawable.ic_tune), contentDescription = null, tint = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
    if (showRules && gameId != null) {
        RulesSheet(gameId) { showRules = false }
    }
}

/**
 * Restart/New-setup pill for the top-bar actions slot, with any extra
 * leading buttons (info/pause) the screen consolidates there on wide
 * windows. Mirrors the default pill [GameTopBar] shows when
 * `showActions` is true.
 */
@Composable
fun TopBarControlPill(
    onRestart: () -> Unit,
    onNewSetup: () -> Unit,
    extra: @Composable RowScope.() -> Unit = {},
) {
    ControlPill {
        extra()
        VaultIconButton(onClick = onRestart, tonal = false, contentDescription = stringResource(R.string.restart)) {
            Icon(
                painterResource(OneUiR.drawable.ic_oui_restart),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
        VaultIconButton(onClick = onNewSetup, tonal = false, contentDescription = stringResource(R.string.menu_new_setup)) {
            Icon(
                painterResource(R.drawable.ic_tune),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

/**
 * The standard Pause/Resume control for top pills, docks and header
 * rows: a plain text button (primary-colour text, no fill), matching
 * the long-standing Sudoku/Minesweeper pause. [paused] switches both
 * the label (Pause/Resume) and the click target ([onPause]/[onResume]),
 * so every screen renders pause the same way instead of a bespoke
 * filled pill. The visible label is the accessibility label, as before.
 */
@Composable
fun TopBarPause(
    paused: Boolean,
    onPause: () -> Unit,
    onResume: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding,
    textStyle: TextStyle? = null,
) {
    VaultTextButton(
        onClick = if (paused) onResume else onPause,
        modifier = modifier,
        enabled = enabled,
        contentPadding = contentPadding,
    ) {
        val label = stringResource(if (paused) R.string.common_resume else R.string.common_pause)
        if (textStyle != null) {
            Text(label, style = textStyle, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        } else {
            Text(label, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun Plaques(
    snapshot: app.gamevault.core.GameSnapshot,
    setup: app.gamevault.ui.GameSetup,
    scores: List<Int>,
    stacked: Boolean = false,
) {
    val over = snapshot.result != null
    val content: @Composable (Int, Modifier) -> Unit = { seat, m ->
        val player = snapshot.seats.getOrNull(seat)
        val isAi = player?.controller is app.gamevault.core.Controller.Ai
        val active = !over && snapshot.toMove.toInt() == seat
        Plaque(
            name = player?.name.orEmpty(),
            detail = if (isAi) difficultyLabel(setup.difficulty) else setup.seatLabels.getOrNull(seat) ?: stringResource(R.string.default_local_name, seat + 1),
            token = { SeatToken(setup.seatLabels.getOrNull(seat) ?: "${seat + 1}", seat) },
            modifier = m,
            score = scores.getOrElse(seat) { 0 },
            active = active,
            thinking = active && isAi,
            stateLabel = if (active) stringResource(R.string.common_a11y_to_move) else null,
        )
    }
    if (stacked) {
        Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Tokens.Space.s)) {
            snapshot.seats.indices.forEach { content(it, Modifier.fillMaxWidth()) }
        }
    } else {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Tokens.Space.s),
        ) {
            snapshot.seats.indices.forEach { content(it, Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun SeatToken(label: String, seat: Int) {
    val color = VaultTheme.colors.seat(seat)
    Box(Modifier.size(28.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
        Text(
            label.take(1),
            style = MaterialTheme.typography.labelLarge,
            color = if (color.luminance() > 0.45f) Color(0xFF1C1A16) else Color.White,
        )
    }
}

@Composable
fun GameBoardSurface(
    modifier: Modifier = Modifier,
    showBorder: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = if (showBorder) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)) else null,
    ) {
        Box(Modifier.fillMaxSize().padding(Tokens.Space.s), content = content)
    }
}

/** Where [TurnGameLayout]'s footer slot lands on wide windows. The portrait
 * branch always places it at the bottom of the portrait column, directly
 * under the board (the control dock lives in the top bar at every size). */
enum class WideFooterPlacement {
    /** Directly under the centred board, width = board width. */
    BELOW_BOARD,

    /** Absolute overlay centred on the board (no layout reserve). */
    OVERLAY_CENTER,

    /** Flanks the board like [BELOW_BOARD] at normal heights; in short
     * wide windows (<520dp slot height) the footer moves to the bottom
     * of a side column so the board is not crushed (Onitama). */
    FLANKING,
}

/**
 * Shared responsive anatomy for turn-based games.
 *
 * [fillBoardHeight] opts the board surface out of [boardAspectRatio] sizing:
 * the surface fills the weighted board slot (portrait) or the centred board
 * slot (wide branch) instead of fitting the aspect inside it, for boards
 * that lay out correctly at any rect. [fillMinAspectRatio], when set,
 * floors the filled board's width/height aspect: its height is capped at
 * width / fillMinAspectRatio and centred in the slot. Both default to the
 * original aspect-fit behaviour, so existing callers are unchanged.
 *
 * Wide windows (>=600dp available width, any orientation) use the
 * systemic top-band anatomy: the controls pill sits in the title row
 * ([GameTopBar] actions via [TopDockPill]), identity chips + status form
 * a slim band under the title, and the board is centred in the remaining
 * slot at min(availW, availH * aspect) (fill boards keep filling, capped
 * by [wideFillMaxWidth] when set). There is no side column. The
 * `wide*` parameters tune that branch per game; portrait is unchanged.
 */
@Composable
fun TurnGameLayout(
    snapshot: GameSnapshot,
    setup: GameSetup,
    scores: List<Int>,
    status: String,
    boardAspectRatio: Float,
    onClose: () -> Unit,
    onUndo: () -> Unit,
    onRestart: () -> Unit,
    onNewSetup: () -> Unit,
    boardBorder: Boolean = true,
    fillBoardHeight: Boolean = false,
    fillMinAspectRatio: Float? = null,
    wideShowChips: Boolean = true,
    showStatus: Boolean = true,
    wideChipDetail: @Composable (seat: Int) -> String? = { null },
    wideShowHeader: Boolean = true,
    wideHeaderReserve: Dp = 0.dp,
    wideFooterReserve: Dp = 0.dp,
    wideFillMaxWidth: Dp? = null,
    wideFillMinAspectRatio: Float? = null,
    wideFooterPlacement: WideFooterPlacement = WideFooterPlacement.BELOW_BOARD,
    header: @Composable () -> Unit = {},
    footer: @Composable () -> Unit = {},
    board: @Composable (Modifier) -> Unit,
) {
    val caption = (
        when (setup.mode) {
            app.gamevault.core.PlayMode.VS_AI ->
                stringResource(R.string.stats_title_vs_ai, difficultyLabel(setup.difficulty))

            app.gamevault.core.PlayMode.ONLINE -> stringResource(R.string.mode_online)

            else -> stringResource(R.string.common_offline)
        }
        ) +
        if (setup.gameId == "dotsboxes") stringResource(R.string.common_board_size_suffix, setup.boardRows, setup.boardCols) else ""
    // Fill-mode board modifier for a slot of the given size: fill the slot,
    // unless a minimum aspect floors width/height, which caps the height at
    // width / minAspect (callers centre the board in the slot).
    val fillBoardModifier: (Dp, Dp) -> Modifier = { slotWidth, slotHeight ->
        val minAspect = fillMinAspectRatio?.takeIf { it > 0f }
        if (minAspect == null) {
            Modifier.fillMaxSize()
        } else {
            Modifier.width(slotWidth).height(minOf(slotHeight, slotWidth / minAspect))
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        // Title-row controls on wide windows: the outer width minus the
        // content box's horizontal m padding reaches the same 600dp
        // threshold the inner measured branch uses (its available width
        // additionally subtracts safe-drawing insets, so this can only
        // fire earlier in inset-heavy edge windows; the portrait branch
        // below then suppresses its bottom dock so the pill never
        // duplicates, and the wide branch cannot be missed).
        val topBarWide = (maxWidth - Tokens.Space.m * 2) >= 600.dp
        Column(Modifier.fillMaxSize()) {
            // The dock below already has Restart/New setup: no default
            // top-bar actions here; on wide windows the full dock pill moves
            // into the title row instead (TopDockPill, capsule like ActionDock).
            GameTopBar(
                localizedGameName(setup.gameId, setup.gameName),
                caption,
                onClose,
                onRestart,
                onNewSetup,
                showActions = false,
                actions = if (topBarWide) {
                    {
                        TopDockPill(snapshot.canUndo, snapshot.moveCount > 0u, onUndo, onRestart, onNewSetup)
                    }
                } else {
                    null
                },
            )
            BoxWithConstraints(
                Modifier.weight(1f).fillMaxWidth().navigationBarsPadding()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s),
            ) {
                val availableWidth = maxWidth
                val availableHeight = maxHeight
                // Wide at >=600dp available width in any orientation (incl.
                // tablet portrait): top band under the title row + board
                // centred in the remaining slot. No side column.
                val wideLayout = availableWidth >= 600.dp
                if (wideLayout) {
                    Column(
                        Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                    ) {
                        // Top band directly under the title row (whose right
                        // end carries the controls pill on wide windows):
                        // compact identity chips replace the old right-hand
                        // plaques column, beside the ellipsised status. The
                        // status keeps its polite live region here.
                        if (wideShowChips || (showStatus && status.isNotBlank() && !snapshot.aiToMove)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                            ) {
                                if (wideShowChips) {
                                    snapshot.seats.indices.forEach { seat ->
                                        WideIdentityChip(
                                            snapshot = snapshot,
                                            setup = setup,
                                            scores = scores,
                                            seat = seat,
                                            detail = wideChipDetail(seat),
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                                if (showStatus && status.isNotBlank() && !snapshot.aiToMove) {
                                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                        WideGameStatus(status, Modifier.widthIn(max = 640.dp).fillMaxWidth())
                                    }
                                }
                            }
                        }
                        // Board slot: centred in the remaining screen, sized
                        // min(availW, availH * aspect) after the header/footer
                        // reserves; fill boards keep filling the slot (capped
                        // by wideFillMaxWidth / fillMinAspectRatio as before).
                        BoxWithConstraints(
                            Modifier.weight(1f).fillMaxWidth(),
                            contentAlignment = Alignment.Center,
                        ) {
                            val slotWidth = maxWidth
                            val slotHeight = maxHeight
                            val footerBelow = wideFooterPlacement == WideFooterPlacement.BELOW_BOARD ||
                                wideFooterPlacement == WideFooterPlacement.FLANKING
                            val flankShort = wideFooterPlacement == WideFooterPlacement.FLANKING &&
                                slotHeight < 520.dp
                            if (flankShort) {
                                // Onitama short-wide exemption: flanking both
                                // hands in-flow would crush the board at
                                // phone-landscape heights, so the opponent
                                // hand stays above the board and seat 0's hand
                                // (footer) anchors to the bottom of a side
                                // column beside it. Dock/status are already
                                // in the top band; plaques are deleted.
                                val sideWidth = 340.dp
                                val shortBoardWidth = minOf(
                                    (slotWidth - sideWidth - Tokens.Space.xl).coerceAtLeast(0.dp),
                                    (slotHeight - wideHeaderReserve).coerceAtLeast(0.dp) * boardAspectRatio,
                                )
                                Row(
                                    Modifier.align(Alignment.Center),
                                    horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xl),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.width(shortBoardWidth)) {
                                        if (wideShowHeader) header()
                                        GameBoardSurface(
                                            Modifier.fillMaxWidth().aspectRatio(boardAspectRatio),
                                            showBorder = boardBorder,
                                        ) {
                                            board(Modifier.fillMaxSize())
                                        }
                                    }
                                    Column(
                                        Modifier.width(sideWidth).fillMaxHeight(),
                                        verticalArrangement = Arrangement.Bottom,
                                    ) {
                                        footer()
                                    }
                                }
                            } else {
                                val reserves = (if (wideShowHeader) wideHeaderReserve else 0.dp) +
                                    (if (footerBelow) wideFooterReserve else 0.dp)
                                val spacingReserve = when {
                                    wideShowHeader && footerBelow && (wideHeaderReserve > 0.dp || wideFooterReserve > 0.dp) ->
                                        Tokens.Space.s * 2

                                    wideShowHeader && wideHeaderReserve > 0.dp -> Tokens.Space.s

                                    footerBelow && wideFooterReserve > 0.dp -> Tokens.Space.s

                                    else -> 0.dp
                                }
                                val usableHeight = (slotHeight - reserves - spacingReserve).coerceAtLeast(0.dp)
                                val boardWidth = if (fillBoardHeight) {
                                    wideFillMaxWidth?.let { minOf(slotWidth, it) } ?: slotWidth
                                } else {
                                    minOf(slotWidth, usableHeight * boardAspectRatio)
                                }
                                Column(
                                    Modifier.width(boardWidth)
                                        .align(Alignment.Center)
                                        .then(if (fillBoardHeight) Modifier.height(slotHeight) else Modifier),
                                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                                ) {
                                    if (wideShowHeader) header()
                                    if (fillBoardHeight) {
                                        BoxWithConstraints(
                                            Modifier.weight(1f).fillMaxWidth(),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            // Wide-only aspect floor: unlike
                                            // fillMinAspectRatio this leaves the
                                            // portrait fill behaviour untouched.
                                            val surfaceModifier = wideFillMinAspectRatio?.takeIf { it > 0f }?.let { minAspect ->
                                                Modifier.width(maxWidth).height(minOf(maxHeight, maxWidth / minAspect))
                                            } ?: fillBoardModifier(maxWidth, maxHeight)
                                            GameBoardSurface(surfaceModifier, showBorder = boardBorder) {
                                                board(Modifier.fillMaxSize())
                                            }
                                        }
                                    } else {
                                        GameBoardSurface(
                                            Modifier.fillMaxWidth().aspectRatio(boardAspectRatio),
                                            showBorder = boardBorder,
                                        ) {
                                            board(Modifier.fillMaxSize())
                                        }
                                    }
                                    if (footerBelow) footer()
                                }
                                if (wideFooterPlacement == WideFooterPlacement.OVERLAY_CENTER) {
                                    // Backgammon dice: absolute overlay centred
                                    // on the board's divider band (the board is
                                    // centred in this slot, so slot centre is
                                    // board centre); reserves no layout space.
                                    Box(Modifier.align(Alignment.Center)) {
                                        footer()
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Column(
                        Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                    ) {
                        Plaques(snapshot, setup, scores, stacked = snapshot.seats.size > 2)
                        if (showStatus && status.isNotBlank() && !snapshot.aiToMove) GameStatus(status)
                        header()
                        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            if (fillBoardHeight) {
                                GameBoardSurface(fillBoardModifier(maxWidth, maxHeight), showBorder = boardBorder) {
                                    board(Modifier.fillMaxSize())
                                }
                            } else {
                                val boardWidth = minOf(maxWidth, maxHeight * boardAspectRatio)
                                GameBoardSurface(Modifier.width(boardWidth).aspectRatio(boardAspectRatio), showBorder = boardBorder) {
                                    board(Modifier.fillMaxSize())
                                }
                            }
                        }
                        footer()
                        // On wide-threshold edge windows the dock already sits
                        // in the title row; never render it twice.
                        if (!topBarWide) {
                            ActionDock(snapshot.canUndo, snapshot.moveCount > 0u, onUndo, onRestart, onNewSetup)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GameStatus(status: String) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large) {
        Text(
            status,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s)
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

/**
 * Compact single-band identity chip for the wide top band: seat token,
 * ellipsised name + detail lines, and the score (series score, or the
 * per-game live count in games like Reversi/Mancala whose scores are
 * already live counts). [detail] overrides the plaque default detail
 * (AI difficulty, else seat label) with per-game counts (walls, stones).
 * Active/thinking styling and the to-move state description mirror
 * [Plaque] so the wide band keeps the portrait semantics.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun WideIdentityChip(
    snapshot: GameSnapshot,
    setup: GameSetup,
    scores: List<Int>,
    seat: Int,
    detail: String?,
    modifier: Modifier = Modifier,
) {
    val over = snapshot.result != null
    val player = snapshot.seats.getOrNull(seat)
    val isAi = player?.controller is app.gamevault.core.Controller.Ai
    val active = !over && snapshot.toMove.toInt() == seat
    val detailText = detail
        ?: if (isAi) {
            difficultyLabel(setup.difficulty)
        } else {
            setup.seatLabels.getOrNull(seat) ?: stringResource(R.string.default_local_name, seat + 1)
        }
    val scheme = MaterialTheme.colorScheme
    val container = if (active) scheme.secondaryContainer else scheme.surfaceContainerHigh
    val contentColor = if (active) scheme.onSecondaryContainer else scheme.onSurface
    val toMoveLabel = stringResource(R.string.common_a11y_to_move)
    Surface(
        modifier = modifier.semantics(mergeDescendants = true) {
            if (active) stateDescription = toMoveLabel
        },
        shape = CircleShape,
        color = container,
        contentColor = contentColor,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Tokens.Space.s, vertical = Tokens.Space.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s),
        ) {
            SeatToken(setup.seatLabels.getOrNull(seat) ?: "${seat + 1}", seat)
            // Two compact lines (CompactPlaque precedent): ~36dp chip
            // height so the top band reserves as little board height as
            // possible while names/details stay readable.
            Column(Modifier.weight(1f)) {
                Text(
                    player?.name.orEmpty(),
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp, lineHeight = 14.sp),
                    color = contentColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    detailText,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, lineHeight = 14.sp),
                    color = if (active) contentColor else scheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (active && isAi) {
                LoadingIndicator(Modifier.size(18.dp), color = scheme.primary)
            }
            Text(
                scores.getOrElse(seat) { 0 }.toString(),
                style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                color = contentColor,
                maxLines = 1,
            )
        }
    }
}

/** Single-line ellipsised status for the wide top band; keeps the polite
 * live region [GameStatus] announces with on portrait. */
@Composable
private fun WideGameStatus(status: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.large,
    ) {
        Text(
            status,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
                .padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s)
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

@Composable
fun StatusLine(
    status: String,
    snapshot: app.gamevault.core.GameSnapshot,
) {
    Text(
        text = status,
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
    )
}

@Composable
fun UnavailableBoard(onClose: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.common_board_unavailable),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            VaultTextButton(onClick = onClose) { Text(stringResource(R.string.result_back_to_games)) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PuzzleResultSheet(
    gameId: String,
    title: String,
    details: String,
    setupLabel: String? = null,
    onDismiss: () -> Unit,
    onPlayAgain: () -> Unit,
    onNewSetup: () -> Unit,
    onExit: () -> Unit,
) {
    val stackButtons = LocalDensity.current.fontScale > 1.3f
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = null,
    ) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(24.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(16.dp),
            ) {
                GameCover(gameId, Modifier.size(72.dp), cornerRadius = 18.dp)
                Column(
                    Modifier.weight(1f),
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
                ) {
                    Text(title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
                    Text(details, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val stacked = stackButtons || maxWidth < 400.dp
                val primary: @Composable (Modifier) -> Unit = { buttonModifier ->
                    VaultButton(onClick = onPlayAgain, modifier = buttonModifier.heightIn(min = 56.dp)) {
                        Text(stringResource(R.string.play_again), maxLines = 1)
                    }
                }
                val secondary: @Composable (Modifier) -> Unit = { buttonModifier ->
                    VaultTonalButton(onClick = onNewSetup, modifier = buttonModifier.heightIn(min = 56.dp)) {
                        Text(setupLabel ?: stringResource(R.string.menu_new_setup), maxLines = 1)
                    }
                }
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
                ) {
                    if (stacked) {
                        primary(Modifier.fillMaxWidth())
                        secondary(Modifier.fillMaxWidth())
                    } else {
                        Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
                            primary(Modifier.weight(1f))
                            secondary(Modifier.weight(1f))
                        }
                    }
                    VaultTextButton(onClick = onExit, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.result_back_to_games))
                    }
                }
            }
        }
    }
}

@Composable
fun ResultStat(line: ResultLine?) {
    val text = resultLineText(line)
    if (text.isNotBlank()) Text(text = text, style = MaterialTheme.typography.bodyMedium)
}

/** Localised finished-game status for clone screens (no raw enum names). */
@Composable
fun finishedStatusText(snapshot: GameSnapshot, isVsAi: Boolean, humanSeat: Int): String {
    val outcome = snapshot.outcome
    // Ludo ranks seats in `finished` order and the core reports the first
    // finisher as Won(finished[0]); prefer that exposed ranking when present
    // so a Lost outcome never invents a winner from `1 - seat`.
    val rankedWinner = (snapshot.board as? BoardView.Ludo)
        ?.finished?.firstOrNull()?.toInt()
    val winnerSeat: Int? = when (outcome) {
        is app.gamevault.core.GameOutcome.Won -> rankedWinner ?: outcome.seat.toInt()

        // Lost(seat) names only the loser (the core uses it for solo losses),
        // so a winner exists only via an exposed ranking or, in a two-seat
        // game, as the other seat. With 1 or 3+ seats there is no
        // identifiable winner: fall through to the generic Defeat below.
        is app.gamevault.core.GameOutcome.Lost ->
            rankedWinner
                ?: snapshot.seats.indices.firstOrNull { it != outcome.seat.toInt() }
                    ?.takeIf { snapshot.seats.size == 2 }

        else -> null
    }
    return when {
        winnerSeat == null && outcome is app.gamevault.core.GameOutcome.Draw ->
            stringResource(R.string.result_draw)

        winnerSeat == null && outcome is app.gamevault.core.GameOutcome.Lost ->
            stringResource(R.string.result_defeat)

        winnerSeat == null -> ""

        isVsAi && winnerSeat == humanSeat -> stringResource(R.string.result_you_won)

        isVsAi -> stringResource(
            R.string.result_you_lost,
            snapshot.seats.getOrNull(winnerSeat)?.name ?: stringResource(R.string.ai_name),
        )

        else -> stringResource(
            R.string.result_named_won,
            snapshot.seats.getOrNull(winnerSeat)?.name ?: stringResource(R.string.common_player),
        )
    }
}

/** The result card's stat line for shared-component screens (mirrors TicTacToeLogic). */
fun resultLineFor(
    record: RecordUpdate?,
    bestStreakBefore: Int,
    result: PlayerResult?,
    entryAfter: StatEntry?,
    seatLabels: List<String>,
): ResultLine? {
    if (record == null) return null
    val before = record.streakBefore.toInt()
    val after = record.streakAfter.toInt()
    val recordLine = entryAfter?.let {
        val resolved = StatLabels.line(it, seatLabels).resolved()
        ResultLine.Record(resolved.resId, *resolved.args.toTypedArray())
    }
    return when {
        record.bucket == "local" -> recordLine

        result == PlayerResult.WON ->
            ResultLine.Streak(before, after, newBest = after >= 2 && after > bestStreakBefore)

        result == PlayerResult.LOST && before > 0 -> ResultLine.StreakEnded(before)

        else -> recordLine
    }
}

@Composable
private fun difficultyLabel(d: app.gamevault.core.Difficulty): String = stringResource(
    when (d) {
        app.gamevault.core.Difficulty.EASY -> R.string.difficulty_easy
        app.gamevault.core.Difficulty.MEDIUM -> R.string.difficulty_medium
        app.gamevault.core.Difficulty.HARD -> R.string.difficulty_hard
    },
)
