package app.gamevault.ui

import androidx.lifecycle.SavedStateHandle
import app.gamevault.core.Controller
import app.gamevault.core.Difficulty
import app.gamevault.core.GameCategory
import app.gamevault.core.GameInfo
import app.gamevault.core.GameKind
import app.gamevault.core.PlayMode
import app.gamevault.core.PuzzleLevel
import app.gamevault.core.PuzzleMode
import app.gamevault.core.PuzzleOptions
import app.gamevault.core.SeatSetup
import app.gamevault.data.RecentGame

/**
 * What the setup sheet produces: everything needed to start a game.
 * [names] has one entry per seat, in seat order.
 */
data class GameSetup(
    val kind: GameKind,
    val gameId: String,
    val gameName: String,
    val mode: PlayMode,
    /** Vs AI: which seat the person plays (0 = X, moves first). */
    val humanSeat: Int,
    val difficulty: Difficulty,
    val names: List<String>,
    val seatLabels: List<String>,
    val puzzleLevel: PuzzleLevel = PuzzleLevel.EASY,
    val puzzleMode: PuzzleMode = PuzzleMode.SOLO,
    val noGuess: Boolean = false,
    val questionMarks: Boolean = true,
    val wordTheme: String? = null,
    val boardRows: Int = 4,
    val boardCols: Int = 4,
    val boardStyle: String = "chess",
) {
    fun puzzleOptions() = PuzzleOptions(
        noGuess = noGuess,
        questionMarks = questionMarks,
        wordTheme = wordTheme,
    )

    fun seats(): List<SeatSetup> = names.mapIndexed { seat, name ->
        val controller =
            if (mode == PlayMode.VS_AI && seat != humanSeat) {
                Controller.Ai(difficulty)
            } else {
                Controller.Human
            }
        SeatSetup(name, controller)
    }

    /**
     * Writes this setup's identity to [handle] so an in-progress game screen
     * can be restored after process death (fresh session, same setup — the
     * move history itself is `TurnGameHistory`'s job). All values are
     * Bundle-safe; enum values are stored by name and validated on restore.
     */
    fun saveTo(handle: SavedStateHandle) {
        handle[KEY_KIND] = kind.name
        handle[KEY_GAME_ID] = gameId
        handle[KEY_GAME_NAME] = gameName
        handle[KEY_MODE] = mode.name
        handle[KEY_HUMAN_SEAT] = humanSeat
        handle[KEY_DIFFICULTY] = difficulty.name
        handle[KEY_NAMES] = ArrayList(names)
        handle[KEY_SEAT_LABELS] = ArrayList(seatLabels)
        handle[KEY_PUZZLE_LEVEL] = puzzleLevel.name
        handle[KEY_PUZZLE_MODE] = puzzleMode.name
        handle[KEY_NO_GUESS] = noGuess
        handle[KEY_QUESTION_MARKS] = questionMarks
        handle[KEY_WORD_THEME] = wordTheme
        handle[KEY_BOARD_ROWS] = boardRows
        handle[KEY_BOARD_COLS] = boardCols
        handle[KEY_BOARD_STYLE] = boardStyle
    }

    fun toRecent() = RecentGame(
        gameId,
        mode,
        humanSeat,
        difficulty,
        names,
        puzzleLevel,
        puzzleMode,
        noGuess,
        questionMarks,
        wordTheme,
        playerCount = names.size,
        boardStyle = boardStyle,
    )

    companion object {
        private const val KEY_KIND = "setup_kind"
        private const val KEY_GAME_ID = "setup_game_id"
        private const val KEY_GAME_NAME = "setup_game_name"
        private const val KEY_MODE = "setup_mode"
        private const val KEY_HUMAN_SEAT = "setup_human_seat"
        private const val KEY_DIFFICULTY = "setup_difficulty"
        private const val KEY_NAMES = "setup_names"
        private const val KEY_SEAT_LABELS = "setup_seat_labels"
        private const val KEY_PUZZLE_LEVEL = "setup_puzzle_level"
        private const val KEY_PUZZLE_MODE = "setup_puzzle_mode"
        private const val KEY_NO_GUESS = "setup_no_guess"
        private const val KEY_QUESTION_MARKS = "setup_question_marks"
        private const val KEY_WORD_THEME = "setup_word_theme"
        private const val KEY_BOARD_ROWS = "setup_board_rows"
        private const val KEY_BOARD_COLS = "setup_board_cols"
        private const val KEY_BOARD_STYLE = "setup_board_style"

        /**
         * Rebuilds a setup saved by [saveTo], or null when nothing valid was
         * saved (first launch, cleared state, or a value from an older app
         * version whose enum names no longer exist — restoration is skipped
         * rather than guessed).
         */
        fun restoreFrom(handle: SavedStateHandle): GameSetup? {
            val kind = handle.get<String>(KEY_KIND)?.let { runCatching { GameKind.valueOf(it) }.getOrNull() } ?: return null
            val gameId = handle.get<String>(KEY_GAME_ID)?.takeIf { it.isNotBlank() } ?: return null
            val mode = handle.get<String>(KEY_MODE)?.let { runCatching { PlayMode.valueOf(it) }.getOrNull() } ?: return null
            fun strings(key: String): List<String> = (handle.get<ArrayList<String>>(key) ?: handle.get<List<String>>(key)).orEmpty()
            val names = strings(KEY_NAMES).ifEmpty { listOf("Player 1") }
            return GameSetup(
                kind = kind,
                gameId = gameId,
                gameName = handle.get<String>(KEY_GAME_NAME) ?: gameId,
                mode = mode,
                humanSeat = (handle.get<Int>(KEY_HUMAN_SEAT) ?: 0).coerceIn(0, (names.size - 1).coerceAtLeast(0)),
                difficulty =
                handle.get<String>(KEY_DIFFICULTY)?.let { runCatching { Difficulty.valueOf(it) }.getOrNull() }
                    ?: Difficulty.MEDIUM,
                names = names,
                seatLabels = strings(KEY_SEAT_LABELS),
                puzzleLevel =
                handle.get<String>(KEY_PUZZLE_LEVEL)?.let { runCatching { PuzzleLevel.valueOf(it) }.getOrNull() }
                    ?: PuzzleLevel.EASY,
                puzzleMode =
                handle.get<String>(KEY_PUZZLE_MODE)?.let { runCatching { PuzzleMode.valueOf(it) }.getOrNull() }
                    ?: PuzzleMode.SOLO,
                noGuess = handle.get<Boolean>(KEY_NO_GUESS) ?: false,
                questionMarks = handle.get<Boolean>(KEY_QUESTION_MARKS) ?: true,
                wordTheme = handle.get<String>(KEY_WORD_THEME),
                boardRows = handle.get<Int>(KEY_BOARD_ROWS) ?: 4,
                boardCols = handle.get<Int>(KEY_BOARD_COLS) ?: 4,
                boardStyle = handle.get<String>(KEY_BOARD_STYLE) ?: "chess",
            )
        }

        /**
         * Builds a setup for [info]. Vs AI, the person's seat gets [you] and the
         * others [aiName]; for local play, [localNames] are used in seat order.
         */
        fun of(
            info: GameInfo,
            mode: PlayMode,
            humanSeat: Int,
            difficulty: Difficulty,
            you: String,
            aiName: String,
            localNames: List<String>,
            puzzleLevel: PuzzleLevel = PuzzleLevel.EASY,
            puzzleMode: PuzzleMode = PuzzleMode.SOLO,
            noGuess: Boolean = false,
            questionMarks: Boolean = true,
            wordTheme: String? = null,
            playerCount: Int = Int.MAX_VALUE,
            boardStyle: String = "chess",
            boardRows: Int = 4,
            boardCols: Int = 4,
        ) = GameSetup(
            kind = info.kind,
            gameId = info.id,
            gameName = info.name,
            mode =
            if (info.category == GameCategory.PUZZLE) {
                if (puzzleMode == PuzzleMode.TWO_PLAYER) PlayMode.LOCAL else PlayMode.SOLO
            } else if (mode == PlayMode.ONLINE) {
                PlayMode.VS_AI
            } else {
                mode
            },
            humanSeat = humanSeat.coerceIn(0, (info.seatLabels.size - 1).coerceAtLeast(0)),
            difficulty = difficulty,
            names =
            when {
                (info.category == GameCategory.PUZZLE || info.id == "wordsearch") && puzzleMode == PuzzleMode.SOLO -> {
                    listOf(
                        you,
                    )
                }

                info.category == GameCategory.PUZZLE && puzzleMode == PuzzleMode.TWO_PLAYER -> {
                    listOf(you, "Player 2")
                }

                info.category == GameCategory.PUZZLE || info.id == "wordsearch" -> {
                    listOf(you)
                }

                info.seatLabels.isEmpty() -> {
                    listOf(you)
                }

                // Ludo: the player chooses 2-4 seats; other games use every label.
                mode == PlayMode.VS_AI || mode == PlayMode.ONLINE -> {
                    List(
                        if (info.id ==
                            "ludo"
                        ) {
                            playerCount.coerceIn(2, 4)
                        } else {
                            info.seatLabels.size
                        },
                    ) { if (it == humanSeat) you else aiName }
                }

                else -> {
                    List(
                        if (info.id ==
                            "ludo"
                        ) {
                            playerCount.coerceIn(2, 4)
                        } else {
                            info.seatLabels.size
                        },
                    ) { localNames.getOrNull(it).orEmpty() }
                }
            },
            seatLabels = info.seatLabels,
            puzzleLevel = puzzleLevel,
            puzzleMode = puzzleMode,
            noGuess = noGuess,
            questionMarks = questionMarks,
            wordTheme = wordTheme,
            boardRows = if (info.id == "dotsboxes") dotsSizeFor(difficulty) else boardRows,
            boardCols = if (info.id == "dotsboxes") dotsSizeFor(difficulty) else boardCols,
            boardStyle = boardStyle,
        )
    }
}

/** Board size (boxes per side) for Dots & Boxes at a difficulty. */
fun dotsSizeFor(difficulty: Difficulty): Int = when (difficulty) {
    Difficulty.EASY -> 4
    Difficulty.MEDIUM -> 5
    Difficulty.HARD -> 6
}
