package app.gamevault.ui.mastermind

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
import kotlinx.coroutines.flow.update
import kotlin.random.Random
import app.gamevault.ui.components.ResultLine as SharedResultLine

/**
 * Colour-name string resources by peg colour index (0–5), matching the fixed
 * palette in `MastermindScreen` so colour is never the only label. The VM
 * only exposes these ids and colour indices: the screen resolves the names
 * at composition, so nested colour names localize correctly.
 */
internal val mastermindColorResIds = listOf(
    R.string.common_color_red,
    R.string.common_color_orange,
    R.string.common_color_yellow,
    R.string.common_color_green,
    R.string.common_color_blue,
    R.string.common_color_purple,
)

/** Colour indices (0–5) of a revealed code, for the screen to name via [mastermindColorResIds]. */
internal fun mastermindCodeColorIndices(code: List<UByte>): List<Int> = code.map { it.toInt().coerceIn(0, mastermindColorResIds.lastIndex) }

/**
 * Holds Mastermind's one-seat Rust session. The UI only draws [snapshot]
 * and calls [play] (a guess packed base-six: `((c0 * 6 + c1) * 6 + c2) * 6 + c3`),
 * [undo] and [restart]; rules and stats all live in Rust.
 *
 * Mastermind is solo (seat 0 only), so there is no AI scheduling here:
 * `aiToMove` is never true for this game. The guard against it mirrors the
 * other turn-game ViewModels and keeps the shared screen contract honest.
 * [scores] is the wins-since-open pattern used by the other turn games:
 * one entry, counting games won since this screen opened.
 */
class MastermindViewModel(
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

    private val _scores = MutableStateFlow(List(setup.names.size.coerceAtLeast(1)) { 0 })

    /** Wins since this game screen opened (one seat, so one entry). */
    override val scores: StateFlow<List<Int>> = _scores.asStateFlow()

    private val _resultLine = MutableStateFlow<SharedResultLine?>(null)

    /**
     * The result card's guess-count line, once the game ends. When the code
     * is revealed the screen builds the code line at composition instead
     * (see [mastermindResultLine]).
     */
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
            history.recordUndo()
            history.saveTo(handle)
            // Taking back the winning guess takes back its point too.
            val outcome = prev.outcome
            if (outcome is GameOutcome.Won && next.outcome !is GameOutcome.Won) {
                addScore(outcome.seat.toInt(), -1)
            }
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
        if (!replayed) mastermindFeedbackFor(prev, next)?.let { _feedback.trySend(it) }
        if (next.result == null) _resultLine.value = null
        if (next.result != null && prev.result == null) {
            (next.outcome as? GameOutcome.Won)?.let { addScore(it.seat.toInt(), 1) }
            _resultLine.value = mastermindResultLine(next)
            app.notifyStatsChanged()
        }
    }

    private fun addScore(
        seat: Int,
        delta: Int,
    ) {
        _scores.update { list ->
            list.mapIndexed { i, v -> if (i == seat) (v + delta).coerceAtLeast(0) else v }
        }
    }

    override fun onCleared() {
        session.close()
    }

    companion object {
        private const val TAG = "Mastermind"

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
                MastermindViewModel(app, setup, handle)
            }
        }
    }
}

/** The feedback to give when the board goes from [prev] to [next], if any. */
fun mastermindFeedbackFor(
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
 * The result card's stat line for a finished Mastermind snapshot: how many
 * guesses it took (Hangman's line). Mastermind is a 1-seat solo game, so
 * there is no streak/record line to show.
 *
 * When the code is revealed this returns null on purpose: the code line
 * nests localized colour names, which only the screen can build at
 * composition — from the snapshot board's code indices via
 * [mastermindCodeColorIndices] — so the screen substitutes that line.
 */
fun mastermindResultLine(snapshot: GameSnapshot): SharedResultLine? {
    if (snapshot.result == null) return null
    val guesses = snapshot.moveCount.toInt()
    val code = (snapshot.board as? BoardView.Mastermind)?.code?.takeIf { it.size == 4 }
    return when {
        code != null -> null
        snapshot.outcome is GameOutcome.Won -> SharedResultLine.Record(R.string.result_solved_in_guesses, guesses)
        else -> SharedResultLine.Record(R.string.result_game_complete_guesses_used, guesses)
    }
}
