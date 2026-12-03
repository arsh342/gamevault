package app.gamevault.ui.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.gamevault.GameVaultApp
import app.gamevault.R
import app.gamevault.ui.theme.LocalVaultColors
import app.gamevault.ui.theme.Tokens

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
            top = Tokens.Space.l,
            end = Tokens.Space.l,
            bottom = Tokens.Space.l + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
        ),
        verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        item {
            Text(
                stringResource(R.string.stats_title),
                style = MaterialTheme.typography.displaySmall,
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .padding(top = Tokens.Space.l, bottom = Tokens.Space.s)
                    .semantics { heading() },
            )
        }
        when {
            shown == null -> Unit
            shown.isEmpty() -> item { EmptyState() }
            else -> items(shown, key = { it.info.id }) { GameStatsCard(it) }
        }
    }
}

@Composable
private fun GameStatsCard(stats: GameStats) {
    val vault = LocalVaultColors.current
    val accent = vault.gameAccent(stats.info.id)
    Column(
        Modifier
            .widthIn(max = 640.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(Tokens.Radius.l))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(Tokens.Space.l),
        verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(12.dp).clip(RoundedCornerShape(Tokens.Radius.pill)).background(accent))
            Spacer(Modifier.size(Tokens.Space.s))
            Text(stats.info.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        }
        stats.entries.forEachIndexed { i, entry ->
            if (i > 0) HorizontalDivider(color = vault.border)
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        StatLabels.title(entry.bucket),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        pluralStringResource(R.plurals.stats_played, entry.played.toInt(), entry.played.toInt()),
                        style = MaterialTheme.typography.labelMedium,
                        color = vault.textTertiary,
                    )
                }
                Text(StatLabels.summary(entry, stats.info.seatLabels), style = MaterialTheme.typography.bodyLarge)
                StatLabels.detail(entry)?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun EmptyState() {
    Column(
        Modifier.widthIn(max = 420.dp).padding(top = Tokens.Space.xxxl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
    ) {
        Icon(
            painterResource(R.drawable.ic_stats),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .clip(RoundedCornerShape(Tokens.Radius.pill))
                .background(MaterialTheme.colorScheme.primaryContainer)
                .padding(Tokens.Space.l)
                .size(32.dp),
        )
        Text(stringResource(R.string.stats_empty_title), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.stats_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
