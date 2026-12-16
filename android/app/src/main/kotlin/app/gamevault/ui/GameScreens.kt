package app.gamevault.ui

/**
 * Game ids that have an Android screen. A game is playable when the core
 * catalog lists it and it has a screen here; everything else on the shelf
 * shows as "Coming soon".
 */
enum class GameScreenRoute(
    val id: String,
) {
    TicTacToe("tictactoe"),
    FourInARow("fourinarow"),
    Checkers("checkers"),
    DotsBoxes("dotsboxes"),
    Chess("chess"),
    Ludo("ludo"),
    Reversi("reversi"),
    Gomoku("gomoku"),
    Mancala("mancala"),
    Pig("pig"),
    Sudoku("sudoku"),
    Memory("memory"),
    WordSearch("wordsearch"),
    Crossword("crossword"),
    Minesweeper("minesweeper"),
    WordHunch("wordhunch"),
    Stackfall("stackfall"),
    Hanoi("hanoi"),
    Tiles2048("tile2048"),
    NineMensMorris("ninemensmorris"),
    Backgammon("backgammon"),
    UltimateTicTacToe("ultimatetictactoe"),
    Hangman("hangman"),
    Blackjack("blackjack"),
    Farkle("farkle"),
    Nonogram("nonogram"),
    LightsOut("lightsout"),
    PegSolitaire("pegsolitaire"),
    FifteenPuzzle("fifteenpuzzle"),
    Flow("flow"),
    WordScramble("wordscramble"),
    WordLadder("wordladder"),
    GoFish("gofish"),
    CrazyEights("crazyeights"),
    Mastermind("mastermind"),
    Yahtzee("yahtzee"),
    LiarsDice("liarsdice"),
    CardBluff("cardbluff"),
    SetGame("setgame"),
    Klondike("klondike"),
    FreeCell("freecell"),
    Simon("simon"),
    ReactionSprint("reactionsprint"),
    WhackAMole("whackamole"),
    Snake("snake"),
    Stacker("stacker"),
    Flappy("flappy"),
    Breakout("breakout"),
    NumberGuess("numberguess"),
    HigherOrLower("higherorlower"),
    Sokoban("sokoban"),
    TriPeaks("tripeaks"),
    Dominoes("dominoes"),
    DicePoker("dicepoker"),
    Tangram("tangram"),
    AnagramRush("anagramrush"),
    BlockBlast("blockblast"),
    Connections("connections"),
    WaterSort("watersort"),
    Battleship("battleship"),
    Match3Swap("match3swap"),
    GinRummy("ginrummy"),
    Quoridor("quoridor"),
    SpellingBee("spellingbee"),
    VideoPoker("videopoker"),
    Onitama("onitama"),
    MahjongSolitaire("mahjongsolitaire"),
    DoodleJump("doodlejump"),
    EmojiGuess("emojiguess"),
}

object GameScreens {
    val availableIds: Set<String> = GameScreenRoute.entries.mapTo(mutableSetOf()) { it.id }

    fun route(id: String): GameScreenRoute? = GameScreenRoute.entries.firstOrNull { it.id == id }

    fun has(id: String): Boolean = route(id) != null
}
