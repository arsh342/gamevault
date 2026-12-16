package app.gamevault.ui.breakout

import android.os.SystemClock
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
import java.util.concurrent.atomic.AtomicReference
import kotlin.random.Random

/**
 * Holds Breakout's one-seat Rust [ArcadeSession] and owns the 16 ms ticker,
 * exactly like StackfallViewModel (spec §C2): the session is constructed on
 * the main thread, advanced off it under [sessionLock], and closed only after
 * any in-flight Rust call finishes.
 *
 * Assumed FFI surface (spec §C1/§C6, integrator-owned `gv_ffi/src/arcade.rs`):
 * `ArcadeSession(kind, seed, monotonicNowMicros, difficulty)`, `setStore`,
 * `input(action, atMicros)`, `advanceTo`, `pause`, `resume`, `restart`,
 * `snapshot`, `close`; actions used here are [ArcadeAction.Press] (launch),
 * [ArcadeAction.Pointer] (paddle chase) and [ArcadeAction.Key] with
 * [ArcadeDir.LEFT]/[ArcadeDir.RIGHT] (held paddle keys).
 *
 * Feedback diffing (spec §C8 Breakout row): brick destroyed → Select,
 * launch (from [input]) → Move, ball lost → Reject, game over → Victory when
 * the final level was cleared, otherwise Defeat.
 *
 * Score-only result (Tile2048ViewModel pattern): [bestScore] is the best
 * score recorded for this game in the stats store, raised live by the
 * current game's score; [isNewBestScore] is true while the current score
 * beats the best recorded before this sitting's games.
 */
class BreakoutViewModel(private val app: GameVaultApp, val setup: GameSetup) : ViewModel() {
    private val sessionLock = Any()
    private val session = ArcadeSession(
        setup.kind,
        Random.nextLong().toULong(),
        nowMicros(),
        setup.difficulty,
    ).also { it.setStore(app.store) }
    private val bucket = breakoutStatsBucket(setup.mode, setup.difficulty)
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

    // Latest-wins pointer slot: drag steering fires at pointer-move rate
    // (60-120 Hz) on the main thread, so Pointer inputs only store their
    // target here (no FFI, no sessionLock on main). The IO ticker drains
    // it before advanceTo each tick. Last-wins is correct: the core treats
    // Pointer as a paddle chase target, so intermediate drag positions
    // are moot. Cleared on pause/resume/restart so a stale target never
    // applies to a fresh or resumed game.
    private val pendingPointer = AtomicReference<ArcadeAction.Pointer?>(null)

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
        if (action is ArcadeAction.Pointer) {
            // Coalesced: stored only. The ticker (IO thread, under
            // sessionLock) applies it before its next advanceTo, <=16 ms
            // later; every other action below stays an immediate FFI call.
            pendingPointer.set(action)
            return
        }
        // Launching a stuck ball is the one input with its own feedback (Move).
        val launching = action is ArcadeAction.Press &&
            (_snapshot.value.view as? ArcadeView.Breakout)?.ballStuck == true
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
        if (launching) _feedback.trySend(FeedbackEvent.Move)
    }

    fun restart() {
        if (closed) return
        tickerGeneration++
        pendingPointer.set(null)
        stopTicker()
        try {
            _snapshot.value = synchronized(sessionLock) { session.restart(nowMicros()) }
        } catch (_: Exception) { }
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
        pendingPointer.set(null)
        stopTicker()
        try {
            _snapshot.value = synchronized(sessionLock) { session.pause(nowMicros()) }
        } catch (_: Exception) { }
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
            _snapshot.value = synchronized(sessionLock) { session.resume(nowMicros()) }
        } catch (_: Exception) { }
        if (!_snapshot.value.gameOver) startTicker()
    }

    /**
     * True when [other] shows the same board: root score/flags and every
     * Breakout view field (bricks compared by content, since data-class
     * equality on a `ByteArray` is referential). `revision`/`timeMicros`
     * advance on every tick and are deliberately ignored.
     */
    private fun ArcadeSnapshot.samePlayfield(other: ArcadeSnapshot): Boolean {
        if (score != other.score || gameOver != other.gameOver || won != other.won) return false
        val a = view as? ArcadeView.Breakout ?: return false
        val b = other.view as? ArcadeView.Breakout ?: return false
        return a.ballX == b.ballX &&
            a.ballY == b.ballY &&
            a.ballStuck == b.ballStuck &&
            a.paddleX == b.paddleX &&
            a.paddleW == b.paddleW &&
            a.brickCols == b.brickCols &&
            a.brickRows == b.brickRows &&
            a.bricks.contentEquals(b.bricks) &&
            a.lives == b.lives &&
            a.level == b.level &&
            a.targetLevel == b.targetLevel &&
            a.speed == b.speed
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
                            // advance the restarted game) from this
                            // stale generation — restart() cleared the
                            // slot, and any pointer stored since is for
                            // the new game's ticker.
                            if (generation != tickerGeneration) {
                                null
                            } else if (closed) {
                                _snapshot.value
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
                // advanceTo publishes a fresh snapshot every tick even when the
                // playfield is static (ball resting on the paddle before launch,
                // where ArcadeSnapshot equality can never hold because the view
                // carries a ByteArray). Skip the publish — downstream diffing
                // below is then a no-op — so the screen stops recomposing at
                // 60 fps while waiting for launch. A drained pointer drag
                // still publishes on this tick: it is applied before
                // advanceTo above, so a paddle that moved makes the
                // playfield differ from prev.
                if (advanced != null && !advanced.samePlayfield(prev)) {
                    _snapshot.value = advanced
                }
                val next = _snapshot.value
                noteScore(next.score.toInt())
                if (!next.gameOver) {
                    val prevView = prev.view as? ArcadeView.Breakout
                    val nextView = next.view as? ArcadeView.Breakout
                    if (prevView != null && nextView != null) {
                        // Brick destroyed between frames (score ↑, or the
                        // alive count drops; a level rebuild raises the count
                        // again, so the score check covers that tick too).
                        if (next.score > prev.score ||
                            nextView.bricks.sumOf { it.toInt() } < prevView.bricks.sumOf { it.toInt() }
                        ) {
                            _feedback.trySend(FeedbackEvent.Select)
                        }
                        // Ball lost (a life went away); the final ball is
                        // reported by the game-over branch below instead.
                        if (nextView.lives < prevView.lives) {
                            _feedback.trySend(FeedbackEvent.Reject)
                        }
                    }
                }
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
        pendingPointer.set(null)
        stopTicker()
        // Wait out any in-flight Rust call (ticker/input) before closing.
        synchronized(sessionLock) { session.close() }
    }

    companion object {
        private fun nowMicros() = (SystemClock.elapsedRealtimeNanos() / 1_000L).toULong()

        fun factory(app: GameVaultApp, setup: GameSetup): ViewModelProvider.Factory = viewModelFactory {
            initializer { BreakoutViewModel(app, setup) }
        }
    }
}

/**
 * The stats bucket Breakout results go into. The Rust arcade recorder always
 * writes the `local` bucket (difficulty does not split arcade buckets), so
 * this never reads an `ai:<difficulty>` bucket.
 */
private fun breakoutStatsBucket(mode: PlayMode, difficulty: Difficulty): String = "local"
