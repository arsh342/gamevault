package app.gamevault.ui.ultimatetictactoe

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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

/**
 * Holds one Ultimate Tic Tac Toe session. The UI only draws [snapshot] and
 * calls [play], [undo] and [restart]; rules, AI, results and stats all live
 * in Rust. Also keeps the score shown on the plaques — the number of
 * sub-boards won per seat, read live from the board snapshot — and the
 * result card's stat line.
 *
 * Modeled on TicTacToeViewModel, with the ReversiViewModel's live-score
 * recomputation: [scores] is derived from `BoardView.UltimateTicTacToe`'s
 * `subResults` on every publish (so undo restores it for free), falling
 * back to the TicTacToe wins tally when no board view is available.
 */
class UltimateTicTacToeViewModel(
    private val app: GameVaultApp,
    override val setup: GameSetup,
    private val handle: SavedStateHandle = SavedStateHandle(),
) : ViewModel(),
    TurnGameViewModel {
    private val history = TurnGameHistory.restoreFrom(handle)
    private val initialSeed =
        history.seed.takeIf { it != 0uL } ?: Random.nextLong().toULong().also { history.seed = it }
    private val session = GameSession(setup.kind, setup.seats(), initialSeed, app.store)
    private val bucket = ultimateStatsBucket(setup.mode, setup.difficulty)
    private val seatCount = maxOf(2, setup.names.size)

    /** Wins tally used only when no Ultimate board view is available. */
    private val fallbackWins = MutableList(seatCount) { 0 }

    private val _snapshot = MutableStateFlow(session.snapshot())
    override val snapshot: StateFlow<GameSnapshot> = _snapshot.asStateFlow()

    private val _scores = MutableStateFlow(scoresFor(_snapshot.value))

    /** Sub-boards won per seat (see class docs), from the latest snapshot. */
    override val scores: StateFlow<List<Int>> = _scores.asStateFlow()

    private val _resultLine = MutableStateFlow<ResultLine?>(null)

    /** The result card's stat line, once the finished game is recorded. */
    override val resultLine: StateFlow<ResultLine?> = _resultLine.asStateFlow()

    private val _feedback = Channel<FeedbackEvent>(Channel.BUFFERED)
    override val feedback: Flow<FeedbackEvent> = _feedback.receiveAsFlow()

    private var aiJob: Job? = null
    private var bestStreak = 0

    /** True while a restored history is being replayed; play/undo/restart wait. */
    private var restoring = false

    init {
        history.saveTo(handle)
        viewModelScope.launch {
            bestStreak = withContext(Dispatchers.IO) { readEntry()?.bestStreak?.toInt() ?: 0 }
        }
        if (history.actions.isNotEmpty()) {
            restoring = true
            viewModelScope.launch {
                try {
                    session.setReplayMode(true)
                    replayHistory()
                } finally {
                    runCatching { session.setReplayMode(false) }
                    restoring = false
                    scheduleAi(_snapshot.value)
                }
            }
        } else {
            scheduleAi(_snapshot.value)
        }
    }

    /** [code] is the cell index (0–80: sub-board × 9 + inner cell). */
    override fun play(code: Int) {
        val current = _snapshot.value
        if (restoring || current.aiToMove || code !in 0..80 || code.toUInt() !in current.legalMoves) return
        try {
            val next = session.play(code.toUInt())
            history.recordPlay(next.lastMove ?: code.toUInt(), current.toMove.toInt())
            history.saveTo(handle)
            publish(next)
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
            // With no board view the tally needs the winning point taken
            // back too; with one, publish() recomputes it from the board.
            if (prev.board !is BoardView.UltimateTicTacToe) {
                val outcome = prev.outcome
                if (outcome is GameOutcome.Won && next.outcome !is GameOutcome.Won) {
                    addFallbackScore(outcome.seat.toInt(), -1)
                }
            }
            publish(next)
        } catch (e: GameException) {
            Log.w(TAG, "Undo rejected: $e")
        }
    }

    override fun restart() {
        if (restoring) return
        cancelAi()
        try {
            val newSeed = Random.nextLong().toULong()
            val next = session.restartWithSeed(newSeed)
            history.onRestart(newSeed)
            history.saveTo(handle)
            publish(next)
        } catch (_: GameException) {
            // Never crash on restart: fall back to the current snapshot.
            runCatching { session.snapshot() }.getOrNull()?.let(::publish)
        }
    }

    private fun publish(next: GameSnapshot) {
        val prev = _snapshot.value
        val finishedNow = next.result != null && prev.result == null
        if (finishedNow && next.board !is BoardView.UltimateTicTacToe) {
            (next.outcome as? GameOutcome.Won)?.let { addFallbackScore(it.seat.toInt(), 1) }
        }
        _snapshot.value = next
        _scores.value = scoresFor(next)
        if (!restoring) ultimateFeedbackFor(prev, next)?.let { _feedback.trySend(it) }
        if (next.result == null) _resultLine.value = null
        if (finishedNow) {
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

    /**
     * Sub-boards won per seat for [snapshot]: counted from the board's
     * `subResults` (`-1` open, `2` drawn, otherwise the winning seat) when
     * available, otherwise the fallback wins tally.
     */
    private fun scoresFor(snapshot: GameSnapshot): List<Int> {
        val board = snapshot.board as? BoardView.UltimateTicTacToe
        if (board != null) {
            val counts = MutableList(seatCount) { 0 }
            board.subResults.forEach { result ->
                val seat = result.toInt()
                if (seat in 0..1 && seat in counts.indices) counts[seat] += 1
            }
            return counts
        }
        return fallbackWins.toList()
    }

    private fun addFallbackScore(
        seat: Int,
        delta: Int,
    ) {
        if (seat in fallbackWins.indices) {
            fallbackWins[seat] = (fallbackWins[seat] + delta).coerceAtLeast(0)
        }
    }

    /** Lets the AI move after a short pause, so its move is visible as a reply. */
    private fun scheduleAi(snapshot: GameSnapshot) {
        if (restoring || !snapshot.aiToMove || aiJob?.isActive == true) return
        val aiSeat = snapshot.toMove.toInt()
        aiJob =
            viewModelScope.launch {
                delay(Tokens.Motion.aiThinkingMinMs.toLong())
                val next =
                    try {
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
                    next.lastMove?.let { code ->
                        history.recordPlay(code, aiSeat)
                        history.saveTo(handle)
                    }
                    publish(next)
                }
            }
    }

    /**
     * Re-applies a restored history to the fresh session (built with the
     * recorded seed): human moves via `play`, AI moves via awaited `playAi`
     * in order. [publish] stays silent (no feedback, no AI scheduling)
     * while [restoring] is set.
     */
    private suspend fun replayHistory() {
        for (op in history.actions) {
            when (op) {
                is TurnGameOp.Play -> {
                    val aiOp = setup.mode == PlayMode.VS_AI && op.seat != setup.humanSeat
                    val next =
                        try {
                            if (aiOp) {
                                withContext(Dispatchers.Default) { session.playAi() }
                            } else {
                                session.play(op.code)
                            }
                        } catch (e: GameException) {
                            Log.w(TAG, "History replay stopped: $e")
                            return
                        }
                    if (aiOp && next.lastMove != null && next.lastMove != op.code) {
                        Log.w(TAG, "History replay AI move diverged: expected ${op.code}, got ${next.lastMove}")
                    }
                    if (next.revision > _snapshot.value.revision) publish(next)
                }

                TurnGameOp.Roll -> Unit

                // Ludo-only op; never recorded by this game.

                TurnGameOp.Undo -> {
                    val next =
                        try {
                            session.undo()
                        } catch (e: GameException) {
                            Log.w(TAG, "History replay stopped: $e")
                            return
                        }
                    if (next.revision > _snapshot.value.revision) publish(next)
                }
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
        private const val TAG = "UltimateTicTacToe"

        fun factory(
            app: GameVaultApp,
            setup: GameSetup,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                // The ActiveGame store owner's CreationExtras carry no
                // SavedStateRegistryOwner, so createSavedStateHandle() throws
                // today; the plain-handle fallback keeps fresh-game behavior
                // until the owner supplies registry extras.
                UltimateTicTacToeViewModel(app, setup, runCatching { createSavedStateHandle() }.getOrElse { SavedStateHandle() })
            }
        }
    }
}

/**
 * The feedback for a board transition, if any (adapted from the TicTacToe
 * logic): the finished-game events take precedence over a plain move.
 */
private fun ultimateFeedbackFor(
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
private fun ultimateStatsBucket(
    mode: PlayMode,
    difficulty: Difficulty,
): String = if (mode == PlayMode.VS_AI) "ai:" + difficulty.name.lowercase() else "local"
