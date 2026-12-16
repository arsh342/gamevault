package app.gamevault.ui.farkle

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.gamevault.GameVaultApp
import app.gamevault.core.BoardView
import app.gamevault.core.Controller
import app.gamevault.core.Difficulty
import app.gamevault.core.GameException
import app.gamevault.core.GameOutcome
import app.gamevault.core.GameSession
import app.gamevault.core.GameSnapshot
import app.gamevault.core.PlayMode
import app.gamevault.core.PlayerResult
import app.gamevault.feedback.FeedbackEvent
import app.gamevault.ui.GameSetup
import app.gamevault.ui.TurnGameHistory
import app.gamevault.ui.TurnGameOp
import app.gamevault.ui.TurnGameViewModel
import app.gamevault.ui.components.ResultLine
import app.gamevault.ui.components.resultLineFor
import app.gamevault.ui.theme.Tokens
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

/**
 * Holds one Farkle session. The UI only draws [snapshot] and calls [play]
 * (0 = Roll, 1 = Bank, 100 + mask = Keep the dice selected by mask),
 * [undo] and [restart]; rules, AI, results and stats all live in Rust.
 *
 * [scores] is Farkle's in-game score: whenever the board view is a
 * [BoardView.Farkle] it mirrors that board's banked scores (progress
 * toward 1000), so the plaques show the race. If a board ever arrives
 * without Farkle scores it falls back to the wins-since-open pattern used
 * by the other turn games.
 */
class FarkleViewModel(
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

    private var session: GameSession = newSession(history.seed)

    /** True while [init] replays the restored history; input is blocked meanwhile. */
    private var replaying = false

    private val bucket = statsBucket(setup.mode, setup.difficulty)

    private val _snapshot = MutableStateFlow(session.snapshot())
    override val snapshot: StateFlow<GameSnapshot> = _snapshot.asStateFlow()

    private val _scores =
        MutableStateFlow(
            (_snapshot.value.board as? BoardView.Farkle)?.scores?.map { it.toInt() }
                ?: List(setup.names.size) { 0 },
        )

    /** Farkle scores from the board when available, else wins since this screen opened. */
    override val scores: StateFlow<List<Int>> = _scores.asStateFlow()

    private val _resultLine = MutableStateFlow<ResultLine?>(null)

    /** The result card's stat line, once the finished game is recorded. */
    override val resultLine: StateFlow<ResultLine?> = _resultLine.asStateFlow()

    private val _feedback = Channel<FeedbackEvent>(Channel.BUFFERED)
    override val feedback: Flow<FeedbackEvent> = _feedback.receiveAsFlow()

    private var aiJob: Job? = null
    private var bestStreak = 0

    init {
        viewModelScope.launch {
            bestStreak = withContext(Dispatchers.IO) { readEntry()?.bestStreak?.toInt() ?: 0 }
        }
        if (history.actions.isNotEmpty()) {
            replaying = true
            viewModelScope.launch {
                val restored = replayHistory()
                replaying = false
                if (restored == null) {
                    resetSession(history.seed)
                } else {
                    // publish() schedules the AI if it is to move (e.g.
                    // death struck between the human move and its reply).
                    publish(restored)
                }
            }
        } else {
            scheduleAi(_snapshot.value)
        }
    }

    override fun play(code: Int) {
        if (replaying) return
        val current = _snapshot.value
        val ucode = code.toUInt()
        if (current.aiToMove || ucode !in current.legalMoves) return
        try {
            val next = session.play(ucode)
            publish(next)
            history.recordPlay(next.lastMove ?: ucode, current.toMove.toInt())
            history.saveTo(handle)
        } catch (e: GameException) {
            Log.w(TAG, "Move rejected: $e")
        }
    }

    override fun undo() {
        if (replaying) return
        val prev = _snapshot.value
        if (!prev.canUndo) return
        cancelAi()
        try {
            val next = session.undo()
            // Taking back the winning move takes back its point too (only
            // visible on the wins fallback; Farkle boards overwrite
            // scores in publish).
            val outcome = prev.outcome
            if (outcome is GameOutcome.Won && next.outcome !is GameOutcome.Won) {
                addScore(outcome.seat.toInt(), -1)
            }
            publish(next)
            history.recordUndo()
            history.saveTo(handle)
        } catch (e: GameException) {
            Log.w(TAG, "Undo rejected: $e")
        }
    }

    override fun restart() {
        if (replaying) return
        cancelAi()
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

    private fun newSession(seed: ULong): GameSession = GameSession(setup.kind, setup.seats(), seed, app.store)

    /**
     * Re-applies the restored ops in order on the fresh session: human
     * moves via `play`, AI moves via sequential awaited `playAi` (the core
     * rejects AI seats through `play`), verifying each re-derived AI move
     * matches the recorded code. Null when the replay diverges or fails.
     */
    private suspend fun replayHistory(): GameSnapshot? {
        var last: GameSnapshot? = null
        try {
            session.setReplayMode(true)
            for (op in history.actions) {
                last = when (op) {
                    is TurnGameOp.Play -> {
                        if (isAiSeat(op.seat)) {
                            val aiNext = withContext(Dispatchers.Default) { session.playAi() }
                            if (aiNext.lastMove != op.code) {
                                Log.w(TAG, "Restore replay diverged at AI move ${op.code}")
                                return null
                            }
                            aiNext
                        } else {
                            session.play(op.code)
                        }
                    }

                    // Roll ops are never recorded for Farkle.
                    TurnGameOp.Roll -> session.rollLudo()

                    TurnGameOp.Undo -> session.undo()
                }
            }
        } catch (e: GameException) {
            Log.w(TAG, "Restore replay failed: $e")
            return null
        } finally {
            runCatching { session.setReplayMode(false) }
        }
        return last
    }

    private fun isAiSeat(seat: Int): Boolean = _snapshot.value.seats.getOrNull(seat)?.controller is Controller.Ai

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
        val farkleBoard = next.board as? BoardView.Farkle
        if (farkleBoard != null) {
            _scores.value = farkleBoard.scores.map { it.toInt() }
        }
        feedbackFor(prev, next)?.let { _feedback.trySend(it) }
        if (next.result == null) _resultLine.value = null
        if (next.result != null && prev.result == null) {
            if (farkleBoard == null) {
                (next.outcome as? GameOutcome.Won)?.let { addScore(it.seat.toInt(), 1) }
            }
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
            _resultLine.value =
                resultLineFor(record, bestStreak, next.result, entry, setup.seatLabels)
            bestStreak = maxOf(bestStreak, record?.streakAfter?.toInt() ?: 0)
        }
    }

    private fun readEntry() = runCatching { app.store.stats(setup.kind) }.getOrNull()?.firstOrNull { it.bucket == bucket }

    private fun addScore(
        seat: Int,
        delta: Int,
    ) {
        _scores.update { list ->
            list.mapIndexed { i, v -> if (i == seat) (v + delta).coerceAtLeast(0) else v }
        }
    }

    /** Lets the AI move after a short pause, so its move is visible as a reply. */
    private fun scheduleAi(snapshot: GameSnapshot) {
        if (replaying || !snapshot.aiToMove || aiJob?.isActive == true) return
        val target = session
        aiJob =
            viewModelScope.launch {
                delay(Tokens.Motion.aiThinkingMinMs.toLong())
                val aiSeat = _snapshot.value.toMove.toInt()
                val next =
                    try {
                        withContext(Dispatchers.Default) { target.playAi() }
                    } catch (_: GameException.Superseded) {
                        return@launch // undo or restart happened meanwhile
                    } catch (_: GameException) {
                        // AI failure must never crash the game: fall back to the
                        // current snapshot (unchanged revision, so nothing publishes).
                        runCatching { session.snapshot() }.getOrNull()
                    }
                aiJob = null
                if (next != null && session === target && next.revision > _snapshot.value.revision) {
                    publish(next)
                    // Record every successful AI move (post-publish), so
                    // replay can re-derive it via playAi on the same seed.
                    next.lastMove?.let { history.recordPlay(it, aiSeat) }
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
        private const val TAG = "Farkle"

        fun factory(
            app: GameVaultApp,
            setup: GameSetup,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { FarkleViewModel(app, setup, createSavedStateHandle()) }
        }
    }
}

/** The feedback to give when the board goes from [prev] to [next], if any. */
private fun feedbackFor(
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

/** The stats bucket a setup's results go into (core naming: `ai:<difficulty>` or `local`). */
private fun statsBucket(
    mode: PlayMode,
    difficulty: Difficulty,
): String = if (mode == PlayMode.VS_AI) "ai:" + difficulty.name.lowercase() else "local"
