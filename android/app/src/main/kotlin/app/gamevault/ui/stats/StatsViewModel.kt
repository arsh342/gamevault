package app.gamevault.ui.stats

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gamevault.GameVaultApp
import app.gamevault.core.GameInfo
import app.gamevault.core.StatEntry
import app.gamevault.core.gameCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class GameStats(val info: GameInfo, val entries: List<StatEntry>)

/** Per-game stats from the store; [refresh] re-reads them (on return to the screen). */
class StatsViewModel(private val app: GameVaultApp) : ViewModel() {
    private val _games = MutableStateFlow<List<GameStats>?>(null)
    val games: StateFlow<List<GameStats>?> = _games.asStateFlow()

    init {
        viewModelScope.launch { app.statsVersion.collect { refresh() } }
    }

    fun refresh() {
        viewModelScope.launch {
            _games.value = withContext(Dispatchers.IO) {
                gameCatalog().map { info -> GameStats(info, StatLabels.visible(app.store.stats(info.kind))) }
            }
        }
    }
}
