package app.gamevault.ui.cardbluff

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
 * Holds one Card Bluff session. The UI only draws [snapshot] and calls
 * [play] (bid codes `count * 16 + rank` for count 1–10, rank 1–13 where
 * 1 = Ace; 255 = Challenge), [undo] and [restart]; rules, AI, results and
 * stats all live in Rust.
 *
 * Like Liar's Dice, [scores] is not a running tally of games won: it is the
 * live card count per seat (from the board snapshot), because that is what
 * the plaques display. The AI moves one bid/challenge at a time, so
 * [scheduleAi] re-runs on every [publish] like LiarsDiceViewModel.
 */
class CardBluffViewModel(
    private val app: GameVaultApp,
    override val setup: GameSetup,
    private val handle: SavedStateHandle = SavedStateHandle(),
) : ViewModel(),
    TurnGameViewModel {
    private val history =
        TurnGameHistory.restoreFrom(handle).also { restored ->
            if (restored.seed == 0uL && restored.actions.isEmpty()) {
                restored.seed = Random.nextLong().toULong().let { if (it == 0uL) 1uL else it }
                restored.saveTo(handle)
            }
        }
    private val session = GameSession(setup.kind, setup.seats(), history.seed, app.store)
    private var replaying = history.isRestorable && history.actions.isNotEmpty()
    private val bucket = cardBluffStatsBucket(setup.mode, setup.difficulty)

    private val _snapshot = MutableStateFlow(session.snapshot())
    override val snapshot: StateFlow<GameSnapshot> = _snapshot.asStateFlow()

    private val _scores = MutableStateFlow(cardCounts(_snapshot.value))

    /** Live cards remaining per seat, from the latest board snapshot. */
    override val scores: StateFlow<List<Int>> = _scores.asStateFlow()

    private val _resultLine = MutableStateFlow<ResultLine?>(null)
    override val resultLine: StateFlow<ResultLine?> = _resultLine.asStateFlow()

    private val _feedback = Channel<FeedbackEvent>(Channel.BUFFERED)
    override val feedback: Flow<FeedbackEvent> = _feedback.receiveAsFlow()

    private var aiJob: Job? = null
    private var bestStreak = 0

    init {
        viewModelScope.launch {
            bestStreak = withContext(Dispatchers.IO) { readEntry()?.bestStreak?.toInt() ?: 0 }
        }
        if (history.isRestorable && history.actions.isNotEmpty()) {
            viewModelScope.launch { replayHistory() }
        } else {
            scheduleAi(_snapshot.value)
        }
    }

    /** [code] is `count * 16 + rank` for a Bid, or 255 to Challenge. */
    override fun play(code: Int) {
        if (replaying) return
        val current = _snapshot.value
        if (current.aiToMove || code.toUInt() !in current.legalMoves) return
        try {
            val next = session.play(code.toUInt())
            publish(next)
            history.recordPlay(next.lastMove ?: code.toUInt(), current.toMove.toInt())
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
            history.recordUndo()
            history.saveTo(handle)
            // Card counts are recomputed from the restored board in publish().
            publish(next)
        } catch (e: GameException) {
            Log.w(TAG, "Undo rejected: $e")
        }
    }

    override fun restart() {
        if (replaying) return
        cancelAi()
        try {
            val newSeed = Random.nextLong().toULong().let { if (it == 0uL) 1uL else it }
            val next = session.restartWithSeed(newSeed)
            history.onRestart(newSeed)
            history.saveTo(handle)
            publish(next)
        } catch (_: GameException) {
            // Never crash on restart: fall back to the current snapshot.
            runCatching { session.snapshot() }.getOrNull()?.let { publish(it) }
        }
    }

    /**
     * Re-applies the recorded ops to the fresh session (built with the saved
     * seed) in order — human codes via `play`, AI moves via sequential
     * `playAi()` calls — without recording them again or emitting move
     * feedback, then publishes only the final snapshot (which reschedules
     * the AI if it is to move). Input is blocked via [replaying] throughout.
     */
    private suspend fun replayHistory() {
        replaying = true
        try {
            session.setReplayMode(true)
            var next = _snapshot.value
            for (op in history.actions) {
                next =
                    when (op) {
                        is TurnGameOp.Play -> {
                            if (next.aiToMove) {
                                val played = session.playAi()
                                if (played.lastMove != null && played.lastMove != op.code) {
                                    Log.w(TAG, "AI replay diverged: expected ${op.code}, got ${played.lastMove}")
                                }
                                played
                            } else {
                                session.play(op.code)
                            }
                        }

                        TurnGameOp.Roll -> next

                        TurnGameOp.Undo -> session.undo()
                    }
            }
            replaying = false
            publish(next, replayed = true)
        } catch (_: GameException.Superseded) {
            replaying = false
        } catch (e: GameException) {
            Log.w(TAG, "Restore replay failed: $e")
            replaying = false
            runCatching { session.snapshot() }.getOrNull()?.let { publish(it, replayed = true) }
        } finally {
            runCatching { session.setReplayMode(false) }
        }
    }

    private fun publish(
        next: GameSnapshot,
        replayed: Boolean = false,
    ) {
        val prev = _snapshot.value
        _snapshot.value = next
        _scores.value = cardCounts(next)
        if (!replayed) cardBluffFeedbackFor(prev, next)?.let { _feedback.trySend(it) }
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
     * Cards remaining per seat for [snapshot], taken from the board's own
     * `cardCounts`. Always at least 2 seats; a board variant the screen
     * cannot render still yields a correctly sized zeroed list for the
     * plaques.
     */
    private fun cardCounts(snapshot: GameSnapshot): List<Int> {
        val seatCount = maxOf(2, setup.names.size)
        val board = snapshot.board as? BoardView.CardBluff
        val counts = board?.cardCounts
        if (board != null && counts != null && counts.size >= seatCount) {
            return List(seatCount) { seat -> counts.getOrNull(seat)?.toInt()?.and(0xFF) ?: 0 }
        }
        return List(seatCount) { 0 }
    }

    /** Lets the AI move after a short pause, so its move is visible as a reply. */
    private fun scheduleAi(snapshot: GameSnapshot) {
        if (replaying || !snapshot.aiToMove || aiJob?.isActive == true) return
        aiJob =
            viewModelScope.launch {
                delay(Tokens.Motion.aiThinkingMinMs.toLong())
                val before = _snapshot.value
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
                    val moved = next.moveCount > before.moveCount
                    val code = next.lastMove
                    val seat = before.toMove.toInt()
                    publish(next)
                    if (moved && code != null) {
                        history.recordPlay(code, seat)
                        history.saveTo(handle)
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
        private const val TAG = "CardBluff"

        fun factory(
            app: GameVaultApp,
            setup: GameSetup,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                // The ActiveGame store owner's CreationExtras carry no
                // SavedStateRegistryOwner, so createSavedStateHandle() throws
                // today; the plain-handle fallback keeps fresh-game behavior
                // until the owner supplies registry extras.
                val handle = runCatching { createSavedStateHandle() }.getOrElse { SavedStateHandle() }
                CardBluffViewModel(app, setup, handle)
            }
        }
    }
}

/**
 * The feedback for a board transition, if any (adapted from the TicTacToe
 * logic): every applied bid or challenge gets a move tick; the
 * finished-game events take precedence.
 */
private fun cardBluffFeedbackFor(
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
private fun cardBluffStatsBucket(
    mode: PlayMode,
    difficulty: Difficulty,
): String = if (mode == PlayMode.VS_AI) "ai:" + difficulty.name.lowercase() else "local"
