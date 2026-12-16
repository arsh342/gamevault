package app.gamevault.ui.tictactoe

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
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random
import app.gamevault.ui.components.ResultLine as SharedResultLine

/**
 * Holds one game session. The UI only draws [snapshot] and calls [play],
 * [undo] and [restart]; rules, AI, results and stats all live in Rust.
 * Also keeps this sitting's wins per seat (for the plaques) and the result
 * card's stat line.
 */
class TicTacToeViewModel(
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
    private val bucket = statsBucket(setup.mode, setup.difficulty)

    private val _snapshot = MutableStateFlow(session.snapshot())
    override val snapshot: StateFlow<GameSnapshot> = _snapshot.asStateFlow()

    private val _scores = MutableStateFlow(List(setup.names.size) { 0 })

    /** Wins per seat since this game screen opened. */
    override val scores: StateFlow<List<Int>> = _scores.asStateFlow()

    private val _resultLineLogic = MutableStateFlow<ResultLine?>(null)

    /** The result card's stat line, once the finished game is recorded. */
    override val resultLine: StateFlow<SharedResultLine?> =
        _resultLineLogic.map { logicLine ->
            when (logicLine) {
                null -> null

                is ResultLine.Streak -> SharedResultLine.Streak(
                    logicLine.before,
                    logicLine.after,
                    logicLine.newBest,
                )

                is ResultLine.StreakEnded -> SharedResultLine.StreakEnded(logicLine.before)

                is ResultLine.Record -> SharedResultLine.Record(logicLine.resId, *logicLine.args)
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _feedback = Channel<FeedbackEvent>(Channel.BUFFERED)
    override val feedback: Flow<FeedbackEvent> = _feedback.receiveAsFlow()

    private var aiJob: Job? = null
    private var bestStreak = 0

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

    /** Replays restored ops on the fresh session in order; AI moves via sequential `playAi()`. */
    private suspend fun replayHistory() {
        try {
            session.setReplayMode(true)
            var last = _snapshot.value
            for (op in history.actions) {
                last =
                    when (op) {
                        TurnGameOp.Roll -> last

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

    override fun play(code: Int) {
        val cell = code
        val current = _snapshot.value
        val code = cell.toUInt()
        if (restoring || current.aiToMove || code !in current.legalMoves) return
        try {
            val next = session.play(code)
            publish(next)
            history.recordPlay(next.lastMove ?: code, current.toMove.toInt())
            history.saveTo(handle)
        } catch (e: GameException) {
            Log.w(TAG, "Move rejected: $e")
        }
    }

    override fun undo() {
        val prev = _snapshot.value
        if (restoring || !prev.canUndo) return
        cancelAi()
        try {
            val next = session.undo()
            history.recordUndo()
            history.saveTo(handle)
            // Taking back the winning move takes back its point too.
            val outcome = prev.outcome
            if (outcome is GameOutcome.Won && next.outcome !is GameOutcome.Won) addScore(outcome.seat.toInt(), -1)
            publish(next)
        } catch (e: GameException) {
            Log.w(TAG, "Undo rejected: $e")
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
        val prev = _snapshot.value
        _snapshot.value = next
        feedbackFor(prev, next)?.let { _feedback.trySend(it) }
        if (next.result == null) _resultLineLogic.value = null
        if (next.result != null && prev.result == null) {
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
            _resultLineLogic.value = resultLine(record, bestStreak, next.result, entry, setup.seatLabels)
            bestStreak = maxOf(bestStreak, record?.streakAfter?.toInt() ?: 0)
        }
    }

    private fun readEntry() = runCatching { app.store.stats(setup.kind) }.getOrNull()?.firstOrNull { it.bucket == bucket }

    private fun addScore(seat: Int, delta: Int) {
        _scores.update { list -> list.mapIndexed { i, v -> if (i == seat) (v + delta).coerceAtLeast(0) else v } }
    }

    /** Lets the AI move after a short pause, so its move is visible as a reply. */
    private fun scheduleAi(snapshot: GameSnapshot) {
        if (!snapshot.aiToMove || aiJob?.isActive == true) return
        aiJob = viewModelScope.launch {
            delay(Tokens.Motion.aiThinkingMinMs.toLong())
            val next = try {
                withContext(Dispatchers.Default) { session.playAi() }
            } catch (_: GameException.Superseded) {
                return@launch // undo or restart happened meanwhile
            } catch (_: GameException) {
                // AI failure must never crash the game: fall back to the
                // current snapshot (unchanged revision, so nothing publishes).
                runCatching { session.snapshot() }.getOrNull()
            }
            aiJob = null
            if (next != null && next.revision > _snapshot.value.revision) {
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
        private const val TAG = "TicTacToe"

        fun factory(app: GameVaultApp, setup: GameSetup): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val handle = runCatching { createSavedStateHandle() }.getOrElse { SavedStateHandle() }
                TicTacToeViewModel(app, setup, handle)
            }
        }
    }
}
