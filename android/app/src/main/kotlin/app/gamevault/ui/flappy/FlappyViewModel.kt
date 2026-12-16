package app.gamevault.ui.flappy

import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.gamevault.GameVaultApp
import app.gamevault.core.ArcadeAction
import app.gamevault.core.ArcadeException
import app.gamevault.core.ArcadeSession
import app.gamevault.core.ArcadeSnapshot
import app.gamevault.core.ArcadeView
import app.gamevault.core.Difficulty
import app.gamevault.core.PlayMode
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

/**
 * Wave-5 arcade VM: a clone of StackfallViewModel per spec §C2/§C8 with the
 * shared [ArcadeSession] (kind from the setup, so routing the wrong setup
 * here fails loudly in the session instead of silently playing another
 * game). The ticker owns time; inputs are stamped at dispatch.
 *
 * Feedback (spec §C8, Flappy row): flap -> Move (from [input]), pipe passed
 * (score up) -> Select, crash -> Defeat + stats refresh. Flappy never wins,
 * so the Victory branch mirrors §C3 generically but is unreachable.
 *
 * Score-only result (Tile2048ViewModel pattern): [bestScore] is the best
 * score recorded for this game in the stats store, raised live by the
 * current game's score; [isNewBestScore] is true while the current score
 * beats the best recorded before this sitting's games.
 */
class FlappyViewModel(private val app: GameVaultApp, val setup: GameSetup) : ViewModel() {
    private val sessionLock = Any()
    private val session = ArcadeSession(
        setup.kind,
        Random.nextLong().toULong(),
        nowMicros(),
        setup.difficulty,
    ).also { it.setStore(app.store) }
    private val bucket = flappyStatsBucket(setup.mode, setup.difficulty)
    private val _snapshot = MutableStateFlow(session.snapshot())
    val snapshot: StateFlow<ArcadeSnapshot> = _snapshot.asStateFlow()
    private val _feedback = Channel<FeedbackEvent>(Channel.BUFFERED)
    val feedback: Flow<FeedbackEvent> = _feedback.receiveAsFlow()
    private val _paused = MutableStateFlow(false)
    val isPaused: StateFlow<Boolean> = _paused.asStateFlow()

    private val _bestScore = MutableStateFlow(0)

    /** Best score so far: the recorded best, or this sitting's high score. */
    val bestScore: StateFlow<Int> = _bestScore.asStateFlow()

    private val _isNewBestScore = MutableStateFlow(false)

    /** True while the current score beats the best recorded before this sitting. */
    val isNewBestScore: StateFlow<Boolean> = _isNewBestScore.asStateFlow()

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
        var accepted = false
        _snapshot.value = synchronized(sessionLock) {
            try {
                accepted = true
                session.input(action, nowMicros())
            } catch (_: ArcadeException) {
                accepted = false
                runCatching { session.snapshot() }.getOrElse { _snapshot.value }
            } catch (_: IllegalStateException) {
                accepted = false
                _snapshot.value // session closed concurrently; ignore
            }
        }
        noteScore(_snapshot.value.score.toInt())
        // Flap feedback comes from the tap itself (spec §C8), not the ticker:
        // the queued flap only becomes visible on the next advance.
        if (accepted && action == ArcadeAction.Press) {
            _feedback.trySend(FeedbackEvent.Move)
        }
    }

    /** One-button input: also the start press while in Ready. */
    fun flap() = input(ArcadeAction.Press)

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

    /** Raises [bestScore] live and refreshes [isNewBestScore] for [score]. */
    private fun noteScore(score: Int) {
        if (score > _bestScore.value) _bestScore.value = score
        _isNewBestScore.value = score > bestBeforeGame && score > 0
    }

    /** Best score in the stats store for this game (0 if none recorded). */
    private fun readBestScore(): Int {
        val entries = runCatching { app.store.stats(setup.kind) }.getOrNull().orEmpty()
        val recorded = entries.firstOrNull { it.bucket == bucket }?.bestScore
            ?: entries.maxOfOrNull { it.bestScore ?: 0L }
        return recorded?.toInt()?.coerceAtLeast(0) ?: 0
    }

    /**
     * True when [other] shows the same frame: root score/flags and every
     * Flappy view field. `revision`/`timeMicros` advance on every tick and
     * are deliberately ignored.
     */
    private fun ArcadeSnapshot.samePlayfield(other: ArcadeSnapshot): Boolean {
        if (score != other.score || gameOver != other.gameOver || won != other.won) return false
        val a = view as? ArcadeView.Flappy ?: return false
        val b = other.view as? ArcadeView.Flappy ?: return false
        return a.phase == b.phase &&
            a.birdY == b.birdY &&
            a.birdVy == b.birdVy &&
            a.pipes == b.pipes &&
            a.speed == b.speed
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
                // Idle-skip (Breakout samePlayfield pattern): while the bird
                // sits in Ready (pre-flap) advanceTo republishes an unchanged
                // frame every 16 ms; skip the publish so the screen stops
                // recomposing then. input() still publishes immediately.
                if (advanced != null && !advanced.samePlayfield(prev)) {
                    _snapshot.value = advanced
                }
                val next = _snapshot.value
                noteScore(next.score.toInt())
                if (next.score > prev.score) _feedback.trySend(FeedbackEvent.Select)
                if (next.gameOver && !prev.gameOver) {
                    // This sitting's games now compare against this score.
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
        private const val TAG = "Flappy"

        private fun nowMicros() = (SystemClock.elapsedRealtimeNanos() / 1_000L).toULong()

        fun factory(app: GameVaultApp, setup: GameSetup): ViewModelProvider.Factory = viewModelFactory {
            initializer { FlappyViewModel(app, setup) }
        }
    }
}

/**
 * The stats bucket Flappy results go into. The Rust arcade recorder always
 * writes the `local` bucket (difficulty does not split arcade buckets), so
 * this never reads an `ai:<difficulty>` bucket.
 */
private fun flappyStatsBucket(mode: PlayMode, difficulty: Difficulty): String = "local"
