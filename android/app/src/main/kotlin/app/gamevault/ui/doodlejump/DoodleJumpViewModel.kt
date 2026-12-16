package app.gamevault.ui.doodlejump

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
import java.util.concurrent.atomic.AtomicReference
import kotlin.random.Random
import app.gamevault.ui.components.ResultLine as SharedResultLine

/**
 * Wave-7 arcade VM: a clone of StackfallViewModel per spec §C2/§C8 with the
 * shared [ArcadeSession] (kind from the setup, so routing the wrong setup
 * here fails loudly in the session instead of silently playing another
 * game). The ticker owns time; inputs are stamped at dispatch.
 *
 * Assumed FFI surface (integrator-owned, `gv_ffi/src/arcade.rs` — the
 * `AnyArcade`/`ArcadeView` arm for this game does not exist yet):
 * `ArcadeSession(kind, seed, monotonicNowMicros, difficulty)`, `setStore`,
 * `input(action, atMicros)`, `advanceTo`, `pause`, `resume`, `restart`,
 * `snapshot`, `close`; actions used here are [ArcadeAction.Pointer]
 * (drag-steering chase target, `y` ignored by the core) and
 * [ArcadeAction.Key] with [ArcadeDir.LEFT]/[ArcadeDir.RIGHT] (held steer
 * keys, the accessible/on-screen fallback). `Press`/`Direction`/`TapCell`
 * are not valid for this game and are never sent.
 *
 * Feedback (spec §C8-style ticker diff): a bounce (vy flips from falling
 * to rising between frames) -> Select, fall -> Defeat + stats refresh.
 * Doodle Jump never wins, so the Victory branch is generic but unreachable.
 */
class DoodleJumpViewModel(private val app: GameVaultApp, val setup: GameSetup) : ViewModel() {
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

    // Latest-wins pointer slot: drag steering fires at pointer-move rate
    // (60-120 Hz) on the main thread, so Pointer inputs only store their
    // target here (no FFI, no sessionLock on main). The IO ticker drains
    // it before advanceTo each tick. Last-wins is correct: the core treats
    // Pointer as a steer chase target, so intermediate drag positions are
    // moot. Cleared on pause/resume/restart so a stale target never
    // applies to a fresh or resumed run.
    private val pendingPointer = AtomicReference<ArcadeAction.Pointer?>(null)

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
        if (action is ArcadeAction.Pointer) {
            // Coalesced: stored only. The ticker (IO thread, under
            // sessionLock) applies it before its next advanceTo, <=16 ms
            // later; every other action below (held steer keys) stays an
            // immediate FFI call.
            pendingPointer.set(action)
            return
        }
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

    /** Drag-steering: chase target across the width (`y` ignored by the core; coalesced by [input]). */
    fun steerTo(xPermille: Int) = input(
        ArcadeAction.Pointer(xPermille.coerceIn(0, 1000).toUShort(), 500.toUShort()),
    )

    /** Held steer key (`pressed == false` is key-up). */
    fun key(dir: ArcadeDir, pressed: Boolean) = input(ArcadeAction.Key(dir, pressed))

    fun restart() {
        if (closed) return
        tickerGeneration++
        pendingPointer.set(null)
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
        pendingPointer.set(null)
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
        pendingPointer.set(null)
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
                _resultLine.value = doodleResultLine(score, bestBeforeGame)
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
     * True when [other] shows the same frame: root score/flags and every
     * Doodle Jump view field (platforms by value). `revision`/`timeMicros`
     * advance on every tick and are deliberately ignored.
     */
    private fun ArcadeSnapshot.samePlayfield(other: ArcadeSnapshot): Boolean {
        if (score != other.score || gameOver != other.gameOver || won != other.won) return false
        val a = view as? ArcadeView.DoodleJump ?: return false
        val b = other.view as? ArcadeView.DoodleJump ?: return false
        return a.playerX == b.playerX &&
            a.playerY == b.playerY &&
            a.vy == b.vy &&
            a.cameraY == b.cameraY &&
            a.platforms == b.platforms &&
            a.height == b.height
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
                            // Restart raced this tick: once it holds the
                            // lock, don't apply a pre-restart pointer (or
                            // advance the restarted run) from this stale
                            // generation — restart() cleared the slot, and
                            // any pointer stored since is for the new
                            // run's ticker.
                            if (generation != tickerGeneration) {
                                null
                            } else if (closed) {
                                null
                            } else {
                                // Drain the coalesced pointer before
                                // advancing (discarded while paused), so
                                // this tick's snapshot already reflects
                                // the latest drag target.
                                val pending = pendingPointer.getAndSet(null)
                                if (pending != null && !_paused.value) {
                                    try {
                                        session.input(pending, nowMicros())
                                    } catch (_: ArcadeException) {
                                        // Dropped target; advanceTo below
                                        // still publishes current state.
                                    } catch (_: IllegalStateException) {
                                        // Session closed concurrently; ignore.
                                    }
                                }
                                session.advanceTo(nowMicros())
                            }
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
                // jumper/camera have not moved would otherwise republish an
                // unchanged frame every 16 ms; skip the publish so the screen
                // stops recomposing then. A drained pointer drag still
                // publishes on this tick (applied before advanceTo above,
                // so a moved jumper differs from prev); held-key input()
                // still publishes immediately.
                if (advanced != null && !advanced.samePlayfield(prev)) {
                    publish(advanced)
                }
                val next = _snapshot.value
                if (!next.gameOver) {
                    val prevView = prev.view as? ArcadeView.DoodleJump
                    val nextView = next.view as? ArcadeView.DoodleJump
                    // Bounce: falling (vy < 0) to rising (vy > 0) between
                    // frames. A broken-platform landing keeps vy < 0 and
                    // is deliberately silent.
                    if (prevView != null && nextView != null &&
                        prevView.vy < 0 && nextView.vy > 0
                    ) {
                        _feedback.trySend(FeedbackEvent.Select)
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
        pendingPointer.set(null)
        stopTicker()
        // Wait out any in-flight Rust call (ticker/input) before closing.
        synchronized(sessionLock) { session.close() }
    }

    companion object {
        private const val TAG = "DoodleJump"

        private fun nowMicros() = (SystemClock.elapsedRealtimeNanos() / 1_000L).toULong()

        fun factory(app: GameVaultApp, setup: GameSetup): ViewModelProvider.Factory = viewModelFactory {
            initializer { DoodleJumpViewModel(app, setup) }
        }
    }
}

/**
 * The result card's stat line for a finished Doodle Jump run (score =
 * height climbed): a new-best-score record when this run beat the
 * recorded best, else the final score against the best.
 */
private fun doodleResultLine(score: Int, bestBefore: Int): SharedResultLine = if (score > bestBefore && score > 0) {
    SharedResultLine.Record(R.string.result_new_best_score, score)
} else {
    SharedResultLine.Record(R.string.result_score_best, score, maxOf(bestBefore, score))
}
