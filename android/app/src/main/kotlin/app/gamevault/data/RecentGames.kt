package app.gamevault.data

import android.content.Context
import androidx.core.content.edit
import app.gamevault.core.Difficulty
import app.gamevault.core.PlayMode
import app.gamevault.core.PuzzleLevel
import app.gamevault.core.PuzzleMode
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
    val puzzleLevel: PuzzleLevel = PuzzleLevel.EASY,
    val puzzleMode: PuzzleMode = PuzzleMode.SOLO,
    val noGuess: Boolean = false,
    val questionMarks: Boolean = true,
    val wordTheme: String? = null,
    val playerCount: Int = Int.MAX_VALUE,
    val boardStyle: String = "chess",
)

/**
 * Remembers the last game started (a few keys in SharedPreferences). The core
 * keeps stats but not "last played", so this stays on the app side for now.
 */
class RecentGames(
    context: Context,
) {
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
            putString(KEY_PUZZLE_LEVEL, game.puzzleLevel.name)
            putString(KEY_PUZZLE_MODE, game.puzzleMode.name)
            putBoolean(KEY_NO_GUESS, game.noGuess)
            putBoolean(KEY_QUESTION_MARKS, game.questionMarks)
            putString(KEY_WORD_THEME, game.wordTheme)
            putInt(KEY_PLAYER_COUNT, game.playerCount)
            putString(KEY_BOARD_STYLE, game.boardStyle)
        }
        _last.value = game
    }

    private fun read(): RecentGame? {
        val id = prefs.getString(KEY_ID, null) ?: return null
        val mode =
            prefs.getString(KEY_MODE, null)?.let { runCatching { PlayMode.valueOf(it) }.getOrNull() } ?: return null
        val difficulty =
            prefs
                .getString(KEY_DIFFICULTY, null)
                ?.let { runCatching { Difficulty.valueOf(it) }.getOrNull() } ?: Difficulty.MEDIUM
        val names = prefs.getString(KEY_NAMES, null)?.split(SEPARATOR).orEmpty()
        val puzzleLevel =
            prefs
                .getString(KEY_PUZZLE_LEVEL, null)
                ?.let { runCatching { PuzzleLevel.valueOf(it) }.getOrNull() } ?: PuzzleLevel.EASY
        val puzzleMode =
            prefs
                .getString(KEY_PUZZLE_MODE, null)
                ?.let { runCatching { PuzzleMode.valueOf(it) }.getOrNull() } ?: PuzzleMode.SOLO
        return RecentGame(
            id,
            mode,
            prefs.getInt(KEY_SEAT, 0),
            difficulty,
            names,
            puzzleLevel,
            puzzleMode,
            prefs.getBoolean(KEY_NO_GUESS, false),
            prefs.getBoolean(KEY_QUESTION_MARKS, true),
            prefs.getString(KEY_WORD_THEME, null),
            prefs.getInt(KEY_PLAYER_COUNT, Int.MAX_VALUE),
            prefs.getString(KEY_BOARD_STYLE, "chess") ?: "chess",
        )
    }

    private companion object {
        const val KEY_ID = "id"
        const val KEY_MODE = "mode"
        const val KEY_SEAT = "seat"
        const val KEY_DIFFICULTY = "difficulty"
        const val KEY_NAMES = "names"
        const val KEY_PUZZLE_LEVEL = "puzzle_level"
        const val KEY_PUZZLE_MODE = "puzzle_mode"
        const val KEY_NO_GUESS = "no_guess"
        const val KEY_QUESTION_MARKS = "question_marks"
        const val KEY_WORD_THEME = "word_theme"
        const val KEY_PLAYER_COUNT = "player_count"
        const val KEY_BOARD_STYLE = "board_style"
        const val SEPARATOR = "\u001F"
    }
}
