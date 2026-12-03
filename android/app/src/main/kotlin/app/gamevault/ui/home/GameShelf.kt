package app.gamevault.ui.home

import androidx.annotation.StringRes
import app.gamevault.R

/** Home's shelves, in order (DESIGN_LANGUAGE.md §7). */
enum class Shelf(@StringRes val title: Int) {
    Board(R.string.shelf_board),
    Puzzles(R.string.shelf_puzzles),
    Words(R.string.shelf_words),
    Arcade(R.string.shelf_arcade),
}

/** The mode chips a card can show. */
enum class ModeChip(@StringRes val label: Int) {
    VsAi(R.string.chip_vs_ai),
    TwoPlayers(R.string.chip_two_players),
    Solo(R.string.chip_solo),
    Daily(R.string.chip_daily),
    Online(R.string.chip_online),
}

/**
 * One game on the shelf, keyed by the stable game id. Names and taglines are
 * fallbacks: once the core's catalog lists a game, its own name and tagline win.
 */
data class ShelfGame(
    val id: String,
    @StringRes val name: Int,
    @StringRes val tagline: Int,
    val shelf: Shelf,
    val chips: List<ModeChip>,
)

/**
 * All twelve games GameVault is getting. The core catalog decides which are
 * playable; the rest show as dimmed "Coming soon" covers.
 */
object GameShelf {
    val all: List<ShelfGame> = listOf(
        ShelfGame("tictactoe", R.string.game_tictactoe, R.string.tagline_tictactoe, Shelf.Board, listOf(ModeChip.VsAi, ModeChip.TwoPlayers)),
        ShelfGame("fourinarow", R.string.game_fourinarow, R.string.tagline_fourinarow, Shelf.Board, listOf(ModeChip.VsAi, ModeChip.TwoPlayers)),
        ShelfGame("checkers", R.string.game_checkers, R.string.tagline_checkers, Shelf.Board, listOf(ModeChip.VsAi, ModeChip.TwoPlayers)),
        ShelfGame("chess", R.string.game_chess, R.string.tagline_chess, Shelf.Board, listOf(ModeChip.VsAi, ModeChip.TwoPlayers)),
        ShelfGame("ludo", R.string.game_ludo, R.string.tagline_ludo, Shelf.Board, listOf(ModeChip.VsAi, ModeChip.TwoPlayers)),
        ShelfGame("dotsboxes", R.string.game_dotsboxes, R.string.tagline_dotsboxes, Shelf.Board, listOf(ModeChip.VsAi, ModeChip.TwoPlayers)),
        ShelfGame("sudoku", R.string.game_sudoku, R.string.tagline_sudoku, Shelf.Puzzles, listOf(ModeChip.Solo, ModeChip.Daily)),
        ShelfGame("minesweeper", R.string.game_minesweeper, R.string.tagline_minesweeper, Shelf.Puzzles, listOf(ModeChip.Solo, ModeChip.Daily)),
        ShelfGame("memory", R.string.game_memory, R.string.tagline_memory, Shelf.Puzzles, listOf(ModeChip.Solo, ModeChip.TwoPlayers)),
        ShelfGame("wordhunch", R.string.game_wordhunch, R.string.tagline_wordhunch, Shelf.Words, listOf(ModeChip.Solo, ModeChip.Daily)),
        ShelfGame("wordsearch", R.string.game_wordsearch, R.string.tagline_wordsearch, Shelf.Words, listOf(ModeChip.Solo, ModeChip.Daily)),
        ShelfGame("stackfall", R.string.game_stackfall, R.string.tagline_stackfall, Shelf.Arcade, listOf(ModeChip.Solo)),
    )

    fun byId(id: String): ShelfGame? = all.firstOrNull { it.id == id }
}
