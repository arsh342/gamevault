package app.gamevault.ui.mancala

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
 * Holds one Mancala session. The UI only draws [snapshot] and calls [play],
 * [undo] and [restart]; rules, AI, results and stats all live in Rust.
 *
 * Unlike the TicTacToe VM, [scores] is not a tally of games won in this
 * sitting: it is the live store count per seat (pits 6 and 13 of the board
 * snapshot), because that is what the Mancala plaques display.
 */
class MancalaViewModel(
    private val app: GameVaultApp,
    override val setup: GameSetup,
    private val handle: SavedStateHandle = SavedStateHandle(),
) : ViewModel(),
    TurnGameViewModel {
    private val history = TurnGameHistory.restoreFrom(handle)
    private val initialSeed =
        history.seed.takeIf { it != 0uL } ?: Random.nextLong().toULong().also { history.seed = it }
    private val session = GameSession(setup.kind, setup.seats(), initialSeed, app.store)
    private val bucket = mancalaStatsBucket(setup.mode, setup.difficulty)

    private val _snapshot = MutableStateFlow(session.snapshot())
    override val snapshot: StateFlow<GameSnapshot> = _snapshot.asStateFlow()

    private val _scores = MutableStateFlow(storeCounts(_snapshot.value))

    /** Stones in each seat's store, from the latest board snapshot. */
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

    /** [code] is the pit index to sow from (0–5 or 7–12; see the core board layout). */
    override fun play(code: Int) {
        val pit = code
        val current = _snapshot.value
        val moveCode = pit.toUInt()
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
        cancelAi()
        try {
            val next = session.undo()
            history.recordUndo()
            history.saveTo(handle)
            // Store counts are recomputed from the restored board in publish().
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
        _snapshot.value = next
        _scores.value = storeCounts(next)
        if (!restoring) mancalaFeedbackFor(prev, next)?.let { _feedback.trySend(it) }
        if (next.result == null) _resultLine.value = null
        if (next.result != null && prev.result == null) {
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
     * Stones in each seat's store for [snapshot]: pit 6 for seat 0 and pit
     * 13 for seat 1 of the Mancala board. Always at least 2 seats; zeroes
     * when the board snapshot is not a Mancala board.
     */
    private fun storeCounts(snapshot: GameSnapshot): List<Int> {
        val seatCount = maxOf(2, setup.names.size)
        val pits =
            (snapshot.board as? BoardView.Mancala)?.pits
                ?: return List(seatCount) { 0 }
        return List(seatCount) { seat ->
            val storePit =
                when (seat) {
                    0 -> 6
                    1 -> 13
                    else -> -1
                }
            if (storePit < 0) 0 else pits.getOrElse(storePit) { 0 }.toInt() and 0xFF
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
        private const val TAG = "Mancala"

        fun factory(
            app: GameVaultApp,
            setup: GameSetup,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                // The ActiveGame store owner's CreationExtras carry no
                // SavedStateRegistryOwner, so createSavedStateHandle() throws
                // today; the plain-handle fallback keeps fresh-game behavior
                // until the owner supplies registry extras.
                MancalaViewModel(app, setup, runCatching { createSavedStateHandle() }.getOrElse { SavedStateHandle() })
            }
        }
    }
}

/**
 * The feedback for a board transition, if any (adapted from the TicTacToe
 * logic): finished-game events take precedence over the plain move event.
 * A sow that earns an extra turn simply publishes a snapshot in which the
 * same seat is still to move; the move itself is still a move.
 */
private fun mancalaFeedbackFor(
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
private fun mancalaStatsBucket(
    mode: PlayMode,
    difficulty: Difficulty,
): String = if (mode == PlayMode.VS_AI) "ai:" + difficulty.name.lowercase() else "local"
