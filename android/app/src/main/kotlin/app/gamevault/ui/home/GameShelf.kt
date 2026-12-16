package app.gamevault.ui.home

import androidx.annotation.StringRes
import app.gamevault.R

/** Home's shelves, in order (DESIGN_LANGUAGE.md §7). */
enum class Shelf(@StringRes val title: Int) {
    Board(R.string.shelf_board),
    Puzzles(R.string.shelf_puzzles),
    Words(R.string.shelf_words),
    Arcade(R.string.shelf_arcade),
    Cards(R.string.shelf_cards),
    Dice(R.string.shelf_dice),
}

/** The mode chips a card can show. */
enum class ModeChip(@StringRes val label: Int) {
    VsAi(R.string.chip_vs_ai),
    TwoPlayers(R.string.chip_two_players),
    Solo(R.string.chip_solo),
    Daily(R.string.chip_daily),
}

/**
 * One game on the shelf, keyed by the stable game id. Names and taglines are
 * the preferred display text (localised resources); the core catalog's own
 * name and tagline are the fallback for a game with no shelf entry.
 */
data class ShelfGame(
    val id: String,
    @StringRes val name: Int,
    @StringRes val tagline: Int,
    val shelf: Shelf,
    val chips: List<ModeChip>,
)

/**
 * All 69 games in GameVault. Home enables a card only when its ID
 * is present in the core catalog and has a native screen route.
 */
object GameShelf {
    val all: List<ShelfGame> = listOf(
        ShelfGame("tictactoe", R.string.game_tictactoe, R.string.tagline_tictactoe, Shelf.Board, listOf(ModeChip.VsAi, ModeChip.TwoPlayers)),
        ShelfGame("fourinarow", R.string.game_fourinarow, R.string.tagline_fourinarow, Shelf.Board, listOf(ModeChip.VsAi, ModeChip.TwoPlayers)),
        ShelfGame("checkers", R.string.game_checkers, R.string.tagline_checkers, Shelf.Board, listOf(ModeChip.VsAi, ModeChip.TwoPlayers)),
        ShelfGame("chess", R.string.game_chess, R.string.tagline_chess, Shelf.Board, listOf(ModeChip.VsAi, ModeChip.TwoPlayers)),
        ShelfGame("ludo", R.string.game_ludo, R.string.tagline_ludo, Shelf.Board, listOf(ModeChip.VsAi, ModeChip.TwoPlayers)),
        ShelfGame("dotsboxes", R.string.game_dotsboxes, R.string.tagline_dotsboxes, Shelf.Board, listOf(ModeChip.VsAi, ModeChip.TwoPlayers)),
        ShelfGame("reversi", R.string.game_reversi, R.string.tagline_reversi, Shelf.Board, listOf(ModeChip.VsAi, ModeChip.TwoPlayers)),
        ShelfGame("gomoku", R.string.game_gomoku, R.string.tagline_gomoku, Shelf.Board, listOf(ModeChip.VsAi, ModeChip.TwoPlayers)),
        ShelfGame("mancala", R.string.game_mancala, R.string.tagline_mancala, Shelf.Board, listOf(ModeChip.VsAi, ModeChip.TwoPlayers)),
        ShelfGame("ninemensmorris", R.string.game_ninemensmorris, R.string.tagline_ninemensmorris, Shelf.Board, listOf(ModeChip.VsAi, ModeChip.TwoPlayers)),
        ShelfGame("backgammon", R.string.game_backgammon, R.string.tagline_backgammon, Shelf.Board, listOf(ModeChip.VsAi, ModeChip.TwoPlayers)),
        ShelfGame("ultimatetictactoe", R.string.game_ultimatetictactoe, R.string.tagline_ultimatetictactoe, Shelf.Board, listOf(ModeChip.VsAi, ModeChip.TwoPlayers)),
        ShelfGame("battleship", R.string.game_battleship, R.string.tagline_battleship, Shelf.Board, listOf(ModeChip.VsAi, ModeChip.TwoPlayers)),
        ShelfGame("quoridor", R.string.game_quoridor, R.string.tagline_quoridor, Shelf.Board, listOf(ModeChip.VsAi, ModeChip.TwoPlayers)),
        ShelfGame("onitama", R.string.game_onitama, R.string.tagline_onitama, Shelf.Board, listOf(ModeChip.VsAi, ModeChip.TwoPlayers)),
        ShelfGame("dominoes", R.string.game_dominoes, R.string.tagline_dominoes, Shelf.Board, listOf(ModeChip.VsAi, ModeChip.TwoPlayers)),
        ShelfGame("sudoku", R.string.game_sudoku, R.string.tagline_sudoku, Shelf.Puzzles, listOf(ModeChip.Solo, ModeChip.Daily)),
        ShelfGame("minesweeper", R.string.game_minesweeper, R.string.tagline_minesweeper, Shelf.Puzzles, listOf(ModeChip.Solo, ModeChip.Daily)),
        ShelfGame("memory", R.string.game_memory, R.string.tagline_memory, Shelf.Puzzles, listOf(ModeChip.Solo, ModeChip.TwoPlayers)),
        ShelfGame("wordhunch", R.string.game_wordhunch, R.string.tagline_wordhunch, Shelf.Words, listOf(ModeChip.Solo, ModeChip.Daily)),
        ShelfGame("wordsearch", R.string.game_wordsearch, R.string.tagline_wordsearch, Shelf.Words, listOf(ModeChip.Solo, ModeChip.Daily)),
        ShelfGame("crossword", R.string.game_crossword, R.string.tagline_crossword, Shelf.Words, listOf(ModeChip.Solo, ModeChip.Daily)),
        ShelfGame("hangman", R.string.game_hangman, R.string.tagline_hangman, Shelf.Words, listOf(ModeChip.Solo)),
        ShelfGame("wordscramble", R.string.game_wordscramble, R.string.tagline_wordscramble, Shelf.Words, listOf(ModeChip.Solo)),
        ShelfGame("wordladder", R.string.game_wordladder, R.string.tagline_wordladder, Shelf.Words, listOf(ModeChip.Solo)),
        ShelfGame("connections", R.string.game_connections, R.string.tagline_connections, Shelf.Words, listOf(ModeChip.Solo)),
        ShelfGame("spellingbee", R.string.game_spellingbee, R.string.tagline_spellingbee, Shelf.Words, listOf(ModeChip.Solo)),
        ShelfGame("emojiguess", R.string.game_emojiguess, R.string.tagline_emojiguess, Shelf.Words, listOf(ModeChip.Solo)),
        ShelfGame("hanoi", R.string.game_hanoi, R.string.tagline_hanoi, Shelf.Puzzles, listOf(ModeChip.Solo)),
        ShelfGame("tile2048", R.string.game_tile2048, R.string.tagline_tile2048, Shelf.Puzzles, listOf(ModeChip.Solo)),
        ShelfGame("nonogram", R.string.game_nonogram, R.string.tagline_nonogram, Shelf.Puzzles, listOf(ModeChip.Solo)),
        ShelfGame("lightsout", R.string.game_lightsout, R.string.tagline_lightsout, Shelf.Puzzles, listOf(ModeChip.Solo)),
        ShelfGame("pegsolitaire", R.string.game_pegsolitaire, R.string.tagline_pegsolitaire, Shelf.Puzzles, listOf(ModeChip.Solo)),
        ShelfGame("fifteenpuzzle", R.string.game_fifteenpuzzle, R.string.tagline_fifteenpuzzle, Shelf.Puzzles, listOf(ModeChip.Solo)),
        ShelfGame("flow", R.string.game_flow, R.string.tagline_flow, Shelf.Puzzles, listOf(ModeChip.Solo)),
        ShelfGame("mastermind", R.string.game_mastermind, R.string.tagline_mastermind, Shelf.Puzzles, listOf(ModeChip.Solo)),
        ShelfGame("numberguess", R.string.game_numberguess, R.string.tagline_numberguess, Shelf.Puzzles, listOf(ModeChip.Solo)),
        ShelfGame("sokoban", R.string.game_sokoban, R.string.tagline_sokoban, Shelf.Puzzles, listOf(ModeChip.Solo)),
        ShelfGame("tangram", R.string.game_tangram, R.string.tagline_tangram, Shelf.Puzzles, listOf(ModeChip.Solo)),
        ShelfGame("blockblast", R.string.game_blockblast, R.string.tagline_blockblast, Shelf.Puzzles, listOf(ModeChip.Solo)),
        ShelfGame("watersort", R.string.game_watersort, R.string.tagline_watersort, Shelf.Puzzles, listOf(ModeChip.Solo)),
        ShelfGame("match3swap", R.string.game_match3swap, R.string.tagline_match3swap, Shelf.Puzzles, listOf(ModeChip.Solo)),
        ShelfGame("mahjongsolitaire", R.string.game_mahjongsolitaire, R.string.tagline_mahjongsolitaire, Shelf.Puzzles, listOf(ModeChip.Solo)),
        ShelfGame("stackfall", R.string.game_stackfall, R.string.tagline_stackfall, Shelf.Arcade, listOf(ModeChip.Solo)),
        ShelfGame("simon", R.string.game_simon, R.string.tagline_simon, Shelf.Arcade, listOf(ModeChip.Solo)),
        ShelfGame("reactionsprint", R.string.game_reactionsprint, R.string.tagline_reactionsprint, Shelf.Arcade, listOf(ModeChip.Solo)),
        ShelfGame("whackamole", R.string.game_whackamole, R.string.tagline_whackamole, Shelf.Arcade, listOf(ModeChip.Solo)),
        ShelfGame("snake", R.string.game_snake, R.string.tagline_snake, Shelf.Arcade, listOf(ModeChip.Solo)),
        ShelfGame("stacker", R.string.game_stacker, R.string.tagline_stacker, Shelf.Arcade, listOf(ModeChip.Solo)),
        ShelfGame("flappy", R.string.game_flappy, R.string.tagline_flappy, Shelf.Arcade, listOf(ModeChip.Solo)),
        ShelfGame("breakout", R.string.game_breakout, R.string.tagline_breakout, Shelf.Arcade, listOf(ModeChip.Solo)),
        ShelfGame("doodlejump", R.string.game_doodlejump, R.string.tagline_doodlejump, Shelf.Arcade, listOf(ModeChip.Solo)),
        ShelfGame("anagramrush", R.string.game_anagramrush, R.string.tagline_anagramrush, Shelf.Arcade, listOf(ModeChip.Solo)),
        ShelfGame("blackjack", R.string.game_blackjack, R.string.tagline_blackjack, Shelf.Cards, listOf(ModeChip.Solo)),
        ShelfGame("gofish", R.string.game_gofish, R.string.tagline_gofish, Shelf.Cards, listOf(ModeChip.VsAi, ModeChip.TwoPlayers)),
        ShelfGame("crazyeights", R.string.game_crazyeights, R.string.tagline_crazyeights, Shelf.Cards, listOf(ModeChip.VsAi, ModeChip.TwoPlayers)),
        ShelfGame("setgame", R.string.game_setgame, R.string.tagline_setgame, Shelf.Cards, listOf(ModeChip.Solo)),
        ShelfGame("klondike", R.string.game_klondike, R.string.tagline_klondike, Shelf.Cards, listOf(ModeChip.Solo)),
        ShelfGame("freecell", R.string.game_freecell, R.string.tagline_freecell, Shelf.Cards, listOf(ModeChip.Solo)),
        ShelfGame("tripeaks", R.string.game_tripeaks, R.string.tagline_tripeaks, Shelf.Cards, listOf(ModeChip.Solo)),
        ShelfGame("higherorlower", R.string.game_higherorlower, R.string.tagline_higherorlower, Shelf.Cards, listOf(ModeChip.Solo)),
        ShelfGame("ginrummy", R.string.game_ginrummy, R.string.tagline_ginrummy, Shelf.Cards, listOf(ModeChip.VsAi, ModeChip.TwoPlayers)),
        ShelfGame("videopoker", R.string.game_videopoker, R.string.tagline_videopoker, Shelf.Cards, listOf(ModeChip.Solo)),
        ShelfGame("cardbluff", R.string.game_cardbluff, R.string.tagline_cardbluff, Shelf.Cards, listOf(ModeChip.VsAi, ModeChip.TwoPlayers)),
        ShelfGame("farkle", R.string.game_farkle, R.string.tagline_farkle, Shelf.Dice, listOf(ModeChip.VsAi, ModeChip.TwoPlayers)),
        ShelfGame("yahtzee", R.string.game_yahtzee, R.string.tagline_yahtzee, Shelf.Dice, listOf(ModeChip.Solo)),
        ShelfGame("liarsdice", R.string.game_liarsdice, R.string.tagline_liarsdice, Shelf.Dice, listOf(ModeChip.VsAi, ModeChip.TwoPlayers)),
        ShelfGame("pig", R.string.game_pig, R.string.tagline_pig, Shelf.Dice, listOf(ModeChip.VsAi, ModeChip.TwoPlayers)),
        ShelfGame("dicepoker", R.string.game_dicepoker, R.string.tagline_dicepoker, Shelf.Dice, listOf(ModeChip.VsAi, ModeChip.TwoPlayers)),
    )

    /** Shelf -> games, grouped once (Home used to re-filter [all] per shelf per recomposition). */
    val byShelf: Map<Shelf, List<ShelfGame>> = all.groupBy { it.shelf }

    fun byId(id: String): ShelfGame? = all.firstOrNull { it.id == id }
}
