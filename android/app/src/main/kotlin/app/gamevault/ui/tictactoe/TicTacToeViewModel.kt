package app.gamevault.ui.tictactoe

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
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
import app.gamevault.ui.theme.Tokens
import kotlin.random.Random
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

/**
 * Holds one game session. The UI only draws [snapshot] and calls [play],
 * [undo] and [restart]; rules, AI, results and stats all live in Rust.
 * Also keeps this sitting's wins per seat (for the plaques) and the result
 * card's stat line.
 */
class TicTacToeViewModel(private val app: GameVaultApp, val setup: GameSetup) : ViewModel() {
    private val session = GameSession(setup.kind, setup.seats(), Random.nextLong().toULong(), app.store)
    private val bucket = statsBucket(setup.mode, setup.difficulty)

    private val _snapshot = MutableStateFlow(session.snapshot())
    val snapshot: StateFlow<GameSnapshot> = _snapshot.asStateFlow()

    private val _scores = MutableStateFlow(List(setup.names.size) { 0 })

    /** Wins per seat since this game screen opened. */
    val scores: StateFlow<List<Int>> = _scores.asStateFlow()

    private val _resultLine = MutableStateFlow<ResultLine?>(null)

    /** The result card's stat line, once the finished game is recorded. */
    val resultLine: StateFlow<ResultLine?> = _resultLine.asStateFlow()

    private val _feedback = Channel<FeedbackEvent>(Channel.BUFFERED)
    val feedback: Flow<FeedbackEvent> = _feedback.receiveAsFlow()

    private var aiJob: Job? = null
    private var bestStreak = 0

    init {
        viewModelScope.launch {
            bestStreak = withContext(Dispatchers.IO) { readEntry()?.bestStreak?.toInt() ?: 0 }
        }
        scheduleAi(_snapshot.value)
    }

    fun play(cell: Int) {
        val current = _snapshot.value
        val code = cell.toUInt()
        if (current.aiToMove || code !in current.legalMoves) return
        try {
            publish(session.play(code))
        } catch (e: GameException) {
            Log.w(TAG, "Move rejected: $e")
        }
    }

    fun undo() {
        val prev = _snapshot.value
        if (!prev.canUndo) return
        cancelAi()
        try {
            val next = session.undo()
            // Taking back the winning move takes back its point too.
            val outcome = prev.outcome
            if (outcome is GameOutcome.Won && next.outcome !is GameOutcome.Won) addScore(outcome.seat.toInt(), -1)
            publish(next)
        } catch (e: GameException) {
            Log.w(TAG, "Undo rejected: $e")
        }
    }

    fun restart() {
        cancelAi()
        publish(session.restart())
    }

    private fun publish(next: GameSnapshot) {
        val prev = _snapshot.value
        _snapshot.value = next
        feedbackFor(prev, next)?.let { _feedback.trySend(it) }
        if (next.result == null) _resultLine.value = null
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
            _resultLine.value = resultLine(record, bestStreak, next.result, entry, setup.seatLabels)
            bestStreak = maxOf(bestStreak, record?.streakAfter?.toInt() ?: 0)
        }
    }

    private fun readEntry() =
        runCatching { app.store.stats(setup.kind) }.getOrNull()?.firstOrNull { it.bucket == bucket }

    private fun addScore(seat: Int, delta: Int) {
        _scores.update { list -> list.mapIndexed { i, v -> if (i == seat) (v + delta).coerceAtLeast(0) else v } }
    }

    /** Lets the AI move after a short pause, so its move is visible as a reply. */
    private fun scheduleAi(snapshot: GameSnapshot) {
        if (!snapshot.aiToMove || aiJob?.isActive == true) return
        aiJob = viewModelScope.launch {
            delay(Tokens.Motion.aiThinkingMinMs.toLong())
            val next = try {
                session.playAi()
            } catch (_: GameException.Superseded) {
                return@launch // undo or restart happened meanwhile
            }
            aiJob = null
            if (next.revision > _snapshot.value.revision) publish(next)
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
            initializer { TicTacToeViewModel(app, setup) }
        }
    }
}
