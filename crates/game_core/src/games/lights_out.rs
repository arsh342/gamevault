//! Lights Out: press a light to toggle it and its orthogonal neighbours;
//! turn every light off to win.
//!
//! A 1-seat `Rules` game (Hanoi/Hangman precedent), so it plugs into the
//! turn-game session/ViewModel pattern. Seat 0 is the only player; there is
//! no loss condition and no move limit — undo and restart are the session's
//! job.
//!
//! # State and moves
//! A fixed 5×5 board (row-major, [`CELLS`] cells). A move is the pressed
//! cell, `0..25`; encoding is the identity, validated to `< 25`. The
//! scramble presses are made at construction only (see below), so replaying
//! the move log rebuilds a game byte-for-byte.
//!
//! # Randomness
//! Construction-only SplitMix64 (the step Hangman/Pig carry): start all-off,
//! apply the level's scramble count of random presses, and re-scramble from
//! all-off while the result is still solved (the RNG keeps advancing between
//! attempts). Scrambling by pressing guarantees a solution exists —
//! replaying the same presses solves it — unlike toggling random cells.
//! `presses` counts only [`Rules::apply`] presses, never scramble presses.

use crate::rng::derive_seed;
use crate::rules::{Outcome, Rules, Seat};

/// Cells on the fixed 5×5 board.
pub const CELLS: usize = 25;

/// Scramble press counts by level: Easy, Medium, Hard.
pub const SCRAMBLE_COUNTS: [u8; 3] = [4, 8, 12];

/// Fixed seed [`LightsOut::new`] deals from via [`Default`], so a
/// default-constructed game is still a playable, deterministic board
/// (Pig precedent).
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

/// Next SplitMix64 output, advancing `rng_state` (the same step and
/// finaliser as Pig's dice and [`crate::rng::derive_seed`]).
fn next_u64(rng_state: &mut u64) -> u64 {
    *rng_state = rng_state.wrapping_add(0x9E37_79B9_7F4A_7C15);
    let mut z = *rng_state;
    z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    z ^ (z >> 31)
}

/// Toggles `cell` and its orthogonal neighbours in `lights`.
fn toggle_lights(lights: &mut [bool; CELLS], cell: u8) {
    let idx = cell as usize;
    let row = idx / 5;
    let col = idx % 5;
    lights[idx] = !lights[idx];
    if row > 0 {
        lights[idx - 5] = !lights[idx - 5];
    }
    if row < 4 {
        lights[idx + 5] = !lights[idx + 5];
    }
    if col > 0 {
        lights[idx - 1] = !lights[idx - 1];
    }
    if col < 4 {
        lights[idx + 1] = !lights[idx + 1];
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub struct LightsOut {
    /// Lit cells, row-major (`row * 5 + col`).
    lights: [bool; CELLS],
    /// Presses made via [`Rules::apply`] this game (scramble presses excluded).
    presses: u16,
    /// Difficulty tier, clamped to ≤2 (0 = Easy, 1 = Medium, 2 = Hard).
    level: u8,
    /// SplitMix64 state, advanced only at construction to scramble.
    rng_state: u64,
}

impl Default for LightsOut {
    fn default() -> Self {
        Self::new(DEFAULT_SEED, 1)
    }
}

impl LightsOut {
    /// A scrambled game dealt from `seed` at `level` (clamped to ≤2).
    /// Medium (1) is the default tier wherever a level is not supplied.
    pub fn new(seed: u64, level: u8) -> Self {
        Self::scrambled(seed, level).0
    }

    /// Scrambles from all-off with `seed` at `level`, returning the game and
    /// the presses of the successful scramble attempt (white-box, for the
    /// solvability test: replaying them from all-off via [`Self::press`]
    /// reproduces the board, so a solution exists by construction).
    fn scrambled(seed: u64, level: u8) -> (Self, Vec<u8>) {
        let level = level.min(2);
        let count = SCRAMBLE_COUNTS[level as usize] as usize;
        let mut game = Self { lights: [false; CELLS], presses: 0, level, rng_state: seed };
        let mut scramble_presses = Vec::with_capacity(count);
        loop {
            game.lights = [false; CELLS];
            scramble_presses.clear();
            for _ in 0..count {
                let cell = (next_u64(&mut game.rng_state) % CELLS as u64) as u8;
                scramble_presses.push(cell);
                game.press(cell);
            }
            if game.lit_count() > 0 {
                break;
            }
        }
        (game, scramble_presses)
    }

    /// Internal press: toggles the cross at `cell` without counting a move
    /// or checking legality (used by the scramble and by [`Rules::apply`]).
    fn press(&mut self, cell: u8) {
        if cell as usize >= CELLS {
            return;
        }
        toggle_lights(&mut self.lights, cell);
    }

    /// Whether `cell` (0..25) is lit; `false` out of range.
    pub fn is_lit(&self, cell: u8) -> bool {
        (cell as usize) < CELLS && self.lights[cell as usize]
    }

    /// Lit cells, row-major.
    pub fn lights(&self) -> [bool; CELLS] {
        self.lights
    }

    /// Presses made via [`Rules::apply`] this game.
    pub fn presses(&self) -> u16 {
        self.presses
    }

    /// Difficulty tier (0 = Easy, 1 = Medium, 2 = Hard).
    pub fn level(&self) -> u8 {
        self.level
    }

    /// Number of lit cells.
    pub fn lit_count(&self) -> u8 {
        self.lights.iter().filter(|&&lit| lit).count() as u8
    }

    /// Current SplitMix64 state (the state the next scramble would advance
    /// from; scrambling happens only at construction/restart).
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }
}

impl Rules for LightsOut {
    type Move = u8;

    fn seats(&self) -> u8 {
        1
    }

    fn to_move(&self) -> Seat {
        0
    }

    fn legal_moves(&self, out: &mut Vec<u8>) {
        if self.outcome().is_over() {
            return;
        }
        out.extend(0..CELLS as u8);
    }

    fn apply(&mut self, mv: u8) {
        if self.outcome().is_over() || mv as usize >= CELLS {
            return;
        }
        debug_assert!(self.is_legal(mv), "illegal Lights Out press {mv}");
        self.press(mv);
        self.presses = self.presses.saturating_add(1);
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // Game 0 deals straight from the session seed; later restarts derive
        // a fresh scramble (Hangman attempt-loop, avoiding the current
        // board) so restarting never replays the same puzzle.
        if games_started == 0 {
            return Self::new(seed, self.level);
        }
        for attempt in 0..1000u64 {
            let candidate = Self::new(
                derive_seed(seed, games_started.wrapping_mul(1000).wrapping_add(attempt)),
                self.level,
            );
            if candidate.lights != self.lights {
                return candidate;
            }
        }
        Self::new(derive_seed(seed, games_started), self.level)
    }

    fn outcome(&self) -> Outcome {
        if self.lit_count() == 0 { Outcome::Won(0) } else { Outcome::Ongoing }
    }

    fn is_legal(&self, mv: u8) -> bool {
        (mv as usize) < CELLS && !self.outcome().is_over()
    }

    fn encode_move(&self, mv: u8) -> u32 {
        mv as u32
    }

    fn decode_move(&self, code: u32) -> Option<u8> {
        (code < CELLS as u32).then_some(code as u8)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn legal(g: &LightsOut) -> Vec<u8> {
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        moves
    }

    fn from_lights(lights: [bool; CELLS]) -> LightsOut {
        LightsOut { lights, presses: 0, level: 1, rng_state: 0 }
    }

    /// `before` with exactly `flipped` toggled.
    fn toggled(before: [bool; CELLS], flipped: &[u8]) -> [bool; CELLS] {
        let mut out = before;
        for &i in flipped {
            out[i as usize] = !out[i as usize];
        }
        out
    }

    #[test]
    fn press_toggles_cross_shape() {
        // Centre press flips 5, corner press flips 3, edge press flips 4.
        let cases: [(u8, &[u8]); 3] =
            [(12, &[7, 11, 12, 13, 17]), (0, &[0, 1, 5]), (1, &[0, 1, 2, 6])];
        for (cell, flipped) in cases {
            let mut g = LightsOut::new(9, 1);
            let before = g.lights();
            assert!(g.is_legal(cell), "press {cell} must be legal while ongoing");
            g.apply(cell);
            assert_eq!(g.lights(), toggled(before, flipped), "press {cell}");
            assert_eq!(g.presses(), 1);
        }
    }

    #[test]
    fn press_is_self_inverse() {
        // A single lit corner: pressing the centre twice must restore it
        // (and the board is ongoing after the first press, so both apply).
        let mut lights = [false; CELLS];
        lights[0] = true;
        let mut g = from_lights(lights);
        g.apply(12);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        g.apply(12);
        assert_eq!(g.lights(), lights, "same cell twice restores the board");
        assert_eq!(g.presses(), 2);
    }

    #[test]
    fn scramble_is_not_solved_and_is_deterministic_per_seed() {
        for level in 0..=2u8 {
            for seed in [0u64, 1, 42, u64::MAX] {
                let a = LightsOut::new(seed, level);
                let b = LightsOut::new(seed, level);
                assert_eq!(a, b, "same seed and level must deal the same game");
                assert_eq!(a.rng_state(), b.rng_state());
                assert_eq!(a.outcome(), Outcome::Ongoing, "scramble is never solved");
                assert!(a.lit_count() > 0);
                assert_eq!(legal(&a), (0..25u8).collect::<Vec<_>>());
                for cell in 0..25u8 {
                    assert_eq!(a.is_lit(cell), a.lights()[cell as usize]);
                }
                assert!(!a.is_lit(25), "out-of-range cells read as unlit");
            }
        }
    }

    #[test]
    fn construction_presses_counter_starts_at_zero() {
        // Scramble presses are not counted, at every level.
        for level in 0..=2u8 {
            for seed in 0..10u64 {
                let g = LightsOut::new(seed, level);
                assert_eq!(g.presses(), 0, "seed {seed} level {level}");
                assert_eq!(g.level(), level);
                assert!(g.lit_count() > 0, "seed {seed} level {level} is not solved");
            }
        }
        // Levels above Hard clamp to Hard.
        assert_eq!(LightsOut::new(7, 99).level(), 2);
        assert_eq!(LightsOut::new(7, 99), LightsOut::new(7, 2));
    }

    #[test]
    fn win_at_all_off_and_no_moves_after() {
        // The centre-press pattern: one press of the centre turns it all off.
        let mut lights = [false; CELLS];
        for i in [7usize, 11, 12, 13, 17] {
            lights[i] = true;
        }
        let mut g = from_lights(lights);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert!(g.is_legal(12));
        g.apply(12);
        assert_eq!(g.lights(), [false; CELLS]);
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert!(legal(&g).is_empty(), "no moves after a win");
        assert!(!g.is_legal(0));
        // Pressing after the win is a harmless no-op.
        let settled = g;
        g.apply(0);
        assert_eq!(g, settled);
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = LightsOut::new(3, 1);
        for cell in 0..25u8 {
            assert_eq!(g.decode_move(g.encode_move(cell)), Some(cell));
            assert!(g.is_legal(cell));
        }
        assert_eq!(g.decode_move(25), None);
        assert_eq!(g.decode_move(u32::MAX), None);
        assert!(!g.is_legal(25), "cells run 0..25");
    }

    #[test]
    fn fresh_state_rescrambles_same_level() {
        let g = LightsOut::new(11, 2);
        let fresh = g.fresh_state(123, 3);
        assert_eq!(fresh.level(), 2, "restart keeps the level");
        assert_eq!(fresh.presses(), 0);
        assert!(fresh.lit_count() > 0);
        assert_ne!(fresh.lights(), g.lights(), "restart deals a new scramble");
        assert_eq!(fresh, g.fresh_state(123, 3), "same restart parameters, same game");
        assert_eq!(g.fresh_state(77, 0), LightsOut::new(77, 2), "game 0 deals straight from seed");
    }

    #[test]
    fn solvable_by_construction() {
        // Replaying the scramble presses (white-box press, not apply — a
        // press sequence may pass through all-off, where apply would stop)
        // from the solved board reproduces the dealt board.
        for (seed, level) in [(0u64, 0u8), (42, 1), (7, 2), (u64::MAX, 1)] {
            let (game, scramble) = LightsOut::scrambled(seed, level);
            assert_eq!(scramble.len(), SCRAMBLE_COUNTS[level as usize] as usize);
            let mut replay = from_lights([false; CELLS]);
            for &cell in &scramble {
                replay.press(cell);
            }
            assert_eq!(replay.lights(), game.lights(), "seed {seed} level {level}");
            assert_eq!(replay.presses(), 0, "scramble presses never count");
        }
    }
}
