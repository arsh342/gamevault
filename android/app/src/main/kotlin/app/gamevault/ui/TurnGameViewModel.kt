package app.gamevault.ui

import app.gamevault.core.GameSnapshot
import app.gamevault.feedback.FeedbackEvent
import app.gamevault.ui.components.ResultLine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * The presentation contract every turn-based game screen renders against.
 *
 * Two implementations exist per game: the local VM (wrapping the FFI
 * `GameSession`) and the online VM (wrapping the multiplayer client). Both
 * publish the same [GameSnapshot] shape, so the offline screens — boards,
 * plaques, docks, result sheets — are reused verbatim online; only the
 * data source differs. Screens must not depend on anything beyond this.
 *
 * [play] takes the wire/FFI move code for every game (cell, column, line,
 * checkers index, chess/ludo packed code). [roll] is Ludo-only.
 */
interface TurnGameViewModel {
    val setup: GameSetup
    val snapshot: StateFlow<GameSnapshot>

    /** Wins per seat since this screen opened (dots: boxes this game). */
    val scores: StateFlow<List<Int>>

    /** Stat line for the result card, or null while playing. */
    val resultLine: StateFlow<ResultLine?>

    val feedback: Flow<FeedbackEvent>

    fun play(code: Int)

    /** No-op default (undo is local-only); dock disables via canUndo. */
    fun undo() {}

    /** Fresh game with the same setup. */
    fun restart()

    /** Ludo only: roll the dice. Default no-op for other games. */
    fun roll() {}
}

/**
 * One action applied to a Rust `GameSession`, in order. [Play.seat] is the
 * seat that made the move (human or AI), so replay can tell `session.play()`
 * moves from AI replies. [Roll] is a Ludo dice roll (no move code). [Undo]
 * is a `session.undo()` call, recorded as an op in its own right (never
 * popped): Rust undo does not rewind the AI/chance RNG streams, so the
 * undone ops' RNG draws must be re-executed on replay for later AI/chance
 * choices to match the no-death timeline exactly.
 */
sealed interface TurnGameOp {
    data class Play(val code: UInt, val seat: Int) : TurnGameOp

    /** A Ludo `rollLudo()` call; replaying it re-derives the same die. */
    object Roll : TurnGameOp

    /** A `session.undo()` call; replaying it re-executes the undo. */
    object Undo : TurnGameOp
}

/**
 * Process-death recording half for turn games (pure logic; see the audit
 * report for the full design and the per-VM adoption steps).
 *
 * Why this exists as a standalone tracker instead of living in a base class:
 * there is no shared base ViewModel — `TurnGameViewModel` is an interface and
 * each of the ~64 game VMs constructs its own `GameSession` with a fresh
 * `Random.nextLong()` seed and calls `session.play/playAi/undo/restart`
 * directly. A hook therefore has to be adopted per VM (3 small changes each):
 *
 * 1. The VM's `factory` passes `createSavedStateHandle()` in and the VM takes
 *    the seed from it instead of `Random.nextLong()`:
 *    `val seed = handle["seed"] ?: Random.nextLong().toULong().also { handle["seed"] = it.toString() }`,
 *    then `GameSession(setup.kind, setup.seats(), seed, app.store)`.
 * 2. After every successful `session.play/playAi/rollLudo` publish, record the
 *    applied op: human/AI moves via `history.recordPlay(next.lastMove ?: code, seat)`,
 *    Ludo rolls via `history.recordRoll()`, then `history.saveTo(handle)`.
 * 3. `undo()` calls `history.recordUndo()` after a successful
 *    `session.undo()` — recorded as an exact [TurnGameOp.Undo] op, NEVER
 *    popped. (The old delta-popping `onUndo(prev, next)` removed the undone
 *    Play ops; the board still rebuilt exactly, but undone `playAi`/chance
 *    calls had consumed the AI/chance RNG streams that Rust undo does not
 *    rewind — replaying only the survivors never re-drew them, so later
 *    AI/chance choices could diverge from the no-death timeline. Recording
 *    the undo is exact.) `onUndo(prev, next)` is kept as a legacy shim that
 *    now just delegates to [recordUndo] (delta params ignored), so older
 *    call sites stay correct; new code should call [recordUndo].
 *    `restart()` must create a *new* session with a fresh seed (not call
 *    `session.restart()`, whose post-restart seed is not observable) and call
 *    `history.onRestart(newSeed)`, which clears the stream — so the
 *    recorded stream is always exactly the current segment.
 *
 * Replay on recreation: build a fresh session with the saved seed, re-apply
 * the recorded ops in order: `Play` via the VM's adopted replay pattern
 * (`session.play(code)` for human seats; AI seats via sequential
 * `session.playAi()` + assert `snapshot.lastMove == code`, since the same
 * seed makes AI choices repeatable per the constructor doc), `Roll` via
 * `session.rollLudo()`, and `Undo` via `session.undo()`. Then resume normal
 * play (including scheduling the AI if it is to move).
 *
 * Encoding: parallel lists with `kinds` 0 = Play, 1 = Roll, 2 = Undo (the
 * kind discriminates, so a Play code's Int bits can be anything, including
 * negative). Handles encoding only kinds 0/1 still decode identically (old
 * behaviour: 0/other -> Play, 1 -> Roll); kind 2 never collides because
 * pre-Undo code could not record it, and handles do not persist across app
 * versions, so no cross-version decode is needed beyond that tolerance.
 *
 * The history is bounded: past [MAX_ACTIONS] ops ([Undo]s count too) it
 * becomes unrestorable rather than truncated, because a truncated prefix
 * cannot replay to the current position. Unrestorable histories encode as
 * empty.
 */
class TurnGameHistory(
    var seed: ULong = 0uL,
    restored: List<TurnGameOp> = emptyList(),
) {
    private val ops = restored.toMutableList()
    private var overflowed = restored.size > MAX_ACTIONS

    /** True while the recorded ops still replay to the current position. */
    val isRestorable: Boolean get() = !overflowed && ops.size <= MAX_ACTIONS

    val actions: List<TurnGameOp> get() = ops.toList()

    fun recordPlay(code: UInt, seat: Int) = record(TurnGameOp.Play(code, seat))

    fun recordRoll() = record(TurnGameOp.Roll)

    /**
     * Records a successful `session.undo()` as an op. Play ops are kept:
     * replaying the full stream re-executes the undo (and the RNG draws of
     * the ops it took back), which is what makes restore exact.
     */
    fun recordUndo() = record(TurnGameOp.Undo)

    private fun record(op: TurnGameOp) {
        if (overflowed) return
        ops += op
        if (ops.size > MAX_ACTIONS) {
            overflowed = true
            ops.clear()
        }
    }

    /**
     * Legacy shim, kept so older call sites keep compiling with exact
     * semantics: records a [TurnGameOp.Undo] op and ignores both move-count
     * params (the old delta-popping behaviour is gone — see [recordUndo]).
     */
    fun onUndo(previousMoveCount: UInt, nextMoveCount: UInt) {
        recordUndo()
    }

    /** A restarted game is a new session with [newSeed] and no applied ops. */
    fun onRestart(newSeed: ULong) {
        seed = newSeed
        ops.clear()
        overflowed = false
    }

    /**
     * Bundle-safe encoding for `SavedStateHandle`: move codes as [Int] bits
     * (`UInt.toInt()`/`toUInt()` round-trips), op kinds (0 = play, 1 = roll,
     * 2 = undo; code/seat slots are 0 placeholders for roll/undo) and seats
     * as parallel [Int] lists, the seed as its decimal string ([ULong]
     * itself is not Bundle-safe). Empty when unrestorable.
     */
    fun encode(): Encoded {
        if (!isRestorable) return Encoded(seed.toString(), ArrayList(), ArrayList(), ArrayList())
        val codes = ArrayList<Int>(ops.size)
        val kinds = ArrayList<Int>(ops.size)
        val seats = ArrayList<Int>(ops.size)
        for (op in ops) {
            when (op) {
                is TurnGameOp.Play -> {
                    codes += op.code.toInt()
                    kinds += 0
                    seats += op.seat
                }

                TurnGameOp.Roll -> {
                    codes += 0
                    kinds += 1
                    seats += 0
                }

                TurnGameOp.Undo -> {
                    codes += 0
                    kinds += 2
                    seats += 0
                }
            }
        }
        return Encoded(seed.toString(), codes, kinds, seats)
    }

    /** Persist into [handle]; call after every recorded op so a background kill keeps the latest state. */
    fun saveTo(handle: androidx.lifecycle.SavedStateHandle) {
        val e = encode()
        handle[KEY_SEED] = e.seed
        handle[KEY_CODES] = e.codes
        handle[KEY_KINDS] = e.kinds
        handle[KEY_SEATS] = e.seats
    }

    data class Encoded(
        val seed: String,
        val codes: ArrayList<Int>,
        val kinds: ArrayList<Int>,
        val seats: ArrayList<Int>,
    )

    companion object {
        const val MAX_ACTIONS = 2000

        const val KEY_SEED = "turn_history_seed"
        const val KEY_CODES = "turn_history_codes"
        const val KEY_KINDS = "turn_history_kinds"
        const val KEY_SEATS = "turn_history_seats"

        fun decode(encoded: Encoded): TurnGameHistory {
            val seed = encoded.seed.toULongOrNull() ?: 0uL
            if (encoded.codes.size != encoded.kinds.size || encoded.codes.size != encoded.seats.size) {
                return TurnGameHistory(seed)
            }
            val ops = encoded.codes.indices.map { i ->
                when (encoded.kinds[i]) {
                    1 -> TurnGameOp.Roll

                    2 -> TurnGameOp.Undo

                    // 0 and any legacy/unknown kind: Play (pre-Undo handles
                    // only ever wrote 0/1, so they decode exactly as before).
                    else -> TurnGameOp.Play(encoded.codes[i].toUInt(), encoded.seats[i])
                }
            }
            return TurnGameHistory(seed, ops)
        }

        /** Rebuilds from a handle written by [saveTo]; a fresh (empty) history when nothing was saved. */
        fun restoreFrom(handle: androidx.lifecycle.SavedStateHandle): TurnGameHistory {
            fun ints(key: String): ArrayList<Int> = (handle.get<ArrayList<Int>>(key) ?: handle.get<List<Int>>(key))?.let { ArrayList(it) } ?: ArrayList()
            return decode(
                Encoded(
                    seed = handle.get<String>(KEY_SEED) ?: "0",
                    codes = ints(KEY_CODES),
                    kinds = ints(KEY_KINDS),
                    seats = ints(KEY_SEATS),
                ),
            )
        }
    }
}
