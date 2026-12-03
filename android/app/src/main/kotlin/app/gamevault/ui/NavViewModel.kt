package app.gamevault.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import app.gamevault.core.Difficulty
import app.gamevault.core.PlayMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class TopDestination { Games, Stats, Settings }

/** The choices last made in a game's setup sheet, so the sheet reopens with them. */
data class SetupChoices(
    val mode: PlayMode = PlayMode.VS_AI,
    val humanSeat: Int = 0,
    val difficulty: Difficulty = Difficulty.MEDIUM,
    val localNames: List<String>? = null,
)

/**
 * App navigation: the selected tab and the game being played. Each game gets
 * its own ViewModelStore, cleared when the game is closed, so its session and
 * AI work end with it.
 */
class NavViewModel : ViewModel() {
    class ActiveGame(val setup: GameSetup) : ViewModelStoreOwner {
        override val viewModelStore = ViewModelStore()
    }

    private val _tab = MutableStateFlow(TopDestination.Games)
    val tab: StateFlow<TopDestination> = _tab.asStateFlow()

    private val _game = MutableStateFlow<ActiveGame?>(null)
    val game: StateFlow<ActiveGame?> = _game.asStateFlow()

    private val choices = mutableMapOf<String, SetupChoices>()

    fun select(tab: TopDestination) {
        _tab.value = tab
    }

    fun choicesFor(gameId: String): SetupChoices = choices[gameId] ?: SetupChoices()

    fun startGame(setup: GameSetup) {
        choices[setup.gameId] = SetupChoices(
            mode = setup.mode,
            humanSeat = setup.humanSeat,
            difficulty = setup.difficulty,
            localNames = if (setup.mode == PlayMode.LOCAL) setup.names else choices[setup.gameId]?.localNames,
        )
        _game.value?.viewModelStore?.clear()
        _game.value = ActiveGame(setup)
    }

    fun closeGame() {
        _game.value?.viewModelStore?.clear()
        _game.value = null
    }

    override fun onCleared() {
        closeGame()
    }
}
