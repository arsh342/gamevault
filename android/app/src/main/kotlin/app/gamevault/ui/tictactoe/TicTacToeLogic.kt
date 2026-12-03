package app.gamevault.ui.tictactoe

import android.view.KeyEvent
import app.gamevault.core.Controller
import app.gamevault.core.GameOutcome
import app.gamevault.core.GameSnapshot
import app.gamevault.core.PlayMode
import app.gamevault.core.PlayerResult
import app.gamevault.feedback.FeedbackEvent

/** Pure presentation logic for Tic Tac Toe: no Android UI, unit-tested. */

/** The feedback to give when the board goes from [prev] to [next], if any. */
fun feedbackFor(prev: GameSnapshot, next: GameSnapshot): FeedbackEvent? = when {
    next.result != null && prev.result == null -> when (next.result) {
        PlayerResult.WON -> FeedbackEvent.Victory
        PlayerResult.LOST -> FeedbackEvent.Defeat
        PlayerResult.DRAW, null -> FeedbackEvent.Draw
    }
    next.moveCount > prev.moveCount -> FeedbackEvent.Move
    else -> null
}

/** What the status line says. */
sealed interface TurnStatus {
    data class YourTurn(val mark: String) : TurnStatus
    data class AiThinking(val name: String) : TurnStatus
    data class TurnOf(val name: String, val mark: String) : TurnStatus
    data object YouWon : TurnStatus
    data class OpponentWon(val name: String) : TurnStatus
    data class NamedWinner(val name: String) : TurnStatus
    data object Draw : TurnStatus
}

fun turnStatus(snapshot: GameSnapshot, mode: PlayMode, seatLabels: List<String>): TurnStatus {
    val seats = snapshot.seats
    return when (val outcome = snapshot.outcome) {
        is GameOutcome.Won -> {
            val winner = seats[outcome.seat.toInt()]
            if (mode == PlayMode.VS_AI) {
                if (winner.controller is Controller.Human) TurnStatus.YouWon else TurnStatus.OpponentWon(winner.name)
            } else {
                TurnStatus.NamedWinner(winner.name)
            }
        }
        GameOutcome.Draw -> TurnStatus.Draw
        GameOutcome.Ongoing -> {
            val seat = snapshot.toMove.toInt()
            val mover = seats[seat]
            val mark = seatLabels.getOrElse(seat) { "" }
            when {
                mover.controller is Controller.Ai -> TurnStatus.AiThinking(mover.name)
                mode == PlayMode.VS_AI -> TurnStatus.YourTurn(mark)
                else -> TurnStatus.TurnOf(mover.name, mark)
            }
        }
    }
}

/** Hardware keyboard: 1–9 (top row or number pad) pick cells 0–8, row by row. */
fun cellForKey(keyCode: Int): Int? = when (keyCode) {
    in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 -> keyCode - KeyEvent.KEYCODE_1
    in KeyEvent.KEYCODE_NUMPAD_1..KeyEvent.KEYCODE_NUMPAD_9 -> keyCode - KeyEvent.KEYCODE_NUMPAD_1
    else -> null
}

/** Row and column (both from 1) of a cell, for TalkBack. */
fun cellPosition(cell: Int): Pair<Int, Int> = (cell / 3 + 1) to (cell % 3 + 1)
