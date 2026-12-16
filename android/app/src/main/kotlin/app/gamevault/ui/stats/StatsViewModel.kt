package app.gamevault.ui.stats
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gamevault.GameVaultApp
import app.gamevault.core.StatEntry
import app.gamevault.core.gameCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One game's card on the Stats screen. [name] is null when the catalog doesn't list the id. */
data class StatsCard(
    val id: String,
    val name: String?,
    val seatLabels: List<String>,
    val entries: List<StatEntry>,
)

/** Every game's stats from the store, in catalog order; [refresh] re-reads them. */
class StatsViewModel(
    private val app: GameVaultApp,
) : ViewModel() {
    private var refreshJob: Job? = null

    private val _games = MutableStateFlow<List<StatsCard>?>(null)
    val games: StateFlow<List<StatsCard>?> = _games.asStateFlow()

    init {
        viewModelScope.launch { app.statsVersion.collect { refresh() } }
    }

    fun refresh() {
        refreshJob?.cancel()
        refreshJob =
            viewModelScope.launch {
                _games.value =
                    withContext(Dispatchers.IO) {
                        val catalog = runCatching { gameCatalog() }.getOrDefault(emptyList()).associateBy { it.id }
                        runCatching { app.store.allStats() }.getOrDefault(emptyList()).map { g ->
                            val info = catalog[g.gameId]
                            StatsCard(g.gameId, info?.name, info?.seatLabels.orEmpty(), StatLabels.visible(g.entries))
                        }
                    }
            }
    }
}
