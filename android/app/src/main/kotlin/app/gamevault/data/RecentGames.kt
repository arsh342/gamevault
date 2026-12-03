package app.gamevault.data

import android.content.Context
import androidx.core.content.edit
import app.gamevault.core.Difficulty
import app.gamevault.core.PlayMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The last game started, for Home's Continue row. */
data class RecentGame(
    val gameId: String,
    val mode: PlayMode,
    val humanSeat: Int,
    val difficulty: Difficulty,
    val names: List<String>,
)

/**
 * Remembers the last game started (a few keys in SharedPreferences). The core
 * keeps stats but not "last played", so this stays on the app side for now.
 */
class RecentGames(context: Context) {
    private val prefs = context.getSharedPreferences("recent_games", Context.MODE_PRIVATE)

    private val _last = MutableStateFlow(read())
    val last: StateFlow<RecentGame?> = _last.asStateFlow()

    fun record(game: RecentGame) {
        prefs.edit {
            putString(KEY_ID, game.gameId)
            putString(KEY_MODE, game.mode.name)
            putInt(KEY_SEAT, game.humanSeat)
            putString(KEY_DIFFICULTY, game.difficulty.name)
            putString(KEY_NAMES, game.names.joinToString(SEPARATOR))
        }
        _last.value = game
    }

    private fun read(): RecentGame? {
        val id = prefs.getString(KEY_ID, null) ?: return null
        val mode = prefs.getString(KEY_MODE, null)?.let { runCatching { PlayMode.valueOf(it) }.getOrNull() } ?: return null
        val difficulty = prefs.getString(KEY_DIFFICULTY, null)
            ?.let { runCatching { Difficulty.valueOf(it) }.getOrNull() } ?: Difficulty.MEDIUM
        val names = prefs.getString(KEY_NAMES, null)?.split(SEPARATOR).orEmpty()
        return RecentGame(id, mode, prefs.getInt(KEY_SEAT, 0), difficulty, names)
    }

    private companion object {
        const val KEY_ID = "id"
        const val KEY_MODE = "mode"
        const val KEY_SEAT = "seat"
        const val KEY_DIFFICULTY = "difficulty"
        const val KEY_NAMES = "names"
        const val SEPARATOR = "\u001F"
    }
}
