//! Reaction Sprint: 5 rounds of "wait for green, then tap as fast as you can".
//!
//! Deadline-driven simulation (wave-5 spec §1, mechanism §C5.2): the only
//! events are the stimulus turning on at `go_at`, an optional go-timeout, and
//! the end of the result pause. `advance` jumps to the earliest of {next
//! input, next deadline, target}; inputs are applied before (punitive)
//! deadline processing at equal timestamps, exactly like `Stackfall`.
//! The one exception is the stimulus itself: a press timestamped exactly at
//! `go_at` is a 0 ms hit, not a false start, because green is already on.
//!
//! Integer microseconds only; the core never reads a clock.

use crate::rng::GameRng;
use crate::session::Difficulty;
use rand::RngExt;
use std::collections::VecDeque;

/// All difficulties play the same number of rounds; difficulty only changes
/// how long the wait can be and whether a slow tap times out.
pub const TOTAL_ROUNDS: u8 = 5;

const RESULT_PAUSE_MICROS: u64 = 1_000_000;
/// Points for a hit: `max(0, 600 - reaction_ms)`.
const SCORE_BASE_MS: u32 = 600;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ReactionPhase {
    /// Shown amber: "wait for green". A press now is a false start.
    Waiting,
    /// Green: the stimulus is on; a press now records a reaction time.
    Go,
    /// Neutral pause after a finished round (hit, false start, or timeout).
    Result,
    /// All rounds finished. Terminal, and always a win.
    Done,
}

/// Shorthand used by the wave-5 spec's state description.
pub type Phase = ReactionPhase;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ReactionInput {
    /// The one and only action (FFI `ArcadeAction::Press`), at a
    /// simulation-relative monotonic timestamp in microseconds.
    Press { micros: u64 },
}

impl ReactionInput {
    fn micros(self) -> u64 {
        let ReactionInput::Press { micros } = self;
        micros
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct Params {
    delay_min_ms: u64,
    delay_max_ms: u64,
    go_timeout_ms: Option<u64>,
}

impl Params {
    fn for_difficulty(difficulty: Difficulty) -> Self {
        match difficulty {
            Difficulty::Easy => {
                Params { delay_min_ms: 1200, delay_max_ms: 2800, go_timeout_ms: None }
            }
            Difficulty::Medium => {
                Params { delay_min_ms: 1000, delay_max_ms: 3500, go_timeout_ms: Some(3000) }
            }
            Difficulty::Hard => {
                Params { delay_min_ms: 800, delay_max_ms: 3000, go_timeout_ms: Some(2000) }
            }
        }
    }
}

/// One UI frame: everything the FFI `ArcadeView::ReactionSprint` builder
/// needs, plus score/flags/time. Field meanings mirror the spec table.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ReactionSprintSnapshot {
    pub phase: ReactionPhase,
    /// Current round, 1-based (stays at 5 once `Done`).
    pub round: u8,
    pub total_rounds: u8,
    /// Most recent hit; `None` before any hit and after a miss.
    pub last_reaction_ms: Option<u32>,
    pub best_reaction_ms: Option<u32>,
    /// False starts plus timeouts.
    pub false_starts: u8,
    /// Per finished round, `-1` = false start or timeout.
    pub results_ms: Vec<i32>,
    /// Mean of hits only (0 if none).
    pub average_ms: u32,
    pub score: u32,
    pub game_over: bool,
    pub won: bool,
    pub time_ms: u64,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ReactionSprint {
    phase: ReactionPhase,
    round: u8,
    /// Sim micros at which the current round's stimulus turns on.
    go_at: u64,
    /// Sim micros by which a `Go` press must land; `u64::MAX` = no timeout.
    go_deadline: u64,
    /// Sim micros at which the current `Result` pause ends.
    result_until: u64,
    results: Vec<i32>,
    last_reaction_ms: Option<u32>,
    best_reaction_ms: Option<u32>,
    false_starts: u8,
    score: u32,
    rng: GameRng,
    difficulty: Difficulty,
    params: Params,
    /// Simulated microseconds elapsed.
    time: u64,
    inputs: VecDeque<ReactionInput>,
}

impl ReactionSprint {
    /// Production tests' Medium game (wave-5 §C5).
    pub fn new(seed: u64) -> Self {
        Self::with_difficulty(seed, Difficulty::Medium)
    }

    /// Production constructor (alias of [`Self::with_difficulty`], §C4).
    pub fn new_with_difficulty(seed: u64, difficulty: Difficulty) -> Self {
        Self::with_difficulty(seed, difficulty)
    }

    pub fn with_difficulty(seed: u64, difficulty: Difficulty) -> Self {
        let mut s = Self {
            phase: ReactionPhase::Waiting,
            round: 1,
            go_at: 0,
            go_deadline: u64::MAX,
            result_until: u64::MAX,
            results: Vec::new(),
            last_reaction_ms: None,
            best_reaction_ms: None,
            false_starts: 0,
            score: 0,
            rng: crate::rng::seeded(seed),
            difficulty,
            params: Params::for_difficulty(difficulty),
            time: 0,
            inputs: VecDeque::new(),
        };
        s.start_waiting(0);
        s
    }

    fn draw_delay_micros(&mut self) -> u64 {
        let ms = self.rng.random_range(self.params.delay_min_ms..=self.params.delay_max_ms);
        ms.saturating_mul(1_000)
    }

    /// Begin a round's wait at sim time `at`, drawing a fresh delay.
    fn start_waiting(&mut self, at: u64) {
        self.phase = ReactionPhase::Waiting;
        self.go_at = at.saturating_add(self.draw_delay_micros());
        self.go_deadline = match self.params.go_timeout_ms {
            Some(timeout_ms) => self.go_at.saturating_add(timeout_ms.saturating_mul(1_000)),
            None => u64::MAX,
        };
    }

    fn next_deadline(&self) -> Option<u64> {
        match self.phase {
            ReactionPhase::Waiting => Some(self.go_at),
            ReactionPhase::Go => {
                if self.go_deadline == u64::MAX {
                    None
                } else {
                    Some(self.go_deadline)
                }
            }
            ReactionPhase::Result => Some(self.result_until),
            ReactionPhase::Done => None,
        }
    }

    /// Queue a press. Terminal games ignore input (§C5.5).
    pub fn input(&mut self, ev: ReactionInput) {
        if self.game_over() {
            return;
        }
        let at = ev.micros();
        let index = self.inputs.iter().position(|queued| queued.micros() > at);
        if let Some(index) = index {
            self.inputs.insert(index, ev);
        } else {
            self.inputs.push_back(ev);
        }
    }

    /// Advance the simulation by `dt_micros`, in deadline order so the result
    /// does not depend on how the caller chunks time.
    pub fn advance(&mut self, dt_micros: u64) {
        if self.game_over() {
            return;
        }
        let target = self.time.saturating_add(dt_micros);
        loop {
            let mut next = target;
            if let Some(ev) = self.inputs.front() {
                next = next.min(ev.micros().max(self.time));
            }
            if let Some(deadline) = self.next_deadline() {
                next = next.min(deadline.max(self.time));
            }
            if next > target {
                break;
            }
            self.time = next;

            // Inputs before deadline processing at equal timestamps: a press
            // exactly at the go-timeout still counts as a (slow) hit, and a
            // press exactly at the end of the result pause is still ignored.
            while self.inputs.front().is_some_and(|ev| ev.micros() <= self.time) {
                if let Some(ev) = self.inputs.pop_front() {
                    self.apply_input(ev);
                }
            }
            self.process_deadlines();

            if self.phase == ReactionPhase::Done {
                // Freeze at the transition instant (the round-5 result
                // deadline), not at `target`, so chunking cannot move the
                // final time — the same reason Stackfall returns early.
                return;
            }
            if self.time == target {
                break;
            }
        }
        self.time = target;
    }

    fn apply_input(&mut self, ev: ReactionInput) {
        let micros = ev.micros();
        match self.phase {
            ReactionPhase::Waiting => {
                if micros >= self.go_at {
                    // Green is already on at this instant: a 0 ms hit, not a
                    // false start. (advance() normally flips Waiting->Go at
                    // go_at first; this covers the equal-timestamp case.)
                    self.phase = ReactionPhase::Go;
                    self.apply_go_press(micros);
                } else {
                    self.finish_round(-1, None);
                }
            }
            ReactionPhase::Go => self.apply_go_press(micros),
            // Consumed, no penalty.
            ReactionPhase::Result | ReactionPhase::Done => {}
        }
    }

    fn apply_go_press(&mut self, micros: u64) {
        let reaction_micros = micros.saturating_sub(self.go_at);
        let reaction_ms = u32::try_from(reaction_micros / 1_000).unwrap_or(u32::MAX);
        let result = i32::try_from(reaction_ms).unwrap_or(i32::MAX);
        self.finish_round(result, Some(reaction_ms));
    }

    fn finish_round(&mut self, result_ms: i32, reaction_ms: Option<u32>) {
        self.results.push(result_ms);
        if result_ms < 0 {
            self.false_starts = self.false_starts.saturating_add(1);
        }
        if let Some(reaction) = reaction_ms {
            self.score = self.score.saturating_add(SCORE_BASE_MS.saturating_sub(reaction));
            self.best_reaction_ms = Some(match self.best_reaction_ms {
                Some(best) if best <= reaction => best,
                _ => reaction,
            });
        }
        self.last_reaction_ms = reaction_ms;
        self.phase = ReactionPhase::Result;
        self.result_until = self.time.saturating_add(RESULT_PAUSE_MICROS);
    }

    fn process_deadlines(&mut self) {
        loop {
            match self.phase {
                ReactionPhase::Waiting if self.time >= self.go_at => {
                    self.phase = ReactionPhase::Go;
                }
                ReactionPhase::Go
                    if self.go_deadline != u64::MAX && self.time >= self.go_deadline =>
                {
                    self.finish_round(-1, None);
                }
                ReactionPhase::Result if self.time >= self.result_until => {
                    if self.round >= TOTAL_ROUNDS {
                        self.phase = ReactionPhase::Done;
                    } else {
                        self.round = self.round.saturating_add(1);
                        let at = self.time;
                        self.start_waiting(at);
                    }
                }
                _ => break,
            }
        }
    }

    /// Current frame for the UI / FFI view builder.
    pub fn snapshot(&self) -> ReactionSprintSnapshot {
        ReactionSprintSnapshot {
            phase: self.phase,
            round: self.round,
            total_rounds: TOTAL_ROUNDS,
            last_reaction_ms: self.last_reaction_ms,
            best_reaction_ms: self.best_reaction_ms,
            false_starts: self.false_starts,
            results_ms: self.results.clone(),
            average_ms: self.average_ms(),
            score: self.score,
            game_over: self.game_over(),
            won: self.won(),
            time_ms: self.time / 1_000,
        }
    }

    pub fn phase(&self) -> ReactionPhase {
        self.phase
    }

    pub fn round(&self) -> u8 {
        self.round
    }

    pub fn total_rounds(&self) -> u8 {
        TOTAL_ROUNDS
    }

    pub fn difficulty(&self) -> Difficulty {
        self.difficulty
    }

    pub fn last_reaction_ms(&self) -> Option<u32> {
        self.last_reaction_ms
    }

    pub fn best_reaction_ms(&self) -> Option<u32> {
        self.best_reaction_ms
    }

    /// Headline metric for `offer_time` (§C3): best hit in ms, if any hit.
    pub fn best_time_ms(&self) -> Option<u64> {
        self.best_reaction_ms.map(u64::from)
    }

    pub fn false_starts(&self) -> u8 {
        self.false_starts
    }

    pub fn results_ms(&self) -> &[i32] {
        &self.results
    }

    /// Mean of hits only; 0 if there were no hits.
    pub fn average_ms(&self) -> u32 {
        let (sum, count) = self
            .results
            .iter()
            .filter(|&&r| r >= 0)
            .fold((0u64, 0u64), |(sum, count), &r| (sum + r as u64, count + 1));
        if count == 0 { 0 } else { ((sum / count).min(u32::MAX as u64)) as u32 }
    }

    /// Whether the game has ended (cheap alternative to snapshot()).
    /// `Done` is the only end state, reached by finishing all 5 rounds.
    pub fn game_over(&self) -> bool {
        self.phase == ReactionPhase::Done
    }

    /// Finishing all rounds is always a win; there is no losing end state.
    pub fn won(&self) -> bool {
        self.phase == ReactionPhase::Done
    }

    /// Current score (cheap alternative to snapshot()).
    pub fn score(&self) -> u32 {
        self.score
    }

    /// Time of the last advance call (for input timestamping).
    pub fn time_micros(&self) -> u64 {
        self.time
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Advance in `chunk`-sized slices, truncating the last slice so the sim
    /// lands exactly on `target` (the chunking-independence property).
    fn advance_to(s: &mut ReactionSprint, target: u64, chunk: u64) {
        while s.time < target {
            let step = chunk.min(target - s.time);
            s.advance(step);
        }
    }

    /// From `Waiting`: advance to green, press `reaction_micros` later.
    fn hit_round(s: &mut ReactionSprint, reaction_micros: u64) {
        assert_eq!(s.phase, ReactionPhase::Waiting);
        let go = s.go_at;
        s.advance(go - s.time);
        assert_eq!(s.phase, ReactionPhase::Go);
        let at = go + reaction_micros;
        s.input(ReactionInput::Press { micros: at });
        s.advance(at - s.time);
        assert_eq!(s.phase, ReactionPhase::Result);
    }

    #[test]
    fn deterministic_delays() {
        let mut a = ReactionSprint::new(42);
        let b = ReactionSprint::new(42);
        assert_eq!(a.go_at, b.go_at, "same seed draws the same first delay");
        assert!(a.go_at > 0);
        let delay = a.go_at;
        a.advance(delay - 1);
        assert_eq!(a.phase, ReactionPhase::Waiting, "not green 1us early");
        a.advance(1);
        assert_eq!(a.phase, ReactionPhase::Go, "green exactly at the deadline");
    }

    #[test]
    fn press_in_go_records_reaction() {
        let mut s = ReactionSprint::new(123);
        let go = s.go_at;
        s.advance(go);
        assert_eq!(s.phase, ReactionPhase::Go);
        s.input(ReactionInput::Press { micros: go + 250_000 });
        s.advance(250_000);
        assert_eq!(s.results, vec![250]);
        assert_eq!(s.score, 350, "600 - 250ms");
        assert_eq!(s.phase, ReactionPhase::Result);
        assert_eq!(s.last_reaction_ms, Some(250));
        assert_eq!(s.best_reaction_ms, Some(250));
    }

    #[test]
    fn press_exactly_at_go_is_zero_reaction() {
        let mut s = ReactionSprint::new(321);
        let go = s.go_at;
        s.input(ReactionInput::Press { micros: go });
        s.advance(go);
        assert_eq!(s.results, vec![0]);
        assert_eq!(s.score, 600);
        assert_eq!(s.phase, ReactionPhase::Result);
    }

    #[test]
    fn early_press_is_false_start() {
        let mut s = ReactionSprint::new(9);
        let go = s.go_at;
        s.input(ReactionInput::Press { micros: go - 1 });
        s.advance(go - 1);
        assert_eq!(s.results, vec![-1]);
        assert_eq!(s.score, 0);
        assert_eq!(s.last_reaction_ms, None);
        assert_eq!(s.false_starts, 1);
        assert_eq!(s.phase, ReactionPhase::Result);
        // Next round starts after the 1000ms result pause.
        s.advance(1_000_000);
        assert_eq!(s.phase, ReactionPhase::Waiting);
        assert_eq!(s.round, 2);
    }

    #[test]
    fn timeout_counts_as_miss_on_medium() {
        let mut s = ReactionSprint::new(5); // Medium: 3000ms go-timeout
        let deadline = s.go_deadline;
        assert_ne!(deadline, u64::MAX);
        s.advance(deadline - 1);
        assert_eq!(s.phase, ReactionPhase::Go);
        assert!(s.results.is_empty());
        s.advance(1);
        assert_eq!(s.results, vec![-1], "timeout pushes a miss with no press");
        assert_eq!(s.false_starts, 1);
        assert_eq!(s.last_reaction_ms, None);
        assert_eq!(s.phase, ReactionPhase::Result);
    }

    #[test]
    fn easy_has_no_go_timeout() {
        let mut s = ReactionSprint::with_difficulty(3, Difficulty::Easy);
        assert_eq!(s.go_deadline, u64::MAX);
        s.advance(s.go_at + 60_000_000);
        assert_eq!(s.phase, ReactionPhase::Go, "Easy waits indefinitely");
        assert!(s.results.is_empty());
    }

    #[test]
    fn completes_five_rounds_and_wins() {
        let mut s = ReactionSprint::new(77);
        for _ in 0..TOTAL_ROUNDS {
            hit_round(&mut s, 250_000);
            s.advance(1_000_000); // result pause -> next round, or Done
        }
        assert_eq!(s.phase, ReactionPhase::Done);
        assert!(s.won());
        assert!(s.game_over());
        assert_eq!(s.results.len(), 5);
        assert!(s.results.iter().all(|&r| r == 250));
        assert_eq!(s.score, 5 * 350);
        assert_eq!(s.round, TOTAL_ROUNDS);
        // Terminal freeze: further advance/input change nothing.
        let snap = s.snapshot();
        s.advance(10_000_000);
        s.input(ReactionInput::Press { micros: s.time + 1_000 });
        assert_eq!(s.snapshot(), snap);
    }

    #[test]
    fn chunking_independence() {
        fn run_chunked(chunk: u64) -> ReactionSprint {
            let mut s = ReactionSprint::new(7);
            for _ in 0..TOTAL_ROUNDS {
                while s.phase == ReactionPhase::Waiting {
                    let go = s.go_at;
                    advance_to(&mut s, go, chunk);
                }
                assert_eq!(s.phase, ReactionPhase::Go);
                let at = s.go_at + 250_000;
                s.input(ReactionInput::Press { micros: at });
                advance_to(&mut s, at, chunk);
                assert_eq!(s.phase, ReactionPhase::Result);
                let until = s.result_until;
                advance_to(&mut s, until, chunk);
            }
            s
        }
        let fine = run_chunked(1_000);
        let coarse = run_chunked(16_000);
        assert_eq!(fine.snapshot(), coarse.snapshot());
        assert!(fine.won());
    }

    #[test]
    fn best_and_average_ignore_misses() {
        let mut s = ReactionSprint::new(11);
        hit_round(&mut s, 250_000);
        s.advance(1_000_000);
        // Round 2: false start 1ms into the wait.
        let at = s.time + 1_000;
        s.input(ReactionInput::Press { micros: at });
        s.advance(1_000);
        assert_eq!(s.results, vec![250, -1]);
        assert_eq!(s.last_reaction_ms, None, "null after a miss");
        s.advance(1_000_000);
        // Round 3: faster hit.
        hit_round(&mut s, 150_000);
        assert_eq!(s.results, vec![250, -1, 150]);
        assert_eq!(s.best_reaction_ms, Some(150));
        assert_eq!(s.best_time_ms(), Some(150), "offer_time-ready");
        assert_eq!(s.average_ms(), 200, "mean of hits only");
        assert_eq!(s.false_starts, 1);
        assert_eq!(s.score, 350 + 450);
    }

    #[test]
    fn press_in_result_is_ignored() {
        let mut s = ReactionSprint::new(21);
        hit_round(&mut s, 250_000);
        let at = s.time + 100_000;
        s.input(ReactionInput::Press { micros: at });
        s.advance(100_000);
        assert_eq!(s.results, vec![250], "no extra result during Result");
        assert_eq!(s.score, 350);
        assert_eq!(s.phase, ReactionPhase::Result);
    }

    #[test]
    fn slow_hit_scores_zero_but_counts() {
        let mut s = ReactionSprint::with_difficulty(31, Difficulty::Easy);
        hit_round(&mut s, 600_000);
        assert_eq!(s.results, vec![600]);
        assert_eq!(s.score, 0, "600 - 600 saturates at 0");
        assert_eq!(s.best_reaction_ms, Some(600));
        assert_eq!(s.last_reaction_ms, Some(600));
    }

    #[test]
    fn press_exactly_at_go_timeout_counts_as_slow_hit() {
        // Inputs apply before deadline processing at equal timestamps, so a
        // press stamped exactly at the go-timeout is a hit, not a miss.
        let mut s = ReactionSprint::new(5); // Medium: 3000ms go-timeout
        let go = s.go_at;
        let deadline = s.go_deadline;
        s.advance(go);
        assert_eq!(s.phase, ReactionPhase::Go);
        s.input(ReactionInput::Press { micros: deadline });
        s.advance(deadline - s.time);
        assert_eq!(s.results, vec![3000], "press at the timeout instant still hits");
        assert_eq!(s.score, 0, "3000ms reaction saturates the score at 0");
        assert_eq!(s.phase, ReactionPhase::Result);
    }

    #[test]
    fn press_exactly_at_result_end_is_ignored_not_false_start() {
        // A press stamped at the result-pause end applies while still in
        // Result (ignored), then the next round starts clean.
        let mut s = ReactionSprint::new(21);
        hit_round(&mut s, 250_000);
        let until = s.result_until;
        s.input(ReactionInput::Press { micros: until });
        s.advance(until - s.time);
        assert_eq!(s.results, vec![250], "no extra result from the boundary press");
        assert_eq!(s.phase, ReactionPhase::Waiting);
        assert_eq!(s.round, 2);
    }

    #[test]
    fn difficulty_delay_ranges() {
        for (difficulty, min_ms, max_ms) in [
            (Difficulty::Easy, 1_200_000u64, 2_800_000u64),
            (Difficulty::Medium, 1_000_000, 3_500_000),
            (Difficulty::Hard, 800_000, 3_000_000),
        ] {
            for seed in 0..20u64 {
                let s = ReactionSprint::with_difficulty(seed, difficulty);
                assert!(
                    (min_ms..=max_ms).contains(&s.go_at),
                    "{difficulty:?} seed {seed}: first delay {}us outside {min_ms}..={max_ms}",
                    s.go_at
                );
            }
        }
    }
}
