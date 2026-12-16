package app.gamevault.ui.wordhunch

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.gamevault.GameVaultApp
import app.gamevault.core.GameException
import app.gamevault.core.GameSession
import app.gamevault.core.GameSnapshot
import app.gamevault.core.VaultStore
import app.gamevault.feedback.FeedbackEvent
import app.gamevault.ui.GameSetup
import app.gamevault.ui.TurnGameHistory
import app.gamevault.ui.TurnGameOp
import app.gamevault.ui.tictactoe.feedbackFor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

/** Owns WordHunch's Rust session and publishes only authoritative snapshots. */
class WordHunchViewModel(
    private val app: GameVaultApp,
    val setup: GameSetup,
    private val handle: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {
    private var history: TurnGameHistory =
        TurnGameHistory.restoreFrom(handle).let { restored ->
            if (restored.seed == 0uL && restored.actions.isEmpty()) {
                TurnGameHistory(Random.nextLong().toULong()).also { it.saveTo(handle) }
            } else {
                restored
            }
        }

    // Store-less while a restored history replays, so replaying a finished game
    // cannot double-record its result; swapped for a store-backed session below.
    private var session =
        createSession(history.seed, if (history.actions.isEmpty()) app.store else null)

    private var replaying = history.actions.isNotEmpty()

    private val _snapshot = MutableStateFlow(session.snapshot())
    val snapshot: StateFlow<GameSnapshot> = _snapshot.asStateFlow()

    private val _feedback = Channel<FeedbackEvent>(Channel.BUFFERED)
    val feedback: Flow<FeedbackEvent> = _feedback.receiveAsFlow()

    init {
        if (replaying) {
            viewModelScope.launch { replayHistory() }
        }
    }

    fun submit(code: UInt): Boolean {
        if (replaying || _snapshot.value.result != null) return false
        val before = _snapshot.value
        return try {
            val next = session.play(code)
            history.recordPlay(next.lastMove ?: code, before.toMove.toInt())
            history.saveTo(handle)
            publish(next)
            true
        } catch (_: GameException) {
            false
        }
    }

    /**
     * Gives up by playing the core's reserved give-up code through the same
     * submit/record path as a guess: the loss records to stats and replays
     * after process death exactly like a submitted guess. Guesses are not
     * dictionary-gated here (or in the core): any five letters can play.
     */
    fun giveUp(): Boolean = submit(GIVE_UP_CODE)

    /** Invalid guess (wrong length / already guessed): error haptic, no sound. */
    fun reject() {
        _feedback.trySend(FeedbackEvent.Reject)
    }

    fun restart() {
        if (replaying) return
        try {
            val newSeed = Random.nextLong().toULong()
            val fresh = createSession(newSeed, app.store)
            val old = session
            session = fresh
            old.close()
            history.onRestart(newSeed)
            history.saveTo(handle)
            publish(fresh.snapshot())
        } catch (_: GameException) {
            runCatching { session.snapshot() }.getOrNull()?.let(::publish)
        }
    }

    private fun createSession(
        seed: ULong,
        store: VaultStore?,
    ): GameSession = GameSession(setup.kind, setup.seats(), seed, store)

    /** Re-applies recorded human ops without publishing; stops at the first rejected op. */
    private suspend fun replayOpsInto(
        target: GameSession,
        ops: List<TurnGameOp>,
    ): Pair<GameSnapshot, Int> {
        var current = target.snapshot()
        var applied = 0
        for (op in ops) {
            currentCoroutineContext().ensureActive()
            val next =
                try {
                    when (op) {
                        is TurnGameOp.Play -> target.play(op.code)

                        TurnGameOp.Roll -> current

                        // Never recorded (this VM has no undo); required for exhaustiveness.
                        TurnGameOp.Undo -> target.undo()
                    }
                } catch (e: GameException) {
                    Log.w(TAG, "Restore replay stopped after $applied ops: $e")
                    break
                }
            current = next
            applied++
        }
        return current to applied
    }

    private suspend fun replayHistory() {
        val ops = history.actions
        if (ops.isEmpty()) return
        val seed = history.seed
        val (scratchSnap, applied) =
            try {
                session.setReplayMode(true)
                withContext(Dispatchers.Default) { replayOpsInto(session, ops) }
            } finally {
                runCatching { session.setReplayMode(false) }
            }
        var finalSnap = scratchSnap
        var finalApplied = applied
        if (scratchSnap.result == null) {
            // Swap the store-less scratch session for a store-backed one replayed
            // to the same position, so the eventual finish records exactly once.
            try {
                val live = createSession(seed, app.store)
                val (liveSnap, liveApplied) =
                    try {
                        live.setReplayMode(true)
                        withContext(Dispatchers.Default) { replayOpsInto(live, ops.take(applied)) }
                    } finally {
                        runCatching { live.setReplayMode(false) }
                    }
                val old = session
                session = live
                old.close()
                finalSnap = liveSnap
                finalApplied = liveApplied
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Restore replay: store-backed session swap failed: $e")
            }
        }
        if (finalApplied < ops.size) {
            history = TurnGameHistory(seed, ops.take(finalApplied))
        }
        history.saveTo(handle)
        replaying = false
        publish(finalSnap)
    }

    private fun publish(next: GameSnapshot) {
        val previous = _snapshot.value
        _snapshot.value = next
        feedbackFor(previous, next)?.let(_feedback::trySend)
        if (previous.result == null && next.result != null) app.notifyStatsChanged()
    }

    override fun onCleared() {
        session.close()
    }

    companion object {
        private const val TAG = "WordHunch"

        /**
         * WordHunch give-up move code. The core reserves code 0 for the
         * give-up move (packed five-letter guesses are always >= 1 << 20);
         * it decodes to the terminal Lost move, never a guess row.
         */
        val GIVE_UP_CODE = 0u

        fun factory(
            app: GameVaultApp,
            setup: GameSetup,
            handle: SavedStateHandle = SavedStateHandle(),
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { WordHunchViewModel(app, setup, handle) }
        }
    }
}
