package app.gamevault.ui.blockblast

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
import app.gamevault.ui.components.ResultLine as SharedResultLine

/**
 * Holds one Block Blast session. The UI only draws [snapshot] and calls
 * [play], [undo] and [restart]; rules, deals and results live in Rust.
 *
 * Block Blast is solo (one seat, no AI), so [scores] stays `listOf(0)` —
 * there are no per-seat wins to count. The number that matters, the best
 * score, is exposed as [bestScore]: the best score recorded for this game
 * in the stats store, raised live by the current game's score, and
 * remembered across restarts in this sitting. The result card's stat line
 * is a plain [SharedResultLine.Record].
 *
 * Move codes are `tray_slot * 100 + anchor` (slot 0–2, anchor = row-major
 * cell 0–63 of the piece's effective bounding-box top-left corner), plus
 * the orientation codes `300 + slot` (rotate) and `310 + slot` (flip)
 * mirroring the core's `ROTATE_BASE`/`FLIP_BASE`. Orientation moves are
 * ordinary plays: they are validated against `legalMoves`, recorded in
 * the history, and replayed/undone by the core session like placements.
 */
class BlockBlastViewModel(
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
    private val bucket = blockStatsBucket(setup.mode, setup.difficulty)

    private val _snapshot = MutableStateFlow(session.snapshot())
    override val snapshot: StateFlow<GameSnapshot> = _snapshot.asStateFlow()

    private val _scores = MutableStateFlow(listOf(0))

    /** Solo game: no per-seat wins, so this is always `listOf(0)`. */
    override val scores: StateFlow<List<Int>> = _scores.asStateFlow()

    private val _resultLine = MutableStateFlow<SharedResultLine?>(null)

    /** The result card's stat line, once the finished game is recorded. */
    override val resultLine: StateFlow<SharedResultLine?> = _resultLine.asStateFlow()

    private val _bestScore = MutableStateFlow(0)

    /** Best score so far: the recorded best, or this sitting's high score. */
    val bestScore: StateFlow<Int> = _bestScore.asStateFlow()

    private val _feedback = Channel<FeedbackEvent>(Channel.BUFFERED)
    override val feedback: Flow<FeedbackEvent> = _feedback.receiveAsFlow()

    /** Recorded best score from before this sitting's games (new-best line). */
    private var bestBeforeGame = 0

    init {
        if (replaying) {
            viewModelScope.launch { replayHistory() }
        }
        viewModelScope.launch {
            val recorded = withContext(Dispatchers.IO) { readBestScore() }
            bestBeforeGame = recorded
            if (recorded > _bestScore.value) _bestScore.value = recorded
        }
    }

    /** Placement/orientation codes (see class doc); illegal ones are ignored. */
    override fun play(code: Int) {
        if (replaying) return
        val current = _snapshot.value
        val move = code.toUInt()
        if (current.result != null || current.aiToMove || move !in current.legalMoves) return
        try {
            val next = session.play(move)
            history.recordPlay(next.lastMove ?: move, current.toMove.toInt())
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
        feedbackFor(prev, next)?.let { _feedback.trySend(it) }
        val score = boardScore(next)
        if (score > _bestScore.value) _bestScore.value = score
        if (next.result == null) _resultLine.value = null
        if (next.result != null && prev.result == null) {
            onFinished(next, score)
            app.notifyStatsChanged()
        }
    }

    private fun onFinished(
        next: GameSnapshot,
        score: Int,
    ) {
        _resultLine.value = blockResultLine(score, boardLines(next), bestBeforeGame, next.moveCount.toInt())
        if (score > bestBeforeGame) bestBeforeGame = score
    }

    /** Best score in the stats store for this game (0 if none recorded). */
    private fun readBestScore(): Int {
        val entries = runCatching { app.store.stats(setup.kind) }.getOrNull().orEmpty()
        val recorded =
            entries.firstOrNull { it.bucket == bucket }?.bestScore
                ?: entries.maxOfOrNull { it.bestScore ?: 0L }
        return recorded?.toInt()?.coerceAtLeast(0) ?: 0
    }

    /** Current score from the board view (0 before the board is available). */
    private fun boardScore(snapshot: GameSnapshot): Int = (snapshot.board as? BoardView.BlockBlast)?.score?.toInt() ?: 0

    /** Total lines cleared from the board view (0 if unavailable). */
    private fun boardLines(snapshot: GameSnapshot): Int = (snapshot.board as? BoardView.BlockBlast)?.lines?.toInt() ?: 0

    override fun onCleared() {
        session.close()
    }

    companion object {
        private const val TAG = "BlockBlast"

        fun factory(
            app: GameVaultApp,
            setup: GameSetup,
            handle: SavedStateHandle = SavedStateHandle(),
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { BlockBlastViewModel(app, setup, handle) }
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
        val cleared = (next.board as? BoardView.BlockBlast)?.lastCleared?.isNotEmpty() == true
        if (cleared) FeedbackEvent.Select else FeedbackEvent.Move
    }

    else -> {
        null
    }
}

/**
 * The stats bucket Block Blast results go into. Block Blast is a one-seat
 * solo turn game (not a PuzzleSession game): the core rejects AI seats for
 * it, so the Rust turn-session recorder always writes the `local` bucket
 * (never `ai:<difficulty>` or a puzzle level bucket).
 */
private fun blockStatsBucket(
    mode: PlayMode,
    difficulty: Difficulty,
): String = "local"

/**
 * The result card's stat line for a finished Block Blast game: a
 * new-best-score record when this game beat the recorded best, else the
 * final score against the best.
 */
private fun blockResultLine(
    score: Int,
    lines: Int,
    bestBefore: Int,
    moves: Int,
): SharedResultLine = if (score > bestBefore && score > 0) {
    SharedResultLine.Record(R.string.result_block_new_best_lines, score, lines)
} else {
    SharedResultLine.Record(
        R.string.result_block_score_best_lines_moves,
        score,
        maxOf(bestBefore, score),
        lines,
        moves,
    )
}
