package app.gamevault.ui.dicepoker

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
import app.gamevault.core.BoardView
import app.gamevault.core.GameException
import app.gamevault.core.GameSession
import app.gamevault.core.GameSnapshot
import app.gamevault.core.PlayerResult
import app.gamevault.feedback.FeedbackEvent
import app.gamevault.ui.GameSetup
import app.gamevault.ui.TurnGameHistory
import app.gamevault.ui.TurnGameOp
import app.gamevault.ui.TurnGameViewModel
import app.gamevault.ui.components.ResultLine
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
 * Holds one Dice Poker session. The UI only draws [snapshot] and calls
 * [play] (0–31 = RollAgain with that keep mask, 100 = Stand,
 * 101 = NextRound), [undo] and [restart]; rules, AI, results and stats
 * all live in Rust.
 *
 * Like Reversi's disc counts, [scores] is not a running tally of games
 * won: it is the live round-win count per seat (from the board
 * snapshot), because that is what the plaques display. The AI may need
 * several moves in a row (reroll, reroll, stand, then NextRound after
 * winning a round), so [scheduleAi] re-runs on every [publish] like
 * ReversiViewModel and paces each one with the usual thinking pause.
 */
class DicePokerViewModel(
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

    /** True while [replayHistory] re-applies restored ops; input+AI blocked. */
    private var restoring: Boolean = history.actions.isNotEmpty()

    private val _snapshot = MutableStateFlow(session.snapshot())
    override val snapshot: StateFlow<GameSnapshot> = _snapshot.asStateFlow()

    private val _scores = MutableStateFlow(roundWins(_snapshot.value))

    /** Live round wins per seat, from the latest board snapshot. */
    override val scores: StateFlow<List<Int>> = _scores.asStateFlow()

    private val _resultLine = MutableStateFlow<ResultLine?>(null)

    /** The result card's stat line ("Round wins X–Y"), once finished. */
    override val resultLine: StateFlow<ResultLine?> = _resultLine.asStateFlow()

    private val _feedback = Channel<FeedbackEvent>(Channel.BUFFERED)
    override val feedback: Flow<FeedbackEvent> = _feedback.receiveAsFlow()

    private var aiJob: Job? = null

    init {
        if (restoring) {
            viewModelScope.launch { replayHistory() }
        } else {
            scheduleAi(_snapshot.value)
        }
    }

    /** [code] is the keep mask (0–31) to RollAgain, 100 Stand, 101 NextRound. */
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
            // Round wins are recomputed from the restored board in publish().
            publish(next)
        } catch (e: GameException) {
            Log.w(TAG, "Undo rejected: $e")
        }
    }

    override fun restart() {
        if (restoring) return
        cancelAi()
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

    private fun createSession(seed: ULong): GameSession = GameSession(setup.kind, setup.seats(), seed, app.store)

    private fun freshSeed(): ULong = Random.nextLong().toULong().takeIf { it != 0uL } ?: 1uL

    /** Records a successful AI move ([next] over [prev]) for restore replay. */
    private fun recordAiPlay(
        prev: GameSnapshot,
        next: GameSnapshot,
    ) {
        if (next.moveCount <= prev.moveCount) return
        val code =
            next.lastMove ?: run {
                Log.w(TAG, "AI move without lastMove; not recorded")
                return
            }
        history.recordPlay(code, prev.toMove.toInt())
        history.saveTo(handle)
    }

    /**
     * Re-applies restored ops in order: human codes via `play`, AI-seat ops
     * via sequential awaited `playAi()` (never forced through `play`, so the
     * AI/chance RNG streams advance exactly as live), publishing each step
     * with feedback and AI scheduling suppressed while [restoring]. The AI
     * resumes via [scheduleAi] afterwards if it is to move.
     */
    private suspend fun replayHistory() {
        try {
            session.setReplayMode(true)
            for (op in history.actions) {
                val next =
                    try {
                        when (op) {
                            is TurnGameOp.Play -> {
                                val current = _snapshot.value
                                if (current.aiToMove) {
                                    val aiNext = withContext(Dispatchers.Default) { session.playAi() }
                                    if (aiNext.lastMove != op.code) {
                                        Log.w(TAG, "Replayed AI move ${aiNext.lastMove} differs from recorded ${op.code}")
                                    }
                                    aiNext
                                } else {
                                    session.play(op.code)
                                }
                            }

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
            scheduleAi(_snapshot.value)
        }
    }

    private fun publish(next: GameSnapshot) {
        val prev = _snapshot.value
        _snapshot.value = next
        _scores.value = roundWins(next)
        if (!restoring) dicePokerFeedbackFor(prev, next)?.let { _feedback.trySend(it) }
        if (next.result == null) _resultLine.value = null
        if (next.result != null && prev.result == null) {
            val wins = _scores.value
            _resultLine.value =
                ResultLine.Record(R.string.result_round_wins, wins.getOrElse(0) { 0 }, wins.getOrElse(1) { 0 })
            app.notifyStatsChanged()
        }
        scheduleAi(next)
    }

    /**
     * Round wins per seat for [snapshot], taken from the board's own
     * `roundWins`. Always at least 2 seats; a board variant the screen
     * cannot render still yields a correctly sized zeroed list for the
     * plaques.
     */
    private fun roundWins(snapshot: GameSnapshot): List<Int> {
        val seatCount = maxOf(2, setup.names.size)
        val board = snapshot.board as? BoardView.DicePoker
        val wins = board?.roundWins
        if (board != null && wins != null && wins.size >= seatCount) {
            return List(seatCount) { seat -> wins.getOrNull(seat)?.toInt() ?: 0 }
        }
        return List(seatCount) { 0 }
    }

    /** Lets the AI move after a short pause, so its move is visible as a reply. */
    private fun scheduleAi(snapshot: GameSnapshot) {
        if (restoring || !snapshot.aiToMove || aiJob?.isActive == true) return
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
                    recordAiPlay(_snapshot.value, next)
                    publish(next)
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
        private const val TAG = "DicePoker"

        fun factory(
            app: GameVaultApp,
            setup: GameSetup,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { DicePokerViewModel(app, setup, runCatching { createSavedStateHandle() }.getOrDefault(SavedStateHandle())) }
        }
    }
}

/**
 * The feedback for a board transition, if any: every applied roll, stand
 * or next-round gets a move tick; the finished-game events take
 * precedence.
 */
private fun dicePokerFeedbackFor(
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
