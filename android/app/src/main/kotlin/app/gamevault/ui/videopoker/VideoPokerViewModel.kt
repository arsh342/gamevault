package app.gamevault.ui.videopoker

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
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
import app.gamevault.core.VaultStore
import app.gamevault.feedback.FeedbackEvent
import app.gamevault.ui.GameSetup
import app.gamevault.ui.TurnGameHistory
import app.gamevault.ui.TurnGameOp
import app.gamevault.ui.TurnGameViewModel
import app.gamevault.ui.components.ResultLine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

/**
 * Holds one Video Poker session. The UI only draws [snapshot] and calls
 * [play] with a move code (0–4 = toggle hold on that card, 10 = draw,
 * 20 = deal, 100 + n = bet n), [undo] and [restart]; rules, the deck, the
 * paytable and stats all live in Rust.
 *
 * Video Poker is solo (seat 0 only; the paytable is the house), so there
 * is no AI scheduling here: `aiToMove` is never true for this game. The
 * guard against it mirrors the other turn-game ViewModels and keeps the
 * shared screen contract honest.
 *
 * [scores] is the headline stat: whenever the board view is a
 * [BoardView.VideoPoker] it mirrors that board's `credits` as a
 * one-element list, recomputed on every publish so undo/restart stay
 * consistent — credits are the run's story, since the game only ends
 * when they reach zero.
 */
class VideoPokerViewModel(
    private val app: GameVaultApp,
    override val setup: GameSetup,
    private val handle: SavedStateHandle = SavedStateHandle(),
) : ViewModel(),
    TurnGameViewModel {
    private var history: TurnGameHistory =
        TurnGameHistory.restoreFrom(handle).let { restored ->
            if (restored.seed == 0uL && restored.actions.isEmpty()) {
                TurnGameHistory(Random.nextLong().toULong()).also { it.saveTo(handle) }
            } else {
                restored
            }
        }

    // Store-less while a restored history replays, so replaying a finished game
    // cannot double-record its result; swapped for a store-backed session below.
    private var session =
        createSession(history.seed, if (history.actions.isEmpty()) app.store else null)

    private var replaying = history.actions.isNotEmpty()

    private val _snapshot = MutableStateFlow(session.snapshot())
    override val snapshot: StateFlow<GameSnapshot> = _snapshot.asStateFlow()

    private val _scores = MutableStateFlow(listOf(videoPokerCredits(_snapshot.value)))

    /** Current credit balance from the board (one seat, so one entry). */
    override val scores: StateFlow<List<Int>> = _scores.asStateFlow()

    private val _resultLine = MutableStateFlow<ResultLine?>(null)

    /** The result card's stat line, once the session is recorded (broke). */
    override val resultLine: StateFlow<ResultLine?> = _resultLine.asStateFlow()

    private val _feedback = Channel<FeedbackEvent>(Channel.BUFFERED)
    override val feedback: Flow<FeedbackEvent> = _feedback.receiveAsFlow()

    init {
        if (replaying) {
            viewModelScope.launch { replayHistory() }
        }
    }

    override fun play(code: Int) {
        if (replaying) return
        val current = _snapshot.value
        val ucode = code.toUInt()
        if (current.aiToMove || ucode !in current.legalMoves) return
        try {
            val next = session.play(ucode)
            history.recordPlay(next.lastMove ?: ucode, current.toMove.toInt())
            history.saveTo(handle)
            publish(next)
        } catch (e: GameException) {
            Log.w(TAG, "Move rejected: $e")
        }
    }

    override fun undo() {
        if (replaying) return
        val prev = _snapshot.value
        if (!prev.canUndo) return
        try {
            // publish() overwrites _scores from the board, so undoing the
            // losing draw also restores the balance (and clears the result).
            val next = session.undo()
            history.recordUndo()
            history.saveTo(handle)
            publish(next)
        } catch (e: GameException) {
            Log.w(TAG, "Undo rejected: $e")
        }
    }

    override fun restart() {
        if (replaying) return
        try {
            val newSeed = Random.nextLong().toULong()
            val fresh = createSession(newSeed, app.store)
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

    private fun createSession(
        seed: ULong,
        store: VaultStore?,
    ): GameSession = GameSession(setup.kind, setup.seats(), seed, store)

    /** Re-applies recorded human ops without publishing; stops at the first rejected op. */
    private suspend fun replayOpsInto(
        target: GameSession,
        ops: List<TurnGameOp>,
    ): Pair<GameSnapshot, Int> {
        var current = target.snapshot()
        var applied = 0
        for (op in ops) {
            currentCoroutineContext().ensureActive()
            val next =
                try {
                    when (op) {
                        is TurnGameOp.Play -> target.play(op.code)
                        TurnGameOp.Roll -> current
                        TurnGameOp.Undo -> target.undo()
                    }
                } catch (e: GameException) {
                    Log.w(TAG, "Restore replay stopped after $applied ops: $e")
                    break
                }
            current = next
            applied++
        }
        return current to applied
    }

    private suspend fun replayHistory() {
        val ops = history.actions
        if (ops.isEmpty()) return
        val seed = history.seed
        val (scratchSnap, applied) =
            try {
                session.setReplayMode(true)
                withContext(Dispatchers.Default) { replayOpsInto(session, ops) }
            } finally {
                runCatching { session.setReplayMode(false) }
            }
        var finalSnap = scratchSnap
        var finalApplied = applied
        if (scratchSnap.result == null) {
            // Swap the store-less scratch session for a store-backed one replayed
            // to the same position, so the eventual finish records exactly once.
            try {
                val live = createSession(seed, app.store)
                val (liveSnap, liveApplied) =
                    try {
                        live.setReplayMode(true)
                        withContext(Dispatchers.Default) { replayOpsInto(live, ops.take(applied)) }
                    } finally {
                        runCatching { live.setReplayMode(false) }
                    }
                val old = session
                session = live
                old.close()
                finalSnap = liveSnap
                finalApplied = liveApplied
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Restore replay: store-backed session swap failed: $e")
            }
        }
        if (finalApplied < ops.size) {
            history = TurnGameHistory(seed, ops.take(finalApplied))
        }
        history.saveTo(handle)
        replaying = false
        publish(finalSnap)
    }

    private fun publish(next: GameSnapshot) {
        val prev = _snapshot.value
        _snapshot.value = next
        _scores.value = listOf(videoPokerCredits(next))
        videoPokerFeedbackFor(prev, next)?.let { _feedback.trySend(it) }
        if (next.result == null) _resultLine.value = null
        if (next.result != null && prev.result == null) {
            _resultLine.value = videoPokerResultLine(next)
            app.notifyStatsChanged()
        }
    }

    override fun onCleared() {
        session.close()
    }

    companion object {
        private const val TAG = "VideoPoker"

        /** Move code toggling hold on card i: `MOVE_TOGGLE_HOLD_BASE + i` (0–4). */
        const val MOVE_TOGGLE_HOLD_BASE = 0

        /** Move code: replace every unheld card and settle the hand. */
        const val MOVE_DRAW = 10

        /** Move code: pay the bet and deal five cards. */
        const val MOVE_DEAL = 20

        /** Move code betting n credits: `MOVE_BET_BASE + n` (101–105). */
        const val MOVE_BET_BASE = 100

        fun factory(
            app: GameVaultApp,
            setup: GameSetup,
            handle: SavedStateHandle = SavedStateHandle(),
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { VideoPokerViewModel(app, setup, handle) }
        }
    }
}

/** Current credits from the Video Poker board (0 before it exists). */
private fun videoPokerCredits(snapshot: GameSnapshot): Int = (snapshot.board as? BoardView.VideoPoker)?.credits?.toInt() ?: 0

/** The Video Poker board of [snapshot], or null when it is not one. */
private fun videoPokerBoard(snapshot: GameSnapshot): BoardView.VideoPoker? = snapshot.board as? BoardView.VideoPoker

/**
 * The feedback to give when the board goes from [prev] to [next], if any:
 * finishing the session (broke) by result, a paying draw as a victory,
 * and any other played move as a plain move tick.
 */
fun videoPokerFeedbackFor(
    prev: GameSnapshot,
    next: GameSnapshot,
): FeedbackEvent? {
    val prevBoard = videoPokerBoard(prev)
    val nextBoard = videoPokerBoard(next)
    val justDrew =
        prevBoard?.phase?.toInt() == PHASE_HOLDING &&
            nextBoard?.phase?.toInt() == PHASE_DREW
    val payout = nextBoard?.lastPayout?.toInt() ?: 0
    return when {
        next.result != null && prev.result == null -> {
            when (next.result) {
                PlayerResult.WON -> FeedbackEvent.Victory
                PlayerResult.LOST -> FeedbackEvent.Defeat
                else -> FeedbackEvent.Draw
            }
        }

        justDrew && payout > 0 -> {
            FeedbackEvent.Victory
        }

        next.moveCount > prev.moveCount -> {
            FeedbackEvent.Move
        }

        else -> {
            null
        }
    }
}

/**
 * The result card's stat line for a finished Video Poker snapshot. The
 * core ends a session only at zero credits (broke between hands), so the
 * line names that; there is no win terminal to celebrate.
 */
fun videoPokerResultLine(snapshot: GameSnapshot): ResultLine? {
    if (snapshot.result == null) return null
    return ResultLine.Record(R.string.result_broke_out_of_credits)
}

/** Board phase: a hand is dealt; toggle holds, then draw. */
private const val PHASE_HOLDING = 1

/** Board phase: hand resolved and paid, ready for the next bet/deal. */
private const val PHASE_DREW = 2
