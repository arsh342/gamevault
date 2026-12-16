//! 15 Puzzle: slide the numbered tiles into order on a 4×4 grid.
//!
//! A solo (1-seat) [`Rules`] game, like Hanoi and Tile2048, so it plugs into
//! the turn-game session/ViewModel pattern rather than the puzzle-session
//! pattern. Seat 0 is the only player; the game is won when the board is
//! `[1, 2, …, 15, 0]` (blank last) and there is no loss condition.
//!
//! # Board and moves
//! Positions are 0–15 row-major (`row * 4 + col`); `tiles[pos]` is the tile
//! number there, 0 = blank. A move is the position of the tile tapped
//! (0–15): it is legal iff that position holds a non-blank tile
//! orthogonally adjacent to the blank, and applying it swaps the tile with
//! the blank. Move codes are the identity, validated to `< 16`. (The
//! Android swipe/keyboard gestures are translated to this tapped position
//! UI-side.)
//!
//! # Randomness (scramble-by-slides)
//! The opening board is built at construction by starting from the solved
//! board and applying a level-dependent number of random legal blank slides
//! (Easy 20, Medium 40, Hard 80) driven by a SplitMix64 generator whose
//! state is carried in the game state. Each slide picks among the blank's
//! neighbours, excluding the slide that would immediately undo the previous
//! one when an alternative exists, and the scramble keeps sliding while it
//! lands on the solved board. Tiles are never shuffled as a raw permutation
//! (≈50% of permutations are unsolvable); sliding from solved guarantees a
//! solvable board. No randomness is consumed during play, so undo/restart
//! replay (see [`Rules::fresh_state`]) reproduces games exactly.

use crate::rng::derive_seed;
use crate::rules::{Outcome, Rules, Seat};

/// Fixed seed a default-constructed game scrambles from (see [`Default`]).
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

/// Scramble depth by level (0 = Easy, 1 = Medium, 2 = Hard).
const SCRAMBLE_SLIDES: [usize; 3] = [20, 40, 80];

/// The solved board: tiles 1–15 in order, blank last.
const SOLVED_TILES: [u8; 16] = [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 0];

/// One SplitMix64 step on the carried state (the same step and finaliser as
/// Pig's dice, Hangman and `crate::rng::derive_seed`).
fn next_u64(rng_state: &mut u64) -> u64 {
    *rng_state = rng_state.wrapping_add(0x9E37_79B9_7F4A_7C15);
    let mut z = *rng_state;
    z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    z ^ (z >> 31)
}

/// Orthogonally adjacent positions to `pos` on the 4×4 grid, in up, down,
/// left, right order (off-board neighbours skipped). Returns the positions
/// and how many of the array's slots they fill (2–4).
fn neighbours(pos: u8) -> ([u8; 4], usize) {
    let (row, col) = (pos / 4, pos % 4);
    let mut out = [0u8; 4];
    let mut n = 0usize;
    if row > 0 {
        out[n] = pos - 4;
        n += 1;
    }
    if row < 3 {
        out[n] = pos + 4;
        n += 1;
    }
    if col > 0 {
        out[n] = pos - 1;
        n += 1;
    }
    if col < 3 {
        out[n] = pos + 1;
        n += 1;
    }
    (out, n)
}

/// Whether positions `a` and `b` are orthogonally adjacent on the 4×4 grid.
fn adjacent(a: u8, b: u8) -> bool {
    (a / 4).abs_diff(b / 4) + (a % 4).abs_diff(b % 4) == 1
}

/// Parity solvability check for a 4×4 board: a board is solvable iff the
/// inversion count (over the non-blank tiles) plus the blank's row counted
/// from the bottom (1-based) is odd. Used by tests; scrambles are solvable
/// by construction (slides from the solved board), never by shuffling.
pub fn is_solvable(tiles: &[u8; 16]) -> bool {
    let mut inversions = 0u32;
    for i in 0..16 {
        let a = tiles[i];
        if a == 0 {
            continue;
        }
        for &b in &tiles[i + 1..] {
            if b != 0 && a > b {
                inversions += 1;
            }
        }
    }
    let blank = tiles.iter().position(|&t| t == 0).unwrap_or(15) as u8;
    let blank_row_from_bottom = 4 - blank / 4;
    (inversions + u32::from(blank_row_from_bottom)) % 2 == 1
}

/// Scramble depth for a (clamped) level.
fn slides_for_level(level: u8) -> usize {
    SCRAMBLE_SLIDES[level.min(2) as usize]
}

/// One random scramble slide: swap the blank with a random neighbour,
/// excluding the position the blank just came from (the slide that would
/// undo the previous one) whenever an alternative exists. A corner/edge
/// blank always has at least two neighbours, so the exclusion never leaves
/// no candidate; the fallback to all neighbours is defensive only.
fn scramble_slide(
    tiles: &mut [u8; 16],
    blank: &mut u8,
    previous_blank: &mut Option<u8>,
    rng_state: &mut u64,
) {
    let (all, n) = neighbours(*blank);
    let mut candidates = [0u8; 4];
    let mut count = 0usize;
    for &pos in &all[..n] {
        if Some(pos) != *previous_blank {
            candidates[count] = pos;
            count += 1;
        }
    }
    if count == 0 {
        candidates[..n].copy_from_slice(&all[..n]);
        count = n;
    }
    let pick = candidates[(next_u64(rng_state) % count as u64) as usize];
    tiles.swap(*blank as usize, pick as usize);
    *previous_blank = Some(*blank);
    *blank = pick;
}

/// 15 Puzzle position: the 4×4 tiles, the slide count, the difficulty level
/// and the SplitMix64 state left over from the construction scramble.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct FifteenPuzzle {
    /// Tile number per position (0–15 row-major); 0 = blank.
    tiles: [u8; 16],
    /// Slides applied via [`Rules::apply`] (scramble slides are not counted).
    moves: u16,
    /// Difficulty tier: 0 = Easy, 1 = Medium, 2 = Hard (clamped to ≤ 2).
    level: u8,
    /// SplitMix64 state advanced by the construction scramble.
    rng_state: u64,
}

impl Default for FifteenPuzzle {
    /// A Medium game scrambled from [`DEFAULT_SEED`].
    fn default() -> Self {
        Self::new(DEFAULT_SEED, 1)
    }
}

impl FifteenPuzzle {
    /// A fresh game scrambled from `seed` at `level` (clamped to ≤ 2;
    /// 0 = Easy/20 slides, 1 = Medium/40, 2 = Hard/80): start solved,
    /// slide the blank at random without immediately undoing a slide,
    /// and keep sliding while the result is still the solved board.
    pub fn new(seed: u64, level: u8) -> Self {
        let level = level.min(2);
        let mut rng_state = seed;
        let mut tiles = SOLVED_TILES;
        let mut blank = 15u8;
        let mut previous_blank: Option<u8> = None;
        for _ in 0..slides_for_level(level) {
            scramble_slide(&mut tiles, &mut blank, &mut previous_blank, &mut rng_state);
        }
        while tiles == SOLVED_TILES {
            scramble_slide(&mut tiles, &mut blank, &mut previous_blank, &mut rng_state);
        }
        Self { tiles, moves: 0, level, rng_state }
    }

    /// The board, row-major (`tiles()[15] == 0` when solved).
    pub fn tiles(&self) -> [u8; 16] {
        self.tiles
    }

    /// Tile at `pos` (0 = blank); 0 for an out-of-range position.
    pub fn tile_at(&self, pos: u8) -> u8 {
        self.tiles.get(pos as usize).copied().unwrap_or(0)
    }

    /// Position of the blank.
    pub fn blank_pos(&self) -> u8 {
        self.tiles.iter().position(|&t| t == 0).unwrap_or(15) as u8
    }

    /// Slides played this game (the construction scramble is not counted).
    pub fn moves(&self) -> u16 {
        self.moves
    }

    /// Difficulty tier: 0 = Easy, 1 = Medium, 2 = Hard.
    pub fn level(&self) -> u8 {
        self.level
    }

    /// Whether the board is `[1, 2, …, 15, 0]`.
    pub fn is_solved(&self) -> bool {
        self.tiles == SOLVED_TILES
    }

    /// SplitMix64 state left over from the scramble (replay checks).
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }
}

impl Rules for FifteenPuzzle {
    /// The tapped tile position, 0–15.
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
        let (all, n) = neighbours(self.blank_pos());
        out.extend_from_slice(&all[..n]);
    }

    fn apply(&mut self, mv: u8) {
        if self.outcome().is_over()
            || mv >= 16
            || self.tiles[mv as usize] == 0
            || !adjacent(mv, self.blank_pos())
        {
            return;
        }
        debug_assert!(self.is_legal(mv), "illegal fifteen-puzzle slide {mv} in {self:?}");
        let blank = self.blank_pos();
        self.tiles.swap(blank as usize, mv as usize);
        self.moves = self.moves.saturating_add(1);
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // Same level, re-scrambled from a derived seed (game 0 scrambles
        // straight from `seed`, as Tile2048 does; later restarts derive),
        // with the Hangman attempt-loop so a restart never deals the board
        // already on screen.
        for attempt in 0..1000u64 {
            let candidate_seed = if games_started == 0 && attempt == 0 {
                seed
            } else {
                derive_seed(seed, games_started.wrapping_mul(1000).wrapping_add(attempt))
            };
            let candidate = Self::new(candidate_seed, self.level);
            if candidate.tiles != self.tiles {
                return candidate;
            }
        }
        Self::new(derive_seed(seed, games_started), self.level)
    }

    fn outcome(&self) -> Outcome {
        if self.is_solved() { Outcome::Won(0) } else { Outcome::Ongoing }
    }

    fn is_legal(&self, mv: u8) -> bool {
        mv < 16
            && !self.outcome().is_over()
            && self.tiles[mv as usize] != 0
            && adjacent(mv, self.blank_pos())
    }

    fn encode_move(&self, mv: u8) -> u32 {
        u32::from(mv)
    }

    fn decode_move(&self, code: u32) -> Option<u8> {
        (code < 16).then_some(code as u8)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn from_tiles(tiles: [u8; 16]) -> FifteenPuzzle {
        FifteenPuzzle { tiles, moves: 0, level: 1, rng_state: 0 }
    }

    fn legal(g: &FifteenPuzzle) -> Vec<u8> {
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        moves
    }

    #[test]
    fn solved_board_and_blank_last() {
        let g = from_tiles(SOLVED_TILES);
        assert_eq!(g.tiles(), [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 0]);
        assert_eq!(g.blank_pos(), 15);
        assert_eq!(g.tile_at(15), 0);
        assert_eq!(g.tile_at(0), 1);
        assert!(g.is_solved());
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert_eq!(g.seats(), 1);
        assert_eq!(g.to_move(), 0);
        assert!(legal(&g).is_empty(), "no moves once solved");
        assert!(!g.is_legal(14), "no slide is legal after the win");
        assert!(is_solvable(&g.tiles()));
    }

    #[test]
    fn only_adjacent_tiles_are_legal() {
        // Centre blank (position 5): neighbours up/down/left/right = 1, 9, 4, 6.
        let centre = from_tiles([1, 2, 3, 4, 5, 0, 7, 8, 9, 10, 11, 12, 13, 14, 15, 6]);
        assert_eq!(centre.blank_pos(), 5);
        assert_eq!(legal(&centre), vec![1, 9, 4, 6]);
        assert!(!centre.is_legal(5), "the blank itself cannot be tapped");
        assert!(!centre.is_legal(0), "a diagonal/far tile cannot slide");
        assert!(!centre.is_legal(15));

        // Edge (non-corner) blank (position 1): three neighbours.
        let edge = from_tiles([1, 0, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 2]);
        assert_eq!(legal(&edge), vec![5, 0, 2]);

        // Corner blanks at 0 and at 15 (a non-solved board, so moves are
        // still legal there): two neighbours each.
        let corner = from_tiles([0, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 1]);
        assert_eq!(legal(&corner), vec![4, 1]);
        let corner15 = from_tiles([2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 1, 0]);
        assert_eq!(legal(&corner15), vec![11, 14]);
    }

    #[test]
    fn slide_swaps_with_blank() {
        // One slide from solved: tile 15 sits right of the blank at 14.
        let mut g = from_tiles([1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 0, 15]);
        assert!(g.is_legal(15));
        g.apply(15);
        assert_eq!(g.tile_at(14), 15);
        assert_eq!(g.blank_pos(), 15);
        assert_eq!(g.moves(), 1);

        // Tapping the blank or a non-adjacent tile changes nothing.
        let mut g = from_tiles([1, 2, 3, 4, 5, 0, 7, 8, 9, 10, 11, 12, 13, 14, 15, 6]);
        let before = g;
        g.apply(5); // the blank
        g.apply(0); // not adjacent
        g.apply(16); // out of range
        assert_eq!(g, before);
        assert_eq!(g.moves(), 0);
    }

    #[test]
    fn scramble_is_solvable_and_not_solved_for_both_parity_checks() {
        for level in 0..=2u8 {
            for seed in 0..200u64 {
                let g = FifteenPuzzle::new(seed, level);
                assert!(!g.is_solved(), "seed {seed} level {level} must not start solved");
                assert_eq!(g.outcome(), Outcome::Ongoing);
                assert_eq!(g.moves(), 0, "scramble slides are not counted");
                assert_eq!(g.level(), level);
                assert!(is_solvable(&g.tiles()), "seed {seed} level {level} must be solvable");
                let mut sorted = g.tiles();
                sorted.sort_unstable();
                assert_eq!(
                    sorted,
                    [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15],
                    "a scramble is still a permutation of 0..16"
                );
            }
        }

        // Odd parity: swapping tiles 14 and 15 in the solved board is the
        // classic unsolvable board (1 inversion, blank on an odd row from
        // the bottom).
        assert!(!is_solvable(&[1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 15, 14, 0]));

        // The other parity branch: odd inversions (3) with the blank on an
        // even row from the bottom (row 2 from the top) IS solvable. One
        // slide of tile 12 (below the blank) up into the blank leaves zero
        // inversions with the blank on the bottom row.
        assert!(is_solvable(&[1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 0, 13, 14, 15, 12]));
    }

    #[test]
    fn scramble_is_deterministic_per_seed() {
        for seed in [0u64, 1, 42, u64::MAX] {
            for level in 0..=2u8 {
                assert_eq!(FifteenPuzzle::new(seed, level), FifteenPuzzle::new(seed, level));
            }
        }
        // Different seeds deal different scrambles (not one fixed board).
        let boards: std::collections::HashSet<[u8; 16]> =
            (0..10u64).map(|seed| FifteenPuzzle::new(seed, 1).tiles()).collect();
        assert!(boards.len() > 1);
        // Levels above Hard clamp to Hard, and Default is Medium on the
        // fixed default seed.
        assert_eq!(FifteenPuzzle::new(7, 99), FifteenPuzzle::new(7, 2));
        assert_eq!(FifteenPuzzle::new(7, 99).level(), 2);
        assert_eq!(FifteenPuzzle::default(), FifteenPuzzle::new(DEFAULT_SEED, 1));
    }

    #[test]
    fn win_when_sorted_with_blank_last() {
        let mut g = from_tiles([1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 0, 15]);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert!(g.is_legal(15));
        g.apply(15);
        assert!(g.is_solved());
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert_eq!(g.moves(), 1);
        assert!(legal(&g).is_empty());
        let settled = g;
        g.apply(14);
        assert_eq!(g, settled, "no moves apply after the win");
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = FifteenPuzzle::new(1, 1);
        for pos in 0..16u8 {
            assert_eq!(g.decode_move(g.encode_move(pos)), Some(pos));
        }
        assert_eq!(g.decode_move(16), None);
        assert_eq!(g.decode_move(u32::MAX), None);
    }

    #[test]
    fn fresh_state_same_level_new_board() {
        let g = FifteenPuzzle::new(7, 2);
        let fresh = g.fresh_state(123, 1);
        assert_eq!(fresh.level(), 2, "restart keeps the level");
        assert_ne!(fresh.tiles(), g.tiles(), "restart deals a different board");
        assert!(!fresh.is_solved());
        assert!(is_solvable(&fresh.tiles()));
        assert_eq!(fresh.moves(), 0);
        // Deterministic for the same parameters, for every restart count.
        assert_eq!(g.fresh_state(123, 1), fresh);
        let first = g.fresh_state(999, 0);
        assert_eq!(first, g.fresh_state(999, 0));
        assert_eq!(first.level(), 2);
        assert!(is_solvable(&first.tiles()) && !first.is_solved());
    }

    #[test]
    fn replay_determinism() {
        let mut a = FifteenPuzzle::new(42, 1);
        let mut b = FifteenPuzzle::new(42, 1);
        assert_eq!(a, b);
        for step in 0..60usize {
            if a.outcome().is_over() {
                break;
            }
            let mv = legal(&a)[0];
            a.apply(mv);
            b.apply(mv);
            assert_eq!(a, b, "step {step}: identical seed + moves, identical state");
        }
    }
}
