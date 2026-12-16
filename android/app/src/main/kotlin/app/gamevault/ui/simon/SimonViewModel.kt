package app.gamevault.ui.simon

import android.provider.Settings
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
import app.gamevault.core.BoardOptions
import app.gamevault.core.BoardView
import app.gamevault.core.GameException
import app.gamevault.core.GameOutcome
import app.gamevault.core.GameSession
import app.gamevault.core.GameSnapshot
import app.gamevault.core.PlayerResult
import app.gamevault.feedback.FeedbackEvent
import app.gamevault.ui.GameSetup
import app.gamevault.ui.TurnGameHistory
import app.gamevault.ui.TurnGameOp
import app.gamevault.ui.TurnGameViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlin.random.Random
import app.gamevault.ui.components.ResultLine as SharedResultLine

/**
 * Holds Simon's one-seat Rust session and owns the playback sequencing.
 *
 * The UI only draws [snapshot] plus the two pad-light flows — it never
 * drives playback itself:
 *
 * - [highlightedColor] is the pad lit by the current playback step
 *   (null outside playback). Whenever a published snapshot is in the
 *   showing phase, this ViewModel lights each sequence colour in turn
 *   (350 ms each on Easy, faster on Medium/Hard — see [stepMsForLevel]),
 *   then sends the Begin move (code 255) to open the
 *   input phase. Undo/restart cancel the running playback and start
 *   the restored sequence's playback instead.
 * - [pressedColor] briefly mirrors the player's last accepted pad
 *   press, so a tap flashes its pad even though the resulting snapshot
 *   carries no "last pressed" field.
 *
 * Both timings shorten when the system animator duration scale is 0
 * (Reduce Motion, the same signal `rememberReduceMotion` reads). The
 * flash is shortened rather than removed: for Simon the flash *is*
 * the information being memorised, so removing it would make the game
 * unplayable.
 *
 * Playback is keyed to the snapshot sequence + phase inside
 * [schedulePlayback] (mirroring Pig's `scheduleAi`): a publish that is
 * not showing cancels playback, and a showing publish restarts it
 * only when the running job is not already playing that sequence —
 * recompositions therefore cannot restart or fight playback.
 *
 * Simon is solo (seat 0 only), so there is no AI scheduling here:
 * `aiToMove` is never true for this game. The guard against it mirrors
 * the other turn-game ViewModels. [scores] is the game's own counter
 * (rounds completed, from the board snapshot), recomputed on every
 * publish so undo/restart stay consistent.
 */
class SimonViewModel(
    private val app: GameVaultApp,
    override val setup: GameSetup,
    private val handle: SavedStateHandle = SavedStateHandle(),
) : ViewModel(),
    TurnGameViewModel {
    // Process-death history: restored seed + ops replay onto a fresh session;
    // a fresh VM seeds a new game and persists that seed immediately.
    private val history: TurnGameHistory =
        TurnGameHistory.restoreFrom(handle).let { restored ->
            if (restored.seed != 0uL) {
                restored
            } else {
                TurnGameHistory(freshSeed()).also { it.saveTo(handle) }
            }
        }

    private var session: GameSession = createSession(history.seed)

    /** True while [replayHistory] re-applies restored ops; input+playback blocked. */
    private var restoring: Boolean = history.actions.isNotEmpty()

    private val _snapshot = MutableStateFlow(session.snapshot())
    override val snapshot: StateFlow<GameSnapshot> = _snapshot.asStateFlow()

    private val _scores = MutableStateFlow(listOf(simonScore(_snapshot.value)))

    /** Rounds completed this game (one seat, so one entry), from the board. */
    override val scores: StateFlow<List<Int>> = _scores.asStateFlow()

    private val _resultLine = MutableStateFlow<SharedResultLine?>(null)

    /** The result card's stat line (rounds completed), once the game ends. */
    override val resultLine: StateFlow<SharedResultLine?> = _resultLine.asStateFlow()

    private val _feedback = Channel<FeedbackEvent>(Channel.BUFFERED)
    override val feedback: Flow<FeedbackEvent> = _feedback.receiveAsFlow()

    private val _highlightedColor = MutableStateFlow<Int?>(null)

    /** The pad code (0 up to the level's pad count) lit by playback, or null. */
    val highlightedColor: StateFlow<Int?> = _highlightedColor.asStateFlow()

    private val _pressedColor = MutableStateFlow<Int?>(null)

    /** The pad code of the player's latest accepted press, briefly. */
    val pressedColor: StateFlow<Int?> = _pressedColor.asStateFlow()

    private var playbackJob: Job? = null
    private var playbackSequence: List<Int>? = null
    private var pressedJob: Job? = null

    init {
        if (restoring) {
            viewModelScope.launch { replayHistory() }
        } else {
            schedulePlayback(_snapshot.value)
        }
    }

    /**
     * [code] is a pad code (0 up to the level's pad count) from the
     * screen, or the Begin code (255) sent by playback once it has
     * shown the whole sequence. Only codes in the snapshot's legal
     * moves are forwarded.
     */
    override fun play(code: Int) {
        val current = _snapshot.value
        val moveCode = code.toUInt()
        if (restoring || current.aiToMove || moveCode !in current.legalMoves) return
        try {
            val next = session.play(moveCode)
            // Records pad presses and playback's own Begin (255) alike.
            history.recordPlay(next.lastMove ?: moveCode, current.toMove.toInt())
            history.saveTo(handle)
            val board = current.board as? BoardView.Simon
            publish(next)
            if (code in COLOR_MIN until padCountForLevel(board?.level?.toInt() ?: setup.difficulty.ordinal)) {
                flashPressed(code, board?.level?.toInt() ?: setup.difficulty.ordinal)
            }
        } catch (e: GameException) {
            Log.w(TAG, "Move rejected: $e")
        }
    }

    override fun undo() {
        val prev = _snapshot.value
        if (restoring || !prev.canUndo) return
        cancelPlayback()
        cancelPressed()
        try {
            val next = session.undo()
            history.recordUndo()
            history.saveTo(handle)
            // publish() re-runs schedulePlayback, so undoing back into
            // the showing phase replays the restored sequence.
            publish(next)
        } catch (e: GameException) {
            Log.w(TAG, "Undo rejected: $e")
        }
    }

    override fun restart() {
        if (restoring) return
        cancelPlayback()
        cancelPressed()
        // No restartWithSeed in the Kotlin FFI bindings, so swap in a fresh
        // session for the new seed (whose snapshot replay then reproduces).
        val newSeed = freshSeed()
        val previous = session
        val fresh =
            try {
                createSession(newSeed)
            } catch (_: GameException) {
                // Never crash on restart: fall back to the current snapshot.
                runCatching { session.snapshot() }.getOrNull()?.let(::publish)
                return
            }
        session = fresh
        previous.close()
        history.onRestart(newSeed)
        history.saveTo(handle)
        publish(fresh.snapshot())
    }

    // The difficulty tier reaches the core as BoardOptions.level
    // (0 = Easy, 1 = Medium, 2 = Hard), like the other levelled solo
    // turn games. Simon's core default when no level is passed is
    // Easy, but the setup sheet always passes one explicitly.
    private fun createSession(seed: ULong): GameSession = GameSession.withOptions(
        setup.kind,
        setup.seats(),
        seed,
        BoardOptions(level = setup.difficulty.ordinal.toUByte()),
        app.store,
    )

    private fun freshSeed(): ULong = Random.nextLong().toULong().takeIf { it != 0uL } ?: 1uL

    /**
     * Re-applies the restored ops (pad presses and Begin codes) in order,
     * publishing each step with feedback and playback suppressed while
     * [restoring]; the restored snapshot's playback starts afterwards.
     * Simon has no AI seat to replay.
     */
    private suspend fun replayHistory() {
        try {
            session.setReplayMode(true)
            for (op in history.actions) {
                val next =
                    try {
                        when (op) {
                            is TurnGameOp.Play -> session.play(op.code)
                            TurnGameOp.Roll -> session.rollLudo()
                            TurnGameOp.Undo -> session.undo()
                        }
                    } catch (e: GameException) {
                        Log.w(TAG, "Restore replay stopped: $e")
                        null
                    }
                if (next == null) break
                publish(next)
            }
        } finally {
            runCatching { session.setReplayMode(false) }
            restoring = false
            schedulePlayback(_snapshot.value)
        }
    }

    private fun publish(next: GameSnapshot) {
        val prev = _snapshot.value
        _snapshot.value = next
        _scores.value = listOf(simonScore(next))
        if (!restoring) simonFeedbackFor(prev, next)?.let { _feedback.trySend(it) }
        if (next.result == null) _resultLine.value = null
        if (next.result != null && prev.result == null) {
            _resultLine.value = simonResultLine(next)
            app.notifyStatsChanged()
        }
        schedulePlayback(next)
    }

    /**
     * Keeps playback in step with [snapshot]: while the game is
     * showing, light each sequence colour in turn, then send Begin;
     * otherwise cancel any running playback. A no-op when the running
     * job is already playing exactly this sequence.
     */
    private fun schedulePlayback(snapshot: GameSnapshot) {
        if (restoring) return
        val board = snapshot.board as? BoardView.Simon
        if (board == null || snapshot.result != null || board.phase.toInt() != PHASE_SHOWING) {
            cancelPlayback()
            return
        }
        val colors = board.sequence.map { it.toInt() }
        if (colors.isEmpty()) {
            cancelPlayback()
            return
        }
        if (playbackSequence == colors && playbackJob?.isActive == true) return
        playbackJob?.cancel()
        playbackSequence = colors
        val reduced = reduceMotionNow()
        val startMs = if (reduced) REDUCED_START_DELAY_MS else START_DELAY_MS
        // Harder levels flash (and pause) faster; the snapshot's own
        // level is the truth here, not the setup copy.
        val stepMs = stepMsForLevel(board.level.toInt(), reduced)
        playbackJob =
            viewModelScope.launch {
                delay(startMs)
                for (color in colors) {
                    _highlightedColor.value = color
                    // Per-pad tone (pitch + haptic per pad in Feedback),
                    // mapped generically from the pad index. Player
                    // presses keep the generic Move via simonFeedbackFor
                    // in publish().
                    _feedback.trySend(toneForPad(color))
                    delay(stepMs)
                }
                _highlightedColor.value = null
                playbackJob = null
                playbackSequence = null
                // Only open input if this exact sequence is still the one
                // being shown (undo/restart publish cancels this job, so
                // this is a belt-and-braces check against stale playback).
                val now = _snapshot.value
                val nowBoard = now.board as? BoardView.Simon
                if (now.result == null &&
                    nowBoard != null &&
                    nowBoard.phase.toInt() == PHASE_SHOWING &&
                    nowBoard.sequence.map { it.toInt() } == colors
                ) {
                    play(BEGIN_CODE)
                }
            }
    }

    private fun cancelPlayback() {
        playbackJob?.cancel()
        playbackJob = null
        playbackSequence = null
        _highlightedColor.value = null
    }

    /** Briefly lights [color] as the player's own press feedback. */
    private fun flashPressed(color: Int, level: Int) {
        pressedJob?.cancel()
        _pressedColor.value = color
        val flashMs = stepMsForLevel(level, reduceMotionNow())
        pressedJob =
            viewModelScope.launch {
                delay(flashMs)
                _pressedColor.value = null
                pressedJob = null
            }
    }

    private fun cancelPressed() {
        pressedJob?.cancel()
        pressedJob = null
        _pressedColor.value = null
    }

    /**
     * True when the person turned animations off (animator duration
     * scale 0) — the same signal the composition-wide
     * `rememberReduceMotion` reads, sampled here because playback
     * timing lives in the ViewModel, not the composition.
     */
    private fun reduceMotionNow(): Boolean = runCatching {
        Settings.Global.getFloat(
            app.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) == 0f
    }.getOrDefault(false)

    override fun onCleared() {
        cancelPlayback()
        cancelPressed()
        session.close()
    }

    companion object {
        private const val TAG = "Simon"

        /** Move code that ends playback and opens the input phase. */
        const val BEGIN_CODE = 255

        /** BoardView phase while the sequence is being shown. */
        const val PHASE_SHOWING = 0

        /** BoardView phase while the player repeats the sequence. */
        const val PHASE_INPUT = 1

        /** Pad colour codes run 0 (red) upward; see [padCountForLevel]. */
        const val COLOR_MIN = 0

        /** Easy pad codes run 0 (red) to 3 (yellow) — the original game. */
        const val COLOR_MAX = 3

        /** Rounds to complete to win on Easy (mirrors the core's TARGET). */
        const val TARGET_ROUNDS = 20

        /** How long each pad stays lit during playback on Easy. */
        const val STEP_MS = 350L

        /** Pause before the first playback flash of a round. */
        const val START_DELAY_MS = 250L

        /** Reduce Motion: shorter steps (see the class doc). */
        const val REDUCED_STEP_MS = 120L
        const val REDUCED_START_DELAY_MS = 60L

        /** Pads per difficulty tier (mirrors the core): 4 / 6 / 8. */
        fun padCountForLevel(level: Int): Int = when (level.coerceIn(0, 2)) {
            1 -> 6
            2 -> 8
            else -> 4
        }

        /** Rounds to win per tier (mirrors the core): 20 / 28 / 36. */
        fun targetForLevel(level: Int): Int = when (level.coerceIn(0, 2)) {
            1 -> 28
            2 -> 36
            else -> TARGET_ROUNDS
        }

        /**
         * Playback step per tier: Easy is the original 350 ms, Medium
         * runs at 0.72× (252 ms) and Hard at 0.52× (182 ms) — shorter
         * flashes and shorter gaps between them (the step delay is
         * both). Reduce Motion is unaffected by tier: always the
         * short [REDUCED_STEP_MS].
         */
        fun stepMsForLevel(level: Int, reducedMotion: Boolean): Long =
            if (reducedMotion) {
                REDUCED_STEP_MS
            } else {
                when (level.coerceIn(0, 2)) {
                    1 -> (STEP_MS * 0.72).toLong()
                    2 -> (STEP_MS * 0.52).toLong()
                    else -> STEP_MS
                }
            }

        /** The playback tone for a pad index (0–7); anything else falls back to pad 0's tone. */
        fun toneForPad(pad: Int): FeedbackEvent = when (pad) {
            0 -> FeedbackEvent.SimonTone0
            1 -> FeedbackEvent.SimonTone1
            2 -> FeedbackEvent.SimonTone2
            3 -> FeedbackEvent.SimonTone3
            4 -> FeedbackEvent.SimonTone4
            5 -> FeedbackEvent.SimonTone5
            6 -> FeedbackEvent.SimonTone6
            7 -> FeedbackEvent.SimonTone7
            else -> FeedbackEvent.SimonTone0
        }

        /**
         * Pad codes laid out row by row for [padCount] pads: always
         * two rows (2×2 Easy, 3×2 Medium, 4×2 Hard), codes ascending
         * left-to-right, top-to-bottom.
         */
        fun padRows(padCount: Int): List<List<Int>> {
            val count = padCount.coerceAtLeast(1)
            val cols = (count + 1) / 2
            return (0 until count).chunked(cols)
        }

        fun factory(
            app: GameVaultApp,
            setup: GameSetup,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { SimonViewModel(app, setup, runCatching { createSavedStateHandle() }.getOrDefault(SavedStateHandle())) }
        }
    }
}

/** Rounds completed this game, from the Simon board (0 before it exists). */
private fun simonScore(snapshot: GameSnapshot): Int = (snapshot.board as? BoardView.Simon)?.score?.toInt() ?: 0

/** The feedback to give when the board goes from [prev] to [next], if any. */
fun simonFeedbackFor(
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
 * The result card's stat line for a finished Simon snapshot: how many
 * of the level's rounds were completed (20 Easy / 28 Medium / 36
 * Hard, read from the board). Simon is a 1-seat solo game, so there
 * is no streak/record line to show.
 */
fun simonResultLine(snapshot: GameSnapshot): SharedResultLine? {
    if (snapshot.result == null) return null
    val rounds = simonScore(snapshot)
    val target = (snapshot.board as? BoardView.Simon)?.target?.toInt() ?: SimonViewModel.TARGET_ROUNDS
    return when (snapshot.outcome) {
        is GameOutcome.Won -> SharedResultLine.Record(
            R.string.result_simon_all_rounds_perfect,
            target,
        )

        is GameOutcome.Lost -> SharedResultLine.Record(
            R.string.result_simon_rounds_of,
            rounds,
            target,
        )

        else -> SharedResultLine.Record(R.string.result_simon_rounds_completed, rounds)
    }
}
