package app.gamevault.ui.tictactoe

import android.view.KeyEvent
import app.gamevault.core.BoardView
import app.gamevault.core.Controller
import app.gamevault.core.Difficulty
import app.gamevault.core.GameKind
import app.gamevault.core.GameOutcome
import app.gamevault.core.GameSnapshot
import app.gamevault.core.Mark
import app.gamevault.core.PlayMode
import app.gamevault.core.PlayerResult
import app.gamevault.core.SeatSetup
import app.gamevault.feedback.FeedbackEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TicTacToeLogicTest {
    private val you = SeatSetup("You", Controller.Human)
    private val ai = SeatSetup("AI", Controller.Ai(Difficulty.HARD))
    private val xo = listOf("X", "O")

    private fun snap(
        seats: List<SeatSetup> = listOf(you, ai),
        toMove: Int = 0,
        moves: Int = 0,
        outcome: GameOutcome = GameOutcome.Ongoing,
        result: PlayerResult? = null,
        revision: Long = 0,
    ) = GameSnapshot(
        kind = GameKind.TIC_TAC_TOE,
        seats = seats,
        toMove = toMove.toUByte(),
        outcome = outcome,
        result = result,
        moveCount = moves.toUInt(),
        lastMove = null,
        legalMoves = emptyList(),
        canUndo = moves > 0,
        aiToMove = seats[toMove].controller is Controller.Ai && outcome == GameOutcome.Ongoing,
        revision = revision.toULong(),
        board = BoardView.TicTacToe(List(9) { Mark.EMPTY }, ByteArray(0)),
    )

    @Test
    fun feedbackForMovesAndResults() {
        assertEquals(FeedbackEvent.Move, feedbackFor(snap(moves = 0), snap(moves = 1)))
        assertEquals(FeedbackEvent.Victory, feedbackFor(snap(moves = 4), snap(moves = 5, result = PlayerResult.WON)))
        assertEquals(FeedbackEvent.Defeat, feedbackFor(snap(moves = 5), snap(moves = 6, result = PlayerResult.LOST)))
        assertEquals(FeedbackEvent.Draw, feedbackFor(snap(moves = 8), snap(moves = 9, result = PlayerResult.DRAW)))
    }

    @Test
    fun noFeedbackForUndoRestartOrRepeats() {
        assertNull(feedbackFor(snap(moves = 3), snap(moves = 1)))
        assertNull(feedbackFor(snap(moves = 5, result = PlayerResult.WON), snap(moves = 0)))
        assertNull(feedbackFor(snap(moves = 5, result = PlayerResult.WON), snap(moves = 5, result = PlayerResult.WON)))
    }

    @Test
    fun statusVsAi() {
        assertEquals(TurnStatus.YourTurn("X"), turnStatus(snap(), PlayMode.VS_AI, xo))
        assertEquals(TurnStatus.AiThinking("AI"), turnStatus(snap(toMove = 1), PlayMode.VS_AI, xo))
        // The person plays O: their turn shows O, not X.
        assertEquals(TurnStatus.YourTurn("O"), turnStatus(snap(seats = listOf(ai, you), toMove = 1), PlayMode.VS_AI, xo))
        assertEquals(TurnStatus.YouWon, turnStatus(snap(outcome = GameOutcome.Won(0u)), PlayMode.VS_AI, xo))
        assertEquals(TurnStatus.OpponentWon("AI"), turnStatus(snap(outcome = GameOutcome.Won(1u)), PlayMode.VS_AI, xo))
        assertEquals(TurnStatus.Draw, turnStatus(snap(outcome = GameOutcome.Draw), PlayMode.VS_AI, xo))
    }

    @Test
    fun statusLocal() {
        val seats = listOf(SeatSetup("Ana", Controller.Human), SeatSetup("Ben", Controller.Human))
        assertEquals(TurnStatus.TurnOf("Ben", "O"), turnStatus(snap(seats = seats, toMove = 1), PlayMode.LOCAL, xo))
        assertEquals(TurnStatus.NamedWinner("Ana"), turnStatus(snap(seats = seats, outcome = GameOutcome.Won(0u)), PlayMode.LOCAL, xo))
    }

    @Test
    fun digitKeysMapToCells() {
        assertEquals(0, cellForKey(KeyEvent.KEYCODE_1))
        assertEquals(8, cellForKey(KeyEvent.KEYCODE_9))
        assertEquals(4, cellForKey(KeyEvent.KEYCODE_NUMPAD_5))
        assertNull(cellForKey(KeyEvent.KEYCODE_0))
        assertNull(cellForKey(KeyEvent.KEYCODE_A))
    }

    @Test
    fun cellPositionsAreOneBased() {
        assertEquals(1 to 1, cellPosition(0))
        assertEquals(1 to 2, cellPosition(1))
        assertEquals(3 to 3, cellPosition(8))
    }
}
