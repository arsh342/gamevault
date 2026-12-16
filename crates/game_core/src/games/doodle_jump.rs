//! Doodle Jump: auto-bouncing jumper steered left/right, platforms rising
//! endlessly, death by falling below the camera. Wave 7 candidate #12
//! (`tasks/wave7-candidates.md`, Doodle Jump section; cross-cutting arcade
//! design §C1/C6 of `tasks/wave5-arcade-specs.md`).
//!
//! Fixed-step simulation at 120 Hz with a carried remainder (the Flappy
//! pattern, spec §C5.2): `advance(dt)` runs whole `STEP_MICROS` steps
//! regardless of how the caller chunks time, so sliced and single advances
//! end in identical states. Timestamped inputs are applied at the top of
//! the first step whose interval ends at or after their timestamp, before
//! that step's physics. No floating point anywhere in the sim (§C5.3).
//!
//! Units and sign conventions (the integrator maps these onto the FFI
//! `ArcadeView::DoodleJump` variant; see the candidate sketch in
//! `wave7-candidates.md`):
//! - The logical screen is 1000x1000 permille. The player auto-bounces: a
//!   normal platform always relaunches it upward at `BOUNCE_VY`.
//! - World height is measured **upward** from the starting platform's top
//!   (world `y = 0` there, increasing up). Internal world positions are
//!   milli-permille (`*_e3`, x1000) in `i64` because the climb is unbounded;
//!   velocities are milli-permille/s in `i32` (bounded by the clamps).
//! - `vy` is **positive = rising**, negative = falling. Note this is the
//!   opposite sign of Flappy's `bird_vy` (whose screen-space y points down);
//!   Doodle Jump's world axis points up, so the sign follows the axis.
//! - `player_x` is the player centre, permille `0..1000`, wrapping at the
//!   screen edges (and colliding through the wrap). `player_y` is the
//!   player centre in permille **from the top of the screen** (`0..=1000`);
//!   it must be screen-relative because the candidate types it `u16` while
//!   the climb (`camera_y`, `height`) is unbounded `u32`.
//! - `camera_y` is the absolute world height (permille) of the screen's
//!   bottom edge. The camera only ever moves up. `height`/`score` is the
//!   highest feet position reached, in permille above the start platform.
//! - Platform `x`/`w` are permille left edge/width across the screen;
//!   platform `y` is the absolute world height of its top (same axis as
//!   `camera_y`, so screen-top permille = `1000 - (y - camera_y)`).
//!   `kind`: `0` normal (bounces), `1` broken (breaks away on landing and
//!   does not bounce; removed from the next snapshot).
//!
//! Input (Breakout precedent, spec §C6): `Pointer{x_permille}` sets a chase
//! target across the screen width (`y` is ignored by the FFI mapping);
//! held `Key` Left/Right moves at the steer speed and clears any pointer
//! target. There is no `Press`: bouncing is automatic and the candidate's
//! `ArcadeView` has no Ready phase, so play starts bouncing immediately.
//!
//! Platform generation is seeded (`GameRng`, §C5.4): each new platform
//! draws, in order, its vertical gap, its `x`, and its broken roll. Gaps
//! and widths come from the difficulty table; the broken chance ramps with
//! height bands (v1 scope: normal + broken platforms only — no monsters,
//! springs or shooting, which are v2 per the candidate).

use crate::rng::GameRng;
use crate::session::Difficulty;
use rand::RngExt;
use std::collections::VecDeque;

/// 120 Hz fixed step (~8333 us), like Flappy.
pub const STEP_MICROS: u64 = 8_333;
/// Logical screen edge, permille (both axes).
pub const FIELD: i32 = 1000;
/// Platform kind: bounces the player upward.
pub const KIND_NORMAL: u8 = 0;
/// Platform kind: breaks away when landed on, no bounce.
pub const KIND_BROKEN: u8 = 1;
/// Gravity, permille/s^2 (all difficulties).
pub const GRAVITY: i32 = 2200;
/// Auto-bounce impulse: upward velocity set on landing, permille/s.
pub const BOUNCE_VY: i32 = 1050;
/// Terminal falling velocity (magnitude), permille/s.
pub const MAX_FALL: i32 = 1200;
/// Player half-width, permille (centre to edge).
pub const PLAYER_HALF_W: i32 = 30;
/// Player half-height, permille (centre to feet/head).
pub const PLAYER_HALF_H: i32 = 20;
/// Horizontal steer speed (pointer chase cap and held keys), permille/s.
pub const STEER_SPEED: i32 = 700;

const E3: i64 = 1000;
const FIELD_E3: i64 = FIELD as i64 * E3;
const PLAYER_HALF_W_E3: i64 = PLAYER_HALF_W as i64 * E3;
const PLAYER_HALF_H_E3: i64 = PLAYER_HALF_H as i64 * E3;
/// Gravity gained per step, milli-permille/s: 2200*1000*8333/1_000_000
/// truncated (18_332.6 -> 18_332). Fixed-step, so identical everywhere.
const GRAVITY_PER_STEP_E3: i32 = 18_332;
const BOUNCE_VY_E3: i32 = BOUNCE_VY * E3 as i32;
const MAX_FALL_E3: i32 = MAX_FALL * E3 as i32;
/// Steer distance per step, milli-permille: 700*1000*8333/1_000_000
/// truncated (5_833.1 -> 5_833).
const STEER_PER_STEP_E3: i64 = 5_833;
/// Camera keeps the player at most this far above the screen bottom
/// (permille): rising past 600 above the bottom drags the camera up.
const CAMERA_ANCHOR_E3: i64 = 600 * E3;
/// Platforms are generated up to this far above the camera bottom, so the
/// visible screen is always fully populated.
const GENERATE_AHEAD: u32 = 1200;
/// Platforms are pruned this far below the camera bottom (permille).
const PRUNE_BELOW_E3: i64 = 100 * E3;
/// Starting platform: a wide normal platform at world height 0.
const START_X: u16 = 350;
const START_W: u16 = 300;

/// Timestamped steering input. Only `Pointer` and held `Key` exist
/// (FFI `ArcadeAction::Pointer` / `ArcadeAction::Key`, Breakout mapping).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum DoodleJumpInput {
    /// Chase target for the player centre, permille across the width
    /// (values above 1000 clamp). `y` is not carried: it is ignored.
    Pointer { x_permille: u16, micros: u64 },
    /// Held steer key. `pressed == false` is key-up.
    Key { dir: DoodleJumpDir, pressed: bool, micros: u64 },
}

impl DoodleJumpInput {
    fn micros(&self) -> u64 {
        match *self {
            DoodleJumpInput::Pointer { micros, .. } | DoodleJumpInput::Key { micros, .. } => micros,
        }
    }
}

/// Horizontal steer keys. Up/Down have no meaning for Doodle Jump and are
/// rejected by the FFI layer before they reach the core.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum DoodleJumpDir {
    Left,
    Right,
}

/// One platform in the sim. `y` is the absolute world height (permille,
/// upward) of its top; `x`/`w` are permille across the screen.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct Platform {
    x: u16,
    y: u32,
    w: u16,
    kind: u8,
}

/// Snapshot platform for the bridge (candidate `ArcadePlatform` sketch:
/// `x, y, w, kind`). `y` is absolute world permille, same axis as
/// `camera_y`; the UI derives screen position from the two.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct DoodleJumpPlatformView {
    pub x: u16,
    pub y: u32,
    pub w: u16,
    /// `KIND_NORMAL` (0) or `KIND_BROKEN` (1).
    pub kind: u8,
}

/// One committed frame for the UI, fields in candidate order.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct DoodleJumpSnapshot {
    /// Player centre x, permille `0..1000`, wrapping.
    pub player_x: u16,
    /// Player centre y, permille from the screen top (`0..=1000`).
    pub player_y: u16,
    /// Vertical velocity, permille/s (positive = rising).
    pub vy: i32,
    /// Absolute world height (permille) of the screen bottom edge.
    pub camera_y: u32,
    pub platforms: Vec<DoodleJumpPlatformView>,
    /// Highest feet position reached, permille above the start.
    pub height: u32,
    /// Always equal to `height` (score = height).
    pub score: u32,
    pub game_over: bool,
    /// Always false: Doodle Jump has no winning end state.
    pub won: bool,
    pub time_micros: u64,
    pub time_ms: u64,
}

/// Per-difficulty generation parameters (see `with_difficulty`).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct Params {
    platform_w: u16,
    gap_lo: u32,
    gap_hi: u32,
    /// Height (permille) where broken platforms start appearing.
    broken_start: u32,
    /// Height where the broken chance reaches `broken_max`.
    broken_full: u32,
    /// Broken chance at/above `broken_full`, permille (0..1000).
    broken_max: u32,
}

/// Broken-platform chance (permille) for a platform at height `y`: zero
/// below the band start, `broken_max` at/above the band full height,
/// linearly interpolated between (integer math).
fn broken_chance_permille(params: &Params, y: u32) -> u32 {
    if y <= params.broken_start {
        return 0;
    }
    if y >= params.broken_full {
        return params.broken_max;
    }
    let span = (params.broken_full - params.broken_start) as u64;
    ((y - params.broken_start) as u64 * params.broken_max as u64 / span) as u32
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct DoodleJump {
    /// Player centre x, milli-permille, always wrapped to `0..FIELD_E3`.
    x_e3: i64,
    /// Player centre world height, milli-permille (up positive).
    y_e3: i64,
    /// Vertical velocity, milli-permille/s (positive = rising).
    vy_e3: i32,
    /// Pointer chase target (player centre, milli-permille), if any.
    pointer_target_e3: Option<i64>,
    held_left: bool,
    held_right: bool,
    /// Platforms bottom-up (ascending `y`); generation appends upward.
    platforms: Vec<Platform>,
    /// Absolute world height (milli-permille) of the screen bottom edge.
    camera_e3: i64,
    /// Highest feet position reached, milli-permille (starts at 0).
    peak_feet_e3: i64,
    params: Params,
    score_height: u32,
    game_over: bool,
    rng: GameRng,
    /// Simulated microseconds elapsed (whole steps only; the sub-step
    /// remainder lives in `remainder_micros`).
    time: u64,
    remainder_micros: u64,
    inputs: VecDeque<DoodleJumpInput>,
}

impl DoodleJump {
    /// Medium difficulty (test/default constructor).
    pub fn new(seed: u64) -> Self {
        Self::with_difficulty(seed, Difficulty::Medium)
    }

    /// Production constructor. Difficulty selects generation parameters
    /// only; gravity, bounce impulse and steer speed are identical across
    /// difficulties. The candidate spec ships no difficulty table, so this
    /// follows the wave-5 §C4 pattern (Flappy-style param table):
    ///
    /// |          | platform w | vertical gap | broken band start..full | broken max |
    /// |----------|-----------:|-------------:|------------------------:|-----------:|
    /// | Easy     |        190 |     80..=120 |           1500..=6000 |      25% |
    /// | Medium   |        160 |    95..=140 |           1000..=5000 |      35% |
    /// | Hard     |        130 |   110..=165 |            500..=4000 |      45% |
    ///
    /// (widths/gaps in permille, heights in permille climbed). The bounce
    /// apex (~246 permille) clears even the largest Hard gap. The starting
    /// platform is always the wide `START_W` platform at height 0.
    pub fn with_difficulty(seed: u64, difficulty: Difficulty) -> Self {
        let params = match difficulty {
            Difficulty::Easy => Params {
                platform_w: 190,
                gap_lo: 80,
                gap_hi: 120,
                broken_start: 1500,
                broken_full: 6000,
                broken_max: 250,
            },
            Difficulty::Medium => Params {
                platform_w: 160,
                gap_lo: 95,
                gap_hi: 140,
                broken_start: 1000,
                broken_full: 5000,
                broken_max: 350,
            },
            Difficulty::Hard => Params {
                platform_w: 130,
                gap_lo: 110,
                gap_hi: 165,
                broken_start: 500,
                broken_full: 4000,
                broken_max: 450,
            },
        };
        let mut game = Self {
            x_e3: 500 * E3,
            y_e3: PLAYER_HALF_H_E3,
            vy_e3: BOUNCE_VY_E3,
            pointer_target_e3: None,
            held_left: false,
            held_right: false,
            platforms: vec![Platform { x: START_X, y: 0, w: START_W, kind: KIND_NORMAL }],
            camera_e3: 0,
            peak_feet_e3: 0,
            params,
            score_height: 0,
            game_over: false,
            rng: crate::rng::seeded(seed),
            time: 0,
            remainder_micros: 0,
            inputs: VecDeque::new(),
        };
        game.generate_until(GENERATE_AHEAD);
        game
    }

    /// Alias matching the alternate name in spec §C4.
    pub fn new_with_difficulty(seed: u64, difficulty: Difficulty) -> Self {
        Self::with_difficulty(seed, difficulty)
    }

    /// Queue a steering event at a sim-relative timestamp (sorted insert,
    /// Stackfall/Flappy pattern). No-op once the game is over (§C5.5).
    pub fn input(&mut self, ev: DoodleJumpInput) {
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

    fn apply_input(&mut self, ev: DoodleJumpInput) {
        if self.game_over {
            return;
        }
        match ev {
            DoodleJumpInput::Pointer { x_permille, .. } => {
                let target = (x_permille.min(FIELD as u16) as i64 * E3).rem_euclid(FIELD_E3);
                self.pointer_target_e3 = Some(target);
            }
            DoodleJumpInput::Key { dir, pressed, .. } => match dir {
                DoodleJumpDir::Left => self.held_left = pressed,
                DoodleJumpDir::Right => self.held_right = pressed,
            },
        }
    }

    fn step(&mut self) {
        // Horizontal steering first: held keys win and clear any pointer
        // target (Breakout precedent); both keys held cancel out.
        if self.held_left || self.held_right {
            self.pointer_target_e3 = None;
            let dir = self.held_right as i64 - self.held_left as i64;
            self.x_e3 = (self.x_e3 + dir * STEER_PER_STEP_E3).rem_euclid(FIELD_E3);
        } else if let Some(target) = self.pointer_target_e3 {
            // Shortest wrapped path to the target, capped per step.
            let delta = (target - self.x_e3 + FIELD_E3 / 2).rem_euclid(FIELD_E3) - FIELD_E3 / 2;
            let move_e3 = delta.clamp(-STEER_PER_STEP_E3, STEER_PER_STEP_E3);
            self.x_e3 = (self.x_e3 + move_e3).rem_euclid(FIELD_E3);
        }

        // Vertical: gravity with terminal velocity, then integrate
        // (integer milliunit math, truncating division as Flappy).
        let prev_feet_e3 = self.y_e3 - PLAYER_HALF_H_E3;
        self.vy_e3 = (self.vy_e3 - GRAVITY_PER_STEP_E3).max(-MAX_FALL_E3);
        self.y_e3 += (self.vy_e3 as i64 * STEP_MICROS as i64 / 1_000_000) as i64;
        let new_feet_e3 = self.y_e3 - PLAYER_HALF_H_E3;

        // One-way platform collision, only while falling: the feet crossed
        // the platform top this step (prev at/above it, now at/below it)
        // and the player horizontally overlaps it (through the wrap). The
        // highest crossed platform wins; normal bounces, broken breaks.
        if self.vy_e3 < 0 {
            match self.landed_platform(prev_feet_e3, new_feet_e3) {
                Some((index, top_e3)) => {
                    if self.platforms[index].kind == KIND_BROKEN {
                        self.platforms.remove(index);
                    } else {
                        self.y_e3 = top_e3 + PLAYER_HALF_H_E3;
                        self.vy_e3 = BOUNCE_VY_E3;
                    }
                }
                None => {}
            }
        }

        // Camera only moves up, dragging when the player rises more than
        // the anchor distance above the screen bottom.
        let above_bottom = self.y_e3 - self.camera_e3;
        if above_bottom > CAMERA_ANCHOR_E3 {
            self.camera_e3 = self.y_e3 - CAMERA_ANCHOR_E3;
        }

        // Score = height: the highest feet position reached.
        let feet_e3 = self.y_e3 - PLAYER_HALF_H_E3;
        if feet_e3 > self.peak_feet_e3 {
            self.peak_feet_e3 = feet_e3;
        }
        self.score_height = (self.peak_feet_e3 / E3).max(0) as u32;

        // Prune what's well below the screen, generate what's above it.
        let prune_below = self.camera_e3 - PRUNE_BELOW_E3;
        self.platforms.retain(|p| (p.y as i64 * E3) >= prune_below);
        let camera_permille = (self.camera_e3 / E3).max(0) as u32;
        let target = camera_permille.saturating_add(GENERATE_AHEAD);
        self.generate_until(target);

        // Death: the player centre fell below the screen bottom.
        if self.y_e3 < self.camera_e3 {
            self.game_over = true;
        }
    }

    /// Highest platform whose top the feet crossed downward this step and
    /// which horizontally overlaps the player: `(index, top_e3)`.
    fn landed_platform(&self, prev_feet_e3: i64, new_feet_e3: i64) -> Option<(usize, i64)> {
        let mut best: Option<(usize, i64)> = None;
        for (index, platform) in self.platforms.iter().enumerate() {
            let top_e3 = platform.y as i64 * E3;
            if top_e3 < new_feet_e3 || top_e3 > prev_feet_e3 {
                continue;
            }
            if !self.overlaps(platform) {
                continue;
            }
            if best.is_none_or(|(_, best_top)| top_e3 > best_top) {
                best = Some((index, top_e3));
            }
        }
        best
    }

    /// Horizontal overlap between the player interval and the platform
    /// interval, checked at shifts -FIELD/0/+FIELD so edges wrap.
    fn overlaps(&self, platform: &Platform) -> bool {
        let plat_lo = platform.x as i64 * E3;
        let plat_hi = plat_lo + platform.w as i64 * E3;
        [-FIELD_E3, 0, FIELD_E3].iter().any(|&shift| {
            let centre = self.x_e3 + shift;
            centre + PLAYER_HALF_W_E3 >= plat_lo && centre - PLAYER_HALF_W_E3 <= plat_hi
        })
    }

    /// Generate platforms (ascending) until the highest top is at or past
    /// `target_y` (absolute world permille). Draw order per platform:
    /// gap, x, broken roll — all from the seeded `GameRng`.
    fn generate_until(&mut self, target_y: u32) {
        if self.platforms.is_empty() {
            // Defensive: generation keys off the last platform, so an empty
            // list would stall it forever. Seed at the base of the
            // generate-ahead window (the camera bottom in `step()`).
            let base_y = target_y.saturating_sub(GENERATE_AHEAD);
            self.platforms.push(Platform { x: START_X, y: base_y, w: START_W, kind: KIND_NORMAL });
        }
        while self.platforms.last().is_some_and(|p| p.y < target_y) {
            let prev_y = self.platforms.last().map_or(0, |p| p.y);
            let gap = self.rng.random_range(self.params.gap_lo..=self.params.gap_hi);
            let y = prev_y.saturating_add(gap);
            let max_x = 1000u16.saturating_sub(self.params.platform_w);
            let x = self.rng.random_range(0..=max_x);
            let chance = broken_chance_permille(&self.params, y);
            let kind =
                if self.rng.random_range(0..1000u32) < chance { KIND_BROKEN } else { KIND_NORMAL };
            self.platforms.push(Platform { x, y, w: self.params.platform_w, kind });
        }
    }

    /// Current frame for the UI / FFI conversion.
    pub fn snapshot(&self) -> DoodleJumpSnapshot {
        let rel_e3 = self.y_e3 - self.camera_e3;
        let y_from_top_e3 = FIELD_E3 - rel_e3;
        DoodleJumpSnapshot {
            player_x: (self.x_e3 / E3).clamp(0, FIELD as i64) as u16,
            player_y: (y_from_top_e3 / E3).clamp(0, FIELD as i64) as u16,
            vy: self.vy_e3 / E3 as i32,
            camera_y: (self.camera_e3 / E3).max(0) as u32,
            platforms: self
                .platforms
                .iter()
                .map(|p| DoodleJumpPlatformView { x: p.x, y: p.y, w: p.w, kind: p.kind })
                .collect(),
            height: self.score_height,
            score: self.score_height,
            game_over: self.game_over,
            won: false,
            time_micros: self.time,
            time_ms: self.time / 1000,
        }
    }

    pub fn game_over(&self) -> bool {
        self.game_over
    }

    /// Doodle Jump never wins (endless height chase).
    pub fn won(&self) -> bool {
        false
    }

    /// Score = height climbed, permille above the start platform.
    pub fn score(&self) -> u32 {
        self.score_height
    }

    /// Time of the last whole step (for input timestamping by the session).
    pub fn time_micros(&self) -> u64 {
        self.time
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn falling_onto(platform: Platform, x_e3: i64, y_e3: i64) -> DoodleJump {
        // Player centred over `platform`, falling fast just above its top.
        let mut g = DoodleJump::new(5);
        g.platforms = vec![platform];
        g.x_e3 = x_e3;
        g.y_e3 = y_e3;
        g.vy_e3 = -MAX_FALL_E3;
        g.camera_e3 = 0;
        g.pointer_target_e3 = None;
        g
    }

    #[test]
    fn initial_state_starts_bouncing() {
        let g = DoodleJump::new(1);
        let snap = g.snapshot();
        assert_eq!(snap.player_x, 500);
        assert_eq!(snap.player_y, 980, "centre 20 permille above the bottom");
        assert_eq!(snap.vy, BOUNCE_VY, "starts already bouncing upward");
        assert_eq!(snap.camera_y, 0);
        assert_eq!(snap.height, 0);
        assert_eq!(snap.score, 0);
        assert!(!snap.game_over && !snap.won);
        assert_eq!(
            snap.platforms[0],
            DoodleJumpPlatformView { x: START_X, y: 0, w: START_W, kind: KIND_NORMAL }
        );
        assert!(snap.platforms.len() > 3, "initial screen is populated");
        assert!(snap.platforms.windows(2).all(|w| w[0].y < w[1].y), "ascending tops");
        assert!(snap.platforms.last().is_some_and(|p| p.y >= GENERATE_AHEAD));
    }

    #[test]
    fn normal_platform_bounces_when_falling_onto_it() {
        // Feet start 5 permille above the top; one step at max fall moves
        // ~10 permille, crossing the top within the step.
        let platform = Platform { x: 400, y: 500, w: 200, kind: KIND_NORMAL };
        let mut g = falling_onto(platform, 500_000, 500_000 + PLAYER_HALF_H_E3 + 5_000);
        g.advance(STEP_MICROS);
        assert_eq!(g.vy_e3, BOUNCE_VY_E3, "landing relaunches at bounce velocity");
        assert_eq!(g.y_e3 - PLAYER_HALF_H_E3, 500_000, "feet rest on the platform top");
        assert_eq!(g.snapshot().vy, BOUNCE_VY);
        assert!(!g.game_over());
        assert!(
            g.platforms.iter().any(|p| p.y == 500 && p.kind == KIND_NORMAL),
            "normal platform survives the bounce"
        );
    }

    #[test]
    fn rising_passes_through_platform_one_way() {
        let mut g = DoodleJump::new(5);
        g.platforms = vec![Platform { x: 400, y: 500, w: 200, kind: KIND_NORMAL }];
        g.x_e3 = 500_000;
        // Feet just below the top, rising fast: crosses upward this step.
        g.y_e3 = 500_000 + PLAYER_HALF_H_E3 - 5_000;
        g.vy_e3 = BOUNCE_VY_E3;
        g.camera_e3 = 0;
        g.advance(STEP_MICROS);
        assert!(
            g.vy_e3 < BOUNCE_VY_E3 && g.vy_e3 > 0,
            "still rising, no collision from below: vy={}",
            g.vy_e3
        );
        assert!(g.y_e3 - PLAYER_HALF_H_E3 > 500_000, "feet passed above the top");
        assert!(
            g.platforms.iter().any(|p| p.y == 500 && p.kind == KIND_NORMAL),
            "platform untouched"
        );
    }

    #[test]
    fn broken_platform_breaks_without_bouncing() {
        let platform = Platform { x: 400, y: 500, w: 200, kind: KIND_BROKEN };
        let mut g = falling_onto(platform, 500_000, 500_000 + PLAYER_HALF_H_E3 + 5_000);
        g.advance(STEP_MICROS);
        assert!(g.vy_e3 < 0, "no bounce off a broken platform: vy={}", g.vy_e3);
        assert!(!g.game_over(), "player still above the camera bottom");
        assert!(g.platforms.iter().all(|p| p.y != 500), "broken platform is gone");
    }

    #[test]
    fn horizontal_wrap_with_held_keys() {
        let mut g = DoodleJump::new(3);
        g.x_e3 = 995_000;
        g.input(DoodleJumpInput::Key { dir: DoodleJumpDir::Right, pressed: true, micros: 0 });
        g.advance(STEP_MICROS * 4); // ~23 permille right: crosses the edge
        assert!(g.x_e3 < 30_000, "wrapped to the left side: x_e3={}", g.x_e3);
        assert!(g.snapshot().player_x < 30);

        let mut left = DoodleJump::new(3);
        left.x_e3 = 5_000;
        left.input(DoodleJumpInput::Key { dir: DoodleJumpDir::Left, pressed: true, micros: 0 });
        left.advance(STEP_MICROS * 4);
        assert!(left.x_e3 > 970_000, "wrapped to the right side: x_e3={}", left.x_e3);
    }

    #[test]
    fn collision_overlaps_through_the_wrap() {
        // Platform hugging the right edge; player wrapping at the left.
        let platform = Platform { x: 900, y: 500, w: 100, kind: KIND_NORMAL };
        let mut g = falling_onto(platform, 10_000, 500_000 + PLAYER_HALF_H_E3 + 5_000);
        g.vy_e3 = -MAX_FALL_E3;
        g.advance(STEP_MICROS);
        assert_eq!(g.vy_e3, BOUNCE_VY_E3, "left-edge player lands on right-edge platform");
    }

    #[test]
    fn pointer_chase_shortest_wrap_and_speed_cap() {
        let mut g = DoodleJump::new(3);
        g.x_e3 = 50_000;
        g.input(DoodleJumpInput::Pointer { x_permille: 950, micros: 0 });
        g.advance(STEP_MICROS);
        assert_eq!(
            g.x_e3,
            50_000 - STEER_PER_STEP_E3,
            "chases left through the wrap, capped per step"
        );

        // Held key overrides (and clears) the pointer target.
        g.input(DoodleJumpInput::Key {
            dir: DoodleJumpDir::Right,
            pressed: true,
            micros: g.time_micros(),
        });
        g.advance(STEP_MICROS);
        assert_eq!(g.x_e3, 50_000, "held right cancels the wrapped leftward chase");

        // After key-up the cleared pointer target does not resume.
        g.input(DoodleJumpInput::Key {
            dir: DoodleJumpDir::Right,
            pressed: false,
            micros: g.time_micros(),
        });
        g.advance(STEP_MICROS * 10);
        assert_eq!(g.x_e3, 50_000, "no residual pointer chase after held override");
    }

    #[test]
    fn camera_only_moves_up_and_height_is_score() {
        // Player high above the anchor: one step drags the camera up so
        // the centre sits exactly CAMERA_ANCHOR above the bottom.
        let mut g = DoodleJump::new(3);
        g.platforms.clear(); // isolate camera physics from platform bounces
        g.y_e3 = 900_000;
        g.vy_e3 = BOUNCE_VY_E3;
        g.camera_e3 = 0;
        g.advance(STEP_MICROS);
        assert!(g.camera_e3 > 0, "camera followed upward");
        assert_eq!(g.y_e3 - g.camera_e3, CAMERA_ANCHOR_E3, "centre sits at the anchor");
        let cam = g.camera_e3;
        // Falling back below the anchor must not drag the camera down.
        g.vy_e3 = -MAX_FALL_E3;
        g.advance(STEP_MICROS * 5);
        assert!(!g.game_over(), "still well above the camera bottom");
        assert_eq!(g.camera_e3, cam, "camera never moves down");
        // Height/score track the highest feet position reached.
        assert_eq!(g.score(), g.snapshot().height);
        assert!(g.score() > 0);
    }

    #[test]
    fn fall_below_camera_dies_and_freezes() {
        let mut g = DoodleJump::new(3);
        g.platforms.clear();
        g.y_e3 = 100_000;
        g.camera_e3 = 150_000;
        g.vy_e3 = -MAX_FALL_E3;
        g.advance(STEP_MICROS * 30);
        assert!(g.game_over() && !g.won(), "centre below the camera bottom is death");
        assert_eq!(g.snapshot().player_y, 1000, "clamped at the screen bottom");
        let frozen = g.snapshot();
        g.input(DoodleJumpInput::Pointer { x_permille: 0, micros: g.time_micros() });
        g.advance(1_000_000);
        assert_eq!(g.snapshot(), frozen, "terminal freeze");
    }

    #[test]
    fn deterministic_generation_and_gap_invariants() {
        let a = DoodleJump::new_with_difficulty(42, Difficulty::Medium).snapshot();
        let b = DoodleJump::new_with_difficulty(42, Difficulty::Medium).snapshot();
        assert_eq!(a.platforms, b.platforms, "same seed, same ladder");
        for pair in a.platforms.windows(2) {
            let gap = pair[1].y - pair[0].y;
            assert!((95..=140).contains(&gap), "Medium gap {gap} in range");
        }
        for platform in &a.platforms[1..] {
            assert_eq!(platform.w, 160, "Medium width");
            assert!(platform.x as u32 + platform.w as u32 <= 1000, "fully on screen");
            assert!(platform.kind == KIND_NORMAL || platform.kind == KIND_BROKEN);
        }
    }

    #[test]
    fn difficulty_table() {
        for (diff, width) in
            [(Difficulty::Easy, 190u16), (Difficulty::Medium, 160), (Difficulty::Hard, 130)]
        {
            let g = DoodleJump::with_difficulty(9, diff);
            assert!(g.platforms.iter().skip(1).all(|p| p.w == width), "{diff:?} width {width}");
            assert_eq!(g.platforms[0].w, START_W, "start platform is always wide");
        }
        assert_eq!(DoodleJump::new(9).params.platform_w, 160, "new() defaults to Medium");
        assert_eq!(DoodleJump::new_with_difficulty(9, Difficulty::Easy).params.platform_w, 190);
    }

    #[test]
    fn broken_chance_ramps_by_height_band() {
        let params = Params {
            platform_w: 160,
            gap_lo: 95,
            gap_hi: 140,
            broken_start: 1000,
            broken_full: 5000,
            broken_max: 350,
        };
        assert_eq!(broken_chance_permille(&params, 0), 0);
        assert_eq!(broken_chance_permille(&params, 1000), 0, "band start is still zero");
        let mid = broken_chance_permille(&params, 3000);
        assert_eq!(mid, 175, "halfway up the band is half the max chance");
        assert_eq!(broken_chance_permille(&params, 5000), 350);
        assert_eq!(broken_chance_permille(&params, 999_999), 350);

        // Above the full height, some seed in a small search spawns a
        // broken platform (Whack golden-spawn style seed search).
        let mut saw_broken_above_full = false;
        for seed in 0..20u64 {
            let mut g = DoodleJump::with_difficulty(seed, Difficulty::Medium);
            g.generate_until(8000);
            if g.platforms.iter().any(|p| p.y >= 5000 && p.kind == KIND_BROKEN) {
                saw_broken_above_full = true;
                break;
            }
        }
        assert!(saw_broken_above_full, "broken platforms spawn in the high band");
    }

    #[test]
    fn chunking_independence() {
        // Same absolute input timestamps: one long advance vs 16 ms
        // slices over 2 s must end in the identical snapshot.
        fn script(g: &mut DoodleJump) {
            g.input(DoodleJumpInput::Pointer { x_permille: 200, micros: 0 });
            g.input(DoodleJumpInput::Key {
                dir: DoodleJumpDir::Right,
                pressed: true,
                micros: 500_000,
            });
            g.input(DoodleJumpInput::Key {
                dir: DoodleJumpDir::Right,
                pressed: false,
                micros: 900_000,
            });
            g.input(DoodleJumpInput::Pointer { x_permille: 800, micros: 1_200_000 });
        }
        let mut whole = DoodleJump::new(11);
        script(&mut whole);
        whole.advance(2_000_000);

        let mut sliced = DoodleJump::new(11);
        script(&mut sliced);
        for _ in 0..125 {
            sliced.advance(16_000);
        }
        assert_eq!(whole.snapshot(), sliced.snapshot());
        assert_eq!(whole.time_micros(), sliced.time_micros());
    }

    #[test]
    fn platforms_regenerate_if_emptied() {
        // Generation must not stall forever on an empty platform list
        // (generate_until keyed off `platforms.last()`).
        let mut g = DoodleJump::new(3);
        g.platforms.clear();
        g.advance(STEP_MICROS);
        assert!(!g.platforms.is_empty(), "platforms must regenerate from empty");
        assert!(
            g.platforms.last().is_some_and(|p| p.y >= GENERATE_AHEAD),
            "generation must reach the generate-ahead target"
        );
    }
}
