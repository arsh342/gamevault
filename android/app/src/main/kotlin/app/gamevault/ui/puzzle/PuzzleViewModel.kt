package app.gamevault.ui.puzzle
import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.gamevault.GameVaultApp
import app.gamevault.R
import app.gamevault.core.GameKind
import app.gamevault.core.PuzzleAction
import app.gamevault.core.PuzzleException
import app.gamevault.core.PuzzleLevel
import app.gamevault.core.PuzzleMode
import app.gamevault.core.PuzzleOptions
import app.gamevault.core.PuzzleOutcome
import app.gamevault.core.PuzzleSession
import app.gamevault.core.PuzzleSnapshot
import app.gamevault.core.PuzzleStatus
import app.gamevault.core.RecordUpdate
import app.gamevault.core.puzzleLevels
import app.gamevault.feedback.FeedbackEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

/**
 * A puzzle error to display, resolved at composition via
 * `stringResource(resId, *args.toTypedArray())`. Carrying the resource id
 * (never an English literal) keeps every puzzle screen localizable.
 */
data class PuzzleUiError(
    @StringRes val resId: Int,
    val args: List<Any> = emptyList(),
)

/**
 * Maps a failure to a [PuzzleUiError]. The generated UniFFI `PuzzleException`
 * carries the Rust `PuzzleError` kind as its type (its `message` is empty or
 * `reason=...`), so known kinds map to their localized `puzzle_error_*` keys
 * — the English source strings are the Rust `#[error(...)]` messages in
 * `crates/gv_ffi/src/puzzle.rs`. `InvalidSetup` and all other throwables fall
 * back to the call site's [fallbackResId], preserving the former per-site
 * messages (restart/start/pause/resume/create/timer/mismatch).
 */
internal fun Throwable.toPuzzleUiError(@StringRes fallbackResId: Int): PuzzleUiError = when (this) {
    is PuzzleException.WrongGame -> PuzzleUiError(R.string.puzzle_error_wrong_game)
    is PuzzleException.GameOver -> PuzzleUiError(R.string.puzzle_error_game_over)
    is PuzzleException.Paused -> PuzzleUiError(R.string.puzzle_error_paused)
    is PuzzleException.OutOfBounds -> PuzzleUiError(R.string.puzzle_error_out_of_bounds)
    is PuzzleException.InvalidDigit -> PuzzleUiError(R.string.puzzle_error_invalid_digit)
    is PuzzleException.GivenCell -> PuzzleUiError(R.string.puzzle_error_given_cell)
    is PuzzleException.CellSolved -> PuzzleUiError(R.string.puzzle_error_cell_solved)
    is PuzzleException.CellFilled -> PuzzleUiError(R.string.puzzle_error_cell_filled)
    is PuzzleException.NothingToClear -> PuzzleUiError(R.string.puzzle_error_nothing_to_clear)
    is PuzzleException.AlreadyRevealed -> PuzzleUiError(R.string.puzzle_error_already_revealed)
    is PuzzleException.Flagged -> PuzzleUiError(R.string.puzzle_error_flagged)
    is PuzzleException.NotHidden -> PuzzleUiError(R.string.puzzle_error_not_hidden)
    is PuzzleException.CannotChord -> PuzzleUiError(R.string.puzzle_error_cannot_chord)
    is PuzzleException.NotFaceDown -> PuzzleUiError(R.string.puzzle_error_not_face_down)
    is PuzzleException.NothingToResolve -> PuzzleUiError(R.string.puzzle_error_nothing_to_resolve)
    is PuzzleException.NotStraight -> PuzzleUiError(R.string.puzzle_error_not_straight)
    else -> PuzzleUiError(fallbackResId)
}

/** Owns one Rust puzzle session; construction, generation and actions stay off the main thread. */
class PuzzleViewModel(
    private val app: GameVaultApp,
    val kind: GameKind,
    val level: PuzzleLevel,
    val mode: PuzzleMode = PuzzleMode.SOLO,
    private val options: PuzzleOptions = PuzzleOptions(),
    seed: ULong = Random.nextLong().toULong(),
    private val clockMs: () -> Long = SystemClock::elapsedRealtime,
    private val handle: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {
    // Process-death history: a restored seed + op log replay onto a fresh
    // session; a fresh VM seeds a new puzzle and persists that seed at once.
    // (Explicit `seed` is only the fallback when the handle has none, e.g.
    // tests; the factory passes no seed. Zero is the "nothing saved" sentinel
    // — see PuzzleGameHistory — so a fresh seed is forced non-zero.)
    private val history: PuzzleGameHistory =
        PuzzleGameHistory.restoreFrom(handle).let { restored ->
            if (restored.seed != 0uL) {
                restored
            } else {
                val freshSeed = if (seed != 0uL) seed else (Random.nextLong().toULong().takeIf { it != 0uL } ?: 1uL)
                PuzzleGameHistory(freshSeed).also { it.saveTo(handle) }
            }
        }

    /** True while [openSession] replays restored ops; input is blocked meanwhile. */
    private var restoring: Boolean = history.actions.isNotEmpty()
    private val _snapshot = MutableStateFlow<PuzzleSnapshot?>(null)
    val snapshot: StateFlow<PuzzleSnapshot?> = _snapshot.asStateFlow()

    private val _error = MutableStateFlow<PuzzleUiError?>(null)
    val error: StateFlow<PuzzleUiError?> = _error.asStateFlow()

    private val _lastRecord = MutableStateFlow<RecordUpdate?>(null)
    val lastRecord: StateFlow<RecordUpdate?> = _lastRecord.asStateFlow()

    // Buffered channel (not StateFlow): consecutive identical events must
    // each play, and re-collection must not replay the last one.
    private val _feedback = Channel<FeedbackEvent>(Channel.BUFFERED)
    val feedback: Flow<FeedbackEvent> = _feedback.receiveAsFlow()

    // Elapsed seconds tick on their own flow so the 1s timer does not
    // republish whole snapshots (and recompose every board) each second.
    private val _elapsedMs = MutableStateFlow(0L)
    val elapsedMs: StateFlow<Long> = _elapsedMs.asStateFlow()

    private enum class PauseOrigin { NONE, MANUAL, AUTO }

    // MANUAL must survive background/foreground; AUTO resumes on foreground.
    private var pauseOrigin: PauseOrigin = PauseOrigin.NONE

    private fun publishSnapshot(next: PuzzleSnapshot) {
        _snapshot.value = next
        _elapsedMs.value = next.elapsedMs.toLong()
        if (next.status != PuzzleStatus.PAUSED) {
            pauseOrigin = PauseOrigin.NONE
            // Keep the persisted origin in step (no save here: the op that
            // produced this snapshot already saved with its own origin).
            history.pausedOrigin = PuzzleGameHistory.ORIGIN_NONE
        }
    }

    private var session: PuzzleSession? = null
    private var mismatchJob: Job? = null
    private var tickerJob: Job? = null
    private var generation = 0
    private val actionLock = Any()

    init {
        require(level in puzzleLevels(kind)) { "$level is not supported for $kind" }
        viewModelScope.launch { openSession() }
    }

    fun act(action: PuzzleAction) {
        if (restoring) return
        val owner = session ?: return
        viewModelScope.launch {
            if (restoring) return@launch
            val request = generation
            try {
                val atMs = nowMs()
                val (previousStatus, next) =
                    withContext(Dispatchers.IO) {
                        synchronized(actionLock) {
                            val previous = _snapshot.value?.status
                            val applied = owner.act(action, atMs)
                            // Record inside the lock, right after the Rust
                            // call succeeds: recorded order is application
                            // order, and a failed act records nothing.
                            history.recordAct(action, atMs)
                            history.saveTo(handle, applied.elapsedMs.toLong())
                            previous to applied
                        }
                    }
                if (owner !== session || generation != request) return@launch
                publishSnapshot(next)
                _error.value = null
                feedbackFor(next.outcome)?.let(_feedback::trySend)
                if (next.status == PuzzleStatus.PLAYING) startTicker(owner)
                if (next.outcome == PuzzleOutcome.MemoryMismatch) scheduleMismatch(owner)
                if ((next.status == PuzzleStatus.WON || next.status == PuzzleStatus.LOST) &&
                    previousStatus != PuzzleStatus.WON && previousStatus != PuzzleStatus.LOST
                ) {
                    _lastRecord.value = runCatching { owner.lastRecord() }.getOrNull()
                    app.notifyStatsChanged()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _error.value = e.toPuzzleUiError(R.string.puzzle_error_action_failed)
            }
        }
    }

    fun restart() {
        if (restoring) return
        val current = session ?: return
        mismatchJob?.cancel()
        mismatchJob = null
        val request = ++generation
        viewModelScope.launch {
            try {
                val newSeed = Random.nextLong().toULong().takeIf { it != 0uL } ?: 1uL
                val atMs = nowMs()
                val next =
                    withContext(Dispatchers.IO) {
                        synchronized(actionLock) {
                            // `restart(seed, now)` deals exactly the puzzle a
                            // fresh session with that seed deals (Rust test
                            // `current_seed_tracks_construction_and_restart`),
                            // so the restored log needs no restart op: clear
                            // to the new seed, then record the new Start.
                            current.restart(newSeed, atMs)
                            val started = current.start(atMs)
                            history.onRestart(newSeed, atMs)
                            history.recordStart(atMs)
                            history.saveTo(handle, started.elapsedMs.toLong())
                            started
                        }
                    }
                if (generation != request || current !== session) return@launch
                publishSnapshot(next)
                _error.value = null
                _lastRecord.value = null
                if (next.status == PuzzleStatus.PLAYING) startTicker(current)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _error.value = e.toPuzzleUiError(R.string.puzzle_error_restart_failed)
            }
        }
    }

    fun start() {
        if (restoring) return
        val current = session ?: return
        if (_snapshot.value?.status != PuzzleStatus.READY) return
        viewModelScope.launch {
            if (restoring) return@launch
            val request = generation
            val atMs = nowMs()
            runCatching {
                withContext(Dispatchers.IO) {
                    synchronized(actionLock) {
                        val started = current.start(atMs)
                        history.recordStart(atMs)
                        history.saveTo(handle, started.elapsedMs.toLong())
                        started
                    }
                }
            }
                .onSuccess {
                    if (current !== session || generation != request) return@onSuccess
                    publishSnapshot(it)
                    if (it.status == PuzzleStatus.PLAYING) startTicker(current)
                }.onFailure {
                    if (it is CancellationException) throw it
                    _error.value = it.toPuzzleUiError(R.string.puzzle_error_start_failed)
                }
        }
    }

    /** User pause: remembered, so a later background/foreground cycle does not resume it. */
    fun pause() = pauseInternal(manual = true)

    /** Lifecycle pause (ON_PAUSE): resumed by [resumeAuto] on foreground. */
    fun pauseAuto() = pauseInternal(manual = false)

    private fun pauseInternal(manual: Boolean) {
        if (restoring) return
        val current = session ?: return
        when (_snapshot.value?.status) {
            PuzzleStatus.PLAYING -> pauseOrigin = if (manual) PauseOrigin.MANUAL else PauseOrigin.AUTO

            PuzzleStatus.PAUSED -> {
                // Already paused: a manual pause upgrades an auto pause (no second Rust pause).
                // Persist the upgrade so a restore does not resurrect it as auto.
                if (manual && pauseOrigin != PauseOrigin.MANUAL) {
                    pauseOrigin = PauseOrigin.MANUAL
                    history.pausedOrigin = PuzzleGameHistory.ORIGIN_MANUAL
                    history.saveTo(handle)
                }
                return
            }

            else -> return
        }
        tickerJob?.cancel()
        tickerJob = null
        mismatchJob?.cancel()
        mismatchJob = null
        viewModelScope.launch {
            if (restoring) return@launch
            val request = generation
            val atMs = nowMs()
            val origin =
                if (manual) PuzzleGameHistory.ORIGIN_MANUAL else PuzzleGameHistory.ORIGIN_AUTO
            runCatching {
                withContext(Dispatchers.IO) {
                    synchronized(actionLock) {
                        val paused = current.pause(atMs)
                        history.recordPause(atMs, origin)
                        history.saveTo(handle, paused.elapsedMs.toLong())
                        paused
                    }
                }
            }
                .onSuccess { if (current === session && generation == request) publishSnapshot(it) }
                .onFailure {
                    if (it is CancellationException) throw it
                    _error.value = it.toPuzzleUiError(R.string.puzzle_error_pause_failed)
                }
        }
    }

    /** User resume: clears any pause origin and resumes. */
    fun resume() = resumeInternal(manual = true)

    /** Lifecycle resume (ON_RESUME): only resumes an auto pause, never a manual one. */
    fun resumeAuto() = resumeInternal(manual = false)

    private fun resumeInternal(manual: Boolean) {
        if (restoring) return
        val current = session ?: return
        if (_snapshot.value?.status != PuzzleStatus.PAUSED) return
        if (!manual && pauseOrigin != PauseOrigin.AUTO) return
        pauseOrigin = PauseOrigin.NONE
        viewModelScope.launch {
            if (restoring) return@launch
            val request = generation
            val atMs = nowMs()
            runCatching {
                withContext(Dispatchers.IO) {
                    synchronized(actionLock) {
                        val resumed = current.resume(atMs)
                        history.recordResume(atMs)
                        history.saveTo(handle, resumed.elapsedMs.toLong())
                        resumed
                    }
                }
            }
                .onSuccess {
                    if (current !== session || generation != request) return@onSuccess
                    publishSnapshot(it)
                    if (it.status == PuzzleStatus.PLAYING) startTicker(current)
                    if (hasPendingMemoryMismatch(it)) scheduleMismatch(current)
                }.onFailure {
                    if (it is CancellationException) throw it
                    _error.value = it.toPuzzleUiError(R.string.puzzle_error_resume_failed)
                }
        }
    }

    private suspend fun openSession() {
        val request = ++generation
        // Ops replayed onto the fresh session (empty when unrestorable or
        // nothing was saved past the seed — both mean a plain fresh start).
        val restoredOps = history.actions
        val isRestore = restoredOps.isNotEmpty() && history.isRestorable
        try {
            val created =
                withContext(Dispatchers.IO) {
                    PuzzleSession.withOptions(kind, level, mode, history.seed, options, app.store)
                }
            if (generation != request) {
                created.close()
                return
            }
            synchronized(actionLock) { session?.close() }
            session = created

            if (!isRestore) {
                val initial =
                    withContext(Dispatchers.IO) {
                        synchronized(actionLock) {
                            val atMs = nowMs()
                            val started = created.start(atMs)
                            history.recordStart(atMs)
                            history.saveTo(handle, started.elapsedMs.toLong())
                            started
                        }
                    }
                if (generation != request || created !== session) return
                publishSnapshot(initial)
                _error.value = null
                startTicker(created)
                return
            }

            // Restore: replay the recorded op stream onto the fresh session
            // at synthetic times. `nowMs` is a caller-supplied logical clock
            // (PuzzleTimer banks only differences), so shifting every
            // recorded timestamp by one constant reproduces the timer —
            // running stretches, banked pauses and a frozen finish — exactly
            // as of the last recorded op. The constant aligns that last op
            // with the restore instant, so live time continues from the
            // saved elapsed instead of restarting or jumping by the dead gap.
            val restoreNowMs = nowMs()
            val baseSynthetic = puzzleReplayBaseMs(restoreNowMs, restoredOps.last().atRelMs)
            var finalSnapshot: PuzzleSnapshot? = null
            var replayFailed = false
            try {
                finalSnapshot =
                    withContext(Dispatchers.IO) {
                        synchronized(actionLock) {
                            var last: PuzzleSnapshot? = null
                            try {
                                created.setReplayMode(true)
                                for (op in restoredOps) {
                                    val syntheticNow =
                                        baseSynthetic + op.atRelMs.coerceAtLeast(0L).toULong()
                                    last =
                                        when (op) {
                                            is PuzzleOp.Start -> created.start(syntheticNow)

                                            is PuzzleOp.Act -> created.act(op.action, syntheticNow)

                                            is PuzzleOp.Pause -> created.pause(syntheticNow)

                                            is PuzzleOp.Resume -> created.resume(syntheticNow)

                                            is PuzzleOp.ResolveMismatch ->
                                                created.resolveMismatch(syntheticNow)
                                        }
                                }
                                last
                            } finally {
                                runCatching { created.setReplayMode(false) }
                            }
                        }
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Corrupt/skewed saved log (or a mid-replay failure): fall
                // back below to a fresh puzzle on the same seed.
                replayFailed = true
            }
            if (generation != request || created !== session) return

            if (replayFailed || finalSnapshot == null) {
                synchronized(actionLock) {
                    session = null
                    created.close()
                }
                val fresh =
                    withContext(Dispatchers.IO) {
                        PuzzleSession.withOptions(kind, level, mode, history.seed, options, app.store)
                    }
                if (generation != request) {
                    fresh.close()
                    return
                }
                session = fresh
                val initial =
                    withContext(Dispatchers.IO) {
                        synchronized(actionLock) {
                            val atMs = nowMs()
                            val started = fresh.start(atMs)
                            history.clearOps()
                            history.recordStart(atMs)
                            history.saveTo(handle, started.elapsedMs.toLong())
                            started
                        }
                    }
                if (generation != request || fresh !== session) return
                publishSnapshot(initial)
                _error.value = null
                startTicker(fresh)
                return
            }

            // Future live ops append in the same synthetic timeline the
            // replay just used, so a second death replays one continuum.
            history.rebase(baseSynthetic.toLong())
            publishSnapshot(finalSnapshot)
            _error.value = null
            when {
                finalSnapshot.status == PuzzleStatus.PAUSED &&
                    history.pausedOrigin == PuzzleGameHistory.ORIGIN_AUTO -> {
                    // Auto pause: resume it now; the lifecycle re-pauses
                    // if still backgrounded, and a foreground ON_RESUME
                    // would have resumed this anyway. The resume IS recorded
                    // (when it actually transitions out of paused): post-
                    // restore acts/pauses append after it in this same
                    // synthetic timeline, and without the Resume op a second
                    // death would replay them onto a still-paused session —
                    // acts refused (fresh-board fallback) and a later manual
                    // pause frozen at this first auto-pause instant.
                    val resumed =
                        withContext(Dispatchers.IO) {
                            synchronized(actionLock) {
                                val atMs = nowMs()
                                val resumedSnapshot = created.resume(atMs)
                                if (resumedSnapshot.status != PuzzleStatus.PAUSED &&
                                    history.recordAutoResume(atMs)
                                ) {
                                    history.saveTo(handle, resumedSnapshot.elapsedMs.toLong())
                                }
                                resumedSnapshot
                            }
                        }
                    if (generation != request || created !== session) return
                    publishSnapshot(resumed)
                    if (resumed.status == PuzzleStatus.PLAYING) {
                        startTicker(created)
                        if (hasPendingMemoryMismatch(resumed)) scheduleMismatch(created)
                    }
                }

                finalSnapshot.status == PuzzleStatus.PAUSED -> {
                    // Manual pause (or an unspecified origin): stay paused.
                    // The replayed Pause op already paused the Rust timer;
                    // only the VM-side origin needs restoring.
                    pauseOrigin = PauseOrigin.MANUAL
                }

                finalSnapshot.status == PuzzleStatus.PLAYING -> {
                    startTicker(created)
                    if (hasPendingMemoryMismatch(finalSnapshot)) scheduleMismatch(created)
                }

                else -> Unit // Ready (Minesweeper pre-reveal), Won or Lost: nothing ticks.
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _error.value = e.toPuzzleUiError(R.string.puzzle_error_create_failed)
        } finally {
            restoring = false
        }
    }

    private fun startTicker(owner: PuzzleSession) {
        tickerJob?.cancel()
        tickerJob =
            viewModelScope.launch {
                while (session === owner && _snapshot.value?.status == PuzzleStatus.PLAYING) {
                    delay(1_000)
                    if (owner !== session || _snapshot.value?.status != PuzzleStatus.PLAYING) break
                    runCatching { withContext(Dispatchers.IO) { synchronized(actionLock) { owner.snapshot(nowMs()) } } }
                        .onSuccess { if (owner === session) _elapsedMs.value = it.elapsedMs.toLong() }
                        .onFailure {
                            if (it is CancellationException) throw it
                            if (owner === session) _error.value = it.toPuzzleUiError(R.string.puzzle_error_timer_failed)
                        }
                }
            }
    }

    private fun scheduleMismatch(owner: PuzzleSession) {
        mismatchJob?.cancel()
        val expectedRevision = _snapshot.value?.revision
        mismatchJob =
            viewModelScope.launch {
                delay(MISMATCH_VISIBLE_MS)
                if (owner !== session || _snapshot.value?.revision != expectedRevision) return@launch
                val atMs = nowMs()
                runCatching {
                    withContext(Dispatchers.IO) {
                        synchronized(actionLock) {
                            if (hasPendingMemoryMismatch(_snapshot.value)) {
                                val resolved = owner.resolveMismatch(atMs)
                                history.recordResolveMismatch(atMs)
                                history.saveTo(handle, resolved.elapsedMs.toLong())
                                resolved
                            } else {
                                null
                            }
                        }
                    }
                }.onSuccess { resolved ->
                    if (owner === session) resolved?.let { publishSnapshot(it) }
                }.onFailure {
                    if (it is CancellationException) throw it
                    if (owner === session) _error.value = it.toPuzzleUiError(R.string.puzzle_error_mismatch_failed)
                }
            }
    }

    private fun hasPendingMemoryMismatch(snapshot: PuzzleSnapshot?): Boolean = (snapshot?.view as? app.gamevault.core.PuzzleView.Memory)?.mismatchPending == true

    override fun onCleared() {
        generation++
        pauseOrigin = PauseOrigin.NONE
        mismatchJob?.cancel()
        tickerJob?.cancel()
        synchronized(actionLock) { session?.close() }
        session = null
    }

    private fun nowMs(): ULong = clockMs().toULong()

    private fun feedbackFor(outcome: PuzzleOutcome): FeedbackEvent? = when (outcome) {
        PuzzleOutcome.SudokuWrong, PuzzleOutcome.MineHit, PuzzleOutcome.WordNotFound -> FeedbackEvent.Reject

        PuzzleOutcome.SudokuCorrect, PuzzleOutcome.MemoryMatch, PuzzleOutcome.WordFound -> FeedbackEvent.Move

        PuzzleOutcome.SudokuNoteToggled, PuzzleOutcome.SudokuCleared,
        PuzzleOutcome.MemoryFirst, PuzzleOutcome.MemoryMismatch, PuzzleOutcome.MemoryResolved,
        PuzzleOutcome.MineOpened, PuzzleOutcome.MineMarked, PuzzleOutcome.WordAlreadyFound,
        -> FeedbackEvent.Select

        else -> null
    }

    companion object {
        fun factory(
            app: GameVaultApp,
            setup: app.gamevault.ui.GameSetup,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                PuzzleViewModel(
                    app = app,
                    kind = setup.kind,
                    level = setup.puzzleLevel,
                    mode = setup.puzzleMode,
                    options = setup.puzzleOptions(),
                    // ActiveGame is a proper SavedStateRegistryOwner, so this
                    // handle survives process death (same pattern as the
                    // turn-game VMs); fall back to an in-process handle where
                    // no registry owner is present (tests, previews).
                    handle = runCatching { createSavedStateHandle() }.getOrDefault(SavedStateHandle()),
                )
            }
        }

        const val MISMATCH_VISIBLE_MS = 800L
    }
}

/**
 * One recorded mutation of a Rust `PuzzleSession`, in application order.
 * [atRelMs] is the op's `nowMs` minus the segment base (the first op's
 * `nowMs`): only differences between `nowMs` values matter to the Rust
 * timer, so relative stamps survive process death (and reboot) intact.
 * `restart` is deliberately not an op: `PuzzleSession.restart(seed, now)`
 * deals exactly the puzzle a fresh session with that seed deals, so a
 * restart clears the log to the new seed instead (see
 * [PuzzleGameHistory.onRestart]).
 */
sealed interface PuzzleOp {
    val atRelMs: Long

    /** A `session.start(now)` call (session open, VM `start()`, post-restart start). */
    data class Start(override val atRelMs: Long) : PuzzleOp

    /** A successful `session.act(action, now)` call. */
    data class Act(val action: PuzzleAction, override val atRelMs: Long) : PuzzleOp

    /** A successful `session.pause(now)` call (manual or lifecycle-auto). */
    data class Pause(override val atRelMs: Long) : PuzzleOp

    /** A successful `session.resume(now)` call. */
    data class Resume(override val atRelMs: Long) : PuzzleOp

    /** A successful `session.resolveMismatch(now)` call (Memory flip-back). */
    data class ResolveMismatch(override val atRelMs: Long) : PuzzleOp
}

/**
 * Synthetic-clock base for a replay: aligning the last recorded op's
 * relative stamp with [restoreNowMs] makes the replayed timer reproduce
 * the saved elapsed as of that last op, and live `nowMs` values continue
 * from there. Saturates to 0 when the (test) clock is smaller than the
 * recorded span, mirroring the Rust timer's saturating subtraction.
 */
internal fun puzzleReplayBaseMs(restoreNowMs: ULong, lastRelMs: Long): ULong {
    val last = lastRelMs.coerceAtLeast(0L).toULong()
    return if (restoreNowMs >= last) restoreNowMs - last else 0uL
}

/**
 * Encodes a [PuzzleAction] as `[variant, arg1, arg2, arg3, arg4]` (unused
 * args 0). Variant ids 1..14 mirror the UniFFI enum order in `gv_ffi.kt`
 * (`FfiConverterTypePuzzleAction`); they are a persisted-format constant
 * here, not derived from the binding at runtime. Crossword cells are
 * `UShort` and fit an [Int] arg directly; all other args are `UByte`.
 */
internal fun puzzleActionToCodes(action: PuzzleAction): IntArray = when (action) {
    is PuzzleAction.SudokuEnter -> intArrayOf(1, action.row.toInt(), action.col.toInt(), action.digit.toInt(), 0)

    is PuzzleAction.SudokuToggleNote -> intArrayOf(2, action.row.toInt(), action.col.toInt(), action.digit.toInt(), 0)

    is PuzzleAction.SudokuClear -> intArrayOf(3, action.row.toInt(), action.col.toInt(), 0, 0)

    is PuzzleAction.SudokuHint -> intArrayOf(4, action.row.toInt(), action.col.toInt(), 0, 0)

    PuzzleAction.SudokuHintAnywhere -> intArrayOf(5, 0, 0, 0, 0)

    is PuzzleAction.MineReveal -> intArrayOf(6, action.row.toInt(), action.col.toInt(), 0, 0)

    is PuzzleAction.MineChord -> intArrayOf(7, action.row.toInt(), action.col.toInt(), 0, 0)

    is PuzzleAction.MineToggleMark -> intArrayOf(8, action.row.toInt(), action.col.toInt(), 0, 0)

    is PuzzleAction.MemoryFlip -> intArrayOf(9, action.index.toInt(), 0, 0, 0)

    is PuzzleAction.WordSelect ->
        intArrayOf(10, action.startRow.toInt(), action.startCol.toInt(), action.endRow.toInt(), action.endCol.toInt())

    is PuzzleAction.CrosswordSet -> intArrayOf(11, action.cell.toInt(), action.letter.toInt(), 0, 0)

    is PuzzleAction.CrosswordHintAt -> intArrayOf(12, action.cell.toInt(), 0, 0, 0)

    PuzzleAction.CrosswordHintAnywhere -> intArrayOf(13, 0, 0, 0, 0)

    PuzzleAction.CrosswordReveal -> intArrayOf(14, 0, 0, 0, 0)
}

/** Inverse of [puzzleActionToCodes]; null for an unknown variant or out-of-range arg. */
internal fun puzzleActionFromCodes(variant: Int, arg1: Int, arg2: Int, arg3: Int, arg4: Int): PuzzleAction? {
    fun ubyte(value: Int): UByte? = value.takeIf { it in 0..0xFF }?.toUByte()
    fun ushort(value: Int): UShort? = value.takeIf { it in 0..0xFFFF }?.toUShort()
    return when (variant) {
        1 -> if (ubyte(arg1) != null && ubyte(arg2) != null && ubyte(arg3) != null) {
            PuzzleAction.SudokuEnter(ubyte(arg1)!!, ubyte(arg2)!!, ubyte(arg3)!!)
        } else {
            null
        }

        2 -> if (ubyte(arg1) != null && ubyte(arg2) != null && ubyte(arg3) != null) {
            PuzzleAction.SudokuToggleNote(ubyte(arg1)!!, ubyte(arg2)!!, ubyte(arg3)!!)
        } else {
            null
        }

        3 -> if (ubyte(arg1) != null && ubyte(arg2) != null) PuzzleAction.SudokuClear(ubyte(arg1)!!, ubyte(arg2)!!) else null

        4 -> if (ubyte(arg1) != null && ubyte(arg2) != null) PuzzleAction.SudokuHint(ubyte(arg1)!!, ubyte(arg2)!!) else null

        5 -> PuzzleAction.SudokuHintAnywhere

        6 -> if (ubyte(arg1) != null && ubyte(arg2) != null) PuzzleAction.MineReveal(ubyte(arg1)!!, ubyte(arg2)!!) else null

        7 -> if (ubyte(arg1) != null && ubyte(arg2) != null) PuzzleAction.MineChord(ubyte(arg1)!!, ubyte(arg2)!!) else null

        8 -> if (ubyte(arg1) != null && ubyte(arg2) != null) PuzzleAction.MineToggleMark(ubyte(arg1)!!, ubyte(arg2)!!) else null

        9 -> ubyte(arg1)?.let { PuzzleAction.MemoryFlip(it) }

        10 -> if (ubyte(arg1) != null && ubyte(arg2) != null && ubyte(arg3) != null && ubyte(arg4) != null) {
            PuzzleAction.WordSelect(ubyte(arg1)!!, ubyte(arg2)!!, ubyte(arg3)!!, ubyte(arg4)!!)
        } else {
            null
        }

        11 -> if (ushort(arg1) != null && ubyte(arg2) != null) PuzzleAction.CrosswordSet(ushort(arg1)!!, ubyte(arg2)!!) else null

        12 -> ushort(arg1)?.let { PuzzleAction.CrosswordHintAt(it) }

        13 -> PuzzleAction.CrosswordHintAnywhere

        14 -> PuzzleAction.CrosswordReveal

        else -> null
    }
}

/**
 * Process-death recording for puzzles (the puzzle analogue of
 * `TurnGameHistory`): the seed plus every successful session mutation —
 * start, act, pause, resume, mismatch-resolve — each stamped relative to
 * the segment base, so a fresh session with the same seed replays to the
 * exact board and timer. Recording happens inside the VM's action lock,
 * immediately after the Rust call succeeds; failed calls record nothing.
 *
 * Encoding is parallel Bundle-safe lists (kinds: 0 = Start, 1 = Act,
 * 2 = Pause, 3 = Resume, 4 = ResolveMismatch; for Act, `codes` is the
 * [PuzzleAction] variant and `arg1..arg4` its fields), the seed as its
 * decimal string (`ULong` itself is not Bundle-safe), the pause origin
 * (0 = none, 1 = manual, 2 = auto — see the ORIGIN_* constants), and the
 * elapsed snapshot at the last save. The elapsed snapshot is persisted
 * for diagnostics; the replay itself derives elapsed exactly from the
 * relative stamps (paused stretches are replayed as Pause/Resume ops,
 * so banked time matches), aligned by [puzzleReplayBaseMs].
 *
 * The history is bounded: past [MAX_ACTIONS] ops it becomes unrestorable
 * rather than truncated (a truncated suffix cannot replay to the current
 * position) and encodes as empty — the seed alone restores a fresh puzzle.
 */
class PuzzleGameHistory(
    var seed: ULong = 0uL,
    restored: List<PuzzleOp> = emptyList(),
    restoredOrigin: Int = ORIGIN_NONE,
) {
    private val ops = restored.toMutableList()
    private var overflowed = restored.size > MAX_ACTIONS

    /** Pause origin to persist: [ORIGIN_NONE], [ORIGIN_MANUAL] or [ORIGIN_AUTO]. */
    @Volatile
    var pausedOrigin: Int = restoredOrigin

    /** Elapsed ms at the last [saveTo]; diagnostics only (see class doc). */
    var elapsedMsAtSave: Long = 0L

    /** Segment base in the recording clock domain; null until the first op. */
    private var baseMs: Long? = null

    /** True while the recorded ops still replay to the current position. */
    val isRestorable: Boolean get() = !overflowed && ops.size <= MAX_ACTIONS

    val actions: List<PuzzleOp> get() = synchronized(this) { ops.toList() }

    @Synchronized
    fun recordStart(atMs: ULong) = record(PuzzleOp.Start(relMs(atMs)))

    @Synchronized
    fun recordAct(action: PuzzleAction, atMs: ULong) = record(PuzzleOp.Act(action, relMs(atMs)))

    @Synchronized
    fun recordPause(atMs: ULong, origin: Int) {
        record(PuzzleOp.Pause(relMs(atMs)))
        if (isRestorable) pausedOrigin = origin
    }

    @Synchronized
    fun recordResume(atMs: ULong) {
        record(PuzzleOp.Resume(relMs(atMs)))
        if (isRestorable) pausedOrigin = ORIGIN_NONE
    }

    /**
     * Records a lifecycle auto-resume that no explicit user action caused —
     * the deterministic resume applied after replaying an AUTO-paused log.
     * Origin-aware (unlike [recordResume]): appends the Resume op and clears
     * the origin only when the recorded pause is actually auto, so a no-op
     * auto-resume never enters the log. Returns whether an op was appended;
     * the caller persists it via [saveTo] when true. Recording this op is
     * what keeps post-restore acts/pauses replayable on a second death:
     * without it the saved log still shows the session as paused, so the
     * next replay freezes at the first pause (acts refused, timer banked
     * only to the auto-pause instant).
     */
    @Synchronized
    fun recordAutoResume(atMs: ULong): Boolean {
        if (pausedOrigin != ORIGIN_AUTO || !isRestorable) return false
        record(PuzzleOp.Resume(relMs(atMs)))
        if (isRestorable) pausedOrigin = ORIGIN_NONE
        return true
    }

    @Synchronized
    fun recordResolveMismatch(atMs: ULong) = record(PuzzleOp.ResolveMismatch(relMs(atMs)))

    /**
     * A restarted puzzle is a new segment on [newSeed] starting at [atMs]:
     * the log clears (the new seed alone deals the new puzzle), the origin
     * resets, and the caller records the post-restart Start at rel 0.
     */
    @Synchronized
    fun onRestart(newSeed: ULong, atMs: ULong) {
        seed = newSeed
        ops.clear()
        overflowed = false
        pausedOrigin = ORIGIN_NONE
        baseMs = atMs.toLong()
    }

    /** Drops the log (failed replay): the next recorded op starts a fresh segment on the same seed. */
    @Synchronized
    fun clearOps() {
        ops.clear()
        overflowed = false
        pausedOrigin = ORIGIN_NONE
        baseMs = null
    }

    /** Moves the recording base into the replay's synthetic timeline (after a successful restore). */
    @Synchronized
    fun rebase(newBaseMs: Long) {
        baseMs = newBaseMs
    }

    private fun relMs(atMs: ULong): Long {
        val at = atMs.toLong()
        val base = baseMs ?: at.also { baseMs = it }
        return (at - base).coerceAtLeast(0L)
    }

    private fun record(op: PuzzleOp) {
        if (overflowed) return
        ops += op
        if (ops.size > MAX_ACTIONS) {
            overflowed = true
            ops.clear()
        }
    }

    @Synchronized
    fun encode(): Encoded {
        if (!isRestorable) {
            return Encoded(seed.toString(), ArrayList(), ArrayList(), ArrayList(), ArrayList(), ArrayList(), ArrayList(), ArrayList(), pausedOrigin, elapsedMsAtSave)
        }
        val kinds = ArrayList<Int>(ops.size)
        val codes = ArrayList<Int>(ops.size)
        val arg1 = ArrayList<Int>(ops.size)
        val arg2 = ArrayList<Int>(ops.size)
        val arg3 = ArrayList<Int>(ops.size)
        val arg4 = ArrayList<Int>(ops.size)
        val relMs = ArrayList<Long>(ops.size)
        for (op in ops) {
            when (op) {
                is PuzzleOp.Start -> {
                    kinds += KIND_START
                    codes += 0
                    arg1 += 0
                    arg2 += 0
                    arg3 += 0
                    arg4 += 0
                }

                is PuzzleOp.Act -> {
                    val c = puzzleActionToCodes(op.action)
                    kinds += KIND_ACT
                    codes += c[0]
                    arg1 += c[1]
                    arg2 += c[2]
                    arg3 += c[3]
                    arg4 += c[4]
                }

                is PuzzleOp.Pause -> {
                    kinds += KIND_PAUSE
                    codes += 0
                    arg1 += 0
                    arg2 += 0
                    arg3 += 0
                    arg4 += 0
                }

                is PuzzleOp.Resume -> {
                    kinds += KIND_RESUME
                    codes += 0
                    arg1 += 0
                    arg2 += 0
                    arg3 += 0
                    arg4 += 0
                }

                is PuzzleOp.ResolveMismatch -> {
                    kinds += KIND_RESOLVE_MISMATCH
                    codes += 0
                    arg1 += 0
                    arg2 += 0
                    arg3 += 0
                    arg4 += 0
                }
            }
            relMs += op.atRelMs
        }
        return Encoded(seed.toString(), kinds, codes, arg1, arg2, arg3, arg4, relMs, pausedOrigin, elapsedMsAtSave)
    }

    /** Persist into [handle]; call after every recorded op so a background kill keeps the latest state. */
    @Synchronized
    fun saveTo(handle: SavedStateHandle, elapsedMs: Long = elapsedMsAtSave) {
        elapsedMsAtSave = elapsedMs
        val e = encode()
        handle[KEY_SEED] = e.seed
        handle[KEY_KINDS] = e.kinds
        handle[KEY_CODES] = e.codes
        handle[KEY_ARG1] = e.arg1
        handle[KEY_ARG2] = e.arg2
        handle[KEY_ARG3] = e.arg3
        handle[KEY_ARG4] = e.arg4
        handle[KEY_REL_MS] = e.relMs
        handle[KEY_PAUSED_ORIGIN] = e.pausedOrigin
        handle[KEY_ELAPSED_MS] = e.elapsedMs
    }

    data class Encoded(
        val seed: String,
        val kinds: ArrayList<Int>,
        val codes: ArrayList<Int>,
        val arg1: ArrayList<Int>,
        val arg2: ArrayList<Int>,
        val arg3: ArrayList<Int>,
        val arg4: ArrayList<Int>,
        val relMs: ArrayList<Long>,
        val pausedOrigin: Int,
        val elapsedMs: Long,
    )

    companion object {
        const val MAX_ACTIONS = 5000

        const val ORIGIN_NONE = 0
        const val ORIGIN_MANUAL = 1
        const val ORIGIN_AUTO = 2

        const val KEY_SEED = "puzzleHistory.seed"
        const val KEY_KINDS = "puzzleHistory.kinds"
        const val KEY_CODES = "puzzleHistory.codes"
        const val KEY_ARG1 = "puzzleHistory.arg1"
        const val KEY_ARG2 = "puzzleHistory.arg2"
        const val KEY_ARG3 = "puzzleHistory.arg3"
        const val KEY_ARG4 = "puzzleHistory.arg4"
        const val KEY_REL_MS = "puzzleHistory.relMs"
        const val KEY_PAUSED_ORIGIN = "puzzleHistory.pausedOrigin"
        const val KEY_ELAPSED_MS = "puzzleHistory.elapsedMs"

        private const val KIND_START = 0
        private const val KIND_ACT = 1
        private const val KIND_PAUSE = 2
        private const val KIND_RESUME = 3
        private const val KIND_RESOLVE_MISMATCH = 4

        fun decode(encoded: Encoded): PuzzleGameHistory {
            val seed = encoded.seed.toULongOrNull() ?: 0uL
            val origin = encoded.pausedOrigin.takeIf { it in ORIGIN_NONE..ORIGIN_AUTO } ?: ORIGIN_NONE
            fun seedOnly() = PuzzleGameHistory(seed, emptyList(), origin).also { it.elapsedMsAtSave = encoded.elapsedMs }
            val n = encoded.kinds.size
            if (encoded.codes.size != n || encoded.arg1.size != n || encoded.arg2.size != n ||
                encoded.arg3.size != n || encoded.arg4.size != n || encoded.relMs.size != n
            ) {
                return seedOnly()
            }
            val ops = ArrayList<PuzzleOp>(n)
            for (i in 0 until n) {
                val rel = encoded.relMs[i].coerceAtLeast(0L)
                val op =
                    when (encoded.kinds[i]) {
                        KIND_START -> PuzzleOp.Start(rel)

                        KIND_ACT ->
                            puzzleActionFromCodes(encoded.codes[i], encoded.arg1[i], encoded.arg2[i], encoded.arg3[i], encoded.arg4[i])
                                ?.let { PuzzleOp.Act(it, rel) } ?: return seedOnly()

                        KIND_PAUSE -> PuzzleOp.Pause(rel)

                        KIND_RESUME -> PuzzleOp.Resume(rel)

                        KIND_RESOLVE_MISMATCH -> PuzzleOp.ResolveMismatch(rel)

                        else -> return seedOnly()
                    }
                ops += op
            }
            return PuzzleGameHistory(seed, ops, origin).also { it.elapsedMsAtSave = encoded.elapsedMs }
        }

        /** Rebuilds from a handle written by [saveTo]; a fresh (empty) history when nothing was saved. */
        fun restoreFrom(handle: SavedStateHandle): PuzzleGameHistory {
            fun ints(key: String): ArrayList<Int> = (handle.get<ArrayList<Int>>(key) ?: handle.get<List<Int>>(key))?.let { ArrayList(it) } ?: ArrayList()
            fun longs(key: String): ArrayList<Long> = (handle.get<ArrayList<Long>>(key) ?: handle.get<List<Long>>(key))?.let { ArrayList(it) } ?: ArrayList()
            return decode(
                Encoded(
                    seed = handle.get<String>(KEY_SEED) ?: "0",
                    kinds = ints(KEY_KINDS),
                    codes = ints(KEY_CODES),
                    arg1 = ints(KEY_ARG1),
                    arg2 = ints(KEY_ARG2),
                    arg3 = ints(KEY_ARG3),
                    arg4 = ints(KEY_ARG4),
                    relMs = longs(KEY_REL_MS),
                    pausedOrigin = handle.get<Int>(KEY_PAUSED_ORIGIN) ?: ORIGIN_NONE,
                    elapsedMs = handle.get<Long>(KEY_ELAPSED_MS) ?: 0L,
                ),
            )
        }
    }
}
