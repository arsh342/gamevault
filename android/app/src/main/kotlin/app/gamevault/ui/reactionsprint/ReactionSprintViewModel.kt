package app.gamevault.ui.reactionsprint

import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.gamevault.GameVaultApp
import app.gamevault.R
import app.gamevault.core.ArcadeAction
import app.gamevault.core.ArcadeException
import app.gamevault.core.ArcadeSession
import app.gamevault.core.ArcadeSnapshot
import app.gamevault.core.ArcadeView
import app.gamevault.core.ReactionPhase
import app.gamevault.feedback.FeedbackEvent
import app.gamevault.ui.GameSetup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random
import app.gamevault.ui.components.ResultLine as SharedResultLine

class ReactionSprintViewModel(private val app: GameVaultApp, val setup: GameSetup) : ViewModel() {
    private val sessionLock = Any()
    private val session = ArcadeSession(setup.kind, Random.nextLong().toULong(), nowMicros(), setup.difficulty)
        .also { it.setStore(app.store) }
    private val _snapshot = MutableStateFlow(session.snapshot())
    val snapshot: StateFlow<ArcadeSnapshot> = _snapshot.asStateFlow()
    private val _feedback = Channel<FeedbackEvent>(Channel.BUFFERED)
    val feedback: Flow<FeedbackEvent> = _feedback.receiveAsFlow()
    private val _paused = MutableStateFlow(false)
    val isPaused: StateFlow<Boolean> = _paused.asStateFlow()
    private val _resultLine = MutableStateFlow<SharedResultLine?>(null)

    /** The result card's stat line, once the finished run is recorded. */
    val resultLine: StateFlow<SharedResultLine?> = _resultLine.asStateFlow()

    private val _bestScore = MutableStateFlow(0)

    /** Best score so far: the recorded best, or this sitting's high score. */
    val bestScore: StateFlow<Int> = _bestScore.asStateFlow()

    private val _newBestScore = MutableStateFlow(false)

    /** Whether the finished run just set a new best score. */
    val newBestScore: StateFlow<Boolean> = _newBestScore.asStateFlow()

    /** Recorded best score from before this sitting's runs (new-best line). */
    private var bestBeforeGame = 0
    private var ticker: Job? = null

    // Pause origins tracked separately so lifecycle (screen calls pause()/
    // resume() gated by its lifecyclePaused flag) and the rules sheet
    // (pauseAuto()/resumeAuto()) cannot resume each other's pause: the
    // session pauses/resumes only when the last origin clears.
    private var manualPaused = false
    private var autoPaused = false
    private val paused get() = manualPaused || autoPaused

    // Restart guard: a ticker cancelled by restart() can still publish one
    // stale pre-restart snapshot (publish is outside sessionLock and cancel
    // is async). Each ticker captures this; restart() increments it and the
    // ticker drops snapshots from an older generation.
    @Volatile private var tickerGeneration = 0

    /**
     * Entry/restart grace: presses within 750 ms of construction or
     * restart are dropped. QA saw a Start/Play-again tap (or an impatient
     * second tap right behind it) land on the board during round 1's
     * WAITING phase and count as a false start. 750 ms is safely below
     * the core's shortest first wait (800 ms on Hard), so no legitimate
     * GO tap can fall inside the window; later rounds are unaffected.
     */
    @Volatile private var pressArmedAtMicros = nowMicros()

    @Volatile private var closed = false

    init {
        viewModelScope.launch {
            val recorded = withContext(Dispatchers.IO) { readBestScore() }
            bestBeforeGame = recorded
            if (recorded > _bestScore.value) _bestScore.value = recorded
        }
        startTicker()
    }

    fun input(action: ArcadeAction) {
        if (closed || paused || _snapshot.value.gameOver) return
        if (action == ArcadeAction.Press && nowMicros() - pressArmedAtMicros < 750_000uL) return
        val next = synchronized(sessionLock) {
            try {
                session.input(action, nowMicros())
            } catch (_: ArcadeException) {
                runCatching { session.snapshot() }.getOrElse { _snapshot.value }
            } catch (_: IllegalStateException) {
                _snapshot.value // session closed concurrently; ignore
            }
        }
        publish(next)
    }

    fun restart() {
        if (closed) return
        pressArmedAtMicros = nowMicros()
        tickerGeneration++
        stopTicker()
        try {
            publish(synchronized(sessionLock) { session.restart(nowMicros()) })
        } catch (e: Exception) {
            Log.w(TAG, "Restart failed: $e")
            runCatching { synchronized(sessionLock) { session.snapshot() } }.getOrNull()?.let(::publish)
        }
        if (!paused) startTicker()
    }

    fun pause() {
        if (closed || manualPaused) return
        manualPaused = true
        if (!autoPaused) applyPause()
    }

    /** Auto-pause (rules sheet open): resumes only via [resumeAuto], and only once no manual pause remains. */
    fun pauseAuto() {
        if (closed || autoPaused) return
        autoPaused = true
        if (!manualPaused) applyPause()
    }

    private fun applyPause() {
        _paused.value = true
        stopTicker()
        try {
            publish(synchronized(sessionLock) { session.pause(nowMicros()) })
        } catch (e: Exception) {
            Log.w(TAG, "Pause failed: $e")
            runCatching { synchronized(sessionLock) { session.snapshot() } }.getOrNull()?.let(::publish)
        }
    }

    fun resume() {
        if (closed || !manualPaused) return
        manualPaused = false
        if (!autoPaused) applyResume()
    }

    /** Auto-resume (rules sheet dismissed): applied only when no manual/lifecycle pause remains. */
    fun resumeAuto() {
        if (closed || !autoPaused) return
        autoPaused = false
        if (!manualPaused) applyResume()
    }

    private fun applyResume() {
        _paused.value = false
        try {
            publish(synchronized(sessionLock) { session.resume(nowMicros()) })
        } catch (e: Exception) {
            Log.w(TAG, "Resume failed: $e")
            runCatching { synchronized(sessionLock) { session.snapshot() } }.getOrNull()?.let(::publish)
        }
        if (!_snapshot.value.gameOver) startTicker()
    }

    /**
     * Publishes [next] and tracks the sitting best score (the Tile2048
     * pattern): raises [bestScore] live, and on the finish transition sets
     * [resultLine]/[newBestScore] and remembers the new best for the next
     * run in this sitting.
     */
    private fun publish(next: ArcadeSnapshot) {
        var finished = false
        synchronized(sessionLock) {
            val prev = _snapshot.value
            _snapshot.value = next
            val score = next.score.toInt()
            if (score > _bestScore.value) _bestScore.value = score
            if (!next.gameOver) {
                _resultLine.value = null
                _newBestScore.value = false
            } else if (!prev.gameOver) {
                finished = true
                _newBestScore.value = score > bestBeforeGame && score > 0
                _resultLine.value = reactionResultLine(next, score, bestBeforeGame)
                if (score > bestBeforeGame) bestBeforeGame = score
            }
        }
        if (finished) app.notifyStatsChanged()
    }

    /** Best score in the stats store for this game (0 if none recorded). */
    private fun readBestScore(): Int {
        val entries = runCatching { app.store.stats(setup.kind) }.getOrNull().orEmpty()
        // Arcade runs are recorded in the `local` bucket (core `arcade.rs`).
        val recorded = entries.firstOrNull { it.bucket == "local" }?.bestScore
            ?: entries.maxOfOrNull { it.bestScore ?: 0L }
        return recorded?.toInt()?.coerceAtLeast(0) ?: 0
    }

    /**
     * True when [other] shows the same view: root score/flags and every
     * Reaction Sprint view field. `revision`/`timeMicros` advance on every
     * tick and are deliberately ignored.
     */
    private fun ArcadeSnapshot.samePlayfield(other: ArcadeSnapshot): Boolean {
        if (score != other.score || gameOver != other.gameOver || won != other.won) return false
        val a = view as? ArcadeView.ReactionSprint ?: return false
        val b = other.view as? ArcadeView.ReactionSprint ?: return false
        return a.phase == b.phase &&
            a.round == b.round &&
            a.totalRounds == b.totalRounds &&
            a.lastReactionMs == b.lastReactionMs &&
            a.bestReactionMs == b.bestReactionMs &&
            a.falseStarts == b.falseStarts &&
            a.resultsMs == b.resultsMs &&
            a.averageMs == b.averageMs
    }

    private fun startTicker() {
        if (paused || ticker?.isActive == true) return
        val generation = tickerGeneration
        // Simulation runs off the main thread; snapshots publish via StateFlow.
        ticker = viewModelScope.launch(Dispatchers.IO) {
            while (isActive) {
                val prev = _snapshot.value
                delay(16)
                if (generation != tickerGeneration) break
                val advanced =
                    try {
                        synchronized(sessionLock) {
                            if (closed) null else session.advanceTo(nowMicros())
                        }
                    } catch (_: ArcadeException) {
                        null
                    } catch (_: IllegalStateException) {
                        null
                    }
                // Restart raced this advance (snapshot taken pre-restart):
                // drop it instead of publishing over the restarted game.
                if (generation != tickerGeneration) break
                // Idle-skip (Breakout samePlayfield pattern): throughout the
                // long WAITING phase advanceTo republishes an unchanged view
                // every 16 ms; skip the publish so the screen stops
                // recomposing while the player waits for green. input()
                // still publishes immediately.
                if (advanced != null && !advanced.samePlayfield(prev)) {
                    publish(advanced)
                }
                val next = _snapshot.value
                val prevView = prev.view as? ArcadeView.ReactionSprint
                val nextView = next.view as? ArcadeView.ReactionSprint
                if (prevView != null && nextView != null) {
                    // Waiting -> Go is the stimulus: a plain tick.
                    if (prevView.phase == ReactionPhase.WAITING && nextView.phase == ReactionPhase.GO) {
                        _feedback.trySend(FeedbackEvent.Select)
                    }
                    // A finished round: hit = Move, false start / timeout = Reject.
                    if (nextView.resultsMs.size > prevView.resultsMs.size) {
                        _feedback.trySend(
                            if (nextView.resultsMs.last() >= 0) FeedbackEvent.Move else FeedbackEvent.Reject,
                        )
                    }
                }
                if (next.gameOver && !prev.gameOver) {
                    _feedback.trySend(if (next.won) FeedbackEvent.Victory else FeedbackEvent.Defeat)
                }
                if (next.gameOver) break
            }
        }
    }

    private fun stopTicker() {
        ticker?.cancel()
        ticker = null
    }

    override fun onCleared() {
        closed = true
        stopTicker()
        // Wait out any in-flight Rust call (ticker/input) before closing.
        synchronized(sessionLock) { session.close() }
    }

    companion object {
        private const val TAG = "ReactionSprint"

        private fun nowMicros() = (SystemClock.elapsedRealtimeNanos() / 1_000L).toULong()

        fun factory(app: GameVaultApp, setup: GameSetup): ViewModelProvider.Factory = viewModelFactory {
            initializer { ReactionSprintViewModel(app, setup) }
        }
    }
}

/**
 * The result card's stat line for a finished Reaction Sprint run: a
 * new-best-score record when this run beat the recorded best, else the
 * final score against the best. The run's best reaction time (already
 * tracked by the core view) rides along when there is one.
 */
private fun reactionResultLine(next: ArcadeSnapshot, score: Int, bestBefore: Int): SharedResultLine {
    val bestMs = (next.view as? ArcadeView.ReactionSprint)?.bestReactionMs
    return if (score > bestBefore && score > 0) {
        if (bestMs != null) {
            SharedResultLine.Record(R.string.result_reaction_new_best_ms, score, bestMs.toInt())
        } else {
            SharedResultLine.Record(R.string.result_new_best_score, score)
        }
    } else if (bestMs != null) {
        SharedResultLine.Record(R.string.result_reaction_score_best_ms, score, maxOf(bestBefore, score), bestMs.toInt())
    } else {
        SharedResultLine.Record(R.string.result_score_best, score, maxOf(bestBefore, score))
    }
}
