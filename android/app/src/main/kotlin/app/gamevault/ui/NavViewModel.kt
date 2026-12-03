package app.gamevault.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import app.gamevault.core.Difficulty
import app.gamevault.core.PlayMode
import app.gamevault.data.RecentGame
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
 * App navigation: the selected tab, the game being played, and a pending
 * request to open a game's setup sheet (from "New setup" in a game). Each game
 * gets its own ViewModelStore, cleared when the game is closed, so its session
 * and AI work end with it.
 */
class NavViewModel : ViewModel() {
    class ActiveGame(val setup: GameSetup) : ViewModelStoreOwner {
        override val viewModelStore = ViewModelStore()
    }

    private val _tab = MutableStateFlow(TopDestination.Games)
    val tab: StateFlow<TopDestination> = _tab.asStateFlow()

    private val _game = MutableStateFlow<ActiveGame?>(null)
    val game: StateFlow<ActiveGame?> = _game.asStateFlow()

    private val _setupRequest = MutableStateFlow<String?>(null)

    /** A game id whose setup sheet Home should open, or null. */
    val setupRequest: StateFlow<String?> = _setupRequest.asStateFlow()

    private val choices = mutableMapOf<String, SetupChoices>()

    fun select(tab: TopDestination) {
        _tab.value = tab
    }

    fun choicesFor(gameId: String, recent: RecentGame?): SetupChoices = choices[gameId]
        ?: recent?.takeIf { it.gameId == gameId }?.let {
            SetupChoices(it.mode, it.humanSeat, it.difficulty, it.names.takeIf { _ -> it.mode == PlayMode.LOCAL })
        }
        ?: SetupChoices()

    fun startGame(setup: GameSetup) {
        choices[setup.gameId] = SetupChoices(
            mode = setup.mode,
            humanSeat = setup.humanSeat,
            difficulty = setup.difficulty,
            localNames = if (setup.mode == PlayMode.LOCAL) setup.names else choices[setup.gameId]?.localNames,
        )
        _setupRequest.value = null
        _game.value?.viewModelStore?.clear()
        _game.value = ActiveGame(setup)
    }

    fun closeGame() {
        _game.value?.viewModelStore?.clear()
        _game.value = null
    }

    /** Leaves the game and reopens its setup sheet on Home. */
    fun reopenSetup(gameId: String) {
        closeGame()
        _tab.value = TopDestination.Games
        _setupRequest.value = gameId
    }

    fun clearSetupRequest() {
        _setupRequest.value = null
    }

    override fun onCleared() {
        closeGame()
    }
}
