package app.gamevault.ui.home

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.gamevault.GameVaultApp
import app.gamevault.R
import app.gamevault.core.GameInfo
import app.gamevault.data.RecentGame
import app.gamevault.ui.GameSetup
import app.gamevault.ui.NavViewModel
import app.gamevault.ui.components.GameCover
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.LocalTactileFeedback
import app.gamevault.ui.components.VaultButton
import app.gamevault.ui.components.roundRectPath
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme
import app.gamevault.ui.tictactoe.modeLabel
import kotlin.math.ceil
import kotlin.math.floor

@Composable
fun HomeScreen(
    app: GameVaultApp,
    nav: NavViewModel,
    searchRequest: Int = 0,
    gridState: LazyGridState = rememberLazyGridState(),
) {
    val vm: HomeViewModel = viewModel(factory = viewModelFactory { initializer { HomeViewModel(app) } })
    val playable by vm.playable.collectAsStateWithLifecycle()
    val streak by vm.streak.collectAsStateWithLifecycle()
    val recent by app.recent.last.collectAsStateWithLifecycle()
    val settings by app.settings.settings.collectAsStateWithLifecycle()
    val setupRequest by nav.setupRequest.collectAsStateWithLifecycle()
    var sheetFor by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    val searchFocusRequester = remember { FocusRequester() }
    LifecycleResumeEffect(vm) {
        vm.refresh()
        onPauseOrDispose {}
    }
    LaunchedEffect(setupRequest) {
        setupRequest?.let {
            sheetFor = it
            nav.clearSetupRequest()
        }
    }
    // Rail/bottom Search taps: each tap bumps the counter, so this re-runs
    // even when already on Games at the top — scroll back to the header/
    // search and move focus into the field so the cursor (typing indicator)
    // shows and the IME keyboard pops up immediately, ready to type. This
    // reverses H61: the focused field shows its own active state/cursor,
    // so no transient state is needed to indicate it. Tapping the field
    // directly still focuses it and opens the keyboard (BasicTextField's
    // default behaviour, unchanged). The query text is left untouched.
    LaunchedEffect(searchRequest) {
        if (searchRequest > 0) {
            gridState.animateScrollToItem(0)
            searchFocusRequester.requestFocus()
        }
    }

    val defaultName = stringResource(R.string.default_player_name)
    val aiName = stringResource(R.string.ai_name)
    val ownName = settings.playerName.takeIf { it.isNotBlank() && it != defaultName }
    val start: (GameSetup) -> Unit = { setup ->
        sheetFor = null
        app.recent.record(setup.toRecent())
        nav.startGame(setup)
    }
    val games = playable.orEmpty()
    val continueGame = recent?.let { r -> games[r.gameId]?.let { r to it } }
    // Search over shelf names/taglines (shelf resources win; catalog is the fallback).
    // The 69x2 resource lookups only happen while a query is active (they used
    // to run on every recomposition), and the query is trimmed once.
    val trimmedQuery = query.trim()
    val searchResults = if (trimmedQuery.isEmpty()) {
        emptyList()
    } else {
        val shelfText = mutableMapOf<String, Pair<String, String>>()
        for (g in GameShelf.all) shelfText[g.id] = stringResource(g.name) to stringResource(g.tagline)
        GameShelf.all.filter { g ->
            val info = games[g.id]
            val n = shelfText[g.id]?.first ?: info?.name?.takeIf { it.isNotBlank() }.orEmpty()
            val t = shelfText[g.id]?.second ?: info?.tagline?.takeIf { it.isNotBlank() }.orEmpty()
            n.contains(trimmedQuery, ignoreCase = true) || t.contains(trimmedQuery, ignoreCase = true)
        }
    }
    val searchHint = stringResource(R.string.home_search_hint)

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val phone = maxWidth < 560.dp
        // Short windows (small/square/landscape phones): densify the top
        // stack so the Continue CTA starts above the floating dock instead
        // of underneath it (it remains one small scroll away regardless).
        val compact = maxHeight < 520.dp
        // The vertical rail is an absolute overlay (like the phone pill):
        // no end clearance is reserved for it, content flows underneath.
        LazyVerticalGrid(
            columns = ShelfColumns(phone),
            state = gridState,
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
            contentPadding = PaddingValues(
                start = Tokens.Space.m,
                top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() +
                    if (compact) Tokens.Space.xxs else Tokens.Space.s,
                end = Tokens.Space.m,
                // Dock pill is 56dp (+2dp offset above the nav inset); 118dp
                // already cleared it at end-of-list, +Space.l keeps a full
                // grid gap between the last item and the dock.
                bottom = 118.dp + Tokens.Space.l +
                    WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
            ),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.l),
            verticalArrangement = Arrangement.spacedBy(if (compact) Tokens.Space.s else Tokens.Space.l),
        ) {
            fullSpan("header") { Header(ownName, streak, compact = compact) }
            fullSpan("search") {
                // Mirrors VaultTextField exactly (58dp, 28dp radius,
                // surfaceContainerHighest) but built inline. The
                // FocusRequester is attached here so a rail/bottom Search
                // tap can focus the field after scrolling to it (see the
                // searchRequest effect above); a direct tap focuses the
                // BasicTextField itself as usual. Full grid width: no
                // widthIn cap, so it matches the columns below.
                val textStyle = TextStyle(
                    fontSize = MaterialTheme.typography.bodyLarge.fontSize,
                    lineHeight = MaterialTheme.typography.bodyLarge.lineHeight,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 58.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(28.dp))
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .semantics { contentDescription = searchHint },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f)) {
                        if (query.isEmpty()) {
                            Text(
                                text = searchHint,
                                style = textStyle.copy(color = textStyle.color.copy(alpha = 0.8f)),
                            )
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it },
                            modifier = Modifier.fillMaxWidth().focusRequester(searchFocusRequester),
                            textStyle = textStyle,
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            singleLine = true,
                        )
                    }
                    Icon(
                        painterResource(dev.oneuiproject.oneui.R.drawable.ic_oui_search),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            if (continueGame != null && query.isBlank()) {
                val (recentGame, info) = continueGame
                fullSpan("continue") {
                    ContinueRow(info, recentGame, compact = compact) {
                        start(
                            GameSetup.of(
                                info, recentGame.mode, recentGame.humanSeat, recentGame.difficulty,
                                you = settings.playerName.ifBlank { defaultName }, aiName = aiName,
                                localNames = recentGame.names,
                                puzzleLevel = recentGame.puzzleLevel,
                                puzzleMode = recentGame.puzzleMode,
                                noGuess = recentGame.noGuess,
                                questionMarks = recentGame.questionMarks,
                                wordTheme = recentGame.wordTheme,
                                playerCount = recentGame.playerCount,
                                boardStyle = recentGame.boardStyle,
                            ),
                        )
                    }
                }
            }
            if (playable == null) {
                // Catalog still loading: show a loader, not false "Coming soon" cards.
                fullSpan("loading") {
                    Box(
                        Modifier.fillMaxWidth().padding(vertical = 64.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        androidx.compose.material3.CircularProgressIndicator()
                    }
                }
            } else if (query.isNotBlank()) {
                fullSpan("results-title") { ShelfTitle(stringResource(R.string.home_search_results), searchResults.size) }
                if (searchResults.isEmpty()) {
                    fullSpan("results-empty") {
                        Text(
                            stringResource(R.string.home_search_empty, query.trim()),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                } else {
                    itemsIndexed(searchResults, key = { _, g -> g.id }) { index, game ->
                        GameCard(game, info = games[game.id], entranceIndex = index, onOpen = { sheetFor = game.id })
                    }
                }
            } else {
                Shelf.entries.forEach { shelf ->
                    val shelfGames = GameShelf.byShelf[shelf].orEmpty()
                    if (shelfGames.isEmpty()) return@forEach
                    fullSpan("shelf-${shelf.name}") { ShelfTitle(stringResource(shelf.title), shelfGames.size) }
                    itemsIndexed(shelfGames, key = { _, g -> g.id }) { index, game ->
                        GameCard(game, info = games[game.id], entranceIndex = index, onOpen = { sheetFor = game.id })
                    }
                }
            }
        }
    }

    sheetFor?.let { id -> games[id] }?.let { info ->
        SetupSheet(
            info = info,
            initial = nav.choicesFor(info.id, recent),
            playerName = settings.playerName,
            onDismiss = { sheetFor = null },
            onStart = start,
        )
    }
}

private fun LazyGridScope.fullSpan(key: String, content: @Composable () -> Unit) = item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }

/**
 * Two equal columns on phones; on wider windows, as many columns as fit while
 * keeping each between 180 and 240dp. Cards always fill their column.
 */
private class ShelfColumns(private val phone: Boolean) : GridCells {
    override fun Density.calculateCrossAxisCellSizes(availableSize: Int, spacing: Int): List<Int> {
        val count = if (phone) {
            2
        } else {
            val min = 160.dp.roundToPx()
            val max = 240.dp.roundToPx()
            val fewest = ceil((availableSize + spacing).toDouble() / (max + spacing)).toInt()
            val most = floor((availableSize + spacing).toDouble() / (min + spacing)).toInt()
            fewest.coerceAtMost(most).coerceAtLeast(2)
        }
        val usable = availableSize - spacing * (count - 1)
        val base = usable / count
        val extra = usable % count
        return List(count) { base + if (it < extra) 1 else 0 }
    }

    override fun equals(other: Any?) = other is ShelfColumns && other.phone == phone
    override fun hashCode() = phone.hashCode()
}

@Composable
private fun Header(name: String?, streak: Int, compact: Boolean = false) {
    Column(
        Modifier.fillMaxWidth().padding(
            top = if (compact) 0.dp else Tokens.Space.s,
            bottom = if (compact) 0.dp else Tokens.Space.xs,
        ),
        verticalArrangement = Arrangement.spacedBy(if (compact) Tokens.Space.xxs else Tokens.Space.xs),
    ) {
        Text(
            greeting(name),
            style = if (compact) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineLarge,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            stringResource(R.string.home_pick_game),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (streak >= HomeLogic.MIN_STREAK) {
            Label(
                pluralStringResource(R.plurals.home_streak, streak, streak),
                container = VaultTheme.colors.brand,
                content = VaultTheme.colors.onBrand,
                modifier = Modifier.padding(top = if (compact) 0.dp else Tokens.Space.xs),
            )
        }
    }
}

/** A small read-only tonal label (mode tags, the streak): information, not a control. */
@Composable
private fun Label(
    text: String,
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = MaterialTheme.shapes.small,
    container: Color = MaterialTheme.colorScheme.secondaryContainer,
    content: Color = MaterialTheme.colorScheme.onSecondaryContainer,
) {
    Surface(modifier, shape = shape, color = container, contentColor = content) {
        Row(
            Modifier.padding(horizontal = Tokens.Space.s, vertical = Tokens.Space.xxs + 1.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xxs),
        ) {
            Text(text, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

/**
 * GameVault's mark: the controller glyph (blue circle + coral rounded
 * square, yellow overlap, white d-pad and buttons) matching the launcher
 * icon and splash animation assets (design/assets/icon-exports / design/assets/splashscreen).
 * Drawn in a 160-unit space like the splash vector.
 */
@Composable
fun BrandMark(modifier: Modifier = Modifier) {
    Canvas(modifier.clearAndSetSemantics {}) {
        val u = size.minDimension / 160f
        val square = roundRectPath(
            androidx.compose.ui.geometry.Rect(72f * u, 44f * u, 144f * u, 116f * u),
            22f * u,
        )
        drawPath(square, Color(0xFFFF6B6B))
        drawCircle(Color(0xFF3E91FF), radius = 40f * u, center = Offset(56f * u, 80f * u))
        clipPath(square) {
            drawCircle(Color(0xFFFFC43D), radius = 40f * u, center = Offset(56f * u, 80f * u))
        }
        drawRoundRect(
            Color.White,
            Offset(37f * u, 75.5f * u),
            androidx.compose.ui.geometry.Size(22f * u, 9f * u),
            CornerRadius(4.5f * u),
        )
        drawRoundRect(
            Color.White,
            Offset(43.5f * u, 69f * u),
            androidx.compose.ui.geometry.Size(9f * u, 22f * u),
            CornerRadius(4.5f * u),
        )
        drawCircle(Color.White, radius = 6.5f * u, center = Offset(116f * u, 90f * u))
        drawCircle(Color.White, radius = 6.5f * u, center = Offset(130f * u, 76f * u))
    }
}

/** Time-of-day greeting headline ("Good evening, Ana"), device timezone (§11). */
@Composable
private fun greeting(name: String?): String {
    // Device-local time (Calendar default timezone): morning 5-11,
    // afternoon 12-17, evening otherwise (incl. late night).
    val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    return when {
        hour in 5..11 -> if (name != null) {
            stringResource(R.string.home_greeting_morning_named, name)
        } else {
            stringResource(R.string.home_greeting_morning_title)
        }

        hour in 12..17 -> if (name != null) {
            stringResource(R.string.home_greeting_afternoon_named, name)
        } else {
            stringResource(R.string.home_greeting_afternoon_title)
        }

        else -> if (name != null) {
            stringResource(R.string.home_greeting_evening_named, name)
        } else {
            stringResource(R.string.home_greeting_evening_title)
        }
    }
}

@Composable
private fun ShelfTitle(title: String, count: Int? = null, compact: Boolean = false) {
    Row(
        Modifier.padding(top = if (compact) 4.dp else 20.dp, bottom = if (compact) 4.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() },
        )
        if (count != null) Label(count.toString())
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ContinueRow(info: GameInfo, recent: RecentGame, compact: Boolean = false, onPlay: () -> Unit) {
    val detail = modeLabel(recent.mode, recent.difficulty)
    // With large text, or on narrow windows, the button drops under the name
    // instead of squeezing it (320dp phones truncated the name mid-word).
    val narrow = androidx.compose.ui.platform.LocalWindowInfo.current.containerDpSize.width < 420.dp
    val stacked = LocalDensity.current.fontScale > 1.3f || narrow
    // Shelf resources win over the core catalog name (see GameShelf).
    val shownName = GameShelf.byId(info.id)?.let { stringResource(it.name) } ?: info.name
    val label = stringResource(R.string.continue_action, shownName, detail)
    val play: @Composable (Modifier) -> Unit = { m ->
        VaultButton(
            onClick = onPlay,
            modifier = m.semantics { contentDescription = label },
            containerColor = VaultTheme.colors.gameAccent(info.id),
            contentColor = VaultTheme.colors.gameOnAccent(info.id),
        ) {
            Text(stringResource(R.string.continue_play_again))
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(if (compact) Tokens.Space.xs else Tokens.Space.s)) {
        ShelfTitle(stringResource(R.string.continue_title), compact = compact)
        Surface(
            Modifier.fillMaxWidth(),
            shape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                Modifier.padding(if (compact) Tokens.Space.s else Tokens.Space.l),
                verticalArrangement = Arrangement.spacedBy(if (compact) Tokens.Space.s else Tokens.Space.m),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                ) {
                    GameCover(info.id, Modifier.size(if (compact) 48.dp else 56.dp), cornerRadius = Tokens.Radius.m)
                    Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                        Text(
                            shownName,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = if (compact) 1 else 2,
                            overflow = TextOverflow.Ellipsis,
                            softWrap = !compact,
                        )
                        Text(
                            detail,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = if (compact) 1 else 2,
                            overflow = TextOverflow.Ellipsis,
                            softWrap = !compact,
                        )
                    }
                    if (!stacked) play(Modifier)
                }
                if (stacked) play(Modifier.fillMaxWidth())
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GameCard(game: ShelfGame, info: GameInfo?, entranceIndex: Int = 0, onOpen: () -> Unit) {
    val playable = info != null
    // Shelf resources win over the core catalog (see GameShelf); the catalog
    // name/tagline remain fallbacks only for a game with no shelf entry, which
    // cannot happen here (the card is built from its shelf entry).
    val name = stringResource(game.name)
    val tagline = stringResource(game.tagline)
    val bigText = LocalDensity.current.fontScale > 1.15f
    // Game feel inside the One UI block: cards stagger in on first layout
    // and sink slightly when pressed (spring back on release).
    val reduceMotion = LocalReduceMotion.current
    // Fail-open entrance: "entered" is saveable, so a card disposed mid-stagger
    // (lazy recycling / initial layout churn) re-enters at complete art
    // (progress starts at the 1f target) instead of restarting from invisible,
    // and the stagger wait lives in the tween spec rather than in an effect
    // that cancellation can kill before the animation ever starts.
    var entered by rememberSaveable(game.id) { mutableStateOf(reduceMotion) }
    LaunchedEffect(game.id) { entered = true }
    val entrance by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (reduceMotion) 0 else 380,
            delayMillis = if (reduceMotion) 0 else entranceIndex * 50,
        ),
        label = "cardEnter",
    )
    val tactile = LocalTactileFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        if (pressed && !reduceMotion) 0.97f else 1f,
        spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
        label = "cardPress",
    )
    val enterPx = with(LocalDensity.current) { 18.dp.toPx() }
    val body: @Composable () -> Unit = {
        // Game-box lid: flat game ink artwork on top, then a white One UI
        // label panel (name, tagline, tonal mode chips) — no scrim.
        Box(Modifier.fillMaxWidth().aspectRatio(if (bigText) 0.74f else 0.86f)) {
            Column(Modifier.fillMaxSize()) {
                Box(
                    Modifier.weight(1f).fillMaxWidth().background(
                        if (playable) {
                            VaultTheme.colors.gameAccent(game.id)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHighest
                        },
                    ),
                ) {
                    GameCover(
                        game.id,
                        Modifier.fillMaxSize(),
                        dimmed = !playable,
                        cornerRadius = 0.dp,
                    )
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(Tokens.Space.m),
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.xxs),
                ) {
                    Text(
                        name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        tagline,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    FlowRow(
                        Modifier.padding(top = Tokens.Space.xs),
                        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xs),
                        verticalArrangement = Arrangement.spacedBy(Tokens.Space.xs),
                    ) {
                        if (playable) {
                            game.chips.forEach {
                                Label(
                                    stringResource(it.label),
                                    shape = androidx.compose.foundation.shape.RoundedCornerShape(Tokens.Radius.pill),
                                    container = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    content = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        } else {
                            Label(
                                stringResource(R.string.coming_soon),
                                shape = androidx.compose.foundation.shape.RoundedCornerShape(Tokens.Radius.pill),
                                container = MaterialTheme.colorScheme.secondaryContainer,
                                content = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
    val cardShape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp) // matches floating bar pill
    val gamey = Modifier
        .fillMaxWidth()
        .graphicsLayer {
            scaleX = pressScale
            scaleY = pressScale
            alpha = entrance
            translationY = (1f - entrance) * enterPx
        }
    if (playable) {
        val action = stringResource(R.string.game_card_action, name)
        Surface(
            onClick = {
                tactile.select()
                onOpen()
            },
            shape = cardShape,
            color = MaterialTheme.colorScheme.surface,
            interactionSource = interaction,
            modifier = gamey.semantics { onClick(label = action, action = null) },
        ) { body() }
    } else {
        // Not available yet: a flat card with a dimmed cover, not tappable.
        val label = stringResource(R.string.game_card_coming_soon, name)
        Surface(
            shape = cardShape,
            color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = gamey.clearAndSetSemantics { contentDescription = label },
        ) { body() }
    }
}
