//! Stacker: arcade timing game with a fixed-step loop (wave 5, spec §5).
//!
//! A block ping-pongs on the current layer in a 1000-permille field at a
//! fixed 120 Hz step. `Press` places it: the overlap with the layer below is
//! kept (overhang trimmed), a near-exact alignment snaps perfect (+25 bonus,
//! width regrows for the next layer), and a complete miss topples the tower.
//! All math is integer (`pos_e3` = permille × 1000); the core never reads a
//! clock — time advances only via `advance(dt_micros)` and the timestamps on
//! queued `StackerInput::Place` events, each applied at the top of the first
//! step whose `[start, end)` interval contains its timestamp, before that
//! step's physics (wave-5 spec §C5.2, fixed-step mechanism).

use crate::rng::GameRng;
use crate::session::Difficulty;
use std::collections::VecDeque;

/// One simulation step at 120 Hz, in microseconds.
pub const STEP_MICROS: u64 = 8_333;
const FIELD_WIDTH: i32 = 1_000;
const PERFECT_TOLERANCE: i32 = 8;
const PLACE_POINTS: u32 = 10;
const PERFECT_BONUS: u32 = 25;
const SPEED_PER_LAYER: u32 = 35;
const SPEED_CAP: u32 = 1_150;
const PERFECT_REGROWTH: u16 = 15;

/// Timestamped inputs queueable via [`Stacker::input`].
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum StackerInput {
    Place { micros: u64 },
}

impl StackerInput {
    fn micros(&self) -> u64 {
        match *self {
            StackerInput::Place { micros } => micros,
        }
    }
}

/// One placed block: left edge and width, in permille.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Layer {
    pub x: u16,
    pub w: u16,
}

/// One frame for the UI: placed layers bottom-up plus the moving block.
/// `last_result`: 0 none, 1 placed, 2 perfect, 3 toppled.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct StackerSnapshot {
    pub layers: Vec<Layer>,
    pub moving_x: u16,
    pub moving_w: u16,
    pub moving_dir: i8,
    pub next_layer: u8,
    pub target_layers: u8,
    pub perfect_streak: u8,
    pub last_result: u8,
    pub score: u32,
    pub game_over: bool,
    pub won: bool,
    pub time_ms: u64,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct Params {
    start_width: u16,
    base_speed: u32,
    target_layers: u8,
}

impl Params {
    fn for_difficulty(difficulty: Difficulty) -> Self {
        match difficulty {
            Difficulty::Easy => Params { start_width: 360, base_speed: 420, target_layers: 12 },
            Difficulty::Medium => Params { start_width: 320, base_speed: 600, target_layers: 15 },
            Difficulty::Hard => Params { start_width: 280, base_speed: 780, target_layers: 18 },
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Stacker {
    /// Placed blocks, bottom-up.
    layers: Vec<Layer>,
    /// Moving-block left edge in permille × 1000.
    pos_e3: i32,
    /// Travel direction: -1 or +1.
    dir: i8,
    /// Current speed in permille/s.
    speed: u32,
    /// Width of the block currently sliding on `next_layer`.
    current_width: u16,
    params: Params,
    score: u32,
    perfect_streak: u8,
    last_result: u8,
    /// Unused: motion is perfectly periodic and consumes no randomness.
    /// Kept seeded for session symmetry and future layouts (spec §5).
    rng: GameRng,
    /// Simulated microseconds consumed (whole steps plus the remainder tail).
    time: u64,
    /// Leftover microseconds not yet a whole step; always `time % STEP_MICROS`.
    remainder_micros: u64,
    inputs: VecDeque<StackerInput>,
    game_over: bool,
    won: bool,
}

impl Stacker {
    /// Medium difficulty (spec §C5 surface): width 320, speed 600, target 15.
    pub fn new(seed: u64) -> Self {
        Self::with_difficulty(seed, Difficulty::Medium)
    }

    pub fn with_difficulty(seed: u64, difficulty: Difficulty) -> Self {
        let params = Params::for_difficulty(difficulty);
        Self {
            layers: Vec::new(),
            pos_e3: 0,
            dir: 1,
            speed: params.base_speed,
            current_width: params.start_width,
            params,
            score: 0,
            perfect_streak: 0,
            last_result: 0,
            rng: crate::rng::seeded(seed),
            time: 0,
            remainder_micros: 0,
            inputs: VecDeque::new(),
            game_over: false,
            won: false,
        }
    }

    /// Alias for [`Stacker::with_difficulty`] (the §C4 production constructor).
    pub fn new_with_difficulty(seed: u64, difficulty: Difficulty) -> Self {
        Self::with_difficulty(seed, difficulty)
    }

    #[allow(dead_code)]
    fn rng(&self) -> &GameRng {
        &self.rng
    }

    /// Queue a placement at an absolute sim timestamp (sorted insert, as in
    /// `stackfall.rs`). No-op once the game is over.
    pub fn input(&mut self, ev: StackerInput) {
        if self.game_over {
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

    /// Advance by `dt_micros` in whole 120 Hz steps, carrying the remainder
    /// so chunking cannot change the outcome. At the top of each step, every
    /// queued input whose timestamp falls in that step's `[start, end)`
    /// interval is applied before the step's physics; an input timestamped
    /// exactly at the final boundary applies on the next step. Once the game
    /// ends mid-advance the clock freezes at that step's start.
    pub fn advance(&mut self, dt_micros: u64) {
        if self.game_over {
            return;
        }
        let total = self.remainder_micros.saturating_add(dt_micros);
        let steps = total / STEP_MICROS;
        self.remainder_micros = total % STEP_MICROS;
        for _ in 0..steps {
            let step_start = self.time - (self.time % STEP_MICROS);
            let step_end = step_start + STEP_MICROS;
            while self.inputs.front().is_some_and(|ev| ev.micros() < step_end) {
                if let Some(ev) = self.inputs.pop_front() {
                    match ev {
                        StackerInput::Place { .. } => self.place(),
                    }
                }
                if self.game_over {
                    self.time = step_start;
                    self.remainder_micros = 0;
                    return;
                }
            }
            self.step_physics();
            self.time = step_end;
        }
        self.time = self.time.saturating_add(self.remainder_micros);
    }

    fn step_physics(&mut self) {
        let max_pos_e3 = (FIELD_WIDTH - self.current_width as i32) * 1_000;
        // delta in e3 units: speed (permille/s) · STEP (µs) / 1e6 gives
        // permille travelled; ×1000 converts to e3, i.e. ÷1000 overall.
        let delta = (self.dir as i64 * self.speed as i64 * STEP_MICROS as i64 / 1_000) as i32;
        self.pos_e3 += delta;
        // Clamped bounce: at either edge, clamp and flip (overshoot is lost).
        if self.pos_e3 <= 0 {
            self.pos_e3 = 0;
            self.dir = 1;
        } else if self.pos_e3 >= max_pos_e3 {
            self.pos_e3 = max_pos_e3;
            self.dir = -1;
        }
    }

    /// Place the moving block at its current (rounded) position.
    fn place(&mut self) {
        // The layer below: the top placed block, or the full-width base.
        let below = self.layers.last().copied().unwrap_or(Layer { x: 0, w: FIELD_WIDTH as u16 });
        let x = (self.pos_e3.max(0) + 500) / 1_000;
        let w = self.current_width as i32;
        let (below_x, below_w) = (below.x as i32, below.w as i32);
        let left = x.max(below_x);
        let right = (x + w).min(below_x + below_w);
        let overlap = right - left;

        if overlap <= 0 {
            self.last_result = 3;
            self.game_over = true;
            self.won = false;
            return;
        }

        let (placed, points, next_width);
        if (x - below_x).abs() <= PERFECT_TOLERANCE {
            // Perfect snap: aligned to the layer below. On a real layer the
            // placed width is `below.w`; against the full-width base (layer
            // 1) `min` keeps the starting width instead of jumping to 1000.
            placed = Layer { x: below.x, w: below.w.min(self.current_width) };
            points = PLACE_POINTS + PERFECT_BONUS;
            self.perfect_streak = self.perfect_streak.saturating_add(1);
            self.last_result = 2;
            next_width = below.w.saturating_add(PERFECT_REGROWTH).min(self.params.start_width);
        } else {
            placed = Layer { x: left as u16, w: overlap as u16 };
            points = PLACE_POINTS;
            self.perfect_streak = 0;
            self.last_result = 1;
            next_width = overlap as u16;
        }

        self.score = self.score.saturating_add(points);
        self.layers.push(placed);
        self.speed = self
            .params
            .base_speed
            .saturating_add(SPEED_PER_LAYER * self.layers.len() as u32)
            .min(SPEED_CAP);

        if self.layers.len() >= self.params.target_layers as usize {
            self.won = true;
            self.game_over = true;
            return;
        }

        // Next layer always spawns at the left edge, travelling right.
        self.current_width = next_width;
        self.pos_e3 = 0;
        self.dir = 1;
    }

    /// Current frame for the UI.
    pub fn snapshot(&self) -> StackerSnapshot {
        StackerSnapshot {
            layers: self.layers.clone(),
            moving_x: ((self.pos_e3.max(0) + 500) / 1_000).min(FIELD_WIDTH) as u16,
            moving_w: self.current_width,
            moving_dir: self.dir,
            next_layer: (self.layers.len() + 1) as u8,
            target_layers: self.params.target_layers,
            perfect_streak: self.perfect_streak,
            last_result: self.last_result,
            score: self.score,
            game_over: self.game_over,
            won: self.won,
            time_ms: self.time / 1_000,
        }
    }

    /// Whether the run has ended (won or toppled).
    pub fn game_over(&self) -> bool {
        self.game_over
    }

    /// Whether the tower reached the target layer count.
    pub fn won(&self) -> bool {
        self.won
    }

    /// Current score.
    pub fn score(&self) -> u32 {
        self.score
    }

    /// Simulated microseconds consumed so far (for input timestamping).
    pub fn time_micros(&self) -> u64 {
        self.time
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Position the moving block at `x` permille and press now; the press
    /// timestamp is the current step boundary, so it applies before the
    /// next step's physics at exactly `x`.
    fn place_at(s: &mut Stacker, x: i32) {
        s.pos_e3 = x * 1_000;
        let at = s.time_micros();
        s.input(StackerInput::Place { micros: at });
        s.advance(STEP_MICROS);
    }

    #[test]
    fn difficulty_table_matches_spec() {
        let easy = Stacker::with_difficulty(1, Difficulty::Easy);
        assert_eq!(easy.snapshot().moving_w, 360);
        assert_eq!(easy.snapshot().target_layers, 12);
        assert_eq!(easy.speed, 420);

        let medium = Stacker::new(1);
        assert_eq!(medium.snapshot().moving_w, 320);
        assert_eq!(medium.snapshot().target_layers, 15);
        assert_eq!(medium.speed, 600);
        assert_eq!(medium, Stacker::with_difficulty(1, Difficulty::Medium));

        let hard = Stacker::with_difficulty(1, Difficulty::Hard);
        assert_eq!(hard.snapshot().moving_w, 280);
        assert_eq!(hard.snapshot().target_layers, 18);
        assert_eq!(hard.speed, 780);
    }

    #[test]
    fn block_bounces_at_edges() {
        let mut s = Stacker::new(1);
        let max_pos_e3 = (1_000 - 320) * 1_000;
        let mut saw_right_edge = false;
        let mut saw_left_edge_after = false;
        // 1200 steps = 10 s at 120 Hz.
        for _ in 0..1_200 {
            s.advance(STEP_MICROS);
            assert!((0..=max_pos_e3).contains(&s.pos_e3), "pos {} out of range", s.pos_e3);
            if s.pos_e3 == max_pos_e3 {
                assert_eq!(s.dir, -1, "must flip at the right edge");
                saw_right_edge = true;
            }
            if saw_right_edge && s.pos_e3 == 0 {
                assert_eq!(s.dir, 1, "must flip at the left edge");
                saw_left_edge_after = true;
                break;
            }
        }
        assert!(saw_right_edge, "block never reached the right edge");
        assert!(saw_left_edge_after, "block never bounced back to the left edge");
    }

    #[test]
    fn place_full_overlap_keeps_width() {
        let mut s = Stacker::new(1);
        place_at(&mut s, 0);
        assert_eq!(s.layers, vec![Layer { x: 0, w: 320 }]);
        assert_eq!(s.score, 35, "offset 0 is perfect: 10 + 25");
        assert_eq!(s.snapshot().moving_w, 320, "width unchanged");
        assert_eq!(s.last_result, 2);

        // Same against a real layer below, not just the base.
        place_at(&mut s, 0);
        assert_eq!(s.layers.len(), 2);
        assert_eq!(s.layers[1], Layer { x: 0, w: 320 });
        assert_eq!(s.score, 70);
    }

    #[test]
    fn trim_right_overhang() {
        let mut s = Stacker::new(1);
        place_at(&mut s, 300); // layer 1: (300, 320)
        // x = below.x + below.w - 100 -> overlap 100.
        place_at(&mut s, 300 + 320 - 100);
        assert_eq!(s.layers[1], Layer { x: 520, w: 100 });
        assert_eq!(s.snapshot().moving_w, 100, "next width equals the trimmed overlap");
        assert_eq!(s.score, 20);
        assert_eq!(s.last_result, 1);
    }

    #[test]
    fn trim_left_overhang() {
        let mut s = Stacker::new(1);
        place_at(&mut s, 300); // layer 1: (300, 320)
        // Mirrored: block [80, 400) against below [300, 620) -> overlap 100.
        place_at(&mut s, 80);
        assert_eq!(s.layers[1], Layer { x: 300, w: 100 });
        assert_eq!(s.snapshot().moving_w, 100);
        assert_eq!(s.score, 20);
    }

    #[test]
    fn complete_miss_topples_and_loses() {
        let mut s = Stacker::new(1);
        place_at(&mut s, 300); // (300, 320)
        // Block [680, 1000) sits entirely beside the layer below.
        place_at(&mut s, 680);
        assert!(s.game_over());
        assert!(!s.won());
        assert_eq!(s.last_result, 3);
        assert_eq!(s.layers.len(), 1, "the toppling block is not placed");
        assert_eq!(s.score, 10, "no points for a topple");
    }

    #[test]
    fn perfect_snaps_regrows_and_bonuses() {
        let mut s = Stacker::new(1);
        place_at(&mut s, 300); // (300, 320), score 10
        place_at(&mut s, 520); // trimmed to (520, 100), score 20, width 100
        // Offset 5 permille is perfect: snap to below.x, +35, streak 1,
        // next width min(100 + 15, 320) = 115.
        place_at(&mut s, 525);
        assert_eq!(s.layers[2], Layer { x: 520, w: 100 });
        assert_eq!(s.score, 55);
        assert_eq!(s.perfect_streak, 1);
        assert_eq!(s.last_result, 2);
        assert_eq!(s.snapshot().moving_w, 115, "perfect regrowth is +15 toward start width");

        // A second, imperfect placement resets the streak.
        place_at(&mut s, 570); // overlap 50 against (520, 100)
        assert_eq!(s.layers[3], Layer { x: 570, w: 50 });
        assert_eq!(s.perfect_streak, 0);
        assert_eq!(s.last_result, 1);
        assert_eq!(s.score, 65);
    }

    #[test]
    fn speed_increases_per_layer() {
        let mut s = Stacker::new(1);
        place_at(&mut s, 0);
        place_at(&mut s, 0);
        place_at(&mut s, 0);
        assert_eq!(s.layers.len(), 3);
        assert_eq!(s.speed, 600 + 105);
    }

    #[test]
    fn reaches_target_layer_wins() {
        let mut s = Stacker::new(1); // Medium: target 15
        for _ in 0..14 {
            place_at(&mut s, 0);
        }
        assert!(!s.game_over(), "14 of 15 layers must still be playing");
        place_at(&mut s, 0);
        assert!(s.won());
        assert!(s.game_over());
        assert_eq!(s.layers.len(), 15);
        assert_eq!(s.score, 15 * 35);
    }

    #[test]
    fn terminal_state_freezes_sim() {
        let mut s = Stacker::new(1);
        place_at(&mut s, 300);
        place_at(&mut s, 680); // topples
        let frozen = s.snapshot();
        s.advance(1_000_000);
        s.input(StackerInput::Place { micros: s.time_micros() });
        s.advance(STEP_MICROS);
        assert_eq!(s.snapshot(), frozen);
    }

    #[test]
    fn chunking_independence() {
        fn scripted(sliced: bool) -> Stacker {
            let mut s = Stacker::new(7);
            for micros in [100_000u64, 300_000, 600_000] {
                s.input(StackerInput::Place { micros });
            }
            if sliced {
                let mut elapsed = 0u64;
                while elapsed < 2_000_000 {
                    let dt = 16_000u64.min(2_000_000 - elapsed);
                    s.advance(dt);
                    elapsed += dt;
                }
            } else {
                s.advance(2_000_000);
            }
            s
        }

        let single = scripted(false);
        let sliced = scripted(true);
        assert!(!single.layers.is_empty(), "the scripted run must place at least one layer");
        assert_eq!(single.snapshot(), sliced.snapshot());
        assert_eq!(single.time_micros(), sliced.time_micros());
    }
}
