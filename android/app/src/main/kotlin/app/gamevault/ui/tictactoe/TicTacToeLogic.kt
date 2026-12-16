package app.gamevault.ui.tictactoe

import android.view.KeyEvent
import androidx.annotation.StringRes
import app.gamevault.core.Controller
import app.gamevault.core.Difficulty
import app.gamevault.core.GameOutcome
import app.gamevault.core.GameSnapshot
import app.gamevault.core.PlayMode
import app.gamevault.core.PlayerResult
import app.gamevault.core.RecordUpdate
import app.gamevault.core.StatEntry
import app.gamevault.feedback.FeedbackEvent
import app.gamevault.ui.stats.StatLabels
import app.gamevault.ui.stats.resolved

/** Pure presentation logic for Tic Tac Toe: no Android UI, unit-tested. */

/** The feedback to give when the board goes from [prev] to [next], if any. */
fun feedbackFor(prev: GameSnapshot, next: GameSnapshot): FeedbackEvent? = when {
    next.result != null && prev.result == null -> when (next.result) {
        PlayerResult.WON -> FeedbackEvent.Victory
        PlayerResult.LOST -> FeedbackEvent.Defeat
        else -> FeedbackEvent.Draw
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
    data object YouLost : TurnStatus
    data class OpponentWon(val name: String) : TurnStatus
    data class NamedWinner(val name: String) : TurnStatus
    data object Draw : TurnStatus
}

fun turnStatus(snapshot: GameSnapshot, mode: PlayMode, seatLabels: List<String>): TurnStatus {
    val seats = snapshot.seats
    return when (val outcome = snapshot.outcome) {
        is GameOutcome.Won -> {
            val winner = seats.getOrNull(outcome.seat.toInt()) ?: seats.first()
            if (mode == PlayMode.VS_AI) {
                if (winner.controller is Controller.Human) TurnStatus.YouWon else TurnStatus.OpponentWon(winner.name)
            } else {
                TurnStatus.NamedWinner(winner.name)
            }
        }

        is GameOutcome.Lost -> {
            val loser = seats.getOrNull(outcome.seat.toInt()) ?: seats.first()
            if (mode == PlayMode.VS_AI) {
                if (loser.controller is Controller.Human) TurnStatus.YouLost else TurnStatus.YouWon
            } else {
                TurnStatus.NamedWinner(seats.indices.firstOrNull { it != outcome.seat.toInt() }?.let { seats[it].name } ?: loser.name)
            }
        }

        GameOutcome.Draw -> TurnStatus.Draw

        GameOutcome.Ongoing -> {
            val seat = snapshot.toMove.toInt()
            val mover = seats.getOrNull(seat) ?: seats.first()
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

/** The stats bucket a setup's results go into (core naming: `ai:<difficulty>` or `local`). */
fun statsBucket(mode: PlayMode, difficulty: Difficulty): String = if (mode == PlayMode.VS_AI) "ai:" + difficulty.name.lowercase() else "local"

/** The stat line on the result card, with its delta. */
sealed interface ResultLine {
    /** "Streak 2 → 3", with a marigold badge when it beats the best streak. */
    data class Streak(val before: Int, val after: Int, val newBest: Boolean) : ResultLine

    /** "Streak 3 → 0" after a loss that ended a streak. */
    data class StreakEnded(val before: Int) : ResultLine

    /** A plain record line (format string resource + args), e.g. "Vs AI · Hard: 3 won, 1 lost, 2 drawn". */
    class Record(@StringRes val resId: Int, vararg val args: Any) : ResultLine {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Record) return false
            return resId == other.resId && args.contentEquals(other.args)
        }

        override fun hashCode(): Int = 31 * resId + args.contentHashCode()
    }
}

/**
 * Picks the result card's stat line from the core's [record] of the finished
 * game, the bucket's best streak before it, and the bucket's stats after it.
 */
fun resultLine(
    record: RecordUpdate?,
    bestStreakBefore: Int,
    result: PlayerResult?,
    entryAfter: StatEntry?,
    seatLabels: List<String>,
): ResultLine? {
    if (record == null) return null
    val before = record.streakBefore.toInt()
    val after = record.streakAfter.toInt()
    val recordLine = entryAfter?.let {
        val resolved = StatLabels.line(it, seatLabels).resolved()
        ResultLine.Record(resolved.resId, *resolved.args.toTypedArray())
    }
    return when {
        record.bucket == "local" -> recordLine
        result == PlayerResult.WON -> ResultLine.Streak(before, after, newBest = after >= 2 && after > bestStreakBefore)
        result == PlayerResult.LOST && before > 0 -> ResultLine.StreakEnded(before)
        else -> recordLine
    }
}
