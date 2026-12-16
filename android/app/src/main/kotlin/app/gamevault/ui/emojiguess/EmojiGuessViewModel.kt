package app.gamevault.ui.emojiguess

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
 * Holds Emoji Guess's one-seat Rust session. The UI only draws
 * [snapshot] and calls [play] with an option index (0–3), [undo] and
 * [restart]; puzzle generation, scoring, lives and stats all live in
 * Rust. The board view carries the emoji sequence, its category, the
 * four options, the answer index, round/score/streak/lives, and the
 * current pick — the answer index lets the screen mark the correct
 * option once a pick is recorded.
 *
 * Move semantics (core contract): while `picked == -1`, tapping option
 * i records the pick; once `picked >= 0`, any play advances to the
 * next round (the screen auto-advances after a short feedback delay
 * and also advances on any further option tap). Running out of lives
 * and advancing reports `Lost`.
 *
 * Emoji Guess is solo (seat 0 only), so there is no AI scheduling
 * here: `aiToMove` is never true for this game. The guard against it
 * mirrors the other turn-game ViewModels and keeps the shared screen
 * contract honest. [scores] is the game's live score (`listOf(score)`,
 * recomputed from the board on every publish, undo included), since
 * that — not wins — is the number the screen shows.
 *
 * Finishing is a score chase, not a win: the result card never
 * celebrates a win — it shows the Score/Best line (a new-best record
 * when this game beat the recorded best), exposed as
 * [bestScore]/[newBestScore] in the SpellingBee/Tile2048 pattern.
 */
class EmojiGuessViewModel(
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
    private val bucket = emojiGuessStatsBucket(setup.mode, setup.difficulty)

    private val _snapshot = MutableStateFlow(session.snapshot())
    override val snapshot: StateFlow<GameSnapshot> = _snapshot.asStateFlow()

    private val _scores = MutableStateFlow(scoreOf(_snapshot.value))

    /** The live Emoji Guess score, one entry (solo game). */
    override val scores: StateFlow<List<Int>> = _scores.asStateFlow()

    private val _resultLine = MutableStateFlow<SharedResultLine?>(null)

    /** The result card's stat line (final score against the best). */
    override val resultLine: StateFlow<SharedResultLine?> = _resultLine.asStateFlow()

    private val _feedback = Channel<FeedbackEvent>(Channel.BUFFERED)
    override val feedback: Flow<FeedbackEvent> = _feedback.receiveAsFlow()

    private val _bestScore = MutableStateFlow(0)

    /** Best score so far: the recorded best, or this sitting's high score. */
    val bestScore: StateFlow<Int> = _bestScore.asStateFlow()

    private val _newBestScore = MutableStateFlow(false)

    /** Whether the finished game just set a new best score. */
    val newBestScore: StateFlow<Boolean> = _newBestScore.asStateFlow()

    /** Recorded best score from before this sitting's games (new-best line). */
    private var bestBeforeGame = 0

    /** The current board view, or null before the board is available. */
    private fun boardOrNull(): BoardView.EmojiGuess? = _snapshot.value.board as? BoardView.EmojiGuess

    /** The emoji sequence to decode (empty before the board is available). */
    val emojis: String get() = boardOrNull()?.emojis.orEmpty()

    /** The category hint shown under the emojis. */
    val category: String get() = boardOrNull()?.category.orEmpty()

    /** The four answer options for the current round. */
    val options: List<String> get() = boardOrNull()?.options.orEmpty()

    /** Index (0–3) of the correct option, or -1 before the board is available. */
    val answerIndex: Int get() = boardOrNull()?.answerIndex?.toInt() ?: -1

    /** The current round number. */
    val round: Int get() = boardOrNull()?.round?.toInt() ?: 0

    /** The running score. */
    val score: Int get() = boardOrNull()?.score?.toInt() ?: 0

    /** Consecutive correct picks. */
    val streak: Int get() = boardOrNull()?.streak?.toInt() ?: 0

    /** Lives remaining. */
    val livesLeft: Int get() = boardOrNull()?.livesLeft?.toInt() ?: 0

    /** Picked option (0–3), or -1 while awaiting a pick. */
    val picked: Int get() = boardOrNull()?.picked?.toInt() ?: -1

    /** Whether the current pick is the correct option. */
    val pickedCorrect: Boolean get() = boardOrNull()?.pickedCorrect ?: false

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

    override fun play(code: Int) {
        if (replaying) return
        val current = _snapshot.value
        val moveCode = code.toUInt()
        if (current.aiToMove || moveCode !in current.legalMoves) return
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
        if (replaying) return
        val prev = _snapshot.value
        if (!prev.canUndo) return
        try {
            // Scores are recomputed from the restored board in publish().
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
        _scores.value = scoreOf(next)
        val score = _scores.value.firstOrNull() ?: 0
        if (score > _bestScore.value) _bestScore.value = score
        emojiGuessFeedbackFor(prev, next)?.let { _feedback.trySend(it) }
        if (next.result == null) {
            _resultLine.value = null
            _newBestScore.value = false
        }
        if (next.result != null && prev.result == null) {
            _newBestScore.value = score > bestBeforeGame && score > 0
            _resultLine.value = emojiGuessResultLine(next, bestBeforeGame)
            if (score > bestBeforeGame) bestBeforeGame = score
            app.notifyStatsChanged()
        }
    }

    /** Best score in the stats store for this game (0 if none recorded). */
    private fun readBestScore(): Int {
        val entries = runCatching { app.store.stats(setup.kind) }.getOrNull().orEmpty()
        val recorded =
            entries.firstOrNull { it.bucket == bucket }?.bestScore
                ?: entries.maxOfOrNull { it.bestScore ?: 0L }
        return recorded?.toInt()?.coerceAtLeast(0) ?: 0
    }

    override fun onCleared() {
        session.close()
    }

    companion object {
        private const val TAG = "EmojiGuess"

        fun factory(
            app: GameVaultApp,
            setup: GameSetup,
            handle: SavedStateHandle = SavedStateHandle(),
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { EmojiGuessViewModel(app, setup, handle) }
        }

        /** The game's score for [snapshot]: `listOf(score)`, or 0 before the board is available. */
        private fun scoreOf(snapshot: GameSnapshot): List<Int> = listOf((snapshot.board as? BoardView.EmojiGuess)?.score?.toInt() ?: 0)
    }
}

/** The feedback to give when the board goes from [prev] to [next], if any. */
fun emojiGuessFeedbackFor(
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

/**
 * The stats bucket Emoji Guess results go into. Emoji Guess is a one-seat
 * solo turn game: the core rejects AI seats for it, so the Rust turn-session
 * recorder always writes the `local` bucket (never `ai:<difficulty>`).
 */
private fun emojiGuessStatsBucket(
    mode: PlayMode,
    difficulty: Difficulty,
): String = "local"

/**
 * The result card's stat line for a finished Emoji Guess snapshot:
 * a new-best-score record when this game beat the recorded best,
 * else the final score against the best. Emoji Guess is a 1-seat
 * solo game, so there is no streak/record line to show.
 */
fun emojiGuessResultLine(
    snapshot: GameSnapshot,
    bestBefore: Int,
): SharedResultLine? {
    if (snapshot.result == null) return null
    val board = snapshot.board as? BoardView.EmojiGuess
    return if (board != null) {
        val score = board.score.toInt()
        if (score > bestBefore && score > 0) {
            SharedResultLine.Record(R.string.result_new_best_score, score)
        } else {
            SharedResultLine.Record(R.string.result_score_best, score, maxOf(bestBefore, score))
        }
    } else {
        SharedResultLine.Record(R.string.result_game_complete)
    }
}
