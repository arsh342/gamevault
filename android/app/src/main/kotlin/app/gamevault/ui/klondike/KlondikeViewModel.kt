package app.gamevault.ui.klondike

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
 * Holds Klondike's one-seat Rust session. The UI only draws [snapshot] and
 * calls [play] (move codes per the core table: 0 = draw/recycle,
 * 100 + col = waste to tableau, 200 = waste to foundation,
 * 300 + col = tableau to foundation, 1000 + (from * cols + to) * 16 + count
 * = tableau to tableau, 4000 + suit * cols + to = foundation to tableau),
 * [undo] and [restart]; rules and stats all live in Rust.
 *
 * Klondike is solo (seat 0 only), so there is no AI scheduling here:
 * `aiToMove` is never true for this game. The guard against it mirrors the
 * other turn-game ViewModels and keeps the shared screen contract honest.
 *
 * [scores] is the live foundation total (one entry), recomputed from every
 * board snapshot like Go Fish's live book counts: the plaques show the
 * 0–52 progress toward a solved game, including after undo.
 */
class KlondikeViewModel(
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
            List(setup.names.size.coerceAtLeast(1)) { foundationTotalOf(_snapshot.value) },
        )

    /** Live foundation total since this game screen opened (one entry). */
    override val scores: StateFlow<List<Int>> = _scores.asStateFlow()

    private val _resultLine = MutableStateFlow<SharedResultLine?>(null)

    /** The result card's stat line, once the solved game is recorded. */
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
            // Foundation totals are recomputed from the restored board in
            // publish(), so taking back the winning move takes the point
            // (and the result line) back with it.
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
     * lines land as they did live. Klondike has no AI seat to replay.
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
        val total = foundationTotalOf(next)
        _scores.update { list -> List(list.size.coerceAtLeast(1)) { total } }
        if (!restoring) klondikeFeedbackFor(prev, next)?.let { _feedback.trySend(it) }
        if (next.result == null) _resultLine.value = null
        if (next.result != null && prev.result == null) {
            _resultLine.value = klondikeResultLine(next)
            app.notifyStatsChanged()
        }
    }

    override fun onCleared() {
        session.close()
    }

    companion object {
        private const val TAG = "Klondike"

        fun factory(
            app: GameVaultApp,
            setup: GameSetup,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { KlondikeViewModel(app, setup, runCatching { createSavedStateHandle() }.getOrDefault(SavedStateHandle())) }
        }
    }
}

/** The feedback to give when the board goes from [prev] to [next], if any. */
fun klondikeFeedbackFor(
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
 * The result card's stat line for a finished Klondike snapshot: how many
 * moves the solve took (Hangman's "guesses used" pattern). Klondike is a
 * 1-seat solo game with no lose state, so in practice this is always the
 * won line; the fallback keeps a stray non-win result sheet honest.
 */
fun klondikeResultLine(snapshot: GameSnapshot): SharedResultLine? {
    if (snapshot.result == null) return null
    val moves = snapshot.moveCount.toInt()
    return when (snapshot.outcome) {
        is GameOutcome.Won -> SharedResultLine.Record(R.string.result_solved_moves, moves)
        else -> SharedResultLine.Record(R.string.result_game_complete_moves, moves)
    }
}

/**
 * Cards on the foundations (0–52) for [snapshot], summed from the board's
 * own `foundationCounts`. A board variant the screen cannot render yet
 * yields 0 rather than a stale total.
 */
private fun foundationTotalOf(snapshot: GameSnapshot): Int {
    val counts = (snapshot.board as? BoardView.Klondike)?.foundationCounts ?: return 0
    return counts.sumOf { it.toInt().coerceIn(0, 52) }.coerceIn(0, 52)
}
