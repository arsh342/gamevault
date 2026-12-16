//! 2048. A solo (1-seat) [`Rules`] game, like WordHunch, so it plugs into the
//! turn-game VM pattern rather than the puzzle-session pattern.
//!
//! # Board
//! 4×4 cells, row-major in [`Tile2048::cells`]. A cell holds a tile *value*
//! (0 = empty, otherwise 2, 4, 8, …), never an exponent.
//!
//! # Rules
//! - A move slides every tile toward one edge; two equal neighbours merge
//!   into their sum, at most once per tile per move, and merged values add
//!   to the score.
//! - A slide that changes the board spawns one new tile (90% a 2, 10% a 4)
//!   in a random empty cell. A slide that changes nothing spawns nothing.
//! - Reaching a 2048 tile wins at once (latched: the outcome stays `Won`).
//!   When no direction changes the board and the game hasn't been won, it's
//!   lost. There is no continuing past 2048.
//!
//! # Randomness
//! Spawns use a SplitMix64 generator (the same constants/finaliser shape as
//! `rng::derive_seed`) whose state is carried inside the game state, so
//! replaying the move log (undo, online checks) reproduces every spawn
//! exactly. [`Tile2048::new`] deals from a fixed seed; [`Rules::fresh_state`]
//! reseeds from the session seed (game 0) or derives a fresh state from
//! `seed`/`games_started` on later restarts, like WordHunch.
//!
//! # Moves
//! `u8` direction codes: 0 = Up, 1 = Right, 2 = Down, 3 = Left
//! ([`DIR_UP`] … [`DIR_LEFT`]). Encoding is the identity, validated to 0–3.

use crate::rng::derive_seed;
use crate::rules::{Outcome, Rules, Seat};

/// Direction codes (the whole move type).
pub const DIR_UP: u8 = 0;
pub const DIR_RIGHT: u8 = 1;
pub const DIR_DOWN: u8 = 2;
pub const DIR_LEFT: u8 = 3;

/// The tile that wins the game.
pub const WIN_TILE: u16 = 2048;

/// Fixed seed [`Tile2048::new`] deals from, so a default-constructed game is
/// still a playable, deterministic board.
const DEFAULT_SEED: u64 = 0x2048;

/// One SplitMix64 step on the carried state (the finaliser constants mirror
/// `crate::rng::derive_seed`). Never sticks: the state advances by the
/// golden-gamma increment whatever the seed.
fn next_u64(state: &mut u64) -> u64 {
    *state = state.wrapping_add(0x9E37_79B9_7F4A_7C15);
    let mut z = *state;
    z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    z ^ (z >> 31)
}

/// Slides one line of 4 toward its front (index 0), merging equal neighbours
/// once. Returns the new line, the score gained, and the number of merges.
fn slide_line(line: [u16; 4]) -> ([u16; 4], u32, u32) {
    // Compact the non-empty tiles toward the front.
    let mut tiles = [0u16; 4];
    let mut n = 0usize;
    for &v in &line {
        if v != 0 {
            tiles[n] = v;
            n += 1;
        }
    }
    let mut out = [0u16; 4];
    let mut gained = 0u32;
    let mut merges = 0u32;
    let (mut read, mut write) = (0usize, 0usize);
    while read < n {
        if read + 1 < n && tiles[read] == tiles[read + 1] {
            // Each source tile merges at most once: the doubled tile is
            // written out and never reconsidered this move.
            let merged = tiles[read].saturating_mul(2);
            out[write] = merged;
            gained += u32::from(merged);
            merges += 1;
            read += 2;
        } else {
            out[write] = tiles[read];
            read += 1;
        }
        write += 1;
    }
    (out, gained, merges)
}

/// Board indices of line `line` (0–3), ordered from the leading edge in
/// direction `dir` (0 = Up, 1 = Right, 2 = Down, 3 = Left).
fn line_indices(dir: u8, line: usize) -> [usize; 4] {
    match dir {
        DIR_UP => [line, 4 + line, 8 + line, 12 + line],
        DIR_DOWN => [12 + line, 8 + line, 4 + line, line],
        DIR_LEFT => [4 * line, 4 * line + 1, 4 * line + 2, 4 * line + 3],
        _ => [4 * line + 3, 4 * line + 2, 4 * line + 1, 4 * line],
    }
}

/// Slides the whole board in `dir` without spawning. Returns the new cells,
/// the score gained, and the number of merges.
fn slide_board(cells: [u16; 16], dir: u8) -> ([u16; 16], u32, u32) {
    let mut out = [0u16; 16];
    let (mut gained, mut merges) = (0u32, 0u32);
    for line in 0..4 {
        let idx = line_indices(dir, line);
        let mut src = [0u16; 4];
        for (k, &i) in idx.iter().enumerate() {
            src[k] = cells[i];
        }
        let (dst, g, m) = slide_line(src);
        gained += g;
        merges += m;
        for (k, &i) in idx.iter().enumerate() {
            out[i] = dst[k];
        }
    }
    (out, gained, merges)
}

/// 2048 position: board, score, spawn RNG state, and the win latch.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Tile2048 {
    cells: [u16; 16],
    score: u32,
    rng_state: u64,
    won: bool,
}

impl Default for Tile2048 {
    fn default() -> Self {
        Self::new()
    }
}

impl Tile2048 {
    /// A playable opening board dealt from a fixed seed (two tiles). Use
    /// [`Rules::fresh_state`] for a seeded game; the session/FFI layer seeds
    /// the first game that way too.
    pub fn new() -> Self {
        Self::with_rng_state(DEFAULT_SEED)
    }

    /// Builds a position from explicit parts (saved games, tests, imported
    /// boards). The win latch is derived from the tiles; `rng_state` is
    /// taken as-is so spawns stay deterministic.
    pub fn from_cells(cells: [u16; 16], score: u32, rng_state: u64) -> Self {
        let won = cells.iter().any(|&v| v >= WIN_TILE);
        Self { cells, score, rng_state, won }
    }

    fn with_rng_state(rng_state: u64) -> Self {
        let mut g = Self { cells: [0; 16], score: 0, rng_state, won: false };
        g.spawn_tile();
        g.spawn_tile();
        g
    }

    /// Drops one tile (90% a 2, 10% a 4) into a random empty cell.
    fn spawn_tile(&mut self) {
        let mut empties = [0usize; 16];
        let mut n = 0usize;
        for (i, &v) in self.cells.iter().enumerate() {
            if v == 0 {
                empties[n] = i;
                n += 1;
            }
        }
        if n == 0 {
            return;
        }
        let pick = (next_u64(&mut self.rng_state) % n as u64) as usize;
        let value = if next_u64(&mut self.rng_state) % 10 == 0 { 4 } else { 2 };
        self.cells[empties[pick]] = value;
    }

    /// Tile values, row-major (0 = empty).
    pub fn cells(&self) -> &[u16; 16] {
        &self.cells
    }

    pub fn score(&self) -> u32 {
        self.score
    }

    /// Whether a 2048 (or bigger) tile has been reached.
    pub fn has_won(&self) -> bool {
        self.won
    }

    /// Spawn RNG state, exposed for deterministic-replay checks.
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }

    /// True once the game is won or lost.
    pub fn is_over(&self) -> bool {
        self.outcome().is_over()
    }

    fn has_legal_move(&self) -> bool {
        (0..=3u8).any(|dir| slide_board(self.cells, dir).0 != self.cells)
    }
}

impl Rules for Tile2048 {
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
        for dir in 0..=3u8 {
            if slide_board(self.cells, dir).0 != self.cells {
                out.push(dir);
            }
        }
    }

    fn apply(&mut self, mv: u8) {
        if self.outcome().is_over() || mv > DIR_LEFT {
            return;
        }
        let (next, gained, _merges) = slide_board(self.cells, mv);
        if next == self.cells {
            return; // a slide that changes nothing spawns nothing
        }
        debug_assert!(self.is_legal(mv));
        self.cells = next;
        self.score = self.score.saturating_add(gained);
        if self.cells.iter().any(|&v| v >= WIN_TILE) {
            self.won = true;
        }
        self.spawn_tile();
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // Game 0 spawns straight from the session seed; later restarts mix
        // in the game counter (as WordHunch does) so restarting deals a new
        // board instead of replaying the opener.
        let rng_state = if games_started == 0 { seed } else { derive_seed(seed, games_started) };
        Self::with_rng_state(rng_state)
    }

    fn outcome(&self) -> Outcome {
        if self.won || self.cells.iter().any(|&v| v >= WIN_TILE) {
            return Outcome::Won(0);
        }
        if self.has_legal_move() { Outcome::Ongoing } else { Outcome::Lost(0) }
    }

    fn is_legal(&self, mv: u8) -> bool {
        mv <= DIR_LEFT && !self.outcome().is_over() && slide_board(self.cells, mv).0 != self.cells
    }

    fn encode_move(&self, mv: u8) -> u32 {
        u32::from(mv)
    }

    fn decode_move(&self, code: u32) -> Option<u8> {
        if code <= 3 { Some(code as u8) } else { None }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::rules::{Outcome, Rules};

    fn from_rows(rows: [[u16; 4]; 4], rng_state: u64) -> Tile2048 {
        let mut cells = [0u16; 16];
        for (r, row) in rows.iter().enumerate() {
            cells[4 * r..4 * r + 4].copy_from_slice(row);
        }
        Tile2048::from_cells(cells, 0, rng_state)
    }

    fn tile_count(g: &Tile2048) -> u32 {
        g.cells.iter().filter(|&&v| v != 0).count() as u32
    }

    #[test]
    fn line_merges_once_toward_the_front() {
        // The cases from the spec, with no spawn in the way.
        assert_eq!(slide_line([2, 2, 4, 0]), ([4, 4, 0, 0], 4, 1));
        assert_eq!(slide_line([2, 2, 2, 2]), ([4, 4, 0, 0], 8, 2));
        assert_eq!(slide_line([2, 0, 2, 4]), ([4, 4, 0, 0], 4, 1));
        assert_eq!(slide_line([2, 4, 2, 4]), ([2, 4, 2, 4], 0, 0));
        assert_eq!(slide_line([0, 0, 0, 2]), ([2, 0, 0, 0], 0, 0));
    }

    #[test]
    fn merge_product_does_not_merge_again() {
        // The 8 made from 4+4 must not swallow the existing 8 this move.
        assert_eq!(slide_line([4, 4, 8, 0]), ([8, 8, 0, 0], 8, 1));
        assert_eq!(slide_line([2, 2, 4, 4]), ([4, 8, 0, 0], 12, 2));
        assert_eq!(slide_line([8, 8, 8, 8]), ([16, 16, 0, 0], 32, 2));
        assert_eq!(slide_line([2, 2, 2, 0]), ([4, 2, 0, 0], 4, 1));
    }

    #[test]
    fn board_slides_all_four_directions() {
        let g = from_rows([[2, 2, 4, 0], [0, 0, 0, 0], [0, 0, 0, 0], [0, 0, 0, 0]], 1);
        let (right, gained, _) = slide_board(*g.cells(), DIR_RIGHT);
        assert_eq!(&right[..4], &[0, 0, 4, 4]);
        assert_eq!(gained, 4);
        let (left, gained, _) = slide_board(*g.cells(), DIR_LEFT);
        assert_eq!(&left[..4], &[4, 4, 0, 0]);
        assert_eq!(gained, 4);

        // Column 0 holds 2, 2, 4, 0 top-to-bottom; Down packs it to the
        // bottom and merges the two 2s.
        let g = from_rows([[2, 0, 0, 0], [2, 0, 0, 0], [4, 0, 0, 0], [0, 0, 0, 0]], 1);
        let (down, gained, _) = slide_board(*g.cells(), DIR_DOWN);
        assert_eq!(gained, 4);
        assert_eq!((down[0], down[4], down[8], down[12]), (0, 0, 4, 4));
        let (up, _, _) = slide_board(*g.cells(), DIR_UP);
        assert_eq!((up[0], up[4], up[8], up[12]), (4, 4, 0, 0));
    }

    #[test]
    fn apply_scores_and_spawns_exactly_one_tile() {
        let mut g = from_rows([[2, 2, 4, 0], [0, 0, 0, 0], [0, 0, 0, 0], [0, 0, 0, 0]], 42);
        g.apply(DIR_LEFT);
        assert_eq!(g.score(), 4, "[2,2,4,0] left merges the 2s for +4");
        assert_eq!(tile_count(&g), 3, "3 tiles - 1 merge + 1 spawn");
        assert!(g.cells.contains(&4) && g.cells.contains(&2));
    }

    #[test]
    fn unchanged_slide_spawns_nothing() {
        let mut g = from_rows([[2, 0, 0, 0], [0, 0, 0, 0], [0, 0, 0, 0], [0, 0, 0, 0]], 99);
        let before = g.clone();
        g.apply(DIR_LEFT);
        assert_eq!(g, before, "board, score and RNG state all untouched");
    }

    #[test]
    fn spawn_invariant_holds_over_full_games() {
        for seed in 0..8u64 {
            let mut g = Tile2048::from_cells([0; 16], 0, seed);
            // Deal the opener the way fresh_state does.
            g.spawn_tile();
            g.spawn_tile();
            for step in 0..400usize {
                if g.is_over() {
                    break;
                }
                let dir = (0..4)
                    .map(|k| ((step + k) % 4) as u8)
                    .find(|&d| g.is_legal(d))
                    .expect("ongoing game has a legal move");
                let before = tile_count(&g);
                let merges = slide_board(*g.cells(), dir).2;
                g.apply(dir);
                assert_eq!(
                    tile_count(&g),
                    before - merges + 1,
                    "seed {seed} step {step} dir {dir}"
                );
                assert!(g.cells().iter().all(|&v| v == 0 || v.is_power_of_two()));
            }
        }
    }

    #[test]
    fn full_checkerboard_has_no_moves_and_is_lost() {
        // No empty cell and no equal neighbours anywhere.
        let g = from_rows([[2, 4, 2, 4], [4, 2, 4, 2], [2, 4, 2, 4], [4, 2, 4, 2]], 7);
        assert_eq!(g.outcome(), Outcome::Lost(0));
        assert!(g.is_over());
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.is_empty());
        assert!((0..=3u8).all(|d| !g.is_legal(d)));
    }

    #[test]
    fn reaching_2048_wins_and_stays_won() {
        let mut g = from_rows([[1024, 1024, 0, 0], [0, 0, 0, 0], [0, 0, 0, 0], [0, 0, 0, 0]], 3);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        g.apply(DIR_LEFT);
        assert!(g.cells.contains(&WIN_TILE));
        assert_eq!(g.score(), 2048);
        assert!(g.has_won());
        assert_eq!(g.outcome(), Outcome::Won(0));

        // Latched: no further moves, and trying one changes nothing.
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.is_empty());
        let settled = g.clone();
        g.apply(DIR_RIGHT);
        assert_eq!(g, settled);
    }

    #[test]
    fn opening_boards_have_two_tiles() {
        for g in [Tile2048::new(), Tile2048::default()] {
            assert_eq!(tile_count(&g), 2);
            assert!(g.cells.iter().all(|&v| v == 0 || v == 2 || v == 4));
            assert_eq!(g.score(), 0);
            assert_eq!(g.outcome(), Outcome::Ongoing);
        }
        let fresh = Tile2048::new().fresh_state(7, 0);
        assert_eq!(tile_count(&fresh), 2);
        assert_eq!(fresh.rng_state(), {
            // rng_state after the two opener spawns from seed 7.
            let mut s = 7u64;
            next_u64(&mut s);
            next_u64(&mut s);
            next_u64(&mut s);
            next_u64(&mut s);
            s
        });
    }

    #[test]
    fn restart_reseeds_instead_of_replaying_the_opener() {
        let g = Tile2048::new();
        assert_eq!(g.fresh_state(5, 0).rng_state(), {
            let mut s = 5u64;
            next_u64(&mut s);
            next_u64(&mut s);
            next_u64(&mut s);
            next_u64(&mut s);
            s
        });
        assert_ne!(
            g.fresh_state(5, 1).rng_state(),
            g.fresh_state(5, 0).rng_state(),
            "later restarts derive a new spawn sequence"
        );
    }

    #[test]
    fn fixed_seed_replays_exactly() {
        let mut a = Tile2048::new().fresh_state(42, 0);
        let mut b = Tile2048::new().fresh_state(42, 0);
        assert_eq!(a, b);
        for step in 0..200usize {
            let dir = match (0..4).map(|k| ((step + k) % 4) as u8).find(|&d| a.is_legal(d)) {
                Some(d) => d,
                None => break,
            };
            a.apply(dir);
            b.apply(dir);
            assert_eq!(a, b, "step {step}: identical seed + moves, identical state");
            if a.is_over() {
                break;
            }
        }
    }

    #[test]
    fn direction_codes_round_trip_and_validate() {
        let g = Tile2048::new();
        for dir in [DIR_UP, DIR_RIGHT, DIR_DOWN, DIR_LEFT] {
            assert_eq!(g.decode_move(g.encode_move(dir)), Some(dir));
        }
        assert_eq!(g.decode_move(4), None);
        assert_eq!(g.decode_move(u32::MAX), None);
        assert!(!g.is_legal(4), "codes above 3 are never legal");
    }

    #[test]
    fn only_board_changing_directions_are_legal() {
        // Single tile in the top-left corner: only Right and Down change it.
        let g = from_rows([[2, 0, 0, 0], [0, 0, 0, 0], [0, 0, 0, 0], [0, 0, 0, 0]], 1);
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert_eq!(moves, vec![DIR_RIGHT, DIR_DOWN]);
        assert!(!g.is_legal(DIR_UP) && !g.is_legal(DIR_LEFT));
    }
}
