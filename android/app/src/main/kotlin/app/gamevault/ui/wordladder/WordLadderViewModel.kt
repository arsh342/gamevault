package app.gamevault.ui.wordladder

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
 * Holds Word Ladder's one-seat Rust session. The UI only draws [snapshot]
 * and calls [play] (the submitted word packed 5 bits per letter, slot 0 =
 * first letter in the lowest bits — see the core), [undo] and [restart];
 * rules and stats all live in Rust.
 *
 * Word Ladder is solo (seat 0 only), so there is no AI scheduling here:
 * `aiToMove` is never true for this game. The guard against it mirrors the
 * other turn-game ViewModels and keeps the shared screen contract honest.
 * [scores] is the spec's live tally for this game: the submissions used
 * so far, one entry (recomputed from every snapshot, so undoing a step
 * takes its count back too).
 */
class WordLadderViewModel(
    private val app: GameVaultApp,
    override val setup: GameSetup,
    private val handle: SavedStateHandle = SavedStateHandle(),
) : ViewModel(),
    TurnGameViewModel {
    private val history =
        TurnGameHistory.restoreFrom(handle).also { restored ->
            if (restored.seed == 0uL && restored.actions.isEmpty()) {
                restored.seed = Random.nextLong().toULong().let { if (it == 0uL) 1uL else it }
                restored.saveTo(handle)
            }
        }
    private val session = GameSession(setup.kind, setup.seats(), history.seed, app.store)
    private var replaying = false

    private val _snapshot = MutableStateFlow(session.snapshot())
    override val snapshot: StateFlow<GameSnapshot> = _snapshot.asStateFlow()

    private val _scores = MutableStateFlow(listOf(wordLadderSteps(_snapshot.value)))

    /** Submissions used so far (one seat, so one entry). */
    override val scores: StateFlow<List<Int>> = _scores.asStateFlow()

    private val _resultLine = MutableStateFlow<SharedResultLine?>(null)

    /** The result card's stat line (the ladder and its par), once over. */
    override val resultLine: StateFlow<SharedResultLine?> = _resultLine.asStateFlow()

    private val _feedback = Channel<FeedbackEvent>(Channel.BUFFERED)
    override val feedback: Flow<FeedbackEvent> = _feedback.receiveAsFlow()

    init {
        replayHistory()
    }

    /** [code] is the packed submitted word (fits in 20 bits, so a
     * non-negative [Int] carries it exactly). */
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
            history.recordUndo()
            history.saveTo(handle)
            publish(next)
        } catch (e: GameException) {
            Log.w(TAG, "Undo rejected: $e")
        }
    }

    override fun restart() {
        if (replaying) return
        try {
            val newSeed = Random.nextLong().toULong().let { if (it == 0uL) 1uL else it }
            val next = session.restartWithSeed(newSeed)
            history.onRestart(newSeed)
            history.saveTo(handle)
            publish(next)
        } catch (_: GameException) {
            // Never crash on restart: fall back to the current snapshot.
            runCatching { session.snapshot() }.getOrNull()?.let { publish(it) }
        }
    }

    /**
     * Re-applies the recorded ops to the fresh session (built with the saved
     * seed) and publishes only the final snapshot, without recording the ops
     * again or emitting move feedback for the replay. Input is blocked via
     * [replaying] for the duration.
     */
    private fun replayHistory() {
        if (!history.isRestorable || history.actions.isEmpty()) return
        replaying = true
        try {
            session.setReplayMode(true)
            var next = _snapshot.value
            for (op in history.actions) {
                next =
                    when (op) {
                        is TurnGameOp.Play -> session.play(op.code)
                        TurnGameOp.Roll -> next
                        TurnGameOp.Undo -> session.undo()
                    }
            }
            replaying = false
            publish(next, replayed = true)
        } catch (e: GameException) {
            Log.w(TAG, "Restore replay failed: $e")
            replaying = false
            runCatching { session.snapshot() }.getOrNull()?.let { publish(it, replayed = true) }
        } finally {
            runCatching { session.setReplayMode(false) }
        }
    }

    private fun publish(
        next: GameSnapshot,
        replayed: Boolean = false,
    ) {
        val prev = _snapshot.value
        _snapshot.value = next
        _scores.value = listOf(wordLadderSteps(next))
        if (!replayed) wordLadderFeedbackFor(prev, next)?.let { _feedback.trySend(it) }
        if (next.result == null) _resultLine.value = null
        if (next.result != null && prev.result == null) {
            _resultLine.value = wordLadderResultLine(next)
            app.notifyStatsChanged()
        }
    }

    override fun onCleared() {
        session.close()
    }

    companion object {
        private const val TAG = "WordLadder"

        fun factory(
            app: GameVaultApp,
            setup: GameSetup,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                // The ActiveGame store owner's CreationExtras carry no
                // SavedStateRegistryOwner, so createSavedStateHandle() throws
                // today; the plain-handle fallback keeps fresh-game behavior
                // until the owner supplies registry extras.
                val handle = runCatching { createSavedStateHandle() }.getOrElse { SavedStateHandle() }
                WordLadderViewModel(app, setup, handle)
            }
        }
    }
}

/** Submissions used in [snapshot]: the board's step count when available,
 * else the session move count (they agree for this game). */
private fun wordLadderSteps(snapshot: GameSnapshot): Int = (snapshot.board as? BoardView.WordLadder)?.steps?.toInt() ?: snapshot.moveCount.toInt()

/** The feedback to give when the board goes from [prev] to [next], if any. */
private fun wordLadderFeedbackFor(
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
 * The result card's stat line for a finished Word Ladder snapshot:
 * `"START → TARGET in N steps (par P)"` (the spec's line shape).
 */
fun wordLadderResultLine(snapshot: GameSnapshot): SharedResultLine? {
    if (snapshot.result == null) return null
    val board = snapshot.board as? BoardView.WordLadder
    val steps = wordLadderSteps(snapshot)
    return if (board != null) {
        SharedResultLine.Record(
            R.string.result_wordladder_steps_par,
            board.start.uppercase(),
            board.target.uppercase(),
            steps,
            board.par.toInt(),
        )
    } else {
        SharedResultLine.Record(R.string.result_game_complete_steps, steps)
    }
}
