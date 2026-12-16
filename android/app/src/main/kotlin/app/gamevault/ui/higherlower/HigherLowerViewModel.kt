package app.gamevault.ui.higherlower

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.gamevault.GameVaultApp
import app.gamevault.R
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.random.Random
import app.gamevault.ui.components.ResultLine as SharedResultLine

/**
 * Holds Higher or Lower's one-seat Rust session. The UI only draws
 * [snapshot] and calls [play] (0 = Higher, 1 = Lower), [undo] and
 * [restart]; rules and stats all live in Rust.
 *
 * Higher or Lower is solo (seat 0 only), so there is no AI scheduling here:
 * `aiToMove` is never true for this game. The guard against it mirrors the
 * other turn-game ViewModels and keeps the shared screen contract honest.
 * Difficulty is ignored by the core, so no level is passed to the session.
 *
 * [scores] is the live score (one entry), recomputed from every board
 * snapshot like Klondike's live foundation total: the score pill shows the
 * current points, including after undo.
 */
class HigherLowerViewModel(
    private val app: GameVaultApp,
    override val setup: GameSetup,
    private val handle: SavedStateHandle = SavedStateHandle(),
) : ViewModel(),
    TurnGameViewModel {
    // Process-death history: restored seed + ops replay onto a fresh session;
    // a fresh VM seeds a new game and persists that seed immediately.
    private val history: TurnGameHistory =
        TurnGameHistory.restoreFrom(handle).let { restored ->
            if (restored.seed != 0uL) {
                restored
            } else {
                TurnGameHistory(freshSeed()).also { it.saveTo(handle) }
            }
        }

    private var session: GameSession = createSession(history.seed)

    /** True while [replayHistory] re-applies restored ops; input is blocked. */
    private var restoring: Boolean = history.actions.isNotEmpty()

    private val _snapshot = MutableStateFlow(session.snapshot())
    override val snapshot: StateFlow<GameSnapshot> = _snapshot.asStateFlow()

    private val _scores =
        MutableStateFlow(
            List(setup.names.size.coerceAtLeast(1)) { scoreOf(_snapshot.value) },
        )

    /** Live score since this game screen opened (one entry). */
    override val scores: StateFlow<List<Int>> = _scores.asStateFlow()

    private val _resultLine = MutableStateFlow<SharedResultLine?>(null)

    /** The result card's stat line, once the finished run is recorded. */
    override val resultLine: StateFlow<SharedResultLine?> = _resultLine.asStateFlow()

    private val _feedback = Channel<FeedbackEvent>(Channel.BUFFERED)
    override val feedback: Flow<FeedbackEvent> = _feedback.receiveAsFlow()

    init {
        if (restoring) {
            viewModelScope.launch { replayHistory() }
        }
    }

    override fun play(code: Int) {
        val current = _snapshot.value
        val moveCode = code.toUInt()
        if (restoring || current.aiToMove || moveCode !in current.legalMoves) return
        try {
            val next = session.play(moveCode)
            history.recordPlay(next.lastMove ?: moveCode, current.toMove.toInt())
            history.saveTo(handle)
            publish(next)
        } catch (e: GameException) {
            Log.w(TAG, "Move rejected: $e")
        }
    }

    override fun undo() {
        val prev = _snapshot.value
        if (restoring || !prev.canUndo) return
        try {
            val next = session.undo()
            history.recordUndo()
            history.saveTo(handle)
            // Scores are recomputed from the restored board in publish(), so
            // taking back the winning call takes the points (and the result
            // line) back with it.
            publish(next)
        } catch (e: GameException) {
            Log.w(TAG, "Undo rejected: $e")
        }
    }

    override fun restart() {
        if (restoring) return
        // No restartWithSeed in the Kotlin FFI bindings, so swap in a fresh
        // session for the new seed (whose snapshot replay then reproduces).
        val newSeed = freshSeed()
        val previous = session
        val fresh =
            try {
                createSession(newSeed)
            } catch (_: GameException) {
                // Never crash on restart: fall back to the current snapshot.
                runCatching { session.snapshot() }.getOrNull()?.let(::publish)
                return
            }
        session = fresh
        previous.close()
        history.onRestart(newSeed)
        history.saveTo(handle)
        publish(fresh.snapshot())
    }

    private fun createSession(seed: ULong): GameSession = GameSession(setup.kind, setup.seats(), seed, app.store)

    private fun freshSeed(): ULong = Random.nextLong().toULong().takeIf { it != 0uL } ?: 1uL

    /**
     * Re-applies the restored calls to the fresh session in order,
     * publishing each step (feedback suppressed while [restoring]) so
     * scores/result lines land as they did live. No AI seat to replay.
     */
    private suspend fun replayHistory() {
        try {
            session.setReplayMode(true)
            for (op in history.actions) {
                val next =
                    try {
                        when (op) {
                            is TurnGameOp.Play -> session.play(op.code)
                            TurnGameOp.Roll -> session.rollLudo()
                            TurnGameOp.Undo -> session.undo()
                        }
                    } catch (e: GameException) {
                        Log.w(TAG, "Restore replay stopped: $e")
                        null
                    }
                if (next == null) break
                publish(next)
            }
        } finally {
            runCatching { session.setReplayMode(false) }
            restoring = false
        }
    }

    private fun publish(next: GameSnapshot) {
        val prev = _snapshot.value
        _snapshot.value = next
        val score = scoreOf(next)
        _scores.update { list -> List(list.size.coerceAtLeast(1)) { score } }
        if (!restoring) higherLowerFeedbackFor(prev, next)?.let { _feedback.trySend(it) }
        if (next.result == null) _resultLine.value = null
        if (next.result != null && prev.result == null) {
            _resultLine.value = higherLowerResultLine(next)
            app.notifyStatsChanged()
        }
    }

    override fun onCleared() {
        session.close()
    }

    companion object {
        private const val TAG = "HigherLower"

        fun factory(
            app: GameVaultApp,
            setup: GameSetup,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { HigherLowerViewModel(app, setup, runCatching { createSavedStateHandle() }.getOrDefault(SavedStateHandle())) }
        }
    }
}

/** The feedback to give when the board goes from [prev] to [next], if any. */
fun higherLowerFeedbackFor(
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
 * The result card's stat line for a finished Higher or Lower snapshot: the
 * best streak and final score, read back from the board (Hangman's
 * revealed-state pattern).
 */
fun higherLowerResultLine(snapshot: GameSnapshot): SharedResultLine? {
    if (snapshot.result == null) return null
    val board = snapshot.board as? BoardView.HigherOrLower
    return if (board != null) {
        SharedResultLine.Record(R.string.result_best_streak_score, board.bestStreak.toInt(), board.score.toInt())
    } else {
        SharedResultLine.Record(R.string.result_game_complete_calls, snapshot.moveCount.toInt())
    }
}

/**
 * The live score for [snapshot], read from the board's own `score`. A board
 * variant the screen cannot render yet yields 0 rather than a stale total.
 */
private fun scoreOf(snapshot: GameSnapshot): Int = (snapshot.board as? BoardView.HigherOrLower)?.score?.toInt() ?: 0
