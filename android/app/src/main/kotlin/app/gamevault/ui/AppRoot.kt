package app.gamevault.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.gamevault.GameVaultApp
import app.gamevault.R
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.home.HomeScreen
import app.gamevault.ui.settings.SettingsScreen
import app.gamevault.ui.stats.StatsScreen
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme
import app.gamevault.ui.tictactoe.TicTacToeScreen
import app.gamevault.ui.tictactoe.TicTacToeViewModel

/**
 * Game ids that have an Android screen. A game is playable when the core
 * catalog lists it and it has a screen here; everything else on the shelf
 * shows as "Coming soon".
 */
object GameScreens {
    private val available = setOf("tictactoe")

    fun has(id: String): Boolean = id in available
}

@Composable
fun AppRoot(app: GameVaultApp, nav: NavViewModel = viewModel()) {
    val game by nav.game.collectAsStateWithLifecycle()
    val reduceMotion = LocalReduceMotion.current

    AnimatedContent(
        targetState = game,
        transitionSpec = {
            if (reduceMotion) {
                fadeIn(tween(Tokens.Motion.quickMs)) togetherWith fadeOut(tween(Tokens.Motion.quickMs))
            } else {
                (fadeIn(tween(Tokens.Motion.standardMs)) + scaleIn(tween(Tokens.Motion.standardMs), initialScale = 0.98f)) togetherWith
                    fadeOut(tween(Tokens.Motion.quickMs))
            }
        },
        label = "screen",
    ) { active ->
        if (active == null) {
            TopLevel(app, nav)
        } else {
            BackHandler { nav.closeGame() }
            // Route by the stable game id; ids without a screen never get here (see GameScreens).
            when (active.setup.gameId) {
                "tictactoe" -> {
                    val vm: TicTacToeViewModel = viewModel(
                        viewModelStoreOwner = active,
                        factory = TicTacToeViewModel.factory(app, active.setup),
                    )
                    TicTacToeScreen(
                        vm = vm,
                        feedback = app.feedback,
                        onClose = nav::closeGame,
                        onNewSetup = { nav.reopenSetup(active.setup.gameId) },
                    )
                }
                else -> LaunchedEffect(active) { nav.closeGame() }
            }
        }
    }
}

@Composable
private fun TopLevel(app: GameVaultApp, nav: NavViewModel) {
    val tab by nav.tab.collectAsStateWithLifecycle()
    if (tab != TopDestination.Games) BackHandler { nav.select(TopDestination.Games) }
    val colors = VaultTheme.colors

    // Bottom bar on narrow windows; a rail from 600dp wide (phones in landscape,
    // tablets, unfolded foldables), where height is the scarcer dimension.
    val wide = LocalWindowInfo.current.containerDpSize.width >= 600.dp
    // The selected destination gets a marigold indicator (§3) and a filled icon.
    val barItem = NavigationBarItemDefaults.colors(
        selectedIconColor = colors.onBrand,
        selectedTextColor = colors.textPrimary,
        indicatorColor = colors.brand,
        unselectedIconColor = colors.textSecondary,
        unselectedTextColor = colors.textSecondary,
    )
    val railItem = NavigationRailItemDefaults.colors(
        selectedIconColor = colors.onBrand,
        selectedTextColor = colors.textPrimary,
        indicatorColor = colors.brand,
        unselectedIconColor = colors.textSecondary,
        unselectedTextColor = colors.textSecondary,
    )
    val itemColors = NavigationSuiteDefaults.itemColors(
        navigationBarItemColors = barItem,
        navigationRailItemColors = railItem,
    )
    NavigationSuiteScaffold(
        layoutType = if (wide) NavigationSuiteType.NavigationRail else NavigationSuiteType.NavigationBar,
        navigationSuiteColors = NavigationSuiteDefaults.colors(
            navigationBarContainerColor = colors.surface,
            navigationBarContentColor = colors.textSecondary,
            navigationRailContainerColor = colors.background,
            navigationRailContentColor = colors.textSecondary,
        ),
        navigationSuiteItems = {
            TopDestination.entries.forEach { dest ->
                val selected = tab == dest
                val (label, icon) = when (dest) {
                    TopDestination.Games ->
                        R.string.nav_games to if (selected) R.drawable.ic_sports_esports_filled else R.drawable.ic_sports_esports
                    TopDestination.Stats ->
                        R.string.nav_stats to if (selected) R.drawable.ic_bar_chart_filled else R.drawable.ic_bar_chart
                    TopDestination.Settings ->
                        R.string.nav_settings to if (selected) R.drawable.ic_settings_filled else R.drawable.ic_settings
                }
                item(
                    selected = selected,
                    onClick = { nav.select(dest) },
                    icon = { Icon(painterResource(icon), contentDescription = null) },
                    label = { Text(stringResource(label), style = VaultTheme.type.caption) },
                    colors = itemColors,
                )
            }
        },
        containerColor = colors.background,
    ) {
        when (tab) {
            TopDestination.Games -> HomeScreen(app = app, nav = nav)
            TopDestination.Stats -> StatsScreen(app = app)
            TopDestination.Settings -> SettingsScreen(app = app)
        }
    }
}
