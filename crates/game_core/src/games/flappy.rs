//! Flappy: one-button arcade bird through scrolling pipe gaps.
//! Wave 5 spec §6 (`tasks/wave5-arcade-specs.md`).
//!
//! Fixed-step simulation at 120 Hz with a carried remainder (spec §C5.2):
//! `advance(dt)` runs whole `STEP_MICROS` steps regardless of how the caller
//! chunks time, so sliced and single advances end in identical states.
//! Timestamped inputs are applied at the top of the first step whose
//! interval ends at or after their timestamp, before that step's physics.
//!
//! Units: the logical field is 1000x1000 permille. Positions are stored in
//! milli-permille (`*_e3`, x1000) and velocity in milli-permille/s so the
//! per-step integration keeps sub-permille precision in integer math only.
//! `snapshot()` converts back to whole permille / permille-per-second.
//! No floating point anywhere in the sim (spec §C5.3).

use crate::rng::GameRng;
use crate::session::Difficulty;
use rand::RngExt;
use std::collections::VecDeque;

/// 120 Hz fixed step (~8333 us).
pub const STEP_MICROS: u64 = 8_333;
/// Logical field edge, permille.
pub const FIELD: i32 = 1000;
/// Bird centre x, permille (fixed).
pub const BIRD_X: i32 = 260;
/// Bird radius, permille.
pub const BIRD_RADIUS: i32 = 26;
/// Pipe width, permille.
pub const PIPE_WIDTH: i32 = 95;
/// Horizontal pipe spacing: a new pipe spawns once the newest pipe's left
/// edge is below `FIELD - PIPE_SPACING`.
pub const PIPE_SPACING: i32 = 310;
/// Gravity, permille/s^2 (all difficulties).
pub const GRAVITY: i32 = 2600;
/// Flap impulse: velocity is set to this, permille/s (all difficulties).
pub const FLAP_VY: i32 = -700;
/// Terminal falling velocity, permille/s.
pub const MAX_FALL: i32 = 950;

const E3: i32 = 1000;
const BIRD_RADIUS_E3: i32 = BIRD_RADIUS * E3;
const FIELD_E3: i32 = FIELD * E3;
const BIRD_X_E3: i32 = BIRD_X * E3;
// Gravity gained per step in milli-permille/s: 2600*1000*8333/1_000_000
// truncated (21_665.8 -> 21_665). Fixed-step, so the truncation is identical
// on every platform and every chunking.
const GRAVITY_PER_STEP_E3: i32 = 21_665;
const FLAP_VY_E3: i32 = FLAP_VY * E3;
const MAX_FALL_E3: i32 = MAX_FALL * E3;

/// Pre-start hover vs in-flight. Named to mirror the FFI `FlappyPhase`.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum FlappyPhase {
    Ready,
    Playing,
}

/// Timestamped input. Only `Flap` exists (FFI `ArcadeAction::Press`).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum FlappyInput {
    Flap { micros: u64 },
}

impl FlappyInput {
    fn micros(&self) -> u64 {
        match self {
            FlappyInput::Flap { micros } => *micros,
        }
    }
}

/// One pipe in the sim. `x_e3` is the left edge in milli-permille (can go
/// negative while exiting left); `gap_center`/`gap_h` are whole permille.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct Pipe {
    x_e3: i32,
    gap_center: u16,
    gap_h: u16,
    scored: bool,
}

impl Pipe {
    /// Gap top edge, permille. Top pipe rect is `[0, gap_top)`, bottom rect
    /// is `[gap_top + gap_h, FIELD]`; the gap height is exactly `gap_h`.
    fn gap_top(&self) -> i32 {
        (self.gap_center as i32 - self.gap_h as i32 / 2).max(0)
    }
}

/// Snapshot pipe for the bridge. `x` is the left edge in whole permille,
/// clamped to `0..=1000` for unsigned FFI fields; `x_e3` keeps the exact
/// milli-permille value (negative while the pipe exits left).
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct FlappyPipeView {
    pub x: u16,
    pub x_e3: i32,
    pub gap_center: u16,
    pub gap_height: u16,
    pub scored: bool,
}

/// One committed frame for the UI (spec §C5: board + score + flags + time).
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct FlappySnapshot {
    pub phase: FlappyPhase,
    /// Bird centre y, permille from the top.
    pub bird_y: u16,
    /// Bird vertical velocity, permille/s (negative = rising; UI tilt).
    pub bird_vy: i32,
    pub pipes: Vec<FlappyPipeView>,
    /// Current scroll speed, permille/s.
    pub speed: u16,
    pub score: u32,
    pub game_over: bool,
    /// Always false: Flappy has no winning end state (spec §6).
    pub won: bool,
    pub time_micros: u64,
    pub time_ms: u64,
}

/// Scroll speed after `score` pipes, difficulty-independent ramp:
/// +8 permille/s per 5 pipes scored, capped at +60 (spec §6).
fn ramped_speed(base_speed: u32, score: u32) -> u32 {
    base_speed.saturating_add(((score / 5) * 8).min(60))
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Flappy {
    phase: FlappyPhase,
    /// Bird centre y, milli-permille from the top. Ready hover: 500_000.
    y_e3: i32,
    /// Vertical velocity, milli-permille/s.
    vy_e3: i32,
    pipes: Vec<Pipe>,
    base_speed: u32,
    gap_h: u16,
    /// Current scroll speed, permille/s (base + ramp).
    speed: u32,
    score: u32,
    game_over: bool,
    rng: GameRng,
    /// Simulated microseconds elapsed (whole steps only; the sub-step
    /// remainder lives in `remainder_micros`).
    time: u64,
    remainder_micros: u64,
    inputs: VecDeque<FlappyInput>,
}

impl Flappy {
    /// Medium difficulty (spec §C4 default for tests).
    pub fn new(seed: u64) -> Self {
        Self::with_difficulty(seed, Difficulty::Medium)
    }

    /// Production constructor: difficulty selects speed/gap only; gravity,
    /// flap impulse and ramp are identical across difficulties.
    pub fn with_difficulty(seed: u64, difficulty: Difficulty) -> Self {
        let (base_speed, gap_h) = match difficulty {
            // Pipe speed permille/s; gap height permille (spec §6 table).
            Difficulty::Easy => (165, 270),
            Difficulty::Medium => (195, 235),
            Difficulty::Hard => (225, 205),
        };
        Self {
            phase: FlappyPhase::Ready,
            y_e3: 500 * E3,
            vy_e3: 0,
            pipes: Vec::new(),
            base_speed,
            gap_h,
            speed: base_speed,
            score: 0,
            game_over: false,
            rng: crate::rng::seeded(seed),
            time: 0,
            remainder_micros: 0,
            inputs: VecDeque::new(),
        }
    }

    /// Alias matching the alternate name in spec §C4.
    pub fn new_with_difficulty(seed: u64, difficulty: Difficulty) -> Self {
        Self::with_difficulty(seed, difficulty)
    }

    /// Queue a flap at a sim-relative timestamp (sorted insert, Stackfall
    /// pattern). No-op once the game is over (spec §C5.5).
    pub fn input(&mut self, ev: FlappyInput) {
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

    /// Advance by `dt_micros`, running whole fixed steps and carrying the
    /// remainder. Chunking-independent: step boundaries are absolute
    /// multiples of `STEP_MICROS` from construction.
    pub fn advance(&mut self, dt_micros: u64) {
        if self.game_over {
            return;
        }
        self.remainder_micros = self.remainder_micros.saturating_add(dt_micros);
        while self.remainder_micros >= STEP_MICROS {
            self.remainder_micros -= STEP_MICROS;
            let step_end = self.time.saturating_add(STEP_MICROS);
            // Inputs at or before this step's end apply before its physics.
            while self.inputs.front().is_some_and(|ev| ev.micros() <= step_end) {
                if let Some(ev) = self.inputs.pop_front() {
                    self.apply_input(ev);
                }
            }
            self.time = step_end;
            self.step();
            if self.game_over {
                self.remainder_micros = 0;
                return;
            }
        }
    }

    fn apply_input(&mut self, ev: FlappyInput) {
        if self.game_over {
            return;
        }
        match ev {
            FlappyInput::Flap { .. } => {
                // First press in Ready both starts the game and flaps.
                self.phase = FlappyPhase::Playing;
                self.vy_e3 = FLAP_VY_E3;
            }
        }
    }

    fn step(&mut self) {
        if self.phase == FlappyPhase::Ready {
            // Hover: no gravity, no pipes, position unchanged.
            return;
        }
        // Gravity with terminal velocity, then integrate (integer math,
        // truncating division exactly as the tests hand-compute).
        self.vy_e3 = (self.vy_e3 + GRAVITY_PER_STEP_E3).min(MAX_FALL_E3);
        self.y_e3 += (self.vy_e3 as i64 * STEP_MICROS as i64 / 1_000_000) as i32;
        // Ceiling is safe: clamp and kill upward velocity.
        if self.y_e3 < BIRD_RADIUS_E3 {
            self.y_e3 = BIRD_RADIUS_E3;
            self.vy_e3 = self.vy_e3.max(0);
        }
        // Ground is fatal.
        if self.y_e3 + BIRD_RADIUS_E3 >= FIELD_E3 {
            self.y_e3 = self.y_e3.min(FIELD_E3 - BIRD_RADIUS_E3);
            self.game_over = true;
            return;
        }
        // Pipes scroll left: dx_e3 = speed(permille/s)*1000*8333/1_000_000.
        let dx_e3 = (self.speed as i64 * STEP_MICROS as i64 / 1000) as i32;
        for pipe in &mut self.pipes {
            pipe.x_e3 -= dx_e3;
        }
        self.pipes.retain(|p| p.x_e3 + PIPE_WIDTH * E3 >= 0);
        // Spawn when none exist or the newest has travelled one spacing.
        let need_spawn =
            self.pipes.last().is_none_or(|newest| newest.x_e3 < (FIELD - PIPE_SPACING) * E3);
        if need_spawn {
            self.spawn_pipe();
        }
        // Circle-vs-rect against both rects of every pipe, checked before
        // scoring so a pipe whose trailing edge crosses the bird centre on
        // the very step the bird clips it awards no point.
        for pipe in &self.pipes {
            if self.hits_pipe(pipe) {
                self.game_over = true;
                return;
            }
        }
        // Score once when the pipe's trailing edge passes the bird centre.
        for pipe in &mut self.pipes {
            if !pipe.scored && pipe.x_e3 + PIPE_WIDTH * E3 < BIRD_X_E3 {
                pipe.scored = true;
                self.score = self.score.saturating_add(1);
                self.speed = ramped_speed(self.base_speed, self.score);
            }
        }
    }

    fn spawn_pipe(&mut self) {
        // Seeded gap centres only (spec §6 RNG). The clamp keeps the whole
        // gap inside the field for any gap height; with the table above the
        // drawn 220..=780 range already satisfies it.
        let half_lo = self.gap_h as i32 / 2;
        let half_hi = self.gap_h as i32 - half_lo;
        let center =
            (self.rng.random_range(220..=780u16) as i32).clamp(half_lo, FIELD - half_hi) as u16;
        self.pipes.push(Pipe {
            x_e3: FIELD_E3,
            gap_center: center,
            gap_h: self.gap_h,
            scored: false,
        });
    }

    fn hits_pipe(&self, pipe: &Pipe) -> bool {
        let gap_top_e3 = pipe.gap_top() * E3;
        let gap_bottom_e3 = gap_top_e3 + pipe.gap_h as i32 * E3;
        let x0 = pipe.x_e3;
        let x1 = pipe.x_e3 + PIPE_WIDTH * E3;
        // Top rect [x0,x1] x [0,gap_top], bottom rect [x0,x1] x [gap_bottom,FIELD_E3].
        circle_hits_rect(BIRD_X_E3, self.y_e3, BIRD_RADIUS_E3, x0, 0, x1, gap_top_e3)
            || circle_hits_rect(
                BIRD_X_E3,
                self.y_e3,
                BIRD_RADIUS_E3,
                x0,
                gap_bottom_e3,
                x1,
                FIELD_E3,
            )
    }

    /// Current frame for the UI / FFI conversion.
    pub fn snapshot(&self) -> FlappySnapshot {
        FlappySnapshot {
            phase: self.phase,
            bird_y: (self.y_e3 / E3).clamp(0, FIELD) as u16,
            bird_vy: self.vy_e3 / E3,
            pipes: self
                .pipes
                .iter()
                .map(|p| FlappyPipeView {
                    x: (p.x_e3 / E3).clamp(0, FIELD) as u16,
                    x_e3: p.x_e3,
                    gap_center: p.gap_center,
                    gap_height: p.gap_h,
                    scored: p.scored,
                })
                .collect(),
            speed: self.speed.min(u16::MAX as u32) as u16,
            score: self.score,
            game_over: self.game_over,
            won: false,
            time_micros: self.time,
            time_ms: self.time / 1000,
        }
    }

    pub fn game_over(&self) -> bool {
        self.game_over
    }

    /// Flappy never wins (spec §6).
    pub fn won(&self) -> bool {
        false
    }

    pub fn score(&self) -> u32 {
        self.score
    }

    /// Time of the last whole step (for input timestamping by the session).
    pub fn time_micros(&self) -> u64 {
        self.time
    }
}

/// Circle vs axis-aligned rect via the closest point on the rect;
/// collision iff distance^2 < r^2 (strict, spec §6). All milli-permille.
fn circle_hits_rect(cx: i32, cy: i32, r: i32, x0: i32, y0: i32, x1: i32, y1: i32) -> bool {
    let closest_x = cx.clamp(x0, x1);
    let closest_y = cy.clamp(y0, y1);
    let dx = cx as i64 - closest_x as i64;
    let dy = cy as i64 - closest_y as i64;
    let r = r as i64;
    dx * dx + dy * dy < r * r
}

#[cfg(test)]
mod tests {
    use super::*;

    fn playing_bird_at(y_e3: i32) -> Flappy {
        let mut g = Flappy::new(3);
        g.phase = FlappyPhase::Playing;
        g.y_e3 = y_e3;
        g.vy_e3 = 0;
        g
    }

    #[test]
    fn ready_hover_then_first_press_flaps() {
        let mut g = Flappy::new(1);
        g.advance(2_000_000);
        let snap = g.snapshot();
        assert_eq!(snap.phase, FlappyPhase::Ready);
        assert_eq!(snap.bird_y, 500, "hover must not move");
        assert_eq!(snap.score, 0);
        assert!(!snap.game_over && snap.pipes.is_empty());

        // The first press both starts Playing and is the first flap.
        let mut direct = Flappy::new(1);
        direct.apply_input(FlappyInput::Flap { micros: 0 });
        assert_eq!(direct.phase, FlappyPhase::Playing);
        assert_eq!(direct.vy_e3, FLAP_VY * E3, "flap sets vy = -700 permille/s");

        // Through the queue: one step of gravity after the flap.
        g.input(FlappyInput::Flap { micros: g.time_micros() });
        g.advance(STEP_MICROS);
        let snap = g.snapshot();
        assert_eq!(snap.phase, FlappyPhase::Playing);
        assert_eq!(snap.bird_vy, -678, "-700_000 + 21_665 = -678_335 milli -> -678");
        assert!(snap.bird_y < 500, "bird must rise after the flap");
    }

    #[test]
    fn gravity_accelerates_and_caps() {
        let mut g = playing_bird_at(300_000);
        g.input(FlappyInput::Flap { micros: 0 });
        g.advance(STEP_MICROS * 120);
        // Hand-computed recurrence over the same 120-step grid.
        let mut vy_e3: i64 = FLAP_VY_E3 as i64;
        let mut y_e3: i64 = 300_000;
        for _ in 0..120 {
            vy_e3 = (vy_e3 + GRAVITY_PER_STEP_E3 as i64).min(MAX_FALL_E3 as i64);
            y_e3 += vy_e3 * STEP_MICROS as i64 / 1_000_000;
        }
        assert_eq!(g.vy_e3, MAX_FALL_E3, "fall velocity caps at 950 permille/s");
        assert_eq!(g.snapshot().bird_vy, MAX_FALL);
        assert_eq!(g.y_e3 as i64, y_e3, "y matches the milliunit step sum");
        assert!(!g.game_over(), "started high enough to survive 1 s of fall");
    }

    #[test]
    fn ceiling_clamps_without_death() {
        let mut g = Flappy::new(1);
        for _ in 0..120 {
            g.input(FlappyInput::Flap { micros: g.time_micros() });
            g.advance(STEP_MICROS);
        }
        assert_eq!(g.phase, FlappyPhase::Playing);
        assert!(!g.game_over(), "ceiling must never kill");
        assert_eq!(g.y_e3, BIRD_RADIUS_E3, "y clamps at the radius");
        assert_eq!(g.snapshot().bird_y, BIRD_RADIUS as u16);
    }

    #[test]
    fn ground_death() {
        let mut g = Flappy::new(1);
        g.input(FlappyInput::Flap { micros: 0 });
        g.advance(3_000_000);
        assert!(g.game_over());
        assert!(!g.won());
        assert_eq!(g.y_e3, FIELD_E3 - BIRD_RADIUS_E3, "resting on the ground line");
        assert_eq!(g.snapshot().bird_y, 974);
        // Terminal freeze: further advance/input are no-ops.
        let frozen = g.snapshot();
        g.input(FlappyInput::Flap { micros: g.time_micros() });
        g.advance(1_000_000);
        assert_eq!(g.snapshot(), frozen);
    }

    #[test]
    fn pipe_spawns_deterministically() {
        let first_gap = |seed: u64| {
            let mut g = Flappy::with_difficulty(seed, Difficulty::Medium);
            g.input(FlappyInput::Flap { micros: 0 });
            g.advance(STEP_MICROS * 5);
            let snap = g.snapshot();
            assert!(!snap.pipes.is_empty(), "a pipe spawns on the first Playing step");
            snap.pipes[0].clone()
        };
        let a = first_gap(3);
        let b = first_gap(3);
        assert_eq!(a.gap_center, b.gap_center, "same seed, same gaps");
        assert!((220..=780).contains(&a.gap_center));
        assert_eq!(a.gap_height, 235, "Medium gap height");
        assert_eq!(a.x_e3, FIELD_E3 - 4 * 1624, "spawned at x=1000 then scrolled 4 steps");
    }

    #[test]
    fn passing_pipe_scores_once() {
        let mut g = playing_bird_at(500_000);
        g.pipes.push(Pipe { x_e3: 170_000, gap_center: 500, gap_h: 235, scored: false });
        g.advance(STEP_MICROS * 20);
        assert!(!g.game_over(), "bird threaded the centred gap");
        assert_eq!(g.score(), 1, "exactly one point for the passed pipe");
        assert!(g.pipes[0].scored);
        assert_eq!(g.snapshot().pipes[0].x_e3, 170_000 - 20 * 1624);
    }

    #[test]
    fn pipe_collision_top_and_bottom() {
        // Top pipe: gap far below the bird (bird inside the top rect).
        let mut top = playing_bird_at(500_000);
        top.pipes.push(Pipe { x_e3: BIRD_X_E3, gap_center: 800, gap_h: 200, scored: false });
        assert!(!top.game_over(), "no collision is evaluated outside a step");
        top.advance(STEP_MICROS);
        assert!(top.game_over() && !top.won(), "top-rect overlap kills on that step");

        // Bottom pipe: gap far above the bird (bird inside the bottom rect).
        let mut bottom = playing_bird_at(500_000);
        bottom.pipes.push(Pipe { x_e3: BIRD_X_E3, gap_center: 200, gap_h: 200, scored: false });
        assert!(!bottom.game_over());
        bottom.advance(STEP_MICROS);
        assert!(bottom.game_over() && !bottom.won(), "bottom-rect overlap kills");
    }

    #[test]
    fn speed_ramps_every_five() {
        assert_eq!(ramped_speed(195, 0), 195);
        assert_eq!(ramped_speed(195, 4), 195);
        assert_eq!(ramped_speed(195, 5), 203, "score 5 -> base + 8");
        assert_eq!(ramped_speed(195, 10), 211, "score 10 -> base + 16");
        assert_eq!(ramped_speed(195, 40), 255, "ramp caps at +60");
        assert_eq!(ramped_speed(195, 10_000), 255);

        // Integration: scoring the 5th pipe raises the live speed.
        let mut g = playing_bird_at(500_000);
        g.score = 4;
        g.pipes.push(Pipe { x_e3: 170_000, gap_center: 500, gap_h: 235, scored: false });
        g.advance(STEP_MICROS * 10);
        assert_eq!(g.score(), 5);
        assert_eq!(g.speed, 195 + 8);
        assert_eq!(g.snapshot().speed, 203);
    }

    #[test]
    fn difficulty_table() {
        for (diff, speed, gap) in [(Difficulty::Easy, 165u16, 270u16), (Difficulty::Hard, 225, 205)]
        {
            let mut g = Flappy::with_difficulty(9, diff);
            assert_eq!(g.snapshot().speed, speed);
            g.input(FlappyInput::Flap { micros: 0 });
            g.advance(STEP_MICROS);
            assert_eq!(g.snapshot().pipes[0].gap_height, gap);
            assert_eq!(g.gap_h, gap);
        }
        // new() defaults to Medium.
        assert_eq!(Flappy::new(9).snapshot().speed, 195);
        assert_eq!(Flappy::new_with_difficulty(9, Difficulty::Easy).snapshot().speed, 165);
    }

    #[test]
    fn chunking_independence() {
        // Same absolute flap timestamps: one long advance vs 16 ms slices
        // swept over 2 s must end in the identical snapshot.
        let flaps = [0u64, 400_000, 900_000, 1_500_000];
        let mut whole = Flappy::new(11);
        for &t in &flaps {
            whole.input(FlappyInput::Flap { micros: t });
        }
        whole.advance(2_000_000);

        let mut sliced = Flappy::new(11);
        for &t in &flaps {
            sliced.input(FlappyInput::Flap { micros: t });
        }
        for _ in 0..125 {
            sliced.advance(16_000);
        }
        assert_eq!(whole.snapshot(), sliced.snapshot());
        assert_eq!(whole.time_micros(), sliced.time_micros());
    }

    #[test]
    fn pipe_that_kills_on_crossing_step_awards_no_point() {
        // The pipe's trailing edge crosses the bird centre on the very step
        // the bird's circle clips the pipe corner: the killing pipe must
        // not also award its point.
        let mut g = playing_bird_at(633_000); // 15 permille below the gap bottom (618)
        g.pipes.push(Pipe { x_e3: 166_000, gap_center: 500, gap_h: 235, scored: false });
        g.advance(STEP_MICROS);
        assert!(g.game_over(), "bird clips the bottom pipe corner on the crossing step");
        assert_eq!(g.score(), 0, "no point for the pipe that killed the bird");
    }
}
