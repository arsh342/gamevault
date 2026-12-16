package app.gamevault.ui.battleship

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
 * Holds one Battleship session. The UI only draws [snapshot] and calls
 * [play], [undo] and [restart]; rules, AI, results and stats all live in
 * Rust.
 *
 * Move codes (the FFI contract): 0–99 = Fire(cell) during the firing phase;
 * 1000–1999 = Place(ship, anchor, vertical) during the placement phase,
 * encoded `1000 + (ship - 1) * 200 + anchor * 2 + vertical` with ship 1–5,
 * anchor 0–99 (row-major) and vertical 0/1.
 *
 * Unlike the TicTacToe/Four-in-a-Row VMs, [scores] is not a running tally of
 * games won: it is the number of opposing ships sunk *by* each seat (from the
 * board snapshot), because that is what the Battleship plaques display. The
 * AI moves one shot — or, during placement, one ship — at a time, so
 * [scheduleAi] re-runs on every [publish] and successive AI moves play out
 * with a pause between them.
 */
class BattleshipViewModel(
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
    private val bucket = battleshipStatsBucket(setup.mode, setup.difficulty)

    private val _snapshot = MutableStateFlow(session.snapshot())
    override val snapshot: StateFlow<GameSnapshot> = _snapshot.asStateFlow()

    private val _scores = MutableStateFlow(sunkCounts(_snapshot.value))

    /** Live ships sunk by each seat, from the latest board snapshot. */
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

    /** [code] is a cell 0–99 to Fire, or a placement code 1000–1999 to Place. */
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
            // Sunk counts are recomputed from the restored board in publish().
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
        _scores.value = sunkCounts(next)
        battleshipFeedbackFor(prev, next)?.let { _feedback.trySend(it) }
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
     * Ships sunk *by* each seat for [snapshot], taken from the board's own
     * sunk lists (`sunk0` = seat 0's lost ships, so seat 1's score).
     * Always at least 2 seats; a board variant the screen cannot render
     * still yields a correctly sized zeroed list for the plaques.
     */
    private fun sunkCounts(snapshot: GameSnapshot): List<Int> {
        val seatCount = maxOf(2, setup.names.size)
        val board = snapshot.board as? BoardView.Battleship
        if (board != null) {
            val sunkBySeat0 = board.sunk1.size
            val sunkBySeat1 = board.sunk0.size
            return List(seatCount) { seat ->
                when (seat) {
                    0 -> sunkBySeat0
                    1 -> sunkBySeat1
                    else -> 0
                }
            }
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
        private const val TAG = "Battleship"

        fun factory(
            app: GameVaultApp,
            setup: GameSetup,
            handle: SavedStateHandle = SavedStateHandle(),
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { BattleshipViewModel(app, setup, handle) }
        }
    }
}

/**
 * The feedback for a board transition, if any (adapted from the GoFish
 * logic): every applied placement or shot gets a move tick; the
 * finished-game events take precedence.
 */
private fun battleshipFeedbackFor(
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
private fun battleshipStatsBucket(
    mode: PlayMode,
    difficulty: Difficulty,
): String = if (mode == PlayMode.VS_AI) "ai:" + difficulty.name.lowercase() else "local"
