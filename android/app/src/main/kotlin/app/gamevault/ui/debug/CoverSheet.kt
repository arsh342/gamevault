package app.gamevault.ui.debug

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.gamevault.ui.components.GameCover
import app.gamevault.ui.home.GameShelf
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme

/**
 * Debug builds only: every cover at three sizes, for reviewing the set.
 * `adb shell am start -n com.boltexpo.tictactoe/app.gamevault.MainActivity --es debugScreen covers`
 */
@Composable
fun CoverSheet(large: Boolean) {
    Column(
        Modifier
            .fillMaxSize()
            .background(VaultTheme.colors.background)
            .verticalScroll(rememberScrollState())
            .safeDrawingPadding()
            .padding(Tokens.Space.m),
        verticalArrangement = Arrangement.spacedBy(Tokens.Space.l),
    ) {
        val ids = GameShelf.all.map { it.id }
        if (large) {
            ids.take(4).forEach { GameCover(it, Modifier.size(360.dp, 200.dp)) }
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s), verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
                ids.forEach { GameCover(it, Modifier.size(124.dp)) }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s), verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
                ids.forEach { GameCover(it, Modifier.size(56.dp), cornerRadius = Tokens.Radius.s) }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s), verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
                ids.forEach { GameCover(it, Modifier.size(56.dp), dimmed = true, cornerRadius = Tokens.Radius.s) }
            }
        }
    }
}
