package app.gamevault.ui.fifteenpuzzle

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
import app.gamevault.core.BoardView
import app.gamevault.core.GameException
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
 * Holds one 15 Puzzle session. The UI only draws [snapshot] and calls
 * [play], [undo] and [restart]; rules, the scramble and results live in Rust.
 *
 * 15 Puzzle is solo (one seat, no AI), so there is no AI scheduling here:
 * `aiToMove` is never true for this game (the guard in [play] mirrors the
 * other turn-game ViewModels). [scores] is the live move count,
 * `listOf(moves)` from the board view (spec: scores = listOf(moves)); the
 * result card's stat line is a plain [SharedResultLine.Record]
 * ("Solved · N moves").
 *
 * Move codes are tapped tile positions 0–15 (row-major); the screen
 * translates taps, swipes and arrow keys to that code.
 *
 * The board view assumed here is `BoardView.FifteenPuzzle(tiles, moves)`:
 * `tiles` is a `List<UByte>` of length 16 (0 = blank, else tile 1–15) and
 * `moves` is a `UShort`. The difficulty tier reaches the core as
 * `BoardOptions.level` (0 = Easy, 1 = Medium, 2 = Hard, clamped) from
 * `setup.difficulty.ordinal`, per the wave-3 spec §C5.
 */
class FifteenPuzzleViewModel(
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

    private val _scores = MutableStateFlow(listOf(boardMoves(_snapshot.value)))

    /** Live slide count: `listOf(moves)` from the board view (one seat). */
    override val scores: StateFlow<List<Int>> = _scores.asStateFlow()

    private val _resultLine = MutableStateFlow<SharedResultLine?>(null)

    /** The result card's stat line, once the finished game is recorded. */
    override val resultLine: StateFlow<SharedResultLine?> = _resultLine.asStateFlow()

    private val _feedback = Channel<FeedbackEvent>(Channel.BUFFERED)
    override val feedback: Flow<FeedbackEvent> = _feedback.receiveAsFlow()

    init {
        replayHistory()
    }

    /** Tapped tile position 0–15 (row-major); illegal ones are ignored. */
    override fun play(code: Int) {
        if (replaying) return
        val current = _snapshot.value
        val move = code.toUInt()
        if (current.result != null || current.aiToMove || move !in current.legalMoves) return
        try {
            val next = session.play(move)
            publish(next)
            history.recordPlay(next.lastMove ?: move, current.toMove.toInt())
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
        BoardOptions(
            level =
            setup.difficulty.ordinal
                .coerceIn(0, 2)
                .toUByte(),
        ),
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

                    // Roll ops are never recorded for 15 Puzzle.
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
        fifteenFeedbackFor(prev, next)?.let { _feedback.trySend(it) }
        _scores.value = listOf(boardMoves(next))
        if (next.result == null) _resultLine.value = null
        if (next.result != null && prev.result == null) {
            _resultLine.value = fifteenResultLine(next)
            app.notifyStatsChanged()
        }
    }

    override fun onCleared() {
        session.close()
    }

    companion object {
        private const val TAG = "FifteenPuzzle"

        fun factory(
            app: GameVaultApp,
            setup: GameSetup,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { FifteenPuzzleViewModel(app, setup, createSavedStateHandle()) }
        }
    }
}

/** Current slide count from the board view, falling back to the move count. */
private fun boardMoves(snapshot: GameSnapshot): Int = (snapshot.board as? BoardView.FifteenPuzzle)?.moves?.toInt() ?: snapshot.moveCount.toInt()

/** The feedback to give when the board goes from [prev] to [next], if any. */
private fun fifteenFeedbackFor(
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
 * The result card's stat line for a finished 15 Puzzle snapshot: the slide
 * count it took to sort the tiles (the core only finishes this game by a win).
 */
private fun fifteenResultLine(snapshot: GameSnapshot): SharedResultLine {
    val moves = boardMoves(snapshot)
    return SharedResultLine.Record(R.string.result_solved_moves, moves)
}
