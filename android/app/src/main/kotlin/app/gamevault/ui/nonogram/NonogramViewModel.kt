package app.gamevault.ui.nonogram

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.gamevault.GameVaultApp
import app.gamevault.R
import app.gamevault.core.BoardOptions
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

/**
 * Holds Nonogram's one-seat Rust session. The UI only draws [snapshot] and
 * calls [play] (cell index 0..rows*cols-1 to toggle filled, that plus 1000
 * to toggle a cross), [undo] and [restart]; rules, clues and stats all
 * live in Rust.
 *
 * Nonogram is solo (seat 0 only), so there is no AI scheduling here:
 * `aiToMove` is never true for this game. The guard against it mirrors the
 * other turn-game ViewModels and keeps the shared screen contract honest.
 * The difficulty tier reaches the core as `BoardOptions.level`
 * (0 = Easy, 1 = Medium, 2 = Hard), which picks the board size.
 *
 * [scores] is the live move count (one entry), per the Nonogram spec.
 */
class NonogramViewModel(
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

    private val _scores = MutableStateFlow(listOf(_snapshot.value.moveCount.toInt()))

    /** Moves played in the current game (one seat, so one entry). */
    override val scores: StateFlow<List<Int>> = _scores.asStateFlow()

    private val _resultLine = MutableStateFlow<SharedResultLine?>(null)

    /** The result card's stat line (moves used), once the picture is solved. */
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

    private fun newSession(seed: ULong): GameSession = GameSession.withOptions(
        setup.kind,
        setup.seats(),
        seed,
        BoardOptions(level = setup.difficulty.ordinal.toUByte()),
        app.store,
    )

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

                    // Roll ops are never recorded for Nonogram.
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
        _scores.value = listOf(next.moveCount.toInt())
        nonogramFeedbackFor(prev, next)?.let { _feedback.trySend(it) }
        if (next.result == null) _resultLine.value = null
        if (next.result != null && prev.result == null) {
            _resultLine.value = nonogramResultLine(next)
            app.notifyStatsChanged()
        }
    }

    override fun onCleared() {
        session.close()
    }

    companion object {
        private const val TAG = "Nonogram"

        fun factory(
            app: GameVaultApp,
            setup: GameSetup,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { NonogramViewModel(app, setup, createSavedStateHandle()) }
        }
    }
}

/** The feedback to give when the board goes from [prev] to [next], if any. */
fun nonogramFeedbackFor(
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
 * The result card's stat line for a finished Nonogram snapshot: how many
 * moves the solve took. Nonogram is a 1-seat solo game, so there is no
 * streak/record line to show.
 */
fun nonogramResultLine(snapshot: GameSnapshot): SharedResultLine? {
    if (snapshot.result == null) return null
    val moves = snapshot.moveCount.toInt()
    return if (snapshot.outcome is GameOutcome.Won) {
        SharedResultLine.Record(R.string.result_solved_moves, moves)
    } else {
        SharedResultLine.Record(R.string.result_game_complete_moves, moves)
    }
}
