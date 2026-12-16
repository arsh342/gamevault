package app.gamevault.ui.puzzle

import app.gamevault.core.Difficulty
import app.gamevault.core.GameCategory
import app.gamevault.core.GameInfo
import app.gamevault.core.GameKind
import app.gamevault.core.PlayMode
import app.gamevault.core.PuzzleLevel
import app.gamevault.core.PuzzleMode
import app.gamevault.data.RecentGame
import app.gamevault.ui.GameSetup
import app.gamevault.ui.SetupChoices
import org.junit.Assert.assertEquals
import org.junit.Test

class PuzzleSetupLogicTest {
    private fun info(
        id: String,
        kind: GameKind,
    ) = GameInfo(
        kind = kind,
        id = id,
        name = id,
        tagline = "",
        category = GameCategory.PUZZLE,
        modes = listOf(PlayMode.SOLO),
        difficulties = listOf(Difficulty.EASY, Difficulty.MEDIUM, Difficulty.HARD),
        minPlayers = 1u,
        maxPlayers = if (id == "memory") 2u else 1u,
        seatLabels = emptyList(),
    )

    @Test
    fun sudokuAcceptsExpertAndFallsBackToAnAvailableLevel() {
        // Levels come from the Rust core in production; JVM tests inject the same contract.
        val levelsFor = { kind: GameKind ->
            if (kind == GameKind.SUDOKU) {
                listOf(PuzzleLevel.EASY, PuzzleLevel.MEDIUM, PuzzleLevel.HARD, PuzzleLevel.EXPERT)
            } else {
                listOf(PuzzleLevel.EASY, PuzzleLevel.MEDIUM, PuzzleLevel.HARD)
            }
        }
        val sudoku = info("sudoku", GameKind.SUDOKU)
        assertEquals(
            PuzzleLevel.EXPERT,
            PuzzleSetupLogic.level(sudoku, SetupChoices(puzzleLevel = PuzzleLevel.EXPERT), levelsFor),
        )

        val minesweeper = info("minesweeper", GameKind.MINESWEEPER)
        assertEquals(
            PuzzleLevel.EASY,
            PuzzleSetupLogic.level(minesweeper, SetupChoices(puzzleLevel = PuzzleLevel.EXPERT), levelsFor),
        )
    }

    @Test
    fun setupMapsMemoryModeAndOptionsToPuzzleContractAndRecentGame() {
        val memory = info("memory", GameKind.MEMORY)
        val setup =
            GameSetup.of(
                info = memory,
                mode = PlayMode.LOCAL,
                humanSeat = 0,
                difficulty = Difficulty.EASY,
                you = "Ari",
                aiName = "AI",
                localNames = emptyList(),
                puzzleMode = PuzzleMode.TWO_PLAYER,
                puzzleLevel = PuzzleLevel.HARD,
                noGuess = true,
                questionMarks = false,
                wordTheme = "space",
            )

        assertEquals(PlayMode.LOCAL, setup.mode)
        assertEquals(listOf("Ari", "Player 2"), setup.names)
        assertEquals(PuzzleMode.TWO_PLAYER, setup.puzzleMode)
        assertEquals(true, setup.puzzleOptions().noGuess)
        assertEquals(false, setup.puzzleOptions().questionMarks)
        assertEquals("space", setup.puzzleOptions().wordTheme)
        assertEquals(setup.puzzleMode, setup.toRecent().puzzleMode)
        assertEquals(setup.puzzleLevel, setup.toRecent().puzzleLevel)
    }

    @Test
    fun recentPuzzleDefaultsKeepExistingSavedGamesCompatible() {
        val recent = RecentGame("sudoku", PlayMode.SOLO, 0, Difficulty.EASY, emptyList())

        assertEquals(PuzzleLevel.EASY, recent.puzzleLevel)
        assertEquals(PuzzleMode.SOLO, recent.puzzleMode)
        assertEquals(false, recent.noGuess)
        assertEquals(true, recent.questionMarks)
        assertEquals(null, recent.wordTheme)
    }

    @Test
    fun setupNormalizesModesForPuzzleSessions() {
        val sudoku =
            GameSetup.of(
                info("sudoku", GameKind.SUDOKU),
                PlayMode.SOLO,
                0,
                Difficulty.EASY,
                "Ari",
                "AI",
                emptyList(),
            )
        val memory =
            GameSetup.of(
                info("memory", GameKind.MEMORY),
                PlayMode.LOCAL,
                0,
                Difficulty.EASY,
                "Ari",
                "AI",
                emptyList(),
                puzzleMode = PuzzleMode.TWO_PLAYER,
            )

        assertEquals(PlayMode.SOLO, sudoku.mode)
        assertEquals(PuzzleMode.SOLO, sudoku.puzzleMode)
        assertEquals(listOf("Ari"), sudoku.names)
        assertEquals(PlayMode.LOCAL, memory.mode)
        assertEquals(PuzzleMode.TWO_PLAYER, memory.puzzleMode)
        assertEquals(listOf("Ari", "Player 2"), memory.names)
    }

    @Test
    fun onlyMemoryAllowsTwoPlayerPuzzleMode() {
        val memory = info("memory", GameKind.MEMORY)
        assertEquals(listOf(PuzzleMode.SOLO, PuzzleMode.TWO_PLAYER), PuzzleSetupLogic.modes(memory))
        assertEquals(listOf(PuzzleMode.SOLO), PuzzleSetupLogic.modes(info("sudoku", GameKind.SUDOKU)))
        assertEquals(
            PuzzleMode.SOLO,
            PuzzleSetupLogic.mode(info("sudoku", GameKind.SUDOKU), SetupChoices(puzzleMode = PuzzleMode.TWO_PLAYER)),
        )
    }
}
