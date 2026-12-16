package app.gamevault.ui.yahtzee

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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

/**
 * Holds one Yahtzee session. The UI only draws [snapshot] and calls [play]
 * (0 = Roll, 10 + die index = ToggleKeep, 100 + category = Score),
 * [undo] and [restart]; rules and stats all live in Rust.
 *
 * Yahtzee is solo (seat 0 only), so there is no AI scheduling here:
 * `aiToMove` is never true for this game. The guard against it mirrors the
 * other turn-game ViewModels and keeps the shared screen contract honest.
 *
 * [scores] is the live scorecard total: whenever the board view is a
 * [BoardView.Yahtzee] it mirrors that board's `total` as a one-element list,
 * so the plaque shows the chase score including any upper-section bonus.
 *
 * Completing the card is a score chase, not a win: the core reports
 * `Won` whatever the total, so the result card never celebrates a
 * win — it shows the Score/Best line (a new-best record when this
 * game beat the recorded best), exposed as [bestScore]/
 * [newBestScore] in the Tile2048 pattern.
 */
class YahtzeeViewModel(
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

    // True from construction when a replay is pending (it runs after the
    // best-score load below), so input is blocked until the replay publishes.
    private var replaying = history.isRestorable && history.actions.isNotEmpty()
    private val bucket = yahtzeeStatsBucket(setup.mode, setup.difficulty)

    private val _snapshot = MutableStateFlow(session.snapshot())
    override val snapshot: StateFlow<GameSnapshot> = _snapshot.asStateFlow()

    private val _scores =
        MutableStateFlow(
            listOf((_snapshot.value.board as? BoardView.Yahtzee)?.total?.toInt() ?: 0),
        )

    /** The live Yahtzee total from the board (one seat, so one entry). */
    override val scores: StateFlow<List<Int>> = _scores.asStateFlow()

    private val _resultLine = MutableStateFlow<ResultLine?>(null)

    /** The result card's stat line ("Score N"), once the card is recorded. */
    override val resultLine: StateFlow<ResultLine?> = _resultLine.asStateFlow()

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

    init {
        viewModelScope.launch {
            val recorded = withContext(Dispatchers.IO) { readBestScore() }
            bestBeforeGame = recorded
            if (recorded > _bestScore.value) _bestScore.value = recorded
            // Replay after the best-score load so a restored finished game's
            // result line/new-best flag are computed against the recorded best.
            replayHistory()
        }
    }

    override fun play(code: Int) {
        if (replaying) return
        val current = _snapshot.value
        val ucode = code.toUInt()
        if (current.aiToMove || ucode !in current.legalMoves) return
        try {
            val next = session.play(ucode)
            publish(next)
            history.recordPlay(next.lastMove ?: ucode, current.toMove.toInt())
            history.saveTo(handle)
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
            // publish() overwrites _scores from the board, so undoing the
            // final score also takes the total (and the result line) back.
            publish(next)
        } catch (e: GameException) {
            Log.w(TAG, "Undo rejected: $e")
        }
    }

    override fun restart() {
        if (replaying) return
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
     * seed) and publishes only the final snapshot, without recording the ops
     * again or emitting move feedback for the replay. Input is blocked via
     * [replaying] for the duration.
     */
    private fun replayHistory() {
        if (!history.isRestorable || history.actions.isEmpty()) {
            replaying = false
            return
        }
        replaying = true
        try {
            session.setReplayMode(true)
            var next = _snapshot.value
            for (op in history.actions) {
                next =
                    when (op) {
                        is TurnGameOp.Play -> session.play(op.code)
                        TurnGameOp.Roll -> next
                        TurnGameOp.Undo -> session.undo()
                    }
            }
            replaying = false
            publish(next, replayed = true)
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
        (next.board as? BoardView.Yahtzee)?.let { board ->
            _scores.value = listOf(board.total.toInt())
        }
        val score = (next.board as? BoardView.Yahtzee)?.total?.toInt() ?: 0
        if (score > _bestScore.value) _bestScore.value = score
        if (!replayed) feedbackFor(prev, next)?.let { _feedback.trySend(it) }
        if (next.result == null) {
            _resultLine.value = null
            _newBestScore.value = false
        }
        if (next.result != null && prev.result == null) {
            _newBestScore.value = score > bestBeforeGame && score > 0
            _resultLine.value = yahtzeeResultLine(next, bestBeforeGame)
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
        private const val TAG = "Yahtzee"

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
                YahtzeeViewModel(app, setup, handle)
            }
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
        FeedbackEvent.Move
    }

    else -> {
        null
    }
}

/**
 * The stats bucket Yahtzee results go into. Yahtzee is a one-seat solo turn
 * game: the core rejects AI seats for it, so the Rust turn-session recorder
 * always writes the `local` bucket (never `ai:<difficulty>`).
 */
private fun yahtzeeStatsBucket(
    mode: PlayMode,
    difficulty: Difficulty,
): String = "local"

/**
 * The result card's stat line for a finished Yahtzee snapshot: a
 * new-best-score record when this game beat the recorded best, else
 * the final scorecard total (which the core includes any
 * upper-section bonus in) against the best. Completing the card is
 * a solo score chase whatever the total, so the total is the story
 * — there is no streak/record line to show.
 */
fun yahtzeeResultLine(
    snapshot: GameSnapshot,
    bestBefore: Int,
): ResultLine? {
    if (snapshot.result == null) return null
    val total = (snapshot.board as? BoardView.Yahtzee)?.total?.toInt() ?: 0
    return if (total > bestBefore && total > 0) {
        ResultLine.Record(R.string.result_new_best_score, total)
    } else {
        ResultLine.Record(R.string.result_score_best, total, maxOf(bestBefore, total))
    }
}
