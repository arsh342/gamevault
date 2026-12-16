package app.gamevault.ui.numberguess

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
import app.gamevault.core.BoardOptions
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
 * Holds Number Guess's one-seat Rust session. The UI only draws [snapshot]
 * and calls [play] (the guessed value itself, 1..=100 or 1..=1000 by
 * level), [undo] and [restart]; the secret, feedback and stats all live
 * in Rust.
 *
 * Number Guess is solo (seat 0 only), so there is no AI scheduling here:
 * `aiToMove` is never true for this game. The guard against it mirrors the
 * other turn-game ViewModels and keeps the shared screen contract honest.
 * The difficulty tier reaches the core as `BoardOptions.level`
 * (0 = Easy, 1 = Medium, 2 = Hard), which picks the range and the guess cap.
 *
 * [scores] is the live guess count (one entry), per the Number Guess spec.
 */
class NumberGuessViewModel(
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

    private val _scores = MutableStateFlow(listOf(_snapshot.value.moveCount.toInt()))

    /** Guesses used in the current game (one seat, so one entry). */
    override val scores: StateFlow<List<Int>> = _scores.asStateFlow()

    private val _resultLine = MutableStateFlow<SharedResultLine?>(null)

    /** The result card's stat line (found in N guesses, or the secret), once over. */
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

    private fun createSession(seed: ULong): GameSession = GameSession.withOptions(
        setup.kind,
        setup.seats(),
        seed,
        BoardOptions(level = setup.difficulty.ordinal.toUByte()),
        app.store,
    )

    private fun freshSeed(): ULong = Random.nextLong().toULong().takeIf { it != 0uL } ?: 1uL

    /**
     * Re-applies the restored guesses to the fresh session in order,
     * publishing each step (feedback suppressed while [restoring]) so the
     * guess count/result line land as they did live. No AI seat to replay.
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
        val board = next.board as? BoardView.NumberGuess
        _scores.update { listOf((board?.guessesUsed?.toInt() ?: next.moveCount.toInt())) }
        if (!restoring) numberGuessFeedbackFor(prev, next)?.let { _feedback.trySend(it) }
        if (next.result == null) _resultLine.value = null
        if (next.result != null && prev.result == null) {
            _resultLine.value = numberGuessResultLine(next)
            app.notifyStatsChanged()
        }
    }

    override fun onCleared() {
        session.close()
    }

    companion object {
        private const val TAG = "NumberGuess"

        fun factory(
            app: GameVaultApp,
            setup: GameSetup,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { NumberGuessViewModel(app, setup, runCatching { createSavedStateHandle() }.getOrDefault(SavedStateHandle())) }
        }
    }
}

/** The feedback to give when the board goes from [prev] to [next], if any. */
fun numberGuessFeedbackFor(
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
 * The result card's stat line for a finished Number Guess snapshot: how
 * many guesses it took and the secret, revealed by the core once the
 * game is over. Number Guess is a 1-seat solo game, so there is no
 * streak/record line to show.
 */
fun numberGuessResultLine(snapshot: GameSnapshot): SharedResultLine? {
    if (snapshot.result == null) return null
    val board = snapshot.board as? BoardView.NumberGuess
    val guesses = board?.guessesUsed?.toInt() ?: snapshot.moveCount.toInt()
    val secret = board?.secret?.toInt() ?: 0
    return when {
        snapshot.outcome is GameOutcome.Won && secret != 0 ->
            SharedResultLine.Record(R.string.result_number_found_guesses, secret, guesses)

        secret != 0 ->
            SharedResultLine.Record(R.string.result_number_it_was_guesses, secret, guesses)

        snapshot.outcome is GameOutcome.Won ->
            SharedResultLine.Record(R.string.result_number_found_it_guesses, guesses)

        else -> SharedResultLine.Record(R.string.result_game_complete_guesses, guesses)
    }
}
