package app.gamevault.ui.backgammon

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
 * Holds one Backgammon session. The UI only draws [snapshot] and calls
 * [play] (0 = Roll, otherwise `(from + 1) * 32 + (to + 1)`), [undo] and
 * [restart]; rules, AI, results and stats all live in Rust.
 *
 * Like Reversi, [scores] is not a running tally of games won: it is the
 * live borne-off count per seat (from the board snapshot), because that
 * is what the Backgammon plaques display.
 */
class BackgammonViewModel(
    private val app: GameVaultApp,
    override val setup: GameSetup,
    private val handle: SavedStateHandle = SavedStateHandle(),
) : ViewModel(),
    TurnGameViewModel {
    private val history = TurnGameHistory.restoreFrom(handle)
    private val initialSeed =
        history.seed.takeIf { it != 0uL } ?: Random.nextLong().toULong().also { history.seed = it }
    private val session = GameSession(setup.kind, setup.seats(), initialSeed, app.store)
    private val bucket = backgammonStatsBucket(setup.mode, setup.difficulty)

    private val _snapshot = MutableStateFlow(session.snapshot())
    override val snapshot: StateFlow<GameSnapshot> = _snapshot.asStateFlow()

    private val _scores = MutableStateFlow(borneOffCounts(_snapshot.value))

    /** Live borne-off count per seat, from the latest board snapshot. */
    override val scores: StateFlow<List<Int>> = _scores.asStateFlow()

    private val _resultLine = MutableStateFlow<ResultLine?>(null)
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

    /** [code] is 0 to roll, else `(from + 1) * 32 + (to + 1)`. */
    override fun play(code: Int) {
        val current = _snapshot.value
        if (restoring || current.aiToMove || code.toUInt() !in current.legalMoves) return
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
            // Borne-off counts are recomputed from the restored board in publish().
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
        _scores.value = borneOffCounts(next)
        if (!restoring) backgammonFeedbackFor(prev, next)?.let { _feedback.trySend(it) }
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
     * Borne-off counts per seat for [snapshot]: the board's own
     * `borneOff` when available. Always at least 2 seats.
     */
    private fun borneOffCounts(snapshot: GameSnapshot): List<Int> {
        val seatCount = maxOf(2, setup.names.size)
        val board = snapshot.board as? BoardView.Backgammon
        return List(seatCount) { seat ->
            board?.borneOff?.getOrNull(seat)?.toInt() ?: 0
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
        private const val TAG = "Backgammon"

        fun factory(
            app: GameVaultApp,
            setup: GameSetup,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                // The ActiveGame store owner's CreationExtras carry no
                // SavedStateRegistryOwner, so createSavedStateHandle() throws
                // today; the plain-handle fallback keeps fresh-game behavior
                // until the owner supplies registry extras.
                BackgammonViewModel(app, setup, runCatching { createSavedStateHandle() }.getOrElse { SavedStateHandle() })
            }
        }
    }
}

/** The feedback for a board transition, if any (adapted from the Reversi logic). */
private fun backgammonFeedbackFor(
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
private fun backgammonStatsBucket(
    mode: PlayMode,
    difficulty: Difficulty,
): String = if (mode == PlayMode.VS_AI) "ai:" + difficulty.name.lowercase() else "local"

/** Naming for a finished Backgammon win, for the result sheet line. */
internal enum class BackgammonWinKind { SINGLE, GAMMON, BACKGAMMON }

private const val BACKGAMMON_CHECKERS_PER_SEAT = 15

/**
 * Classifies a finished game from its board snapshot: a win is a
 * [BackgammonWinKind.GAMMON] when the loser bore off no checkers, and a
 * [BackgammonWinKind.BACKGAMMON] when the loser bore off none and still
 * has a checker on the bar or in the winner's home board (points 0–5
 * for seat 0, 18–23 for seat 1). Unfinished games and ordinary wins are
 * [BackgammonWinKind.SINGLE].
 */
internal fun backgammonWinKind(snapshot: GameSnapshot): BackgammonWinKind {
    if (snapshot.result == null) return BackgammonWinKind.SINGLE
    val board = snapshot.board as? BoardView.Backgammon ?: return BackgammonWinKind.SINGLE
    val winner = when (val outcome = snapshot.outcome) {
        is GameOutcome.Won -> outcome.seat.toInt()

        else -> board.borneOff.indices.firstOrNull {
            (board.borneOff[it].toInt() and 0xFF) >= BACKGAMMON_CHECKERS_PER_SEAT
        } ?: return BackgammonWinKind.SINGLE
    }
    val loser = 1 - winner
    if (winner !in 0..1 || loser !in 0..1) return BackgammonWinKind.SINGLE
    val winnerOff = (board.borneOff.getOrNull(winner)?.toInt() ?: 0) and 0xFF
    val loserOff = (board.borneOff.getOrNull(loser)?.toInt() ?: 0) and 0xFF
    if (winnerOff < BACKGAMMON_CHECKERS_PER_SEAT || loserOff > 0) return BackgammonWinKind.SINGLE
    val loserOnBar = ((board.bar.getOrNull(loser)?.toInt() ?: 0) and 0xFF) > 0
    val homePoints = if (winner == 0) 0..5 else 18..23
    val loserInWinnersHome = homePoints.any { point ->
        val count = board.points.getOrNull(point)?.toInt() ?: 0
        if (loser == 0) count > 0 else count < 0
    }
    return if (loserOnBar || loserInWinnersHome) {
        BackgammonWinKind.BACKGAMMON
    } else {
        BackgammonWinKind.GAMMON
    }
}
