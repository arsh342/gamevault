package app.gamevault.ui.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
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
import app.gamevault.ui.theme.tokenShadow
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme

private val ContentMaxWidth = 640.dp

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
    LazyColumn(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
        contentPadding = PaddingValues(
            start = Tokens.Space.l,
            top = Tokens.Space.s,
            end = Tokens.Space.l,
            bottom = Tokens.Space.xxl + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
        ),
        verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        item {
            Text(
                stringResource(R.string.stats_title),
                style = VaultTheme.type.display,
                color = VaultTheme.colors.textPrimary,
                modifier = Modifier
                    .widthIn(max = ContentMaxWidth)
                    .fillMaxWidth()
                    .padding(top = Tokens.Space.l, bottom = Tokens.Space.s)
                    .semantics { heading() },
            )
        }
        when {
            shown == null -> Unit
            shown.isEmpty() -> item { EmptyState() }
            else -> items(shown, key = { it.id }) { GameStatsCard(it) }
        }
    }
}

@Composable
private fun GameStatsCard(card: StatsCard) {
    val colors = VaultTheme.colors
    val type = VaultTheme.type
    val shape = RoundedCornerShape(Tokens.Radius.l)
    val name = card.name ?: GameShelf.byId(card.id)?.let { stringResource(it.name) } ?: card.id
    val played = card.entries.sumOf { it.played.toInt() }
    val rate = StatLabels.aiWinRate(card.entries)
    val (won, drawn, lost) = StatLabels.totals(card.entries)
    Column(
        Modifier
            .widthIn(max = ContentMaxWidth)
            .fillMaxWidth()
            .then(
                if (!colors.isDark) {
                    Modifier.tokenShadow(shape, Tokens.Elevation.card)
                } else {
                    Modifier
                },
            )
            .clip(shape)
            .background(colors.surfaceRaised)
            .then(if (colors.isDark) Modifier.border(1.dp, colors.border, shape) else Modifier)
            .padding(Tokens.Space.l),
        verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m)) {
            GameCover(card.id, Modifier.size(56.dp), cornerRadius = Tokens.Radius.s)
            Column(Modifier.weight(1f)) {
                Text(name, style = type.headline, color = colors.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                Text(pluralStringResource(R.plurals.stats_played, played, played), style = type.caption, color = colors.textSecondary)
            }
            Column(horizontalAlignment = Alignment.End, modifier = Modifier.semantics(mergeDescendants = true) {}) {
                Text(
                    if (rate != null) "$rate%" else played.toString(),
                    style = type.numeric.copy(fontSize = type.display.fontSize, lineHeight = type.display.lineHeight),
                    color = colors.textPrimary,
                )
                Text(
                    stringResource(if (rate != null) R.string.stats_win_rate else R.string.stats_win_rate_local),
                    style = type.caption,
                    color = colors.textSecondary,
                )
            }
        }
        SplitBar(won, drawn, lost)
        Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
            card.entries.forEachIndexed { i, entry ->
                if (i > 0) HorizontalDivider(color = colors.border)
                Column(Modifier.semantics(mergeDescendants = true) {}) {
                    Text(StatLabels.title(entry.bucket), style = type.callout, color = colors.textSecondary)
                    Text(StatLabels.summary(entry, card.seatLabels), style = type.body, color = colors.textPrimary)
                    StatLabels.detail(entry)?.let {
                        Text(it, style = type.caption, color = colors.textSecondary)
                    }
                }
            }
        }
    }
}

/** A won / drawn / lost split in success, textTertiary and danger (§7 "Stats"). */
@Composable
private fun SplitBar(won: Int, drawn: Int, lost: Int) {
    val colors = VaultTheme.colors
    val total = won + drawn + lost
    if (total == 0) return
    val label = stringResource(R.string.stats_split, won, drawn, lost)
    Row(
        Modifier
            .fillMaxWidth()
            .height(10.dp)
            .clip(RoundedCornerShape(Tokens.Radius.pill))
            .background(colors.surfaceSunken)
            .clearAndSetSemantics { contentDescription = label },
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        listOf(won to colors.success, drawn to colors.textTertiary, lost to colors.danger).forEach { (n, c) ->
            if (n > 0) Segment(n.toFloat() / total, c)
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Segment(weight: Float, color: Color) {
    Box(Modifier.weight(weight).fillMaxSize().background(color))
}

/** A little shelf of dimmed covers, then the prompt. */
@Composable
private fun EmptyState() {
    val colors = VaultTheme.colors
    Column(
        Modifier.widthIn(max = 420.dp).padding(top = Tokens.Space.xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
    ) {
        Box(Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.BottomCenter) {
            Row(
                Modifier.padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                verticalAlignment = Alignment.Bottom,
            ) {
                GameCover("chess", Modifier.size(64.dp).rotate(-6f).offset(y = 2.dp), dimmed = true, cornerRadius = Tokens.Radius.s)
                GameCover("tictactoe", Modifier.size(76.dp), cornerRadius = Tokens.Radius.s)
                GameCover("sudoku", Modifier.size(64.dp).rotate(5f).offset(y = 2.dp), dimmed = true, cornerRadius = Tokens.Radius.s)
            }
            // The shelf plank, with its own lip.
            Column(Modifier.width(260.dp)) {
                Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)).background(colors.border))
                Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(bottomStart = 4.dp, bottomEnd = 4.dp)).background(colors.lip(colors.border)))
            }
        }
        Spacer(Modifier.height(Tokens.Space.m))
        Text(stringResource(R.string.stats_empty_title), style = VaultTheme.type.title, color = colors.textPrimary)
        Text(
            stringResource(R.string.stats_empty_body),
            style = VaultTheme.type.body,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
        )
    }
}
