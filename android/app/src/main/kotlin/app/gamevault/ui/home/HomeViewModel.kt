package app.gamevault.ui.home
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gamevault.GameVaultApp
import app.gamevault.core.GameInfo
import app.gamevault.core.StatEntry
import app.gamevault.core.gameCatalog
import app.gamevault.ui.GameScreens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Pure Home logic, unit-tested. */
object HomeLogic {
    /** Shortest run worth a chip: one win is a result, two in a row is a streak. */
    const val MIN_STREAK = 2

    /** The best current win streak against the AI across all games' buckets. */
    fun currentStreak(entries: List<StatEntry>): Int = entries.filter { it.bucket.startsWith("ai:") }.maxOfOrNull { it.currentStreak.toInt() } ?: 0

    /** Catalog games that have an Android screen, by id. */
    fun playable(
        catalog: List<GameInfo>,
        hasScreen: (String) -> Boolean,
    ): Map<String, GameInfo> = catalog.filter { hasScreen(it.id) }.associateBy { it.id }
}

class HomeViewModel(
    private val app: GameVaultApp,
) : ViewModel() {
    /** Playable games keyed by id; null until loaded. */
    private val _playable = MutableStateFlow<Map<String, GameInfo>?>(null)
    val playable: StateFlow<Map<String, GameInfo>?> = _playable.asStateFlow()

    private var refreshJob: Job? = null

    private val _streak = MutableStateFlow(0)
    val streak: StateFlow<Int> = _streak.asStateFlow()

    init {
        viewModelScope.launch { app.statsVersion.collect { refresh() } }
    }

    fun refresh() {
        refreshJob?.cancel()
        refreshJob =
            viewModelScope.launch {
                val (catalog, streak) =
                    withContext(Dispatchers.IO) {
                        val catalog = runCatching { gameCatalog() }.getOrDefault(emptyList())
                        // One store call for every game instead of one FFI call per kind.
                        val entries = runCatching { app.store.allStats() }.getOrDefault(emptyList()).flatMap { it.entries }
                        catalog to HomeLogic.currentStreak(entries)
                    }
                _playable.value = HomeLogic.playable(catalog, GameScreens::has)
                _streak.value = streak
            }
    }
}
