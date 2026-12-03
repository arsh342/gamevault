package app.gamevault.ui.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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

private val ContentMaxWidth = 640.dp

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
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    val shown = games?.filter { it.entries.isNotEmpty() }
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            LargeFlexibleTopAppBar(title = { Text(stringResource(R.string.stats_title)) }, scrollBehavior = scroll)
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = Tokens.Space.m,
                top = padding.calculateTopPadding() + Tokens.Space.s,
                end = Tokens.Space.m,
                bottom = padding.calculateBottomPadding() + Tokens.Space.l,
            ),
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when {
                shown == null -> Unit
                shown.isEmpty() -> item { EmptyState() }
                else -> items(shown, key = { it.id }) { GameStatsCard(it) }
            }
        }
    }
}

@Composable
private fun GameStatsCard(card: StatsCard) {
    val scheme = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val name = card.name ?: GameShelf.byId(card.id)?.let { stringResource(it.name) } ?: card.id
    val played = card.entries.sumOf { it.played.toInt() }
    val rate = StatLabels.aiWinRate(card.entries)
    val (won, drawn, lost) = StatLabels.totals(card.entries)
    Card(Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth(), shape = MaterialTheme.shapes.large) {
        Column(Modifier.padding(Tokens.Space.m), verticalArrangement = Arrangement.spacedBy(Tokens.Space.m)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m)) {
                GameCover(card.id, Modifier.size(56.dp), cornerRadius = Tokens.Radius.m)
                Column(Modifier.weight(1f)) {
                    Text(name, style = type.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                    Text(pluralStringResource(R.plurals.stats_played, played, played), style = type.bodyMedium, color = scheme.onSurfaceVariant)
                }
                Column(horizontalAlignment = Alignment.End, modifier = Modifier.semantics(mergeDescendants = true) {}) {
                    Text(
                        if (rate != null) "$rate%" else played.toString(),
                        style = type.headlineMedium.copy(fontFeatureSettings = "tnum"),
                        color = scheme.primary,
                    )
                    Text(
                        stringResource(if (rate != null) R.string.stats_win_rate else R.string.stats_win_rate_local),
                        style = type.labelMedium,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }
            SplitBar(won, drawn, lost)
            Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
                card.entries.forEachIndexed { i, entry ->
                    if (i > 0) HorizontalDivider(color = scheme.outlineVariant)
                    Column(Modifier.semantics(mergeDescendants = true) {}) {
                        Text(StatLabels.title(entry.bucket), style = type.labelLarge, color = scheme.onSurfaceVariant)
                        Text(StatLabels.summary(entry, card.seatLabels), style = type.bodyLarge)
                        StatLabels.detail(entry)?.let {
                            Text(it, style = type.bodySmall, color = scheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

/** Won / drawn / lost as rounded segments with gaps, in primary, outline and error. */
@Composable
private fun SplitBar(won: Int, drawn: Int, lost: Int) {
    val scheme = MaterialTheme.colorScheme
    val total = won + drawn + lost
    if (total == 0) return
    val label = stringResource(R.string.stats_split, won, drawn, lost)
    Row(
        Modifier
            .fillMaxWidth()
            .height(8.dp)
            .clearAndSetSemantics { contentDescription = label },
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        listOf(won to scheme.primary, drawn to scheme.outline, lost to scheme.error).forEach { (n, c) ->
            if (n > 0) Segment(n.toFloat() / total, c)
        }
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
