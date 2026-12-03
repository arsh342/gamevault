package app.gamevault.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.gamevault.GameVaultApp
import app.gamevault.R
import app.gamevault.ui.components.rememberReduceMotion
import app.gamevault.ui.home.HomeScreen
import app.gamevault.ui.settings.SettingsScreen
import app.gamevault.ui.stats.StatsScreen
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.tictactoe.TicTacToeScreen
import app.gamevault.ui.tictactoe.TicTacToeViewModel

@Composable
fun AppRoot(app: GameVaultApp, nav: NavViewModel = viewModel()) {
    val game by nav.game.collectAsStateWithLifecycle()
    val reduceMotion = rememberReduceMotion()
    val duration = if (reduceMotion) Tokens.Motion.quickMs else Tokens.Motion.standardMs

    AnimatedContent(
        targetState = game,
        transitionSpec = { fadeIn(tween(duration)) togetherWith fadeOut(tween(duration)) },
        label = "screen",
    ) { active ->
        if (active == null) {
            TopLevel(app, nav)
        } else {
            BackHandler { nav.closeGame() }
            val vm: TicTacToeViewModel = viewModel(
                viewModelStoreOwner = active,
                factory = TicTacToeViewModel.factory(app, active.setup),
            )
            TicTacToeScreen(vm = vm, feedback = app.feedback, onClose = nav::closeGame)
        }
    }
}

@Composable
private fun TopLevel(app: GameVaultApp, nav: NavViewModel) {
    val tab by nav.tab.collectAsStateWithLifecycle()
    if (tab != TopDestination.Games) BackHandler { nav.select(TopDestination.Games) }

    // Bottom bar on narrow windows; a rail from 600dp wide (phones in landscape,
    // tablets, unfolded foldables), where height is the scarcer dimension.
    val wide = LocalWindowInfo.current.containerDpSize.width >= 600.dp
    NavigationSuiteScaffold(
        layoutType = if (wide) NavigationSuiteType.NavigationRail else NavigationSuiteType.NavigationBar,
        navigationSuiteItems = {
            TopDestination.entries.forEach { dest ->
                val (label, icon) = when (dest) {
                    TopDestination.Games -> R.string.nav_games to R.drawable.ic_games
                    TopDestination.Stats -> R.string.nav_stats to R.drawable.ic_stats
                    TopDestination.Settings -> R.string.nav_settings to R.drawable.ic_settings
                }
                item(
                    selected = tab == dest,
                    onClick = { nav.select(dest) },
                    icon = { Icon(painterResource(icon), contentDescription = null) },
                    label = { Text(stringResource(label)) },
                )
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        when (tab) {
            TopDestination.Games -> HomeScreen(app = app, nav = nav)
            TopDestination.Stats -> StatsScreen(app = app)
            TopDestination.Settings -> SettingsScreen(app = app)
        }
    }
}
