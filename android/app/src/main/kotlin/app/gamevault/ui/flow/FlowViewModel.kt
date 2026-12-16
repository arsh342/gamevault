package app.gamevault.ui.flow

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
 * Holds Flow's one-seat Rust session. The UI only draws [snapshot] and calls
 * [play] (tapped cell `0..rows*cols-1`, or `255` to clear the in-progress
 * path), [undo] and [restart]; rules, generation and stats all live in Rust.
 *
 * Flow is solo (seat 0 only), so there is no AI scheduling here: `aiToMove`
 * is never true for this game. The board size/pair count come from the setup
 * difficulty, passed as `BoardOptions.level` (§C5: 0 = Easy, 1 = Medium,
 * 2 = Hard). On wide (>=600dp) screens a new game starts one tier up
 * (Easy 5x5/3 -> Medium 6x6/4, Medium -> Hard 7x7/5; Hard stays at the core
 * ceiling) — see [effectiveLevel], persisted so restore replays the same
 * board. [scores] is the move count, per the Flow spec.
 */
class FlowViewModel(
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

    /**
     * Tier actually dealt, forced once at VM creation and persisted in
     * [handle]: seed+level restore must reproduce the same board, so the
     * wide-screen bump is decided from the width class at creation and then
     * stored — never re-derived from the (possibly rotated/folded) width on
     * restore, or replayed moves would land on a different board. Legacy
     * saves with moves already played have no stored level, so they keep
     * the unbumped setup tier and replay exactly as before.
     */
    private val effectiveLevel: Int = run {
        val base = setup.difficulty.ordinal.coerceIn(0, 2)
        handle.get<Int>(KEY_EFFECTIVE_LEVEL)?.coerceIn(0, 2) ?: run {
            val wideAtCreation = history.actions.isEmpty() &&
                runCatching { app.resources.configuration.screenWidthDp }.getOrDefault(0) >= 600
            val derived = if (wideAtCreation) (base + 1).coerceAtMost(2) else base
            handle[KEY_EFFECTIVE_LEVEL] = derived
            derived
        }
    }

    private var session: GameSession = newSession(history.seed)

    /** True while [init] replays the restored history; input is blocked meanwhile. */
    private var replaying = false

    private val _snapshot = MutableStateFlow(session.snapshot())
    override val snapshot: StateFlow<GameSnapshot> = _snapshot.asStateFlow()

    private val _scores = MutableStateFlow(listOf(_snapshot.value.moveCount.toInt()))

    /** Taps this game so far (snapshot move count, not stored separately). */
    override val scores: StateFlow<List<Int>> = _scores.asStateFlow()

    private val _resultLine = MutableStateFlow<SharedResultLine?>(null)

    /** The result card's stat line, once every colour is connected. */
    override val resultLine: StateFlow<SharedResultLine?> = _resultLine.asStateFlow()

    private val _feedback = Channel<FeedbackEvent>(Channel.BUFFERED)
    override val feedback: Flow<FeedbackEvent> = _feedback.receiveAsFlow()

    init {
        replayHistory()
    }

    /** [code] is a tapped cell (`0..rows*cols-1`), or `255` = clear path. */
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
        BoardOptions(level = effectiveLevel.toUByte()),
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

                    // Roll ops are never recorded for Flow.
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
        flowFeedbackFor(prev, next)?.let { _feedback.trySend(it) }
        if (next.result == null) _resultLine.value = null
        if (next.result != null && prev.result == null) {
            _resultLine.value =
                if (next.outcome is GameOutcome.Won) {
                    SharedResultLine.Record(R.string.result_flow_all_connected_moves, next.moveCount.toInt())
                } else {
                    SharedResultLine.Record(R.string.result_game_over_moves, next.moveCount.toInt())
                }
            app.notifyStatsChanged()
        }
    }

    override fun onCleared() {
        session.close()
    }

    companion object {
        private const val TAG = "Flow"
        private const val KEY_EFFECTIVE_LEVEL = "flow_effective_level"

        fun factory(
            app: GameVaultApp,
            setup: GameSetup,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { FlowViewModel(app, setup, createSavedStateHandle()) }
        }
    }
}

/** The feedback to give when the board goes from [prev] to [next], if any. */
fun flowFeedbackFor(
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
