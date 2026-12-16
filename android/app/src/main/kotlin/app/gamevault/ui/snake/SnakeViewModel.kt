package app.gamevault.ui.snake

import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.gamevault.GameVaultApp
import app.gamevault.core.ArcadeAction
import app.gamevault.core.ArcadeDir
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

class SnakeViewModel(private val app: GameVaultApp, val setup: GameSetup) : ViewModel() {
    private val sessionLock = Any()
    private val session = ArcadeSession(setup.kind, Random.nextLong().toULong(), nowMicros(), setup.difficulty).also { it.setStore(app.store) }
    private val _snapshot = MutableStateFlow(session.snapshot())
    val snapshot: StateFlow<ArcadeSnapshot> = _snapshot.asStateFlow()
    private val _feedback = Channel<FeedbackEvent>(Channel.BUFFERED)
    val feedback: Flow<FeedbackEvent> = _feedback.receiveAsFlow()
    private val _paused = MutableStateFlow(false)
    val isPaused: StateFlow<Boolean> = _paused.asStateFlow()

    private val _bestScore = MutableStateFlow(0)

    /** Best score so far: the recorded best, or this sitting's high score. */
    val bestScore: StateFlow<Int> = _bestScore.asStateFlow()

    private val _newBest = MutableStateFlow(false)

    /** True while the current score beats the best recorded before this sitting. */
    val newBest: StateFlow<Boolean> = _newBest.asStateFlow()

    /** Recorded best score from before this sitting's games (new-best check). */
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
            noteScore(_snapshot.value.score.toInt())
        }
        startTicker()
    }

    fun input(action: ArcadeAction) {
        if (closed || paused || _snapshot.value.gameOver) return
        _snapshot.value = synchronized(sessionLock) {
            try {
                session.input(action, nowMicros())
            } catch (_: ArcadeException) {
                runCatching { session.snapshot() }.getOrElse { _snapshot.value }
            } catch (_: IllegalStateException) {
                _snapshot.value // session closed concurrently; ignore
            }
        }
        noteScore(_snapshot.value.score.toInt())
    }

    /** One discrete turn (edge event; the core turn queue absorbs fast play). */
    fun turn(dir: ArcadeDir) {
        input(ArcadeAction.Direction(dir))
    }

    fun restart() {
        if (closed) return
        tickerGeneration++
        stopTicker()
        try {
            _snapshot.value = synchronized(sessionLock) { session.restart(nowMicros()) }
        } catch (e: Exception) {
            Log.w(TAG, "Restart failed: $e")
            runCatching { synchronized(sessionLock) { session.snapshot() } }.getOrNull()?.let { _snapshot.value = it }
        }
        noteScore(_snapshot.value.score.toInt())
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
            _snapshot.value = synchronized(sessionLock) { session.pause(nowMicros()) }
        } catch (e: Exception) {
            Log.w(TAG, "Pause failed: $e")
            runCatching { synchronized(sessionLock) { session.snapshot() } }.getOrNull()?.let { _snapshot.value = it }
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
            _snapshot.value = synchronized(sessionLock) { session.resume(nowMicros()) }
        } catch (e: Exception) {
            Log.w(TAG, "Resume failed: $e")
            runCatching { synchronized(sessionLock) { session.snapshot() } }.getOrNull()?.let { _snapshot.value = it }
        }
        if (!_snapshot.value.gameOver) startTicker()
    }

    /** Raises [bestScore] live and refreshes [newBest] for [score]. */
    private fun noteScore(score: Int) {
        if (score > _bestScore.value) _bestScore.value = score
        _newBest.value = score > bestBeforeGame && score > 0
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
     * Snake view field. `revision`/`timeMicros` advance on every tick and
     * are deliberately ignored.
     */
    private fun ArcadeSnapshot.samePlayfield(other: ArcadeSnapshot): Boolean {
        if (score != other.score || gameOver != other.gameOver || won != other.won) return false
        val a = view as? ArcadeView.Snake ?: return false
        val b = other.view as? ArcadeView.Snake ?: return false
        return a.width == b.width &&
            a.height == b.height &&
            a.body == b.body &&
            a.food == b.food &&
            a.dir == b.dir &&
            a.length == b.length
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
                // Idle-skip (Breakout samePlayfield pattern): between snake
                // steps advanceTo republishes an unchanged board every 16 ms;
                // skip the publish so the screen stops recomposing then.
                // input() still publishes immediately.
                if (advanced != null && !advanced.samePlayfield(prev)) {
                    _snapshot.value = advanced
                }
                val next = _snapshot.value
                noteScore(next.score.toInt())
                if (next.score > prev.score) _feedback.trySend(FeedbackEvent.Select)
                if (next.gameOver && !prev.gameOver) {
                    // This sitting's next games compare against this score.
                    if (next.score.toInt() > bestBeforeGame) bestBeforeGame = next.score.toInt()
                    _feedback.trySend(if (next.won) FeedbackEvent.Victory else FeedbackEvent.Defeat)
                    app.notifyStatsChanged()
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
        private const val TAG = "Snake"

        private fun nowMicros() = (SystemClock.elapsedRealtimeNanos() / 1_000L).toULong()

        fun factory(app: GameVaultApp, setup: GameSetup): ViewModelProvider.Factory = viewModelFactory {
            initializer { SnakeViewModel(app, setup) }
        }
    }
}
