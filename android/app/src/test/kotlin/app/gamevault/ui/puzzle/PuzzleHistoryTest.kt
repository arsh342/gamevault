package app.gamevault.ui.puzzle

import app.gamevault.core.PuzzleAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PuzzleHistoryTest {
    @Test
    fun actionCodecRoundTripsEveryVariant() {
        val actions =
            listOf<PuzzleAction>(
                PuzzleAction.SudokuEnter(1u, 2u, 3u),
                PuzzleAction.SudokuToggleNote(4u, 5u, 6u),
                PuzzleAction.SudokuClear(7u, 8u),
                PuzzleAction.SudokuHint(0u, 8u),
                PuzzleAction.SudokuHintAnywhere,
                PuzzleAction.MineReveal(9u, 10u),
                PuzzleAction.MineChord(11u, 12u),
                PuzzleAction.MineToggleMark(13u, 14u),
                PuzzleAction.MemoryFlip(42u),
                PuzzleAction.WordSelect(1u, 2u, 3u, 4u),
                PuzzleAction.CrosswordSet(300u, 65u),
                PuzzleAction.CrosswordHintAt(65535u),
                PuzzleAction.CrosswordHintAnywhere,
                PuzzleAction.CrosswordReveal,
            )
        for (action in actions) {
            val codes = puzzleActionToCodes(action)
            assertEquals(action.toString(), action, puzzleActionFromCodes(codes[0], codes[1], codes[2], codes[3], codes[4]))
        }
    }

    @Test
    fun actionCodecRejectsUnknownVariantAndOutOfRangeArgs() {
        assertEquals(null, puzzleActionFromCodes(99, 0, 0, 0, 0))
        assertEquals(null, puzzleActionFromCodes(1, 256, 0, 1, 0))
        assertEquals(null, puzzleActionFromCodes(11, 65536, 65, 0, 0))
    }

    @Test
    fun recordedOpsCarryRelativeStampsFromTheSegmentBase() {
        val history = PuzzleGameHistory(7uL)
        history.recordStart(1_000uL)
        history.recordAct(PuzzleAction.MemoryFlip(3u), 2_500uL)
        history.recordPause(4_000uL, PuzzleGameHistory.ORIGIN_MANUAL)
        history.recordResume(9_000uL)
        history.recordResolveMismatch(9_800uL)

        assertEquals(
            listOf<PuzzleOp>(
                PuzzleOp.Start(0L),
                PuzzleOp.Act(PuzzleAction.MemoryFlip(3u), 1_500L),
                PuzzleOp.Pause(3_000L),
                PuzzleOp.Resume(8_000L),
                PuzzleOp.ResolveMismatch(8_800L),
            ),
            history.actions,
        )
        assertEquals(PuzzleGameHistory.ORIGIN_NONE, history.pausedOrigin)
    }

    @Test
    fun encodeDecodeRoundTripsSeedOpsOriginAndElapsed() {
        val history = PuzzleGameHistory(123456789uL)
        history.recordStart(500uL)
        history.recordAct(PuzzleAction.CrosswordSet(300u, 65u), 700uL)
        history.recordPause(900uL, PuzzleGameHistory.ORIGIN_AUTO)
        history.elapsedMsAtSave = 400L

        val decoded = PuzzleGameHistory.decode(history.encode())
        assertEquals(123456789uL, decoded.seed)
        assertEquals(history.actions, decoded.actions)
        assertEquals(PuzzleGameHistory.ORIGIN_AUTO, decoded.pausedOrigin)
        assertEquals(400L, decoded.elapsedMsAtSave)
        assertTrue(decoded.isRestorable)
    }

    @Test
    fun mismatchedParallelListsDecodeToSeedOnlyHistory() {
        val malformed =
            PuzzleGameHistory.Encoded(
                seed = "42",
                kinds = arrayListOf(0, 1),
                codes = arrayListOf(0),
                arg1 = arrayListOf(),
                arg2 = arrayListOf(),
                arg3 = arrayListOf(),
                arg4 = arrayListOf(),
                relMs = arrayListOf(),
                pausedOrigin = PuzzleGameHistory.ORIGIN_MANUAL,
                elapsedMs = 0L,
            )
        val decoded = PuzzleGameHistory.decode(malformed)
        assertEquals(42uL, decoded.seed)
        assertEquals(emptyList<PuzzleOp>(), decoded.actions)
    }

    @Test
    fun historyBeyondTheCapEncodesEmptyButKeepsTheSeed() {
        val history = PuzzleGameHistory(9uL)
        history.recordStart(0uL)
        repeat(PuzzleGameHistory.MAX_ACTIONS) { history.recordAct(PuzzleAction.SudokuHintAnywhere, 1uL) }

        assertFalse(history.isRestorable)
        val encoded = history.encode()
        assertEquals("9", encoded.seed)
        assertTrue(encoded.kinds.isEmpty())
    }

    @Test
    fun restartClearsTheLogToTheNewSeedAtTheNewBase() {
        val history = PuzzleGameHistory(1uL)
        history.recordStart(100uL)
        history.recordAct(PuzzleAction.MineReveal(0u, 0u), 200uL)

        history.onRestart(2uL, 10_000uL)
        history.recordStart(10_000uL)
        history.recordAct(PuzzleAction.MineReveal(1u, 1u), 10_250uL)

        assertEquals(2uL, history.seed)
        assertEquals(
            listOf<PuzzleOp>(PuzzleOp.Start(0L), PuzzleOp.Act(PuzzleAction.MineReveal(1u, 1u), 250L)),
            history.actions,
        )
    }

    @Test
    fun recordAutoResumeAppendsResumeOnlyFromAutoOrigin() {
        val history = PuzzleGameHistory(5uL)
        history.recordStart(100_000uL)
        // No pause yet: an auto-resume is a no-op and records nothing.
        assertFalse(history.recordAutoResume(101_000uL))
        assertEquals(listOf<PuzzleOp>(PuzzleOp.Start(0L)), history.actions)

        history.recordPause(110_000uL, PuzzleGameHistory.ORIGIN_AUTO)
        assertTrue(history.recordAutoResume(115_000uL))
        assertEquals(
            listOf<PuzzleOp>(PuzzleOp.Start(0L), PuzzleOp.Pause(10_000L), PuzzleOp.Resume(15_000L)),
            history.actions,
        )
        assertEquals(PuzzleGameHistory.ORIGIN_NONE, history.pausedOrigin)
        // Already resumed: a second auto-resume records nothing.
        assertFalse(history.recordAutoResume(116_000uL))
        assertEquals(3, history.actions.size)
    }

    @Test
    fun recordAutoResumeRefusesManualPause() {
        val history = PuzzleGameHistory(5uL)
        history.recordStart(100_000uL)
        history.recordPause(110_000uL, PuzzleGameHistory.ORIGIN_MANUAL)
        assertFalse(history.recordAutoResume(120_000uL))
        assertEquals(PuzzleGameHistory.ORIGIN_MANUAL, history.pausedOrigin)
        assertEquals(
            listOf<PuzzleOp>(PuzzleOp.Start(0L), PuzzleOp.Pause(10_000L)),
            history.actions,
        )
    }

    @Test
    fun pausedRestoreAfterRestoreAutoResumeFreezesAtTheManualPause() {
        // Death 1: backgrounded (AUTO pause) at elapsed 36s, then killed.
        val history = PuzzleGameHistory(11uL)
        history.recordStart(900_000uL)
        history.recordAct(PuzzleAction.MemoryFlip(1u), 910_000uL)
        history.recordPause(936_000uL, PuzzleGameHistory.ORIGIN_AUTO)

        // Restore 1 at live 1_000_000: replay freezes at 36s, then the
        // restore-time auto-resume restarts the timer and must be recorded.
        val base1 = puzzleReplayBaseMs(1_000_000uL, history.actions.last().atRelMs)
        val afterFirstReplay = replay(history.actions, 1_000_000L)
        assertTrue(afterFirstReplay.paused)
        assertEquals(36_000L, afterFirstReplay.elapsedMs(1_000_000L))
        history.rebase(base1.toLong())
        assertTrue(history.recordAutoResume(1_000_500uL))

        // Play on to a manual pause at elapsed 43s, then Home + kill.
        history.recordAct(PuzzleAction.MemoryFlip(2u), 1_007_000uL)
        history.recordPause(1_007_500uL, PuzzleGameHistory.ORIGIN_MANUAL)
        val decoded = PuzzleGameHistory.decode(history.encode())

        // Death 2 restore: frozen at the manual pause (43s), still paused —
        // not regressed to the first death's 36s freeze.
        val afterSecondReplay = replay(decoded.actions, 2_000_000L)
        assertTrue(afterSecondReplay.paused)
        assertEquals(43_000L, afterSecondReplay.elapsedMs(2_000_000L))
    }

    @Test
    fun missingRestoreResumeReplaysToTheFirstPauseFreeze() {
        // The pre-fix log shape: no Resume between the AUTO pause and the
        // later manual Pause, so the idempotent Rust pause keeps the bank
        // from the first pause (36s) — the device regression reproduced.
        val ops =
            listOf<PuzzleOp>(
                PuzzleOp.Start(0L),
                PuzzleOp.Act(PuzzleAction.MemoryFlip(1u), 10_000L),
                PuzzleOp.Pause(36_000L),
                PuzzleOp.Pause(43_500L),
            )
        val timer = replay(ops, 2_000_000L)
        assertTrue(timer.paused)
        assertEquals(36_000L, timer.elapsedMs(2_000_000L))
    }

    @Test
    fun opsAfterRestoreContinueOneTimelineThroughASecondDeath() {
        val history = PuzzleGameHistory(13uL)
        history.recordStart(900_000uL)
        history.recordAct(PuzzleAction.MemoryFlip(1u), 905_000uL)
        history.recordPause(920_000uL, PuzzleGameHistory.ORIGIN_AUTO) // elapsed 20s at death 1

        val base1 = puzzleReplayBaseMs(1_000_000uL, history.actions.last().atRelMs)
        history.rebase(base1.toLong())
        assertTrue(history.recordAutoResume(1_000_400uL))
        history.recordAct(PuzzleAction.MemoryFlip(2u), 1_009_000uL)
        history.recordAct(PuzzleAction.MemoryFlip(3u), 1_009_500uL)

        // Stamps stay monotonic across the rebase into the synthetic timeline.
        val stamps = history.actions.map { it.atRelMs }
        assertEquals(stamps.sorted(), stamps)

        val decoded = PuzzleGameHistory.decode(history.encode())
        // Death 2 while PLAYING: replay applies every act (none refused as
        // paused, so no fresh-board fallback) and elapsed at the last op is
        // continuous: 20_000 banked + 9_100 running since the restore resume.
        val timer = replay(decoded.actions, 5_000_000L)
        assertFalse(timer.paused)
        assertEquals(29_100L, timer.elapsedMs(5_000_000L))
    }

    @Test
    fun replayBaseAlignsTheLastOpWithRestoreNow() {
        // Last op at rel 30_000, restore at 1_000_000: base 970_000 puts the
        // last synthetic stamp exactly on restoreNow and the start 30s back.
        assertEquals(970_000uL, puzzleReplayBaseMs(1_000_000uL, 30_000L))
        // No recorded span: replay starts now.
        assertEquals(5_000uL, puzzleReplayBaseMs(5_000uL, 0L))
        // Clock smaller than the recorded span (synthetic test clocks): saturate.
        assertEquals(0uL, puzzleReplayBaseMs(100uL, 30_000L))
    }

    /**
     * Mirrors Rust `PuzzleTimer` (`crates/game_core/src/puzzle.rs`): pause
     * banks the running stretch and is idempotent, resume restarts the
     * stretch and is idempotent, and `act` while paused is refused. Replaying
     * a recorded op list on this fake reproduces the elapsed a real
     * `PuzzleSession` snapshot would report.
     */
    private class FakeTimer {
        private var bankedMs = 0L
        private var runningSinceMs: Long? = null
        private var started = false

        var paused = false
            private set

        fun start(nowMs: Long) {
            if (started) return
            started = true
            if (!paused) runningSinceMs = nowMs
        }

        fun pause(nowMs: Long) {
            if (paused) return
            runningSinceMs?.let { bankedMs += (nowMs - it).coerceAtLeast(0L) }
            runningSinceMs = null
            paused = true
        }

        fun resume(nowMs: Long) {
            if (!paused) return
            paused = false
            if (started) runningSinceMs = nowMs
        }

        /** Mirrors the act-while-paused refusal; successful acts only stamp time. */
        fun act(nowMs: Long) {
            check(!paused) { "act while paused at $nowMs" }
        }

        fun elapsedMs(nowMs: Long): Long = bankedMs + (runningSinceMs?.let { (nowMs - it).coerceAtLeast(0L) } ?: 0L)
    }

    /** Replays [ops] at synthetic stamps aligned so the last op lands on [restoreNowMs]. */
    private fun replay(ops: List<PuzzleOp>, restoreNowMs: Long): FakeTimer {
        val base = puzzleReplayBaseMs(restoreNowMs.toULong(), ops.last().atRelMs).toLong()
        val timer = FakeTimer()
        for (op in ops) {
            val now = base + op.atRelMs
            when (op) {
                is PuzzleOp.Start -> timer.start(now)
                is PuzzleOp.Act -> timer.act(now)
                is PuzzleOp.Pause -> timer.pause(now)
                is PuzzleOp.Resume -> timer.resume(now)
                is PuzzleOp.ResolveMismatch -> timer.act(now)
            }
        }
        return timer
    }
}
