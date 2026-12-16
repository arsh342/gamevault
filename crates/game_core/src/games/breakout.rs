//! Breakout: paddle vs. ball vs. brick wall. See `tasks/wave5-arcade-specs.md` §7.
//!
//! # Game loop
//! Fixed-step 240 Hz simulation (Stackfall's rate, `STEP_MICROS = 4_167`):
//! `advance(dt_micros)` accumulates whole steps in `remainder_micros`, so the
//! result does not depend on how the caller chunks time. At the maximum ball
//! speed (720 u/s) the ball moves ≤3 u per step, far below the 24 u brick
//! height, so it cannot tunnel through a brick row.
//!
//! # Input
//! Timestamped events are queued and applied at the top of the first step
//! whose interval contains their timestamp, before that step's physics:
//! - `Pointer` sets a paddle chase target (permille of the field width).
//! - `Key` Left/Right sets a held flag; a held key moves the paddle at
//!   750 u/s and overrides (clears) any pointer target.
//! - `Launch` releases a stuck ball using the same offset table as paddle
//!   bounces, biased left or right by level parity.
//!
//! # Output
//! `snapshot()` returns one frame in milli-units (positions ×1000, velocities
//! in milli-units/s) except `speed` (whole units/s). The FFI layer divides
//! positions by 1000 for `ArcadeView::Breakout`.
//!
//! # Physics notes (integer-only, no floats)
//! - Paddle reflection uses an 11-entry permille table indexed by the
//!   quantized hit offset `round(offset*5)+5 ∈ 0..=10`; the resulting velocity
//!   is `speed * TABLE[i]` per component (milli-units/s).
//! - Brick reflection resolves the lowest-index alive brick overlapping the
//!   ball by minimum penetration axis (corner tie flips both axes) and pushes
//!   the ball out of that face. At most one brick is destroyed per step.
//! - `rng` is seeded but deliberately unused in v1: layouts are fixed per
//!   level. It is kept for the session-restart symmetry Stackfall uses.

use crate::rng::GameRng;
use crate::session::Difficulty;
use std::collections::VecDeque;

/// Logical field width in whole units. All positions are milli-units (×1000).
pub const FIELD_W: i32 = 800;
/// Logical field height in whole units.
pub const FIELD_H: i32 = 1000;

const FIELD_W_MILLI: i32 = FIELD_W * 1000;
const FIELD_H_MILLI: i32 = FIELD_H * 1000;
const STEP_MICROS: u64 = 4_167; // µs per tick at 240 Hz (spec §7; `1_000_000 / 240` would truncate to 4166)

/// Ball radius, milli-units. The spec leaves the radius symbolic; 10 u
/// (diameter 20 u) is below the 24 u brick height, so sub-stepping at 240 Hz
/// stays well clear of tunnelling.
const BALL_R: i32 = 10 * 1000;

const BRICK_COLS: u8 = 10;
const BRICK_MARGIN_X: i32 = 16;
const BRICK_TOP_Y: i32 = 80;
const BRICK_GAP_X: i32 = 8;
/// `(800 − 32 − 9×8) / 10 = 69` units wide.
const BRICK_W: i32 =
    (FIELD_W - 2 * BRICK_MARGIN_X - (BRICK_COLS as i32 - 1) * BRICK_GAP_X) / BRICK_COLS as i32;
const BRICK_H: i32 = 24;
const BRICK_PITCH_Y: i32 = 32;

const PADDLE_Y_CENTRE: i32 = 960;
const PADDLE_H: i32 = 18;
const PADDLE_TOP_MILLI: i32 = (PADDLE_Y_CENTRE - PADDLE_H / 2) * 1000;
const PADDLE_BOTTOM_MILLI: i32 = (PADDLE_Y_CENTRE + PADDLE_H / 2) * 1000;
/// Ball centre height while stuck to the paddle (just above its top face).
const STUCK_Y_MILLI: i32 = PADDLE_TOP_MILLI - BALL_R;

/// Paddle keyboard speed, units/s.
const PADDLE_KEY_SPEED: i64 = 750;
/// Paddle pointer-chase speed cap, units/s.
const PADDLE_CHASE_SPEED: i64 = 1000;

const MAX_SPEED: u32 = 720;
const BRICK_SPEEDUP: u32 = 6;
const LEVEL_SPEEDUP: u32 = 25;
const MAX_LIVES: u8 = 5;

/// Paddle reflection table: permille velocity components by hit-offset index
/// `round(offset*5)+5`, offset −1 (left edge) .. +1 (right edge). Each pair's
/// norm is ≈1000 and `vy` is always negative (the ball leaves upward).
const PADDLE_TABLE: [(i32, i32); 11] = [
    (-866, -500),
    (-766, -643),
    (-643, -766),
    (-500, -866),
    (-342, -940),
    (0, -1000),
    (342, -940),
    (500, -866),
    (643, -766),
    (766, -643),
    (866, -500),
];

/// Horizontal paddle keys. Up/Down have no meaning for Breakout and are
/// rejected by the FFI layer before they reach the core.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum BreakoutDir {
    Left,
    Right,
}

/// Timestamped Breakout input, queued in simulated microseconds.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum BreakoutInput {
    /// Pointer sample: `x_permille` is 0..=1000 across the field width
    /// (values above 1000 clamp). `y` is not carried: the core ignores it.
    Pointer { x_permille: u16, micros: u64 },
    /// Held paddle key. `pressed == false` is key-up.
    Key { dir: BreakoutDir, pressed: bool, micros: u64 },
    /// Release a stuck ball (no-op while the ball is in flight).
    Launch { micros: u64 },
}

impl BreakoutInput {
    fn micros(&self) -> u64 {
        match *self {
            BreakoutInput::Pointer { micros, .. }
            | BreakoutInput::Key { micros, .. }
            | BreakoutInput::Launch { micros } => micros,
        }
    }
}

/// Rows of bricks for a level: `min(5 + level − 1, 8)`.
fn rows_for_level(level: u8) -> u8 {
    (4 + level).min(8)
}

/// Distance travelled in one step at `vel_units_per_s`, in milli-units:
/// `vel × 1000 (milli/u) × STEP_MICROS / 1_000_000 = vel × STEP / 1000`.
fn disp_milli(vel_units_per_s: i64) -> i32 {
    (vel_units_per_s * STEP_MICROS as i64 / 1000) as i32
}

/// Integer division rounded half away from zero (`den` must be positive).
fn round_div_away(num: i64, den: i64) -> i64 {
    debug_assert!(den > 0);
    if num >= 0 { (num + den / 2) / den } else { -((-num + den / 2) / den) }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Breakout {
    // Ball centre and velocity, milli-units and milli-units/s.
    ball_x: i32,
    ball_y: i32,
    ball_vx: i32,
    ball_vy: i32,
    ball_stuck: bool,
    /// Paddle centre x, milli-units.
    paddle_x: i32,
    /// Paddle width, milli-units.
    paddle_w: i32,
    /// Pointer chase target (paddle centre, milli-units), if any.
    paddle_target: Option<i32>,
    held_left: bool,
    held_right: bool,
    /// Alive flags (0/1), row-major from the top row, `cols × rows`.
    bricks: Vec<u8>,
    brick_rows: u8,
    lives: u8,
    level: u8,
    target_level: u8,
    /// Ball speed, whole units/s. Velocity is (re)derived from this at launch
    /// and at paddle bounces via `PADDLE_TABLE`; brick/level increments take
    /// effect at the next paddle contact.
    speed: u32,
    score: u32,
    /// Seeded for session-restart symmetry; unused in v1 (fixed layouts).
    #[allow(dead_code)]
    rng: GameRng,
    /// Simulated microseconds elapsed (start of the next step).
    time: u64,
    /// Sub-step remainder carried between `advance` calls.
    remainder_micros: u64,
    inputs: VecDeque<BreakoutInput>,
    game_over: bool,
    won: bool,
}

impl Breakout {
    /// Medium difficulty (see `with_difficulty`).
    pub fn new(seed: u64) -> Self {
        Self::with_difficulty(seed, Difficulty::Medium)
    }

    /// Production constructor. Difficulty selects starting parameters only:
    ///
    /// |          | ball speed | paddle width | lives | target level |
    /// |----------|-----------:|-------------:|------:|-------------:|
    /// | Easy     |        330 |          170 |     5 |            3 |
    /// | Medium   |        410 |          145 |     4 |            4 |
    /// | Hard     |        490 |          120 |     3 |            5 |
    ///
    /// Speeds are units/s, paddle width is units. In-run ramps (+6 per brick,
    /// +25 per level, cap 720) are difficulty-independent.
    pub fn with_difficulty(seed: u64, difficulty: Difficulty) -> Self {
        let (speed, paddle_w_units, lives, target_level) = match difficulty {
            Difficulty::Easy => (330, 170, 5, 3),
            Difficulty::Medium => (410, 145, 4, 4),
            Difficulty::Hard => (490, 120, 3, 5),
        };
        let paddle_x = FIELD_W_MILLI / 2;
        let mut s = Self {
            ball_x: paddle_x,
            ball_y: STUCK_Y_MILLI,
            ball_vx: 0,
            ball_vy: 0,
            ball_stuck: true,
            paddle_x,
            paddle_w: paddle_w_units * 1000,
            paddle_target: None,
            held_left: false,
            held_right: false,
            bricks: Vec::new(),
            brick_rows: rows_for_level(1),
            lives,
            level: 1,
            target_level,
            speed,
            score: 0,
            rng: crate::rng::seeded(seed),
            time: 0,
            remainder_micros: 0,
            inputs: VecDeque::new(),
            game_over: false,
            won: false,
        };
        s.rebuild_bricks();
        s
    }

    /// Alias matching the other wave-5 constructors.
    pub fn new_with_difficulty(seed: u64, difficulty: Difficulty) -> Self {
        Self::with_difficulty(seed, difficulty)
    }

    /// Queue an input event (sorted insert, Stackfall's house pattern).
    /// No-op once the game is over (terminal freeze).
    pub fn input(&mut self, ev: BreakoutInput) {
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

    /// Advance the simulation by `dt_micros` microseconds, running whole
    /// 240 Hz steps and carrying the sub-step remainder. Chunking-independent:
    /// slicing the same total time differently yields the identical state.
    pub fn advance(&mut self, dt_micros: u64) {
        if self.game_over {
            return;
        }
        self.remainder_micros = self.remainder_micros.saturating_add(dt_micros);
        while self.remainder_micros >= STEP_MICROS {
            self.step();
            self.time = self.time.saturating_add(STEP_MICROS);
            self.remainder_micros -= STEP_MICROS;
            if self.game_over {
                // Terminal freeze: drop leftover time so `time_micros`
                // stays at the step that ended the run.
                self.remainder_micros = 0;
                break;
            }
        }
    }

    fn step(&mut self) {
        // Inputs are applied at the first step whose interval
        // [time, time + STEP) contains their timestamp, before physics.
        let horizon = self.time.saturating_add(STEP_MICROS);
        while self.inputs.front().is_some_and(|ev| ev.micros() < horizon) {
            if let Some(ev) = self.inputs.pop_front() {
                self.apply_input(ev);
            }
        }
        self.step_paddle();
        if self.ball_stuck {
            self.ball_x = self.paddle_x;
            self.ball_y = STUCK_Y_MILLI;
        } else {
            self.step_ball();
        }
    }

    fn apply_input(&mut self, ev: BreakoutInput) {
        match ev {
            BreakoutInput::Pointer { x_permille, .. } => {
                // permille of 800 u wide field, in milli-units: x = p × 800.
                let centre = x_permille.min(1000) as i32 * FIELD_W;
                self.paddle_target = Some(centre);
            }
            BreakoutInput::Key { dir, pressed, .. } => match dir {
                BreakoutDir::Left => self.held_left = pressed,
                BreakoutDir::Right => self.held_right = pressed,
            },
            BreakoutInput::Launch { .. } => {
                if self.ball_stuck {
                    // A dead-centre launch (index 5) would shuttle straight
                    // up a brick column forever; bias by level parity.
                    let idx = if self.level % 2 == 1 { 6 } else { 4 };
                    let (vx, vy) = self.table_velocity(idx);
                    self.ball_vx = vx;
                    self.ball_vy = vy;
                    self.ball_stuck = false;
                }
            }
        }
    }

    fn step_paddle(&mut self) {
        if self.held_left ^ self.held_right {
            // Keyboard drives the paddle and overrides the pointer target.
            let dir: i32 = if self.held_right { 1 } else { -1 };
            self.paddle_x += dir * disp_milli(PADDLE_KEY_SPEED);
            self.paddle_target = None;
        } else if let Some(target) = self.paddle_target {
            let max_disp = disp_milli(PADDLE_CHASE_SPEED);
            let delta = (target - self.paddle_x).clamp(-max_disp, max_disp);
            self.paddle_x += delta;
        }
        let half = self.paddle_w / 2;
        self.paddle_x = self.paddle_x.clamp(half, FIELD_W_MILLI - half);
    }

    fn table_velocity(&self, idx: usize) -> (i32, i32) {
        let (tx, ty) = PADDLE_TABLE[idx];
        // speed (u/s) × permille = milli-units/s.
        (self.speed as i32 * tx, self.speed as i32 * ty)
    }

    fn step_ball(&mut self) {
        // Integrate one fixed step.
        self.ball_x += (self.ball_vx as i64 * STEP_MICROS as i64 / 1_000_000) as i32;
        self.ball_y += (self.ball_vy as i64 * STEP_MICROS as i64 / 1_000_000) as i32;

        // Walls: left/right/top flip the component and clamp inside.
        if self.ball_x < BALL_R {
            self.ball_x = BALL_R;
            self.ball_vx = self.ball_vx.abs();
        } else if self.ball_x > FIELD_W_MILLI - BALL_R {
            self.ball_x = FIELD_W_MILLI - BALL_R;
            self.ball_vx = -self.ball_vx.abs();
        }
        if self.ball_y < BALL_R {
            self.ball_y = BALL_R;
            self.ball_vy = self.ball_vy.abs();
        }

        // Bottom: the ball is lost.
        if self.ball_y - BALL_R > FIELD_H_MILLI {
            self.lose_ball();
            return;
        }

        if self.collide_paddle() {
            let (vx, vy) = self.paddle_velocity();
            self.ball_vx = vx;
            self.ball_vy = vy;
            // Sit just above the paddle so the next step cannot re-trigger.
            self.ball_y = STUCK_Y_MILLI;
            return;
        }

        self.collide_brick();
    }

    fn collide_paddle(&self) -> bool {
        if self.ball_vy <= 0 {
            return false; // only a falling ball bounces off the paddle
        }
        let half = self.paddle_w / 2;
        self.ball_x >= self.paddle_x - half - BALL_R
            && self.ball_x <= self.paddle_x + half + BALL_R
            && self.ball_y >= PADDLE_TOP_MILLI - BALL_R
            && self.ball_y <= PADDLE_BOTTOM_MILLI + BALL_R
    }

    fn paddle_velocity(&self) -> (i32, i32) {
        let half = (self.paddle_w / 2) as i64;
        let diff = (self.ball_x - self.paddle_x) as i64;
        // offset = clamp(diff / half, −1, 1), quantized to round(offset×5)+5.
        let q = round_div_away(diff * 5, half).clamp(-5, 5);
        self.table_velocity((q + 5) as usize)
    }

    fn collide_brick(&mut self) {
        let ball_l = self.ball_x - BALL_R;
        let ball_r = self.ball_x + BALL_R;
        let ball_t = self.ball_y - BALL_R;
        let ball_b = self.ball_y + BALL_R;
        let mut hit: Option<usize> = None;
        for (i, &alive) in self.bricks.iter().enumerate() {
            if alive == 0 {
                continue;
            }
            let (bx, by) = brick_origin(i);
            if ball_r > bx
                && ball_l < bx + BRICK_W * 1000
                && ball_b > by
                && ball_t < by + BRICK_H * 1000
            {
                hit = Some(i); // lowest index wins (one brick per step)
                break;
            }
        }
        let Some(idx) = hit else { return };
        let (bx, by) = brick_origin(idx);
        let bw = BRICK_W * 1000;
        let bh = BRICK_H * 1000;

        // Minimum-penetration axis, in milli-units.
        let pen_left = ball_r - bx;
        let pen_right = (bx + bw) - ball_l;
        let pen_top = ball_b - by;
        let pen_bottom = (by + bh) - ball_t;
        let pen_x = pen_left.min(pen_right);
        let pen_y = pen_top.min(pen_bottom);
        if pen_x < pen_y {
            self.ball_vx = -self.ball_vx;
            self.ball_x = if pen_left <= pen_right { bx - BALL_R } else { bx + bw + BALL_R };
        } else if pen_y < pen_x {
            self.ball_vy = -self.ball_vy;
            self.ball_y = if pen_top <= pen_bottom { by - BALL_R } else { by + bh + BALL_R };
        } else {
            // Corner tie: flip both components and push out of both faces.
            self.ball_vx = -self.ball_vx;
            self.ball_vy = -self.ball_vy;
            self.ball_x = if pen_left <= pen_right { bx - BALL_R } else { bx + bw + BALL_R };
            self.ball_y = if pen_top <= pen_bottom { by - BALL_R } else { by + bh + BALL_R };
        }

        self.destroy_brick(idx);
    }

    fn destroy_brick(&mut self, idx: usize) {
        self.bricks[idx] = 0;
        let row = (idx as u8) / BRICK_COLS;
        // Top row (row 0) is the most valuable: (rows − row) × 10.
        self.score = self.score.saturating_add((self.brick_rows - row) as u32 * 10);
        self.speed = (self.speed + BRICK_SPEEDUP).min(MAX_SPEED);

        if self.bricks.iter().all(|&b| b == 0) {
            self.level += 1;
            if self.level > self.target_level {
                self.won = true;
                self.game_over = true;
            } else {
                self.speed = (self.speed + LEVEL_SPEEDUP).min(MAX_SPEED);
                self.lives = (self.lives + 1).min(MAX_LIVES); // bonus ball
                self.rebuild_bricks();
                self.reset_ball_stuck();
            }
        }
    }

    fn lose_ball(&mut self) {
        self.lives = self.lives.saturating_sub(1);
        if self.lives == 0 {
            self.won = false;
            self.game_over = true;
        } else {
            self.reset_ball_stuck();
        }
    }

    fn reset_ball_stuck(&mut self) {
        self.ball_stuck = true;
        self.ball_vx = 0;
        self.ball_vy = 0;
        self.ball_x = self.paddle_x;
        self.ball_y = STUCK_Y_MILLI;
    }

    fn rebuild_bricks(&mut self) {
        self.brick_rows = rows_for_level(self.level);
        self.bricks = vec![1; BRICK_COLS as usize * self.brick_rows as usize];
    }

    /// Current frame snapshot for the UI / FFI mapping.
    ///
    /// Units: `ball_x`, `ball_y`, `paddle_x`, `paddle_w` are milli-units
    /// (×1000); `ball_vx`, `ball_vy` are milli-units/s; `speed` is whole
    /// units/s. `bricks` is alive 0/1, row-major from the top row.
    pub fn snapshot(&self) -> BreakoutSnapshot {
        BreakoutSnapshot {
            ball_x: self.ball_x,
            ball_y: self.ball_y,
            ball_vx: self.ball_vx,
            ball_vy: self.ball_vy,
            ball_stuck: self.ball_stuck,
            paddle_x: self.paddle_x,
            paddle_w: self.paddle_w,
            bricks: self.bricks.clone(),
            brick_cols: BRICK_COLS,
            brick_rows: self.brick_rows,
            lives: self.lives,
            level: self.level,
            target_level: self.target_level,
            speed: self.speed as u16,
            score: self.score,
            game_over: self.game_over,
            won: self.won,
            time_ms: self.time / 1000,
        }
    }

    /// Whether the run has ended (won or lost).
    pub fn game_over(&self) -> bool {
        self.game_over
    }

    /// Whether the run ended by clearing the final level.
    pub fn won(&self) -> bool {
        self.won
    }

    /// Current score.
    pub fn score(&self) -> u32 {
        self.score
    }

    /// Simulated microseconds elapsed (for input timestamping).
    pub fn time_micros(&self) -> u64 {
        self.time
    }
}

/// Top-left corner (milli-units) of brick `index`, row-major from row 0 (top).
fn brick_origin(index: usize) -> (i32, i32) {
    let col = (index as u8 % BRICK_COLS) as i32;
    let row = (index as u8 / BRICK_COLS) as i32;
    (
        (BRICK_MARGIN_X + col * (BRICK_W + BRICK_GAP_X)) * 1000,
        (BRICK_TOP_Y + row * BRICK_PITCH_Y) * 1000,
    )
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct BreakoutSnapshot {
    /// Ball centre x/y, milli-units (field 0..800_000 × 0..1_000_000).
    pub ball_x: i32,
    pub ball_y: i32,
    /// Ball velocity, milli-units/s (y positive downward).
    pub ball_vx: i32,
    pub ball_vy: i32,
    /// Ball riding the paddle, awaiting launch.
    pub ball_stuck: bool,
    /// Paddle centre x, milli-units.
    pub paddle_x: i32,
    /// Paddle width, milli-units.
    pub paddle_w: i32,
    /// Alive 0/1, row-major from the top row, len `brick_cols × brick_rows`.
    pub bricks: Vec<u8>,
    pub brick_cols: u8,
    pub brick_rows: u8,
    /// Balls remaining, including the one in play.
    pub lives: u8,
    pub level: u8,
    pub target_level: u8,
    /// Current ball speed, whole units/s.
    pub speed: u16,
    pub score: u32,
    pub game_over: bool,
    pub won: bool,
    pub time_ms: u64,
}

#[cfg(test)]
mod tests {
    use super::*;

    fn step_until(b: &mut Breakout, mut cond: impl FnMut(&Breakout) -> bool) {
        for _ in 0..20_000 {
            if cond(b) {
                return;
            }
            b.advance(STEP_MICROS);
        }
        panic!("condition not reached");
    }

    /// Leave only brick 0 (top-left) alive, ball below it flying up at it.
    fn one_brick_left(b: &mut Breakout) {
        for i in 0..b.bricks.len() {
            if i != 0 {
                b.bricks[i] = 0;
            }
        }
        b.ball_stuck = false;
        b.ball_x = 50_000; // brick 0 spans x 16_000..85_000
        b.ball_y = 150_000;
        b.ball_vx = 0;
        b.ball_vy = -200_000;
    }

    #[test]
    fn vertical_launch_and_wall_bounce() {
        let mut b = Breakout::new(1); // Medium: speed 410, level 1 (odd)
        b.input(BreakoutInput::Launch { micros: 0 });
        b.advance(STEP_MICROS);
        assert!(!b.ball_stuck);
        // Table index 6 (342, −940) scaled by speed 410.
        assert_eq!(b.ball_vx, 410 * 342);
        assert_eq!(b.ball_vy, 410 * -940);

        // Drive into the right wall: vx flips, position clamps inside.
        b.ball_x = FIELD_W_MILLI - BALL_R - 1000;
        b.ball_y = 500_000;
        b.advance(STEP_MICROS * 4);
        assert!(b.ball_vx < 0, "vx must flip at the right wall");
        assert!(b.ball_x <= FIELD_W_MILLI - BALL_R);
    }

    #[test]
    fn launch_direction_alternates_by_level_parity() {
        let mut b = Breakout::new(1);
        b.level = 2; // even level → table index 4 (−342, −940)
        b.input(BreakoutInput::Launch { micros: 0 });
        b.advance(STEP_MICROS);
        assert_eq!(b.ball_vx, 410 * -342);
        assert_eq!(b.ball_vy, 410 * -940);
    }

    #[test]
    fn paddle_centre_hit_goes_straight_up() {
        let mut b = Breakout::new(1);
        b.ball_stuck = false;
        b.ball_x = b.paddle_x;
        b.ball_y = 930_000;
        b.ball_vx = 0;
        b.ball_vy = 200_000;
        step_until(&mut b, |g| g.ball_vy < 0);
        // Table index 5 (0, −1000) at speed 410.
        assert_eq!(b.ball_vx, 0);
        assert_eq!(b.ball_vy, -410_000);
        assert_eq!(b.ball_y, STUCK_Y_MILLI, "ball sits just above the paddle");
    }

    #[test]
    fn paddle_edge_hit_uses_table_extremes() {
        // Left edge (offset −1) → index 0 (−866, −500); right edge → index 10.
        for (sign, expect_vx) in [(-1i32, 410 * -866), (1i32, 410 * 866)] {
            let mut b = Breakout::new(1);
            b.ball_stuck = false;
            b.ball_x = b.paddle_x + sign * (b.paddle_w / 2);
            b.ball_y = 930_000;
            b.ball_vx = 0;
            b.ball_vy = 200_000;
            step_until(&mut b, |g| g.ball_vy < 0);
            assert_eq!(b.ball_vx, expect_vx);
            assert_eq!(b.ball_vy, 410 * -500);
        }
    }

    #[test]
    fn brick_hit_destroys_scores_and_reflects() {
        let mut b = Breakout::new(1); // level 1: rows 5
        // Clear the column below brick 0 so the ball meets row 0 first.
        for r in 1..5 {
            b.bricks[r as usize * BRICK_COLS as usize] = 0;
        }
        b.ball_stuck = false;
        b.ball_x = 50_000;
        b.ball_y = 150_000;
        b.ball_vx = 0;
        b.ball_vy = -200_000;
        step_until(&mut b, |g| g.bricks[0] == 0);
        assert_eq!(b.score, 5 * 10, "row 0 pays rows×10");
        assert!(b.ball_vy > 0, "upward ball must reflect downward");
    }

    #[test]
    fn side_hit_reflects_x_not_y() {
        let mut b = Breakout::new(1);
        // Brick (row 2, col 3) = index 23; clear its left neighbour (22) so
        // the incoming ball (20 u wide) meets brick 23's left face first.
        b.bricks[22] = 0;
        b.ball_stuck = false;
        b.ball_x = 230_000; // brick 23 spans x 247_000..316_000, y 144_000..168_000
        b.ball_y = 156_000;
        b.ball_vx = 200_000;
        b.ball_vy = 0;
        step_until(&mut b, |g| g.bricks[23] == 0);
        assert!(b.ball_vx < 0, "vx must flip on a side hit");
        assert_eq!(b.ball_vy, 0, "vy unchanged on a side hit");
        assert_eq!(b.score, (5 - 2) * 10);
    }

    #[test]
    fn missed_ball_costs_life_and_resets_stuck() {
        let mut b = Breakout::new(1); // Medium: 4 lives
        b.ball_stuck = false;
        b.ball_x = 100_000; // far left of the paddle
        b.ball_y = 990_000;
        b.ball_vx = 0;
        b.ball_vy = 300_000;
        step_until(&mut b, |g| g.ball_stuck);
        assert_eq!(b.lives, 3);
        assert_eq!(b.ball_x, b.paddle_x);
        assert_eq!(b.ball_y, STUCK_Y_MILLI);
        assert!(!b.game_over());
    }

    #[test]
    fn last_life_lost_ends_run() {
        let mut b = Breakout::new(1);
        b.lives = 1;
        b.ball_stuck = false;
        b.ball_x = 100_000;
        b.ball_y = 990_000;
        b.ball_vx = 0;
        b.ball_vy = 300_000;
        step_until(&mut b, |g| g.game_over());
        assert!(b.game_over() && !b.won());
        // Terminal freeze: advance and input are no-ops.
        let frozen = b.snapshot();
        b.input(BreakoutInput::Launch { micros: b.time_micros() });
        b.advance(1_000_000);
        assert_eq!(b.snapshot(), frozen);
    }

    #[test]
    fn pointer_moves_paddle_with_speed_cap_and_clamp() {
        let mut b = Breakout::new(1);
        let start = b.paddle_x;
        b.input(BreakoutInput::Pointer { x_permille: 1000, micros: 0 });
        b.advance(100_000);
        assert!(b.paddle_x > start);
        // Chase cap 1000 u/s over 0.1 s = 100 u = 100_000 milli-units.
        assert!(b.paddle_x - start <= 100_000);
        b.advance(2_000_000);
        assert_eq!(b.paddle_x, FIELD_W_MILLI - b.paddle_w / 2);
        b.input(BreakoutInput::Pointer { x_permille: 0, micros: b.time_micros() });
        b.advance(2_000_000);
        assert_eq!(b.paddle_x, b.paddle_w / 2);
    }

    #[test]
    fn keyboard_hold_moves_and_pointer_yields() {
        let mut b = Breakout::new(1);
        b.input(BreakoutInput::Key { dir: BreakoutDir::Right, pressed: true, micros: 0 });
        b.advance(200_016); // exactly 48 steps
        // 750 u/s × 0.2 s = 150 u = 150_000 milli-units (48 × 3125/step).
        assert_eq!(b.paddle_x, 400_000 + 150_000);
        // Release, then a pointer sample takes over and chases left.
        let t = b.time_micros();
        b.input(BreakoutInput::Key { dir: BreakoutDir::Right, pressed: false, micros: t });
        b.input(BreakoutInput::Pointer { x_permille: 0, micros: t });
        b.advance(500_000);
        assert_eq!(b.paddle_x, b.paddle_w / 2);
    }

    #[test]
    fn clearing_level_advances_and_bonuses() {
        let mut b = Breakout::new(1); // Medium: lives 4, level 1
        one_brick_left(&mut b);
        step_until(&mut b, |g| g.level == 2);
        assert_eq!(b.brick_rows, 6, "rows = min(5 + level − 1, 8)");
        assert_eq!(b.bricks.len(), 60);
        assert!(b.bricks.iter().all(|&x| x == 1), "bricks rebuilt");
        assert_eq!(b.lives, 5, "bonus ball, capped at 5");
        assert!(b.ball_stuck);
        assert_eq!(b.ball_x, b.paddle_x);

        // Bonus is capped: already at 5 lives stays at 5.
        let mut b = Breakout::new(1);
        b.lives = 5;
        one_brick_left(&mut b);
        step_until(&mut b, |g| g.level == 2);
        assert_eq!(b.lives, 5);
    }

    #[test]
    fn clearing_final_level_wins() {
        let mut b = Breakout::new(1); // Medium: target level 4
        b.level = 4;
        b.rebuild_bricks();
        one_brick_left(&mut b);
        step_until(&mut b, |g| g.game_over());
        assert!(b.game_over() && b.won());
    }

    #[test]
    fn no_tunnelling_at_max_speed() {
        let mut b = Breakout::new(1);
        b.speed = MAX_SPEED; // 720 u/s → 3 u/step at 240 Hz
        // Bottom row of level 1 (row 4: y 208_000..232_000), col 5 centre.
        let idx = 4 * BRICK_COLS as usize + 5;
        b.ball_stuck = false;
        b.ball_x = 435_500;
        b.ball_y = 262_000;
        b.ball_vx = 0;
        b.ball_vy = -720_000;
        let mut destroyed = false;
        for _ in 0..100 {
            b.advance(STEP_MICROS);
            if b.bricks[idx] == 0 {
                destroyed = true;
                break;
            }
            // Per-step: the ball centre never crosses the brick's top edge,
            // i.e. it can never exit the far side of the brick.
            assert!(b.ball_y > 208_000, "ball tunneled above the brick: y={}", b.ball_y);
            assert!(b.ball_y - BALL_R >= 0 && b.ball_x + BALL_R <= FIELD_W_MILLI);
        }
        assert!(destroyed, "brick must be destroyed at max speed");
        assert!(b.ball_vy > 0, "ball reflects back down");
        assert_eq!(b.ball_y, 232_000 + BALL_R, "pushed out of the brick's bottom face");
    }

    #[test]
    fn chunking_independence() {
        let script = [
            BreakoutInput::Pointer { x_permille: 800, micros: 10_000 },
            BreakoutInput::Launch { micros: 50_000 },
            BreakoutInput::Pointer { x_permille: 200, micros: 600_000 },
            BreakoutInput::Key { dir: BreakoutDir::Right, pressed: true, micros: 900_000 },
            BreakoutInput::Key { dir: BreakoutDir::Right, pressed: false, micros: 1_100_000 },
            BreakoutInput::Pointer { x_permille: 500, micros: 1_500_000 },
            BreakoutInput::Launch { micros: 2_000_000 },
        ];
        let mut a = Breakout::with_difficulty(7, Difficulty::Hard);
        let mut c = Breakout::with_difficulty(7, Difficulty::Hard);
        for ev in script {
            a.input(ev);
            c.input(ev);
        }
        let total = 2_496_000u64;
        let mut elapsed = 0u64;
        while elapsed < total {
            a.advance(16_000);
            elapsed += 16_000;
        }
        c.advance(total);
        assert_eq!(a.snapshot(), c.snapshot());
        assert_eq!(a.time_micros(), c.time_micros());
        // Non-vacuous: the ball was launched and the game actually progressed.
        assert!(a.snapshot().score > 0 || !a.ball_stuck);
    }

    #[test]
    fn difficulty_table() {
        let e = Breakout::with_difficulty(1, Difficulty::Easy);
        assert_eq!(e.speed, 330);
        assert_eq!(e.paddle_w, 170_000);
        assert_eq!(e.lives, 5);
        assert_eq!(e.target_level, 3);

        let m = Breakout::new(1); // Medium default
        assert_eq!(m.speed, 410);
        assert_eq!(m.paddle_w, 145_000);
        assert_eq!(m.lives, 4);
        assert_eq!(m.target_level, 4);

        let h = Breakout::with_difficulty(1, Difficulty::Hard);
        assert_eq!(h.speed, 490);
        assert_eq!(h.paddle_w, 120_000);
        assert_eq!(h.lives, 3);
        assert_eq!(h.target_level, 5);

        for g in [&e, &m, &h] {
            assert_eq!(g.level, 1);
            assert_eq!(g.snapshot().brick_rows, 5);
            assert_eq!(g.bricks.len(), 50);
            assert!(g.ball_stuck);
        }
    }

    #[test]
    fn brick_layout_fits_field() {
        assert_eq!(BRICK_W, 69);
        let (last_x, _) = brick_origin(9);
        assert_eq!(last_x + BRICK_W * 1000, 778_000);
        assert!(last_x + BRICK_W * 1000 <= FIELD_W_MILLI);
        assert_eq!(rows_for_level(1), 5);
        assert_eq!(rows_for_level(4), 8);
        assert_eq!(rows_for_level(100), 8);
        // Bottom of the 8th row stays far above the paddle.
        assert_eq!(BRICK_TOP_Y + 7 * BRICK_PITCH_Y + BRICK_H, 328);
    }

    #[test]
    fn rng_is_seeded_but_unused_in_v1() {
        // Fixed layouts: the seed must not change the opening frame.
        let a = Breakout::new(1);
        let b = Breakout::new(999);
        assert_eq!(a.snapshot(), b.snapshot());
    }
}
