package app.gamevault.ui.home

import app.gamevault.core.Difficulty
import app.gamevault.core.GameCategory
import app.gamevault.core.GameInfo
import app.gamevault.core.GameKind
import app.gamevault.core.PlayMode
import app.gamevault.core.StatEntry
import app.gamevault.ui.GameScreenRoute
import app.gamevault.ui.GameScreens
import app.gamevault.ui.GameSetup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLogicTest {
    private fun entry(
        bucket: String,
        streak: Int,
    ) = StatEntry(
        bucket = bucket,
        played = 5u,
        won = 3u,
        lost = 1u,
        drawn = 1u,
        currentStreak = streak.toUInt(),
        bestStreak = streak.toUInt(),
        bestTimeMs = null,
        bestScore = null,
        fewestMoves = null,
    )

    private fun info(
        id: String,
        kind: GameKind,
    ) = GameInfo(
        kind = kind,
        id = id,
        name = id,
        tagline = "",
        category = GameCategory.BOARD,
        modes = listOf(PlayMode.VS_AI),
        difficulties = listOf(Difficulty.EASY),
        minPlayers = 1u,
        maxPlayers = 2u,
        seatLabels = listOf("X", "O"),
    )

    @Test
    fun streakIsTheBestAiBucketAndIgnoresLocal() {
        assertEquals(4, HomeLogic.currentStreak(listOf(entry("ai:easy", 2), entry("ai:hard", 4), entry("local", 9))))
        assertEquals(0, HomeLogic.currentStreak(emptyList()))
    }

    @Test
    fun playableNeedsBothCatalogAndScreen() {
        val catalog = listOf(info("tictactoe", GameKind.TIC_TAC_TOE), info("checkers", GameKind.CHECKERS))
        val playable = HomeLogic.playable(catalog) { it == "tictactoe" || it == "chess" }
        assertEquals(setOf("tictactoe"), playable.keys)
    }

    @Test
    fun everyAdvertisedScreenHasARoute() {
        assertEquals(
            setOf(
                "tictactoe",
                "fourinarow",
                "checkers",
                "dotsboxes",
                "chess",
                "ludo",
                "sudoku",
                "memory",
                "wordsearch",
                "crossword",
                "minesweeper",
                "wordhunch",
                "stackfall",
                "reversi",
                "gomoku",
                "mancala",
                "pig",
                "hanoi",
                "tile2048",
                "ninemensmorris",
                "backgammon",
                "ultimatetictactoe",
                "hangman",
                "blackjack",
                "farkle",
                "nonogram",
                "lightsout",
                "pegsolitaire",
                "fifteenpuzzle",
                "flow",
                "wordscramble",
                "wordladder",
                "gofish",
                "crazyeights",
                "mastermind",
                "yahtzee",
                "liarsdice",
                "cardbluff",
                "setgame",
                "klondike",
                "freecell",
                "simon",
                "reactionsprint",
                "whackamole",
                "snake",
                "stacker",
                "flappy",
                "breakout",
                "numberguess",
                "higherorlower",
                "sokoban",
                "tripeaks",
                "dominoes",
                "dicepoker",
                "tangram",
                "anagramrush",
                "blockblast",
                "connections",
                "watersort",
                "battleship",
                "match3swap",
                "ginrummy",
                "quoridor",
                "spellingbee",
                "videopoker",
                "onitama",
                "mahjongsolitaire",
                "doodlejump",
                "emojiguess",
            ),
            GameScreens.availableIds,
        )
        assertEquals(GameScreenRoute.TicTacToe, GameScreens.route("tictactoe"))
        assertEquals(GameScreenRoute.FourInARow, GameScreens.route("fourinarow"))
        assertEquals(GameScreenRoute.Checkers, GameScreens.route("checkers"))
        assertEquals(GameScreenRoute.DotsBoxes, GameScreens.route("dotsboxes"))
        assertEquals(GameScreenRoute.Chess, GameScreens.route("chess"))
        assertEquals(GameScreenRoute.Ludo, GameScreens.route("ludo"))
        assertEquals(GameScreenRoute.Sudoku, GameScreens.route("sudoku"))
        assertEquals(GameScreenRoute.Memory, GameScreens.route("memory"))
        assertEquals(GameScreenRoute.WordSearch, GameScreens.route("wordsearch"))
        assertEquals(GameScreenRoute.Minesweeper, GameScreens.route("minesweeper"))
        assertEquals(GameScreenRoute.WordHunch, GameScreens.route("wordhunch"))
        assertEquals(GameScreenRoute.Stackfall, GameScreens.route("stackfall"))
    }

    @Test
    fun unavailableGameIdsAreNotAdvertised() {
        assertTrue(GameScreens.has("ludo"))
        assertTrue(GameScreens.has("wordhunch"))
        assertTrue(GameScreens.has("stackfall"))
        assertTrue(!GameScreens.has("unknown"))
        assertEquals(null, GameScreens.route("unknown"))
    }

    @Test
    fun soloGameWithoutSeatLabelsGetsExactlyOneSeat() {
        // WordHunch: category WORD, no seat labels — setup must still produce the
        // single seat the Rust core requires, or GameSession construction throws.
        val info =
            GameInfo(
                kind = GameKind.WORD_HUNCH,
                id = "wordhunch",
                name = "WordHunch",
                tagline = "",
                category = GameCategory.WORD,
                modes = listOf(PlayMode.SOLO),
                difficulties = listOf(Difficulty.EASY),
                minPlayers = 1u,
                maxPlayers = 1u,
                seatLabels = emptyList(),
            )
        val setup =
            GameSetup.of(
                info = info,
                mode = PlayMode.SOLO,
                humanSeat = 0,
                difficulty = Difficulty.MEDIUM,
                you = "You",
                aiName = "AI",
                localNames = emptyList(),
            )
        assertEquals(1, setup.seats().size)
    }

    @Test
    fun shelfHasAllGamesWithUniqueIds() {
        assertEquals(69, GameShelf.all.size)
        assertEquals(
            69,
            GameShelf.all
                .map { it.id }
                .toSet()
                .size,
        )
        assertNotNull(GameShelf.byId("tictactoe"))
        assertTrue(GameShelf.byId("nope") == null)
        // Shelf counts after the category audit: Pig and Dice Poker are dice
        // games, TriPeaks is card solitaire, Dominoes is a tile-chain board
        // game, and Mahjong Solitaire is a tile-matching puzzle.
        assertEquals(16, GameShelf.all.count { it.shelf == Shelf.Board })
        assertEquals(18, GameShelf.all.count { it.shelf == Shelf.Puzzles })
        assertEquals(9, GameShelf.all.count { it.shelf == Shelf.Words })
        assertEquals(10, GameShelf.all.count { it.shelf == Shelf.Arcade })
        assertEquals(11, GameShelf.all.count { it.shelf == Shelf.Cards })
        assertEquals(5, GameShelf.all.count { it.shelf == Shelf.Dice })
        assertEquals(Shelf.Dice, GameShelf.byId("dicepoker")?.shelf)
        assertEquals(Shelf.Dice, GameShelf.byId("pig")?.shelf)
        assertEquals(Shelf.Cards, GameShelf.byId("tripeaks")?.shelf)
        assertEquals(Shelf.Board, GameShelf.byId("dominoes")?.shelf)
        assertEquals(Shelf.Puzzles, GameShelf.byId("mahjongsolitaire")?.shelf)
    }
}
