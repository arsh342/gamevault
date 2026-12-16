package app.gamevault.ui.ludo

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.gamevault.GameVaultApp
import app.gamevault.core.GameException
import app.gamevault.core.GameOutcome
import app.gamevault.core.GameSession
import app.gamevault.core.GameSnapshot
import app.gamevault.feedback.FeedbackEvent
import app.gamevault.ui.GameSetup
import app.gamevault.ui.TurnGameHistory
import app.gamevault.ui.TurnGameOp
import app.gamevault.ui.TurnGameViewModel
import app.gamevault.ui.components.ResultLine
import app.gamevault.ui.components.resultLineFor
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.tictactoe.feedbackFor
import app.gamevault.ui.tictactoe.statsBucket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

class LudoViewModel(
    private val app: GameVaultApp,
    override val setup: GameSetup,
    private val handle: SavedStateHandle = SavedStateHandle(),
) : ViewModel(),
    TurnGameViewModel {
    private val history = TurnGameHistory.restoreFrom(handle)
    private val seed: ULong =
        if (history.seed != 0uL || history.actions.isNotEmpty()) {
            history.seed
        } else {
            Random.nextLong().toULong().also {
                history.seed = it
                history.saveTo(handle)
            }
        }
    private var session = GameSession(setup.kind, setup.seats(), seed, app.store)
    private var restoring = history.actions.isNotEmpty()
    private val _snapshot = MutableStateFlow(session.snapshot())
    override val snapshot: StateFlow<GameSnapshot> = _snapshot.asStateFlow()

    private val _scores = MutableStateFlow(List(setup.names.size) { 0 })
    override val scores: StateFlow<List<Int>> = _scores.asStateFlow()
    private val _resultLine = MutableStateFlow<ResultLine?>(null)
    override val resultLine: StateFlow<ResultLine?> = _resultLine.asStateFlow()
    private val _feedback = Channel<FeedbackEvent>(Channel.BUFFERED)
    override val feedback: Flow<FeedbackEvent> = _feedback.receiveAsFlow()
    private var aiJob: Job? = null
    private var bestStreak = 0
    private val bucket = statsBucket(setup.mode, setup.difficulty)

    init {
        viewModelScope.launch {
            bestStreak = withContext(Dispatchers.IO) { readEntry()?.bestStreak?.toInt() ?: 0 }
        }
        if (history.actions.isEmpty()) {
            scheduleAi(_snapshot.value)
        } else {
            viewModelScope.launch { replayHistory() }
        }
    }

    /**
     * Replays restored ops on the fresh session in order: human rolls via
     * `rollLudo()`, human pawn moves via `play()`, and each recorded AI turn
     * via one sequential `playAi()` (which internally re-derives that seat's
     * rolls and pawn moves from the seeded chance/AI streams).
     */
    private suspend fun replayHistory() {
        try {
            session.setReplayMode(true)
            var last = _snapshot.value
            for (op in history.actions) {
                last =
                    when (op) {
                        TurnGameOp.Roll -> session.rollLudo()

                        TurnGameOp.Undo -> session.undo()

                        is TurnGameOp.Play -> {
                            if (last.aiToMove) {
                                val next = withContext(Dispatchers.Default) { session.playAi() }
                                if (next.lastMove != null && next.lastMove != op.code) {
                                    Log.w(TAG, "Restored AI move ${next.lastMove} differs from recorded ${op.code}")
                                }
                                next
                            } else {
                                session.play(op.code)
                            }
                        }
                    }
            }
            publish(last)
        } catch (e: CancellationException) {
            throw e
        } catch (e: GameException) {
            Log.w(TAG, "Restore replay failed: $e")
            runCatching { session.snapshot() }.getOrNull()?.let(::publish)
        } finally {
            runCatching { session.setReplayMode(false) }
            restoring = false
        }
    }

    override fun roll() {
        val current = _snapshot.value
        val board = current.board as? app.gamevault.core.BoardView.Ludo ?: return
        if (restoring || current.aiToMove || current.result != null || board.rollPending) return
        try {
            val next = session.rollLudo()
            publish(next)
            history.recordRoll()
            history.saveTo(handle)
        } catch (_: GameException) {
            // Never crash on a failed roll: fall back to the current snapshot.
            runCatching { session.snapshot() }.getOrNull()?.let(::publish)
        }
    }

    override fun play(code: Int) {
        val ucode = code.toUInt()
        val current = _snapshot.value
        if (restoring || current.aiToMove || ucode !in current.legalMoves) return
        try {
            val next = session.play(ucode)
            publish(next)
            history.recordPlay(next.lastMove ?: ucode, current.toMove.toInt())
            history.saveTo(handle)
        } catch (_: GameException) {
            runCatching { session.snapshot() }.getOrNull()?.let(::publish)
        }
    }

    override fun undo() {
        val previous = _snapshot.value
        if (restoring || !previous.canUndo) return
        cancelAi()
        try {
            val next = session.undo()
            history.recordUndo()
            history.saveTo(handle)
            val outcome = previous.outcome
            if (outcome is GameOutcome.Won && next.outcome !is GameOutcome.Won) addScore(outcome.seat.toInt(), -1)
            publish(next)
        } catch (_: GameException) {
        }
    }

    override fun restart() {
        if (restoring) return
        cancelAi()
        try {
            // Fresh seed must be observable for replay: swap in a new session
            // (equivalent to the not-yet-generated restartWithSeed binding).
            val newSeed = Random.nextLong().toULong()
            val fresh = GameSession(setup.kind, setup.seats(), newSeed, app.store)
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

    private fun publish(next: GameSnapshot) {
        val previous = _snapshot.value
        _snapshot.value = next
        feedbackFor(previous, next)?.let(_feedback::trySend)
        if (next.result == null) _resultLine.value = null
        if (next.result != null && previous.result == null) {
            (next.outcome as? GameOutcome.Won)?.let { addScore(it.seat.toInt(), 1) }
            onFinished(next)
            app.notifyStatsChanged()
        }
        scheduleAi(next)
    }

    private fun onFinished(next: GameSnapshot) {
        val record = runCatching { session.lastRecord() }.getOrNull()
        val revision = next.revision
        viewModelScope.launch {
            val entry = withContext(Dispatchers.IO) { readEntry() }
            if (_snapshot.value.revision != revision) return@launch
            _resultLine.value = resultLineFor(record, bestStreak, next.result, entry, setup.seatLabels)
            bestStreak = maxOf(bestStreak, record?.streakAfter?.toInt() ?: 0)
        }
    }

    private fun readEntry() = runCatching { app.store.stats(setup.kind) }.getOrNull()?.firstOrNull { it.bucket == bucket }

    private fun addScore(
        seat: Int,
        delta: Int,
    ) {
        _scores.update { list -> list.mapIndexed { i, v -> if (i == seat) (v + delta).coerceAtLeast(0) else v } }
    }

    private fun scheduleAi(snapshot: GameSnapshot) {
        if (!snapshot.aiToMove || aiJob?.isActive == true) return
        aiJob =
            viewModelScope.launch {
                delay(Tokens.Motion.aiThinkingMinMs.toLong())
                val next =
                    try {
                        withContext(Dispatchers.Default) { session.playAi() }
                    } catch (_: GameException.Superseded) {
                        return@launch
                    } catch (_: GameException) {
                        // AI failure must never crash the game (see ChessViewModel).
                        runCatching { session.snapshot() }.getOrNull()
                    }
                aiJob = null
                if (next != null && next.revision > _snapshot.value.revision) {
                    // One op per playAi() call: it internally rolls and moves
                    // for the whole AI turn, and replay re-derives both.
                    val seat = _snapshot.value.toMove.toInt()
                    publish(next)
                    history.recordPlay(next.lastMove ?: 0u, seat)
                    history.saveTo(handle)
                }
            }
    }

    private fun cancelAi() {
        aiJob?.cancel()
        aiJob = null
    }

    override fun onCleared() {
        cancelAi()
        session.close()
    }

    companion object {
        private const val TAG = "Ludo"

        fun factory(
            app: GameVaultApp,
            setup: GameSetup,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val handle = runCatching { createSavedStateHandle() }.getOrElse { SavedStateHandle() }
                LudoViewModel(app, setup, handle)
            }
        }
    }
}
