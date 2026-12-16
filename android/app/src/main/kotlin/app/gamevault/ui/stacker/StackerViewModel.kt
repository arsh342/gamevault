package app.gamevault.ui.stacker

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

/**
 * Stacker VM, cloned from StackfallViewModel (wave-5 spec §C2/§C8).
 *
 * Assumed FFI binding (coordinator implements `ArcadeSession` centrally):
 * `ArcadeSession(kind, seed: ULong, monotonicNowMicros: ULong, difficulty)`
 * with `setStore`, `snapshot()`, `input(action, atMicros)`, `advanceTo`,
 * `pause`, `resume`, `restart`, `close()`; failures throw `ArcadeException`.
 * The kind comes from `setup.kind`, so no `GameKind` literal is assumed here.
 */
class StackerViewModel(private val app: GameVaultApp, val setup: GameSetup) : ViewModel() {
    private val sessionLock = Any()
    private val session = ArcadeSession(
        setup.kind,
        Random.nextLong().toULong(),
        nowMicros(),
        setup.difficulty,
    ).also { it.setStore(app.store) }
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
        val prev = _snapshot.value
        val next = synchronized(sessionLock) {
            try {
                session.input(action, nowMicros())
            } catch (_: ArcadeException) {
                runCatching { session.snapshot() }.getOrElse { _snapshot.value }
            } catch (_: IllegalStateException) {
                _snapshot.value // session closed concurrently; ignore
            }
        }
        _snapshot.value = next
        trackScore(prev, next)
    }

    /** The only action Stacker accepts: place the moving block. */
    fun press() = input(ArcadeAction.Press)

    fun restart() {
        if (closed) return
        tickerGeneration++
        stopTicker()
        val prev = _snapshot.value
        try {
            val next = synchronized(sessionLock) { session.restart(nowMicros()) }
            _snapshot.value = next
            trackScore(prev, next)
        } catch (e: Exception) {
            Log.w(TAG, "Restart failed: $e")
            runCatching { synchronized(sessionLock) { session.snapshot() } }.getOrNull()?.let { fallback ->
                _snapshot.value = fallback
                trackScore(prev, fallback)
            }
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
        val prev = _snapshot.value
        try {
            val next = synchronized(sessionLock) { session.pause(nowMicros()) }
            _snapshot.value = next
            trackScore(prev, next)
        } catch (e: Exception) {
            Log.w(TAG, "Pause failed: $e")
            runCatching { synchronized(sessionLock) { session.snapshot() } }.getOrNull()?.let { fallback ->
                _snapshot.value = fallback
                trackScore(prev, fallback)
            }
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
        val prev = _snapshot.value
        try {
            val next = synchronized(sessionLock) { session.resume(nowMicros()) }
            _snapshot.value = next
            trackScore(prev, next)
        } catch (e: Exception) {
            Log.w(TAG, "Resume failed: $e")
            runCatching { synchronized(sessionLock) { session.snapshot() } }.getOrNull()?.let { fallback ->
                _snapshot.value = fallback
                trackScore(prev, fallback)
            }
        }
        if (!_snapshot.value.gameOver) startTicker()
    }

    /**
     * Tracks the sitting best score (the Tile2048/Stackfall pattern) for a
     * snapshot just published: raises [bestScore] live, and on the finish
     * transition sets [resultLine]/[newBestScore] and remembers the new
     * best for the next run in this sitting.
     */
    private fun trackScore(prev: ArcadeSnapshot, next: ArcadeSnapshot) {
        val score = next.score.toInt()
        if (score > _bestScore.value) _bestScore.value = score
        if (!next.gameOver) {
            _resultLine.value = null
            _newBestScore.value = false
        } else if (!prev.gameOver) {
            _newBestScore.value = score > bestBeforeGame && score > 0
            _resultLine.value = stackerResultLine(next, score, bestBeforeGame)
            if (score > bestBeforeGame) bestBeforeGame = score
            app.notifyStatsChanged()
        }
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
     * True when [other] shows the same board: root score/flags and every
     * Stacker view field (layers by value). `revision`/`timeMicros`
     * advance on every tick and are deliberately ignored.
     */
    private fun ArcadeSnapshot.samePlayfield(other: ArcadeSnapshot): Boolean {
        if (score != other.score || gameOver != other.gameOver || won != other.won) return false
        val a = view as? ArcadeView.Stacker ?: return false
        val b = other.view as? ArcadeView.Stacker ?: return false
        return a.layers == b.layers &&
            a.movingX == b.movingX &&
            a.movingW == b.movingW &&
            a.movingDir == b.movingDir &&
            a.nextLayer == b.nextLayer &&
            a.targetLayers == b.targetLayers &&
            a.perfectStreak == b.perfectStreak &&
            a.lastResult == b.lastResult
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
                // Idle-skip (Breakout samePlayfield pattern): ticks where the
                // moving block has not yet advanced would otherwise republish
                // an unchanged board every 16 ms; skip the publish (and its
                // score tracking, a no-op on an unchanged score) so the
                // screen stops recomposing then. input() still publishes
                // immediately.
                if (advanced != null && !advanced.samePlayfield(prev)) {
                    _snapshot.value = advanced
                    trackScore(prev, advanced)
                }
                val next = _snapshot.value
                feedbackForPlacement(prev, next)?.let { _feedback.trySend(it) }
                if (next.gameOver && !prev.gameOver) {
                    _feedback.trySend(if (next.won) FeedbackEvent.Victory else FeedbackEvent.Defeat)
                }
                if (next.gameOver) break
            }
        }
    }

    /**
     * Placement feedback (spec §C8): a growing layer list means a press was
     * applied by this advance — `Select` for a perfect, `Move` for a trim.
     */
    private fun feedbackForPlacement(prev: ArcadeSnapshot, next: ArcadeSnapshot): FeedbackEvent? {
        val prevView = prev.view as? ArcadeView.Stacker ?: return null
        val nextView = next.view as? ArcadeView.Stacker ?: return null
        if (nextView.layers.size <= prevView.layers.size) return null
        return if (nextView.lastResult == 2.toUByte()) FeedbackEvent.Select else FeedbackEvent.Move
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
        private const val TAG = "Stacker"

        private fun nowMicros() = (SystemClock.elapsedRealtimeNanos() / 1_000L).toULong()

        fun factory(app: GameVaultApp, setup: GameSetup): ViewModelProvider.Factory = viewModelFactory {
            initializer { StackerViewModel(app, setup) }
        }
    }
}

/**
 * The result card's stat line for a finished Stacker run: Score/Best (with
 * the layers tally), never a win/defeat record — the screen pairs it with
 * a "Score X" / "New best score!" title override.
 */
private fun stackerResultLine(next: ArcadeSnapshot, score: Int, bestBefore: Int): SharedResultLine {
    val layers = (next.view as? ArcadeView.Stacker)?.layers?.size ?: 0
    return SharedResultLine.Record(
        R.string.result_score_best_layers,
        score,
        if (score > bestBefore && score > 0) score else maxOf(bestBefore, score),
        layers,
    )
}
