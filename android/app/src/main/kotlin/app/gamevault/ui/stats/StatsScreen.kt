package app.gamevault.ui.stats
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.gamevault.GameVaultApp
import app.gamevault.R
import app.gamevault.ui.components.GameCover
import app.gamevault.ui.home.GameShelf
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme

private val ContentMaxWidth = 640.dp

/** At/above this width stats switch to a two-column card grid (foldables/tablets). */
private val WideMinWidth = 800.dp

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun StatsScreen(app: GameVaultApp) {
    val vm: StatsViewModel = viewModel(factory = viewModelFactory { initializer { StatsViewModel(app) } })
    val games by vm.games.collectAsStateWithLifecycle()
    // Re-read whenever the screen comes back (after a game, or from the background).
    LifecycleResumeEffect(vm) {
        vm.refresh()
        onPauseOrDispose {}
    }
    val shown = games?.filter { it.entries.isNotEmpty() }
    // The vertical rail is an absolute overlay (like the phone pill):
    // no end clearance is reserved for it, content flows underneath.
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth >= WideMinWidth) {
            // Wide (fold unfolded / tablet): the existing title header spans
            // the full width on top, per-game cards flow in two equal columns
            // below. Same paddings/insets as the phone list; no new texts --
            // this screen has no separate aggregate summary card today.
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
                contentPadding = PaddingValues(
                    start = Tokens.Space.m,
                    top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + Tokens.Space.l,
                    end = Tokens.Space.m,
                    bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 118.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(Tokens.Space.l),
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.l),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        stringResource(R.string.stats_title),
                        style = MaterialTheme.typography.headlineLarge,
                        modifier = Modifier.fillMaxWidth().padding(bottom = Tokens.Space.s)
                            .semantics { heading() },
                    )
                }
                when {
                    shown == null -> item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.fillMaxWidth().padding(vertical = 64.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }

                    shown.isEmpty() -> item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            EmptyState()
                        }
                    }

                    else -> gridItems(shown, key = { it.id }) { GameStatsCard(it, modifier = Modifier.fillMaxWidth()) }
                }
            }
        } else {
            // Phones (<600dp) and medium widths (600-799dp): the original
            // single-column list, unchanged. Content already caps at
            // ContentMaxWidth and is centered (horizontalAlignment below),
            // so 600-799dp shows a centered 640dp column with no stretch.
            // (800dp threshold unified with Settings: that slot is measured
            // after its 24dp side padding, so 840dp missed the 852dp fold.)
            Box(Modifier.fillMaxSize()) {
                LazyColumn(
                    Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
                    contentPadding = PaddingValues(
                        start = Tokens.Space.m,
                        top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + Tokens.Space.l,
                        end = Tokens.Space.m,
                        bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 118.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.l),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    item {
                        Text(
                            stringResource(R.string.stats_title),
                            style = MaterialTheme.typography.headlineLarge,
                            modifier = Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth().padding(bottom = Tokens.Space.s)
                                .semantics { heading() },
                        )
                    }
                    when {
                        shown == null -> item {
                            Box(Modifier.fillMaxWidth().padding(vertical = 64.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                        }

                        shown.isEmpty() -> item { EmptyState() }

                        else -> items(shown, key = { it.id }) { GameStatsCard(it) }
                    }
                }
            }
        }
    }
}

@Composable
private fun GameStatsCard(
    card: StatsCard,
    // Phone/medium default caps the card at ContentMaxWidth; the wide grid
    // passes fillMaxWidth() so each card takes its full grid cell (and its
    // SplitBar stretches to the card's inner width).
    modifier: Modifier = Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth(),
) {
    val scheme = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val name = card.name ?: GameShelf.byId(card.id)?.let { stringResource(it.name) } ?: card.id
    val played = card.entries.sumOf { it.played.toInt() }
    val rate = StatLabels.aiWinRate(card.entries)
    val (won, drawn, lost) = StatLabels.totals(card.entries)
    Surface(
        modifier,
        shape = app.gamevault.ui.theme.OneUiBlockRadius,
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.padding(Tokens.Space.l), verticalArrangement = Arrangement.spacedBy(Tokens.Space.m)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m)) {
                GameCover(card.id, Modifier.size(56.dp), cornerRadius = Tokens.Radius.m)
                Column(Modifier.weight(1f)) {
                    Text(name, style = type.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                    // One informative line under the name (played count when a
                    // win rate is the big number; W/D/L totals otherwise) —
                    // never the same count three times.
                    Text(
                        if (rate != null || won + drawn + lost == 0) {
                            pluralStringResource(R.plurals.stats_played, played, played)
                        } else {
                            stringResource(R.string.stats_split, won, drawn, lost)
                        },
                        style = type.bodyMedium,
                        color = scheme.onSurfaceVariant,
                    )
                }
                Column(horizontalAlignment = Alignment.End, modifier = Modifier.semantics(mergeDescendants = true) {}) {
                    Text(
                        if (rate != null) "$rate%" else played.toString(),
                        style = type.headlineMedium.copy(fontFeatureSettings = "tnum"),
                        color = VaultTheme.colors.gameAccent(card.id),
                    )
                    Text(
                        stringResource(if (rate != null) R.string.stats_win_rate else R.string.stats_win_rate_local),
                        style = type.labelMedium,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }
            SplitBar(won, drawn, lost, VaultTheme.colors.gameAccent(card.id))
            Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
                card.entries.forEachIndexed { i, entry ->
                    if (i > 0) HorizontalDivider(color = scheme.outlineVariant)
                    Column(Modifier.semantics(mergeDescendants = true) {}) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                statTitleText(StatLabels.line(entry, card.seatLabels).title),
                                style = type.labelLarge,
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            Text(statSummaryText(StatLabels.summary(entry, card.seatLabels)), style = type.bodyLarge)
                        }
                        StatLabels.detail(entry)?.let {
                            Text(statDetailText(it), style = type.bodySmall, color = scheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

/** Won / drawn / lost as rounded segments with gaps, in the game's accent, outline and error. */
@Composable
private fun SplitBar(won: Int, drawn: Int, lost: Int, accent: Color) {
    val scheme = MaterialTheme.colorScheme
    val total = won + drawn + lost
    if (total == 0) return
    val label = stringResource(R.string.stats_split, won, drawn, lost)
    val segments = listOf(won to accent, drawn to scheme.outline, lost to scheme.error)
    Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.xs)) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clearAndSetSemantics { contentDescription = label },
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            segments.forEach { (n, c) ->
                if (n > 0) Segment(n.toFloat() / total, c)
            }
        }
        // Legend with counts so a single-colour bar still reads at a glance.
        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m)) {
            if (won > 0) LegendDot(accent, stringResource(R.string.stats_legend_won, won))
            if (drawn > 0) LegendDot(scheme.outline, stringResource(R.string.stats_legend_drawn, drawn))
            if (lost > 0) LegendDot(scheme.error, stringResource(R.string.stats_legend_lost, lost))
        }
    }
}

@Composable
private fun LegendDot(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun RowScope.Segment(weight: Float, color: Color) {
    Box(Modifier.weight(weight).fillMaxSize().clip(CircleShape).background(color))
}

/** A few covers fanned out, then the prompt. */
@Composable
private fun EmptyState() {
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier.widthIn(max = 420.dp).padding(top = Tokens.Space.xxl, start = Tokens.Space.m, end = Tokens.Space.m),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
    ) {
        Row(
            Modifier.clearAndSetSemantics {},
            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s),
            verticalAlignment = Alignment.Bottom,
        ) {
            GameCover("chess", Modifier.size(64.dp).rotate(-6f).offset(y = 2.dp), dimmed = true, cornerRadius = Tokens.Radius.m)
            GameCover("tictactoe", Modifier.size(80.dp), cornerRadius = Tokens.Radius.m)
            GameCover("sudoku", Modifier.size(64.dp).rotate(5f).offset(y = 2.dp), dimmed = true, cornerRadius = Tokens.Radius.m)
        }
        Spacer(Modifier.height(Tokens.Space.m))
        Text(stringResource(R.string.stats_empty_title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Text(
            stringResource(R.string.stats_empty_body),
            style = MaterialTheme.typography.bodyLarge,
            color = scheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
