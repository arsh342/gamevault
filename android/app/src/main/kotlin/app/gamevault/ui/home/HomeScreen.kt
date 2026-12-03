package app.gamevault.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.GameVaultApp
import app.gamevault.R
import app.gamevault.core.GameInfo
import app.gamevault.core.PlayMode
import app.gamevault.core.gameCatalog
import app.gamevault.ui.NavViewModel
import app.gamevault.ui.theme.LocalVaultColors
import app.gamevault.ui.theme.Tokens

@Composable
fun HomeScreen(app: GameVaultApp, nav: NavViewModel) {
    val catalog = remember { gameCatalog() }
    val settings by app.settings.settings.collectAsStateWithLifecycle()
    var sheetFor by remember { mutableStateOf<GameInfo?>(null) }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 168.dp),
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
        contentPadding = PaddingValues(
            start = Tokens.Space.l,
            top = Tokens.Space.l,
            end = Tokens.Space.l,
            bottom = Tokens.Space.l + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
        ),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m),
        verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(Modifier.padding(top = Tokens.Space.l, bottom = Tokens.Space.s)) {
                Text(
                    stringResource(R.string.home_title),
                    style = MaterialTheme.typography.displaySmall,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    stringResource(R.string.home_subtitle),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(catalog, key = { it.id }) { info ->
            GameCard(info, onClick = { sheetFor = info })
        }
        item(span = { GridItemSpan(maxLineSpan) }) { MoreGamesCard() }
    }

    sheetFor?.let { info ->
        SetupSheet(
            info = info,
            initial = nav.choicesFor(info.id),
            playerName = settings.playerName,
            onDismiss = { sheetFor = null },
            onStart = { setup ->
                sheetFor = null
                nav.startGame(setup)
            },
        )
    }
}

@Composable
private fun GameCard(info: GameInfo, onClick: () -> Unit) {
    val vault = LocalVaultColors.current
    val accent = vault.gameAccent(info.id)
    val shape = RoundedCornerShape(Tokens.Radius.l)
    val actionLabel = stringResource(R.string.game_card_action, info.name)
    Column(
        Modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .then(if (vault.isDark) Modifier.border(1.dp, vault.border, shape) else Modifier)
            .clickable(onClickLabel = actionLabel, role = Role.Button, onClick = onClick),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1.45f)
                .background(Brush.linearGradient(listOf(accent, accent.copy(alpha = 0.78f)))),
            contentAlignment = Alignment.Center,
        ) {
            GameGlyph(info.id, Modifier.fillMaxHeight(0.62f))
        }
        Column(Modifier.padding(Tokens.Space.m), verticalArrangement = Arrangement.spacedBy(Tokens.Space.xxs)) {
            Text(info.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                info.tagline,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(Tokens.Space.xs))
            Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xs)) {
                info.modes.filter { it == PlayMode.VS_AI || it == PlayMode.LOCAL }.forEach { mode ->
                    Text(
                        stringResource(if (mode == PlayMode.VS_AI) R.string.mode_vs_ai else R.string.mode_local),
                        style = MaterialTheme.typography.labelSmall,
                        color = accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(Tokens.Radius.pill))
                            .background(accent.copy(alpha = 0.12f))
                            .padding(horizontal = Tokens.Space.s, vertical = Tokens.Space.xxs),
                    )
                }
            }
        }
    }
}

/** A simple white drawing of the game on its card. */
@Composable
private fun GameGlyph(id: String, modifier: Modifier = Modifier) {
    Canvas(modifier.aspectRatio(1f)) {
        val c = Color.White
        val w = size.minDimension
        val stroke = w * 0.045f
        when (id) {
            "tictactoe" -> {
                val third = w / 3
                for (i in 1..2) {
                    drawLine(c.copy(alpha = 0.7f), Offset(third * i, 0f), Offset(third * i, w), stroke, StrokeCap.Round)
                    drawLine(c.copy(alpha = 0.7f), Offset(0f, third * i), Offset(w, third * i), stroke, StrokeCap.Round)
                }
                fun cell(i: Int) = Offset(third * (i % 3) + third / 2, third * (i / 3) + third / 2)
                val r = third * 0.26f
                for (i in listOf(0, 4, 8)) {
                    val o = cell(i)
                    drawLine(c, o + Offset(-r, -r), o + Offset(r, r), stroke * 1.5f, StrokeCap.Round)
                    drawLine(c, o + Offset(r, -r), o + Offset(-r, r), stroke * 1.5f, StrokeCap.Round)
                }
                for (i in listOf(2, 6)) drawCircle(c, r * 1.05f, cell(i), style = Stroke(stroke * 1.5f))
            }
            else -> drawCircle(c.copy(alpha = 0.8f), w * 0.3f, style = Stroke(stroke))
        }
    }
}

@Composable
private fun MoreGamesCard() {
    val vault = LocalVaultColors.current
    val shape = RoundedCornerShape(Tokens.Radius.l)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, vault.border, shape)
            .padding(Tokens.Space.l),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(R.drawable.ic_sparkle),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(28.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.xxs)) {
            Text(stringResource(R.string.home_more_title), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.home_more_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(Tokens.Space.xs))
            Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xs)) {
                listOf("fourinarow", "chess", "sudoku", "stackfall", "wordhunch", "ludo").forEach { id ->
                    Box(
                        Modifier
                            .size(12.dp)
                            .clip(RoundedCornerShape(Tokens.Radius.pill))
                            .background(vault.gameAccent(id)),
                    )
                }
            }
        }
    }
}
