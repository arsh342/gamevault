package app.gamevault.ui.ginrummy

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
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
import app.gamevault.core.VaultStore
import app.gamevault.feedback.FeedbackEvent
import app.gamevault.ui.GameSetup
import app.gamevault.ui.TurnGameHistory
import app.gamevault.ui.TurnGameOp
import app.gamevault.ui.TurnGameViewModel
import app.gamevault.ui.components.ResultLine
import app.gamevault.ui.components.resultLineFor
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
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
 * Holds one Gin Rummy session. The UI only draws [snapshot] and calls
 * [play] (0 = draw stock, 1 = take discard top, 2 = knock, 3 = next hand,
 * `100 + card` = discard that card), [undo] and [restart]; rules, AI,
 * results and stats all live in Rust.
 *
 * Unlike the TicTacToe/Four-in-a-Row VMs, [scores] is not a running tally
 * of games won: it is the live match score per seat (first to 100, from
 * the board snapshot), because that is what the Gin Rummy plaques
 * display. The AI moves one step at a time (draw, then discard or knock,
 * then next hand), so [scheduleAi] re-runs on every [publish] and the
 * steps play out with a pause between them.
 */
class GinRummyViewModel(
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
    private val bucket = ginRummyStatsBucket(setup.mode, setup.difficulty)

    private val _snapshot = MutableStateFlow(session.snapshot())
    override val snapshot: StateFlow<GameSnapshot> = _snapshot.asStateFlow()

    private val _scores = MutableStateFlow(matchScores(_snapshot.value))

    /** Live match points per seat (first to 100), from the latest board snapshot. */
    override val scores: StateFlow<List<Int>> = _scores.asStateFlow()

    private val _resultLine = MutableStateFlow<ResultLine?>(null)
    override val resultLine: StateFlow<ResultLine?> = _resultLine.asStateFlow()

    private val _feedback = Channel<FeedbackEvent>(Channel.BUFFERED)
    override val feedback: Flow<FeedbackEvent> = _feedback.receiveAsFlow()

    private var aiJob: Job? = null
    private var bestStreak = 0

    init {
        if (replaying) {
            viewModelScope.launch { replayHistory() }
        }
        viewModelScope.launch {
            bestStreak = withContext(Dispatchers.IO) { readEntry()?.bestStreak?.toInt() ?: 0 }
        }
        scheduleAi(_snapshot.value)
    }

    /**
     * [code] is the FFI move code: [MOVE_DRAW_STOCK] / [MOVE_DRAW_DISCARD]
     * in the draw phase, [MOVE_KNOCK] or `100 + card` (a discard) in the
     * discard phase, and [MOVE_NEXT_HAND] between hands.
     */
    override fun play(code: Int) {
        if (replaying) return
        val current = _snapshot.value
        if (current.aiToMove || code.toUInt() !in current.legalMoves) return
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
        if (replaying) return
        val prev = _snapshot.value
        if (!prev.canUndo) return
        cancelAi()
        try {
            // Match scores are recomputed from the restored board in publish().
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
        cancelAi()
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

    /** Re-applies recorded ops without publishing; AI-seat ops replay via playAi(). */
    private suspend fun replayOpsInto(
        target: GameSession,
        ops: List<TurnGameOp>,
    ): Pair<GameSnapshot, Int> {
        var current = target.snapshot()
        var applied = 0
        for (op in ops) {
            currentCoroutineContext().ensureActive()
            val before = current
            if (op is TurnGameOp.Undo) {
                val next =
                    try {
                        target.undo()
                    } catch (e: GameException) {
                        Log.w(TAG, "Restore replay stopped after $applied ops: $e")
                        break
                    }
                current = next
                applied++
            } else if (before.aiToMove) {
                val next =
                    try {
                        target.playAi()
                    } catch (e: GameException) {
                        Log.w(TAG, "Restore replay stopped after $applied ops: $e")
                        break
                    }
                if (next.revision == before.revision) break
                current = next
                if (op is TurnGameOp.Play && next.lastMove != null && next.lastMove != op.code) break
                applied++
            } else if (op is TurnGameOp.Play) {
                val next =
                    try {
                        target.play(op.code)
                    } catch (e: GameException) {
                        Log.w(TAG, "Restore replay stopped after $applied ops: $e")
                        break
                    }
                current = next
                applied++
            } else {
                break
            }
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
        _scores.value = matchScores(next)
        ginRummyFeedbackFor(prev, next)?.let { _feedback.trySend(it) }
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
     * Match points per seat for [snapshot], taken from the board's own
     * `matchScores`. Always at least 2 seats; a board variant the screen
     * cannot render still yields a correctly sized zeroed list for the
     * plaques.
     */
    private fun matchScores(snapshot: GameSnapshot): List<Int> {
        val seatCount = maxOf(2, setup.names.size)
        val board = snapshot.board as? BoardView.GinRummy
        val scores = board?.matchScores
        if (board != null && scores != null && scores.size >= seatCount) {
            return List(seatCount) { seat -> scores.getOrElse(seat) { 0.toUShort() }.toInt() }
        }
        return List(seatCount) { 0 }
    }

    /** Lets the AI move after a short pause, so its move is visible as a reply. */
    private fun scheduleAi(snapshot: GameSnapshot) {
        if (replaying || !snapshot.aiToMove || aiJob?.isActive == true) return
        val owner = session
        val before = snapshot
        aiJob =
            viewModelScope.launch {
                delay(Tokens.Motion.aiThinkingMinMs.toLong())
                val next =
                    try {
                        withContext(Dispatchers.Default) { owner.playAi() }
                    } catch (_: GameException.Superseded) {
                        return@launch // undo or restart happened meanwhile
                    } catch (_: GameException) {
                        // AI failure must never crash the game: fall back to the
                        // current snapshot (unchanged revision, so nothing publishes).
                        runCatching { owner.snapshot() }.getOrNull()
                    }
                aiJob = null
                if (next != null && owner === session && next.revision > _snapshot.value.revision) {
                    val code = next.lastMove
                    if (code != null && next.revision > before.revision) {
                        history.recordPlay(code, before.toMove.toInt())
                        history.saveTo(handle)
                    }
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
        private const val TAG = "GinRummy"

        /** Move code: draw the top stock card. */
        const val MOVE_DRAW_STOCK = 0

        /** Move code: take the discard pile's top card. */
        const val MOVE_DRAW_DISCARD = 1

        /** Move code: knock (best discard is thrown automatically). */
        const val MOVE_KNOCK = 2

        /** Move code: deal the next hand (between hands). */
        const val MOVE_NEXT_HAND = 3

        /** Discard codes are `DISCARD_CODE_BASE + card`. */
        const val DISCARD_CODE_BASE = 100

        fun factory(
            app: GameVaultApp,
            setup: GameSetup,
            handle: SavedStateHandle = SavedStateHandle(),
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { GinRummyViewModel(app, setup, handle) }
        }
    }
}

/**
 * The feedback for a board transition, if any (adapted from the TicTacToe
 * logic): every applied draw, discard or knock gets a move tick; the
 * finished-match events take precedence.
 */
private fun ginRummyFeedbackFor(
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
private fun ginRummyStatsBucket(
    mode: PlayMode,
    difficulty: Difficulty,
): String = if (mode == PlayMode.VS_AI) "ai:" + difficulty.name.lowercase() else "local"
