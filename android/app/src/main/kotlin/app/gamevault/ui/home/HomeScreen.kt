package app.gamevault.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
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
import app.gamevault.ui.components.Chip
import app.gamevault.ui.components.GameCover
import app.gamevault.ui.components.Slab
import app.gamevault.ui.components.SlabButton
import app.gamevault.ui.components.SlabStyle
import app.gamevault.ui.components.drawTactile
import app.gamevault.ui.components.ringPath
import app.gamevault.ui.components.roundRectPath
import app.gamevault.ui.theme.tokenShadow
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme
import app.gamevault.ui.tictactoe.modeLabel
import kotlin.math.ceil
import kotlin.math.floor

@Composable
fun HomeScreen(app: GameVaultApp, nav: NavViewModel) {
    val vm: HomeViewModel = viewModel(factory = viewModelFactory { initializer { HomeViewModel(app) } })
    val playable by vm.playable.collectAsStateWithLifecycle()
    val streak by vm.streak.collectAsStateWithLifecycle()
    val recent by app.recent.last.collectAsStateWithLifecycle()
    val settings by app.settings.settings.collectAsStateWithLifecycle()
    val setupRequest by nav.setupRequest.collectAsStateWithLifecycle()
    var sheetFor by rememberSaveable { mutableStateOf<String?>(null) }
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

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val phone = maxWidth < 600.dp
        LazyVerticalGrid(
            columns = ShelfColumns(phone),
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
            contentPadding = PaddingValues(
                start = Tokens.Space.l,
                top = Tokens.Space.s,
                end = Tokens.Space.l,
                bottom = Tokens.Space.xxl + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
            ),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m),
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
        ) {
            fullSpan("header") { Header(ownName, streak) }
            if (continueGame != null) {
                val (recentGame, info) = continueGame
                fullSpan("continue") {
                    ContinueRow(info, recentGame) {
                        start(
                            GameSetup.of(
                                info, recentGame.mode, recentGame.humanSeat, recentGame.difficulty,
                                you = settings.playerName.ifBlank { defaultName }, aiName = aiName,
                                localNames = recentGame.names,
                            ),
                        )
                    }
                }
            }
            Shelf.entries.forEach { shelf ->
                val shelfGames = GameShelf.all.filter { it.shelf == shelf }
                if (shelfGames.isEmpty()) return@forEach
                fullSpan("shelf-${shelf.name}") { ShelfTitle(stringResource(shelf.title)) }
                items(shelfGames, key = { it.id }) { game ->
                    GameCard(game, info = games[game.id], onOpen = { sheetFor = game.id })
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

private fun LazyGridScope.fullSpan(key: String, content: @Composable () -> Unit) =
    item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }

/**
 * Two equal columns on phones; on wider windows, as many columns as fit while
 * keeping each between 180 and 240dp. Cards always fill their column.
 */
private class ShelfColumns(private val phone: Boolean) : GridCells {
    override fun Density.calculateCrossAxisCellSizes(availableSize: Int, spacing: Int): List<Int> {
        val count = if (phone) {
            2
        } else {
            val min = 180.dp.roundToPx()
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
private fun Header(name: String?, streak: Int) {
    val colors = VaultTheme.colors
    Column(
        Modifier.padding(top = Tokens.Space.l, bottom = Tokens.Space.xs),
        verticalArrangement = Arrangement.spacedBy(Tokens.Space.xs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s + Tokens.Space.xxs)) {
            BrandMark(Modifier.size(34.dp))
            Text(
                stringResource(R.string.app_name),
                style = VaultTheme.type.display,
                color = colors.textPrimary,
                modifier = Modifier.semantics { heading() },
            )
        }
        Text(
            if (name != null) stringResource(R.string.home_greeting, name) else stringResource(R.string.home_greeting_anonymous),
            style = VaultTheme.type.callout,
            color = colors.textSecondary,
        )
        if (streak >= HomeLogic.MIN_STREAK) {
            Chip(
                pluralStringResource(R.plurals.home_streak, streak, streak),
                icon = R.drawable.ic_local_fire_department,
                iconTint = colors.textPrimary,
                container = colors.brand,
                contentColor = colors.onBrand,
                modifier = Modifier.padding(top = Tokens.Space.xs),
            )
        }
    }
}

/** GameVault's mark: a small marigold tile holding one ink ring, like a piece on a square. */
@Composable
fun BrandMark(modifier: Modifier = Modifier) {
    val colors = VaultTheme.colors
    Canvas(modifier.clearAndSetSemantics {}) {
        val depth = size.minDimension * 0.1f
        val face = androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height - depth)
        drawTactile(roundRectPath(face, size.minDimension * 0.26f), colors.brand, colors.lipLight(colors.brand), depth)
        val c = face.center
        drawTactile(ringPath(c, face.height * 0.27f, face.height * 0.13f), colors.onBrand, colors.onBrand, 0f, highlight = false)
    }
}

@Composable
private fun ShelfTitle(title: String) {
    Text(
        title,
        style = VaultTheme.type.title,
        color = VaultTheme.colors.textPrimary,
        modifier = Modifier
            .padding(top = Tokens.Space.l)
            .semantics { heading() },
    )
}

@Composable
private fun ContinueRow(info: GameInfo, recent: RecentGame, onPlay: () -> Unit) {
    val colors = VaultTheme.colors
    val shape = RoundedCornerShape(Tokens.Radius.l)
    val detail = modeLabel(recent.mode, recent.difficulty)
    // With large text the button drops under the name instead of squeezing it.
    val stacked = LocalDensity.current.fontScale > 1.3f
    val label = stringResource(R.string.continue_action, info.name, detail)
    val play: @Composable (Modifier) -> Unit = { m ->
        Box(m.semantics(mergeDescendants = true) { contentDescription = label }) {
            SlabButton(
                text = stringResource(R.string.continue_play_again),
                onClick = onPlay,
                style = SlabStyle.Game(info.id),
                icon = R.drawable.ic_play_arrow,
                modifier = if (stacked) Modifier.fillMaxWidth() else Modifier,
            )
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
        ShelfTitle(stringResource(R.string.continue_title))
        Column(
            Modifier
                .fillMaxWidth()
                .then(if (!colors.isDark) Modifier.tokenShadow(shape, Tokens.Elevation.card) else Modifier)
                .clip(shape)
                .background(colors.surfaceRaised)
                .then(if (colors.isDark) Modifier.border(1.dp, colors.border, shape) else Modifier)
                .padding(Tokens.Space.s),
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m)) {
                GameCover(info.id, Modifier.size(64.dp), cornerRadius = Tokens.Radius.s)
                Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                    Text(info.name, style = VaultTheme.type.headline, color = colors.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(detail, style = VaultTheme.type.callout, color = colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (!stacked) play(Modifier)
            }
            if (stacked) play(Modifier.fillMaxWidth())
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GameCard(game: ShelfGame, info: GameInfo?, onOpen: () -> Unit) {
    val colors = VaultTheme.colors
    val playable = info != null
    val name = info?.name ?: stringResource(game.name)
    val tagline = info?.tagline?.takeIf { it.isNotBlank() } ?: stringResource(game.tagline)
    val shape = RoundedCornerShape(Tokens.Radius.l)
    val body: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().padding(Tokens.Space.s)) {
            GameCover(game.id, Modifier.fillMaxWidth(), dimmed = !playable, aspectRatio = 1.12f)
            Column(
                Modifier.padding(start = Tokens.Space.xs, end = Tokens.Space.xs, top = Tokens.Space.s + Tokens.Space.xxs, bottom = Tokens.Space.xs),
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.xxs),
            ) {
                Text(
                    name,
                    style = VaultTheme.type.headline,
                    color = if (playable) colors.textPrimary else colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    tagline,
                    style = VaultTheme.type.callout,
                    color = colors.textSecondary,
                    minLines = 2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                FlowRow(
                    Modifier.padding(top = Tokens.Space.s),
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xs),
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.xs),
                ) {
                    if (playable) {
                        game.chips.forEach { Chip(stringResource(it.label)) }
                    } else {
                        Chip(stringResource(R.string.coming_soon))
                    }
                }
            }
        }
    }
    if (playable) {
        Slab(
            onClick = onOpen,
            face = colors.surfaceRaised,
            lip = colors.neutralLip(colors.surfaceRaised),
            outline = if (colors.isDark) colors.border else null,
            elevated = true,
            shape = shape,
            onClickLabel = stringResource(R.string.game_card_action, name),
            modifier = Modifier.fillMaxWidth(),
        ) { body() }
    } else {
        // Not pressable: flat paper, no lip, dimmed cover (§6).
        val label = stringResource(R.string.game_card_coming_soon, name)
        Box(
            Modifier
                .fillMaxWidth()
                .padding(bottom = Tokens.Tactile.lipDepth)
                .clip(shape)
                .border(1.dp, colors.border, shape)
                .background(colors.surface)
                .clearAndSetSemantics { contentDescription = label },
        ) { body() }
    }
}
