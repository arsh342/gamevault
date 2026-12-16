package app.gamevault.ui.freecell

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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.random.Random
import app.gamevault.ui.components.ResultLine as SharedResultLine

/**
 * Holds FreeCell's one-seat Rust session. The UI only draws [snapshot] and
 * calls [play] (a packed `u16` move code, see below), [undo] and [restart];
 * rules and stats all live in Rust.
 *
 * FreeCell is solo (seat 0 only), so there is no AI scheduling here:
 * `aiToMove` is never true for this game. The guard against it mirrors the
 * other turn-game ViewModels and keeps the shared screen contract honest.
 *
 * [scores] is the live foundation total (cards home, 0–52, one entry) —
 * the number the plaque shows — rather than a tally of games won. It is
 * recomputed from every published board, so undo/restart correct it for
 * free. [resultLine] is a plain `Record` ("Solved · N moves", N = moves
 * played): like Hangman, a 1-seat solo game shows no streak/record line.
 *
 * Move codes (the FFI contract, mirroring the Rust packing in
 * `games/freecell.rs`): `kind<<13 | fromZone<<9 | toZone<<5 | count<<1`,
 * with zones tableau 0–7, free cells 8–11, foundations 12–15 (suit), and
 * kinds 0 = tableau→tableau (sequence), 1 = tableau→free cell,
 * 2 = free cell→tableau, 3 = tableau→foundation, 4 = free cell→foundation,
 * 5 = foundation→tableau. Single-card kinds always carry count 1.
 */
class FreeCellViewModel(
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

    private val _scores = MutableStateFlow(freeCellScores(_snapshot.value, setup))

    /** Live foundation total (cards home) since this screen opened (one seat). */
    override val scores: StateFlow<List<Int>> = _scores.asStateFlow()

    private val _resultLine = MutableStateFlow<SharedResultLine?>(null)

    /** The result card's stat line ("Solved · N moves"), once solved. */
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
            // Scores are recomputed from the restored board in publish(),
            // so taking back the solving move takes back its cards too.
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
     * Re-applies the restored ops to the fresh session in order, publishing
     * each step (feedback suppressed while [restoring]) so scores/result
     * lines land as they did live. FreeCell has no AI seat to replay.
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
        _scores.update { freeCellScores(next, setup) }
        if (!restoring) freecellFeedbackFor(prev, next)?.let { _feedback.trySend(it) }
        if (next.result == null) _resultLine.value = null
        if (next.result != null && prev.result == null) {
            _resultLine.value = freecellResultLine(next)
            app.notifyStatsChanged()
        }
    }

    override fun onCleared() {
        session.close()
    }

    companion object {
        private const val TAG = "FreeCell"

        fun factory(
            app: GameVaultApp,
            setup: GameSetup,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { FreeCellViewModel(app, setup, runCatching { createSavedStateHandle() }.getOrDefault(SavedStateHandle())) }
        }
    }
}

/**
 * The live [FreeCellViewModel.scores] for a snapshot: the foundation total
 * (sum of `BoardView.FreeCell.foundationCounts`), one entry per seat name
 * (FreeCell is 1-seat, so one entry). A missing board scores 0.
 */
fun freeCellScores(
    snapshot: GameSnapshot,
    setup: GameSetup,
): List<Int> {
    val total =
        (snapshot.board as? BoardView.FreeCell)
            ?.foundationCounts
            ?.sumOf { it.toInt() and 0xFF } ?: 0
    return List(setup.names.size.coerceAtLeast(1)) { total }
}

/** The feedback to give when the board goes from [prev] to [next], if any. */
fun freecellFeedbackFor(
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
 * The result card's stat line for a finished FreeCell snapshot: the solve
 * and how many moves it took. FreeCell is a 1-seat solo game, so there is
 * no streak/record line to show.
 */
fun freecellResultLine(snapshot: GameSnapshot): SharedResultLine? {
    if (snapshot.result == null) return null
    val moves = snapshot.moveCount.toInt()
    return when {
        snapshot.outcome is GameOutcome.Won -> SharedResultLine.Record(R.string.result_solved_moves, moves)
        else -> SharedResultLine.Record(R.string.result_game_complete_moves, moves)
    }
}
