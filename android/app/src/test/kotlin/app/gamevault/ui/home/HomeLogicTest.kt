package app.gamevault.ui.home

import app.gamevault.core.Difficulty
import app.gamevault.core.GameCategory
import app.gamevault.core.GameInfo
import app.gamevault.core.GameKind
import app.gamevault.core.PlayMode
import app.gamevault.core.StatEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLogicTest {
    private fun entry(bucket: String, streak: Int) = StatEntry(
        bucket = bucket, played = 5u, won = 3u, lost = 1u, drawn = 1u,
        currentStreak = streak.toUInt(), bestStreak = streak.toUInt(),
        bestTimeMs = null, bestScore = null, fewestMoves = null,
    )

    private fun info(id: String, kind: GameKind) = GameInfo(
        kind = kind, id = id, name = id, tagline = "", category = GameCategory.BOARD,
        modes = listOf(PlayMode.VS_AI), difficulties = listOf(Difficulty.EASY),
        minPlayers = 1u, maxPlayers = 2u, seatLabels = listOf("X", "O"),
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
    fun shelfHasAllTwelveGamesWithUniqueIds() {
        assertEquals(12, GameShelf.all.size)
        assertEquals(12, GameShelf.all.map { it.id }.toSet().size)
        assertNotNull(GameShelf.byId("tictactoe"))
        assertTrue(GameShelf.byId("nope") == null)
    }
}
