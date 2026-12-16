package app.gamevault.ui.pegsolitaire

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.gamevault.GameVaultApp
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.GameException
import app.gamevault.core.GameOutcome
import app.gamevault.core.GameSession
import app.gamevault.core.GameSnapshot
import app.gamevault.core.PlayerResult
import app.gamevault.feedback.FeedbackEvent
import app.gamevault.ui.GameSetup
import app.gamevault.ui.TurnGameHistory
import app.gamevault.ui.TurnGameOp
import app.gamevault.ui.TurnGameViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlin.random.Random
import app.gamevault.ui.components.ResultLine as SharedResultLine

/** Pegs on the board before the first jump (33 holes, centre empty). */
private const val TOTAL_PEGS = 32

/**
 * Holds Peg Solitaire's one-seat Rust session. The UI only draws
 * [snapshot] and calls [play] (jump code `from * 33 + to`, hole indices
 * 0–32), [undo] and [restart]; rules and stats all live in Rust.
 *
 * Peg Solitaire is solo (seat 0 only), so there is no AI scheduling here:
 * `aiToMove` is never true for this game. The guard against it mirrors the
 * other turn-game ViewModels and keeps the shared screen contract honest.
 * [scores] is the jumps made so far, `listOf(32 - pegsLeft)`, recomputed
 * from the board on every publish so undo and restart stay correct with
 * no win bookkeeping.
 */
class PegSolitaireViewModel(
    private val app: GameVaultApp,
    override val setup: GameSetup,
    private val handle: SavedStateHandle,
) : ViewModel(),
    TurnGameViewModel {
    private val history = TurnGameHistory.restoreFrom(handle).also { restored ->
        if (restored.seed == 0uL) {
            restored.seed = Random.nextLong().toULong()
            restored.saveTo(handle)
        }
    }

    private var session: GameSession = newSession(history.seed)

    /** True while [init] replays the restored history; input is blocked meanwhile. */
    private var replaying = false

    private val _snapshot = MutableStateFlow(session.snapshot())
    override val snapshot: StateFlow<GameSnapshot> = _snapshot.asStateFlow()

    private val _scores = MutableStateFlow(List(setup.names.size.coerceAtLeast(1)) { 0 })

    /** Jumps made this game: `32 - pegsLeft` (one entry, solo seat). */
    override val scores: StateFlow<List<Int>> = _scores.asStateFlow()

    private val _resultLine = MutableStateFlow<SharedResultLine?>(null)

    /** The result card's stat line (pegs left / jumps), once the game ends. */
    override val resultLine: StateFlow<SharedResultLine?> = _resultLine.asStateFlow()

    private val _feedback = Channel<FeedbackEvent>(Channel.BUFFERED)
    override val feedback: Flow<FeedbackEvent> = _feedback.receiveAsFlow()

    init {
        replayHistory()
    }

    override fun play(code: Int) {
        if (replaying) return
        val current = _snapshot.value
        val moveCode = code.toUInt()
        if (current.aiToMove || moveCode !in current.legalMoves) return
        try {
            val next = session.play(moveCode)
            publish(next)
            history.recordPlay(next.lastMove ?: moveCode, current.toMove.toInt())
            history.saveTo(handle)
        } catch (e: GameException) {
            Log.w(TAG, "Move rejected: $e")
        }
    }

    override fun undo() {
        if (replaying) return
        val prev = _snapshot.value
        if (!prev.canUndo) return
        try {
            // publish recomputes scores from the restored board, so taking
            // back the final jump also takes back its count.
            val next = session.undo()
            publish(next)
            history.recordUndo()
            history.saveTo(handle)
        } catch (e: GameException) {
            Log.w(TAG, "Undo rejected: $e")
        }
    }

    override fun restart() {
        if (replaying) return
        try {
            val newSeed = Random.nextLong().toULong()
            val fresh = newSession(newSeed)
            val old = session
            session = fresh
            old.close()
            history.onRestart(newSeed)
            history.saveTo(handle)
            publish(fresh.snapshot())
        } catch (_: GameException) {
            // Never crash on restart: fall back to the current snapshot.
            runCatching { session.snapshot() }.getOrNull()?.let(::publish)
        }
    }

    private fun newSession(seed: ULong): GameSession = GameSession(setup.kind, setup.seats(), seed, app.store)

    private fun replayHistory() {
        val ops = history.actions
        if (ops.isEmpty()) return
        replaying = true
        var last: GameSnapshot? = null
        var failed = false
        try {
            session.setReplayMode(true)
            for (op in ops) {
                last = when (op) {
                    is TurnGameOp.Play -> session.play(op.code)

                    // Roll ops are never recorded for Peg Solitaire.
                    TurnGameOp.Roll -> session.rollLudo()

                    TurnGameOp.Undo -> session.undo()
                }
            }
        } catch (e: GameException) {
            Log.w(TAG, "Restore replay failed: $e")
            failed = true
        } finally {
            runCatching { session.setReplayMode(false) }
            replaying = false
        }
        if (failed) {
            resetSession(history.seed)
        } else {
            last?.let(::publish)
        }
    }

    /** Drops a failed replay: a fresh session with the same seed and no ops. */
    private fun resetSession(seed: ULong) {
        val fresh = newSession(seed)
        val old = session
        session = fresh
        old.close()
        history.onRestart(seed)
        history.saveTo(handle)
        publish(fresh.snapshot())
    }

    private fun publish(next: GameSnapshot) {
        val prev = _snapshot.value
        _snapshot.value = next
        pegSolitaireFeedbackFor(prev, next)?.let { _feedback.trySend(it) }
        (next.board as? BoardView.PegSolitaire)?.let { board ->
            _scores.value = listOf(jumpsMade(board.pegsLeft.toInt()))
        }
        if (next.result == null) _resultLine.value = null
        if (next.result != null && prev.result == null) {
            _resultLine.value = pegSolitaireResultLine(next)
            app.notifyStatsChanged()
        }
    }

    override fun onCleared() {
        session.close()
    }

    companion object {
        private const val TAG = "PegSolitaire"

        fun factory(
            app: GameVaultApp,
            setup: GameSetup,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { PegSolitaireViewModel(app, setup, createSavedStateHandle()) }
        }
    }
}

/** Jumps made from a pegs-left count: each jump removes exactly one peg. */
private fun jumpsMade(pegsLeft: Int): Int = (TOTAL_PEGS - pegsLeft).coerceIn(0, TOTAL_PEGS)

/** The feedback to give when the board goes from [prev] to [next], if any. */
fun pegSolitaireFeedbackFor(
    prev: GameSnapshot,
    next: GameSnapshot,
): FeedbackEvent? = when {
    next.result != null && prev.result == null -> {
        when (next.result) {
            PlayerResult.WON -> FeedbackEvent.Victory
            PlayerResult.LOST -> FeedbackEvent.Defeat
            else -> FeedbackEvent.Draw
        }
    }

    next.moveCount > prev.moveCount -> {
        FeedbackEvent.Move
    }

    else -> {
        null
    }
}

/**
 * The result card's stat line for a finished Peg Solitaire snapshot:
 * "One peg left · N jumps" on a win, "N pegs left · no jumps remain" on
 * a loss. Peg Solitaire is a 1-seat solo game, so there is no
 * streak/record line to show.
 */
fun pegSolitaireResultLine(snapshot: GameSnapshot): SharedResultLine? {
    if (snapshot.result == null) return null
    val board = snapshot.board as? BoardView.PegSolitaire
    val jumps = board?.let { jumpsMade(it.pegsLeft.toInt()) } ?: snapshot.moveCount.toInt()
    return when {
        snapshot.outcome is GameOutcome.Won -> SharedResultLine.Record(R.string.result_one_peg_left_jumps, jumps)
        board != null -> SharedResultLine.Record(R.string.result_pegs_left_no_jumps, board.pegsLeft.toInt())
        else -> SharedResultLine.Record(R.string.result_game_complete_jumps, jumps)
    }
}
