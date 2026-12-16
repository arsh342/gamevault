//! Flow (simplified Numberlink): connect each pair of matching endpoints
//! with an orthogonal path through empty cells.
//!
//! # Rules
//! - One seat (solo). The player taps an endpoint of an incomplete pair to
//!   select it, then repeatedly taps a cell orthogonally adjacent to the
//!   tip of that pair's path to extend it. Tapping the cell behind the tip
//!   backtracks one cell; tapping the pair's other endpoint (when adjacent
//!   to the tip) completes the pair. Move code `255` clears the in-progress
//!   path. Paths never cross or share cells and never enter another pair's
//!   endpoint.
//! - **Cells need not all be filled** (unlike strict Numberlink). The game
//!   is won when every pair is connected; there is no loss condition.
//!
//! # Moves
//! `u8` tapped cell index (`0..rows*cols`, row-major), plus [`CLEAR`] (`255`)
//! to clear the in-progress path. Encoding is the identity, range-checked
//! against the board size / `255`.
//!
//! # Generation and replay
//! Layouts are built at construction by cutting a boustrophedon snake into
//! contiguous segments (see [`Flow::generate`]); the segments themselves are
//! a hidden solution, so a layout is solvable by construction. Generation
//! uses a SplitMix64 generator (§C4.2 pattern) whose advanced state is
//! carried in the game state; play consumes no RNG, so replaying the move
//! log (undo, restart) rebuilds the game byte-for-byte. Solution paths are
//! not stored.

use crate::rng::derive_seed;
use crate::rules::{Outcome, Rules, Seat};

/// Move code that clears the in-progress path.
pub const CLEAR: u8 = 255;

/// Fixed seed [`Flow::default`] deals from (Medium), so a default-constructed
/// game is still a playable, deterministic board.
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

/// Maximum number of pairs (Hard); the capacity of the fixed-size arrays.
pub const MAX_PAIRS: usize = 5;

/// Next SplitMix64 output, advancing `rng_state` (the same step and finaliser
/// as Pig's dice and `crate::rng::derive_seed`).
fn next_u64(rng_state: &mut u64) -> u64 {
    *rng_state = rng_state.wrapping_add(0x9E37_79B9_7F4A_7C15);
    let mut z = *rng_state;
    z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    z ^ (z >> 31)
}

/// `(rows, cols, pair_count)` for a difficulty `level` (clamped to Hard):
/// Easy 5×5/3 pairs, Medium 6×6/4 pairs, Hard 7×7/5 pairs.
fn level_params(level: u8) -> (u8, u8, u8) {
    match level.min(2) {
        0 => (5, 5, 3),
        1 => (6, 6, 4),
        _ => (7, 7, 5),
    }
}

/// Whether cells `a` and `b` are orthogonally adjacent on a `cols`-wide board.
fn cells_adjacent(a: u8, b: u8, cols: u8) -> bool {
    if cols == 0 {
        return false;
    }
    let (ar, ac) = (i32::from(a / cols), i32::from(a % cols));
    let (br, bc) = (i32::from(b / cols), i32::from(b % cols));
    (ar - br).abs() + (ac - bc).abs() == 1
}

/// Orthogonally adjacent cells of `cell`, in up/down/left/right order.
fn neighbours(cell: u8, rows: u8, cols: u8) -> Vec<u8> {
    if cols == 0 || cell >= rows * cols {
        return Vec::new();
    }
    let (r, c) = (cell / cols, cell % cols);
    let mut out = Vec::with_capacity(4);
    if r > 0 {
        out.push(cell - cols);
    }
    if r + 1 < rows {
        out.push(cell + cols);
    }
    if c > 0 {
        out.push(cell - 1);
    }
    if c + 1 < cols {
        out.push(cell + 1);
    }
    out
}

/// Flow position: endpoints, drawn paths and completion flags.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Flow {
    rows: u8,
    cols: u8,
    /// `(first, last)` snake cell of each pair's solution segment; only the
    /// first `pair_count` entries are used.
    endpoints: [(u8, u8); MAX_PAIRS],
    pair_count: u8,
    /// Cells of each pair's path, in draw order; len == `pair_count`, empty =
    /// untouched. Completed pairs keep their paths.
    paths: Vec<Vec<u8>>,
    /// Pair currently being drawn, if any. Invariant: when set, that pair's
    /// path is non-empty; when unset, every incomplete pair's path is empty.
    selected: Option<u8>,
    completed: [bool; MAX_PAIRS],
    /// SplitMix64 state after generation at construction.
    rng_state: u64,
    level: u8,
}

impl Default for Flow {
    fn default() -> Self {
        Self::new(DEFAULT_SEED, 1)
    }
}

impl Flow {
    /// New game on the `level` board (0 = Easy, 1 = Medium, 2 = Hard;
    /// clamped to ≤2) generated deterministically from `seed`.
    pub fn new(seed: u64, level: u8) -> Self {
        let (endpoints, pair_count, _solutions, rng_state) = Self::generate_full(seed, level);
        let level = level.min(2);
        Self {
            rows: level_params(level).0,
            cols: level_params(level).1,
            endpoints,
            pair_count,
            paths: vec![Vec::new(); pair_count as usize],
            selected: None,
            completed: [false; MAX_PAIRS],
            rng_state,
            level,
        }
    }

    /// Pure generation: the endpoints and hidden solution paths for
    /// (`seed`, `level`). The constructor keeps only the endpoints;
    /// [`Self::new`] restarts the same stream internally so the advanced
    /// RNG state matches. Tests re-run this to play the solution.
    pub fn generate(seed: u64, level: u8) -> (Vec<(u8, u8)>, Vec<Vec<u8>>) {
        let (endpoints, pair_count, solutions, _rng_state) = Self::generate_full(seed, level);
        (endpoints[..pair_count as usize].to_vec(), solutions)
    }

    /// Generation returning the fixed-size endpoint array, pair count,
    /// solution segments and the RNG state after sampling.
    fn generate_full(seed: u64, level: u8) -> ([(u8, u8); MAX_PAIRS], u8, Vec<Vec<u8>>, u64) {
        let level = level.min(2);
        let (rows, cols, pair_count) = level_params(level);
        let n = rows as usize * cols as usize;
        let k = pair_count as usize;
        let mut rng_state = seed;

        // Boustrophedon snake: row 0 left→right, row 1 right→left, …
        let mut snake: Vec<u8> = Vec::with_capacity(n);
        for r in 0..rows {
            if r % 2 == 0 {
                for c in 0..cols {
                    snake.push(r * cols + c);
                }
            } else {
                for c in (0..cols).rev() {
                    snake.push(r * cols + c);
                }
            }
        }
        // Seed-chosen orientation variant: bit 0 transposes (swap row/col;
        // grids are square), bit 1 reverses the whole snake.
        let variant = next_u64(&mut rng_state) % 4;
        if variant & 1 == 1 {
            for cell in &mut snake {
                let (r, c) = (*cell / cols, *cell % cols);
                *cell = c * cols + r;
            }
        }
        if variant & 2 == 2 {
            snake.reverse();
        }

        // Cut the snake into K contiguous segments of ≥3 cells: sample K−1
        // cut positions from [3, N−3] with spacing ≥3 (≤1000 tries, then
        // fall back to even division).
        let cuts = sample_cuts(n, k, &mut rng_state);
        let mut solutions: Vec<Vec<u8>> = Vec::with_capacity(k);
        let mut start = 0usize;
        for &cut in cuts.iter().chain(std::iter::once(&n)) {
            solutions.push(snake[start..cut].to_vec());
            start = cut;
        }
        debug_assert_eq!(solutions.len(), k);
        debug_assert!(solutions.iter().all(|s| s.len() >= 3));

        let mut endpoints = [(0u8, 0u8); MAX_PAIRS];
        for (i, segment) in solutions.iter().enumerate() {
            endpoints[i] = (segment[0], segment[segment.len() - 1]);
        }
        (endpoints, pair_count, solutions, rng_state)
    }

    pub fn rows(&self) -> u8 {
        self.rows
    }

    pub fn cols(&self) -> u8 {
        self.cols
    }

    /// Total cells on the board (`rows * cols`).
    pub fn cells(&self) -> u8 {
        self.rows * self.cols
    }

    pub fn pair_count(&self) -> u8 {
        self.pair_count
    }

    pub fn level(&self) -> u8 {
        self.level
    }

    /// Endpoint cell of `pair`: `which` 0 = first segment cell, 1 = last.
    /// Out-of-range pairs/whiches return 0.
    pub fn endpoint(&self, pair: u8, which: u8) -> u8 {
        if pair >= self.pair_count || which > 1 {
            return 0;
        }
        let (a, b) = self.endpoints[pair as usize];
        if which == 0 { a } else { b }
    }

    /// The used endpoints, as `(a, b)` pairs in pair order.
    pub fn endpoints(&self) -> &[(u8, u8)] {
        &self.endpoints[..self.pair_count as usize]
    }

    /// Drawn cells of `pair` in draw order (empty when untouched or cleared).
    /// Out-of-range pairs return an empty slice.
    pub fn path(&self, pair: u8) -> &[u8] {
        self.paths.get(pair as usize).map_or(&[], Vec::as_slice)
    }

    /// Pair currently being drawn, if any.
    pub fn selected(&self) -> Option<u8> {
        self.selected
    }

    pub fn is_completed(&self, pair: u8) -> bool {
        pair < self.pair_count && self.completed[pair as usize]
    }

    /// Pair owning `cell` for the UI: the pair if the cell is in any path
    /// **or is any endpoint** (untouched endpoints report their pair so UI
    /// dots colour correctly), else −1. Out-of-range cells return −1.
    pub fn owner(&self, cell: u8) -> i8 {
        if cell >= self.cells() {
            return -1;
        }
        if let Some(pair) = self.path_owner(cell) {
            return pair as i8;
        }
        if let Some(pair) = self.endpoint_pair(cell) {
            return pair as i8;
        }
        -1
    }

    pub fn all_completed(&self) -> bool {
        (0..self.pair_count as usize).all(|i| self.completed[i])
    }

    /// SplitMix64 state after generation (kept for deterministic replay).
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }

    /// Pair (index) whose endpoint `cell` is, if any.
    fn endpoint_pair(&self, cell: u8) -> Option<u8> {
        (0..self.pair_count).find(|&pair| {
            let (a, b) = self.endpoints[pair as usize];
            cell == a || cell == b
        })
    }

    /// The other endpoint of `pair` from one of its endpoints.
    fn other_endpoint(&self, pair: u8, cell: u8) -> u8 {
        let (a, b) = self.endpoints[pair as usize];
        if cell == a { b } else { a }
    }

    /// Pair whose drawn path contains `cell`, if any.
    fn path_owner(&self, cell: u8) -> Option<u8> {
        self.paths.iter().position(|path| path.contains(&cell)).map(|pair| pair as u8)
    }

    /// Internal empty sense for legality: in no path and not any endpoint.
    fn is_empty(&self, cell: u8) -> bool {
        self.path_owner(cell).is_none() && self.endpoint_pair(cell).is_none()
    }
}

/// Sample K−1 cut positions in `[3, N−3]` with mutual spacing ≥3 (segment
/// lengths ≥3, including first/last), by random attempts; after 1000 failed
/// attempts fall back to even division.
fn sample_cuts(n: usize, k: usize, rng_state: &mut u64) -> Vec<usize> {
    // Values 3..=(N−3) inclusive: N−5 candidates.
    let span = (n - 5) as u64;
    for _ in 0..1000 {
        let mut cuts: Vec<usize> = Vec::with_capacity(k - 1);
        let mut valid = true;
        for _ in 0..k - 1 {
            let cut = 3 + (next_u64(rng_state) % span) as usize;
            if cuts.iter().any(|&prev| prev.abs_diff(cut) < 3) {
                valid = false;
                break;
            }
            cuts.push(cut);
        }
        if valid {
            cuts.sort_unstable();
            return cuts;
        }
    }
    (1..k).map(|i| i * n / k).collect()
}

impl Rules for Flow {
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
        match self.selected {
            None => {
                for pair in 0..self.pair_count {
                    if !self.completed[pair as usize] {
                        let (a, b) = self.endpoints[pair as usize];
                        out.push(a);
                        out.push(b);
                    }
                }
            }
            Some(pair) => {
                let path = self.path(pair);
                if let Some(&tip) = path.last() {
                    for cell in neighbours(tip, self.rows, self.cols) {
                        if self.is_empty(cell) {
                            out.push(cell);
                        }
                    }
                    if path.len() >= 2 {
                        out.push(path[path.len() - 2]);
                    }
                    let other = self.other_endpoint(pair, path[0]);
                    if cells_adjacent(tip, other, self.cols) {
                        out.push(other);
                    }
                }
                out.push(CLEAR);
            }
        }
    }

    fn apply(&mut self, mv: u8) {
        if self.outcome().is_over() || !self.is_legal(mv) {
            return;
        }
        debug_assert!(self.is_legal(mv), "illegal flow tap {mv} in {self:?}");
        if mv == CLEAR {
            let pair = self.selected.expect("clear is legal only when selected");
            self.paths[pair as usize].clear();
            self.selected = None;
            return;
        }
        match self.selected {
            None => {
                let pair = self.endpoint_pair(mv).expect("legal tap is an endpoint");
                self.paths[pair as usize] = vec![mv];
                self.selected = Some(pair);
            }
            Some(pair) => {
                // Copy what the decision needs before mutably borrowing the path.
                let drawn = &self.paths[pair as usize];
                let prev = (drawn.len() >= 2).then(|| drawn[drawn.len() - 2]);
                let other = self.other_endpoint(pair, drawn[0]);
                let path = &mut self.paths[pair as usize];
                if prev == Some(mv) {
                    path.pop();
                    return;
                }
                path.push(mv);
                if mv == other {
                    self.completed[pair as usize] = true;
                    self.selected = None;
                }
            }
        }
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // Same level, new layout (Hangman attempt-loop): never replay the
        // current endpoints.
        for attempt in 0..1000u64 {
            let candidate = Flow::new(
                derive_seed(seed, games_started.wrapping_mul(1000).wrapping_add(attempt)),
                self.level,
            );
            if candidate.endpoints() != self.endpoints() {
                return candidate;
            }
        }
        Flow::new(derive_seed(seed, games_started), self.level)
    }

    fn outcome(&self) -> Outcome {
        if self.all_completed() { Outcome::Won(0) } else { Outcome::Ongoing }
    }

    fn is_legal(&self, mv: u8) -> bool {
        if self.outcome().is_over() {
            return false;
        }
        if mv == CLEAR {
            return self.selected.is_some();
        }
        if mv >= self.cells() {
            return false;
        }
        match self.selected {
            None => match self.endpoint_pair(mv) {
                Some(pair) => !self.completed[pair as usize],
                None => false,
            },
            Some(pair) => {
                let path = self.path(pair);
                let Some(&tip) = path.last() else {
                    return false;
                };
                if path.len() >= 2 && mv == path[path.len() - 2] {
                    return true;
                }
                if mv == self.other_endpoint(pair, path[0]) && cells_adjacent(tip, mv, self.cols) {
                    return true;
                }
                self.is_empty(mv) && cells_adjacent(tip, mv, self.cols)
            }
        }
    }

    fn encode_move(&self, mv: u8) -> u32 {
        u32::from(mv)
    }

    fn decode_move(&self, code: u32) -> Option<u8> {
        // Tapped cells are < N ≤ 49, so 255 cannot collide with a cell.
        if code == u32::from(CLEAR) {
            Some(CLEAR)
        } else if code < u32::from(self.cells()) {
            Some(code as u8)
        } else {
            None
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn legal(g: &Flow) -> Vec<u8> {
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        moves
    }

    fn play(g: &mut Flow, moves: &[u8]) {
        for &mv in moves {
            assert!(g.is_legal(mv), "tap {mv} should be legal in {g:?}");
            g.apply(mv);
        }
    }

    /// 5×5 board, pair 0: cells 0–2, pair 1: cells 24–20 (row-major).
    fn crafted_default() -> Flow {
        crafted([(0, 2), (24, 20), (0, 0), (0, 0), (0, 0)], 2)
    }

    fn crafted(endpoints: [(u8, u8); MAX_PAIRS], pair_count: u8) -> Flow {
        Flow {
            rows: 5,
            cols: 5,
            endpoints,
            pair_count,
            paths: vec![Vec::new(); pair_count as usize],
            selected: None,
            completed: [false; MAX_PAIRS],
            rng_state: 0,
            level: 0,
        }
    }

    #[test]
    fn generation_yields_distinct_on_grid_endpoints() {
        for level in 0..=2u8 {
            for seed in 0..20u64 {
                let (endpoints, solutions) = Flow::generate(seed, level);
                let g = Flow::new(seed, level);
                assert_eq!(endpoints, g.endpoints().to_vec(), "seed {seed} level {level}");
                assert_eq!(solutions.len() as u8, g.pair_count());
                let cells = g.cells();
                // Pairs ≥3 cells along the snake, endpoints distinct/on-grid.
                let mut flat: Vec<u8> = endpoints.iter().flat_map(|&(a, b)| [a, b]).collect();
                assert!(flat.iter().all(|&c| c < cells));
                flat.sort_unstable();
                let distinct = flat.clone();
                flat.dedup();
                assert_eq!(flat.len(), distinct.len(), "endpoints distinct");
                for (pair, (segment, &(a, b))) in solutions.iter().zip(&endpoints).enumerate() {
                    assert!(segment.len() >= 3, "segment {pair} has ≥3 cells");
                    assert_eq!((segment[0], segment[segment.len() - 1]), (a, b));
                    assert_eq!(g.endpoint(pair as u8, 0), a);
                    assert_eq!(g.endpoint(pair as u8, 1), b);
                    for window in segment.windows(2) {
                        assert!(
                            cells_adjacent(window[0], window[1], g.cols()),
                            "snake neighbours stay adjacent"
                        );
                    }
                }
                // Segments partition the snake: every cell exactly once.
                let mut all: Vec<u8> = solutions.iter().flatten().copied().collect();
                all.sort_unstable();
                assert_eq!(all, (0..cells).collect::<Vec<u8>>());
            }
        }
    }

    #[test]
    fn generation_solution_wins() {
        for level in 0..=2u8 {
            for seed in [0u64, 1, 42, 999] {
                let mut g = Flow::new(seed, level);
                let (_endpoints, solutions) = Flow::generate(seed, level);
                for segment in &solutions {
                    for &cell in segment {
                        assert!(g.is_legal(cell), "solution tap {cell} in {g:?}");
                        g.apply(cell);
                    }
                }
                assert!(g.all_completed(), "seed {seed} level {level}");
                assert_eq!(g.outcome(), Outcome::Won(0));
            }
        }
    }

    #[test]
    fn tap_non_endpoint_with_nothing_selected_is_illegal() {
        let mut g = crafted_default();
        assert!(!g.is_legal(1), "empty cell");
        assert!(!g.is_legal(12), "empty centre");
        assert!(!g.is_legal(CLEAR), "nothing to clear");
        assert!(g.is_legal(0) && g.is_legal(20));
        let before = g.clone();
        g.apply(12);
        g.apply(CLEAR);
        assert_eq!(g, before);
        assert!(!legal(&g).contains(&12));
    }

    #[test]
    fn extend_requires_orthogonal_adjacency_to_tip() {
        let mut g = crafted_default();
        play(&mut g, &[0]);
        assert!(g.is_legal(5), "below the tip");
        assert!(g.is_legal(1), "right of the tip");
        assert!(!g.is_legal(6), "diagonal from the tip");
        assert!(!g.is_legal(12), "jump from the tip");
        assert!(!g.is_legal(2), "own other endpoint, not adjacent yet");
        assert!(!g.is_legal(0), "the tip itself");
        let before = g.clone();
        g.apply(6);
        assert_eq!(g, before, "illegal taps are no-ops");
        play(&mut g, &[1]);
        assert!(g.is_legal(2), "other endpoint adjacent to the new tip");
    }

    #[test]
    fn cannot_enter_other_pair_endpoint_or_cross_paths() {
        // Other pair's endpoint, orthogonally adjacent to the tip.
        let mut g = crafted([(0, 2), (5, 7), (0, 0), (0, 0), (0, 0)], 2);
        play(&mut g, &[0]);
        assert!(!g.is_legal(5), "endpoint of pair 1");
        let before = g.clone();
        g.apply(5);
        assert_eq!(g, before);

        // A completed pair's path cells reject entry from another pair.
        let mut g = crafted([(0, 1), (11, 10), (0, 0), (0, 0), (0, 0)], 2);
        play(&mut g, &[0, 1]);
        assert!(g.is_completed(0));
        play(&mut g, &[11, 6]);
        assert!(!g.is_legal(1), "completed path cell above the tip");
        assert!(!g.is_legal(0), "completed endpoint, diagonal anyway");
        let before = g.clone();
        g.apply(1);
        assert_eq!(g, before);
    }

    #[test]
    fn backtrack_pops_tip() {
        let mut g = crafted_default();
        play(&mut g, &[0, 5, 6]);
        assert_eq!(g.path(0), &[0, 5, 6]);
        play(&mut g, &[5]);
        assert_eq!(g.path(0), &[0, 5]);
        assert_eq!(g.selected(), Some(0));
        play(&mut g, &[0]);
        assert_eq!(g.path(0), &[0]);
        assert_eq!(g.selected(), Some(0), "still drawing from the start cell");
        assert!(!g.is_legal(0), "no cell behind a length-1 path");
        assert!(g.is_legal(CLEAR));
    }

    #[test]
    fn clear_only_affects_selected_pair() {
        let mut g = crafted_default();
        // Complete pair 1 first; clearing pair 0 must not touch it.
        play(&mut g, &[24, 23, 22, 21, 20]);
        assert!(g.is_completed(1));
        play(&mut g, &[0, 5]);
        assert!(g.is_legal(CLEAR));
        g.apply(CLEAR);
        assert_eq!(g.path(0), &[] as &[u8]);
        assert_eq!(g.selected(), None);
        assert_eq!(g.path(1), &[24, 23, 22, 21, 20]);
        assert!(g.is_completed(1));
        assert_eq!(g.owner(5), -1, "cleared cells are empty again");
        assert_eq!(g.owner(0), 0, "its endpoint still reports its pair");
        assert!(!g.is_legal(CLEAR), "nothing selected after clearing");
    }

    #[test]
    fn completed_pair_locks() {
        let mut g = crafted_default();
        play(&mut g, &[0, 1, 2]);
        assert!(g.is_completed(0));
        assert_eq!(g.selected(), None);
        assert_eq!(g.path(0), &[0, 1, 2], "completed paths stay");
        assert!(!g.is_legal(0), "cannot re-select a completed endpoint");
        assert!(!g.is_legal(2));
        assert!(!legal(&g).contains(&0));
        // While drawing pair 1, completed cells still reject entry.
        play(&mut g, &[24]);
        assert!(!g.is_legal(1), "completed path cell is not empty");
        let before = g.clone();
        g.apply(2);
        assert_eq!(g, before);
    }

    #[test]
    fn win_when_all_pairs_completed() {
        let mut g = crafted_default();
        play(&mut g, &[0, 1, 2, 24, 23, 22, 21, 20]);
        assert!(g.all_completed());
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert!(legal(&g).is_empty(), "no moves after a win");
        assert!(!g.is_legal(24));
        assert!(!g.is_legal(CLEAR));
        let before = g.clone();
        g.apply(CLEAR);
        assert_eq!(g, before);
    }

    #[test]
    fn moves_round_trip_through_codes() {
        for level in 0..=2u8 {
            let g = Flow::new(5, level);
            let cells = u32::from(g.cells());
            for code in 0..cells {
                assert_eq!(g.decode_move(code), Some(code as u8));
                assert_eq!(g.encode_move(code as u8), code);
            }
            assert_eq!(g.decode_move(g.encode_move(CLEAR)), Some(CLEAR));
            assert_eq!(g.decode_move(cells), None, "first out-of-range code");
            assert_eq!(g.decode_move(254), None);
            assert_eq!(g.decode_move(255), Some(CLEAR));
            assert_eq!(g.decode_move(256), None);
            assert_eq!(g.decode_move(u32::MAX), None);
        }
    }

    #[test]
    fn fresh_state_new_layout_same_size() {
        let g = Flow::new(11, 1);
        let fresh = g.fresh_state(123, 3);
        assert_eq!((fresh.rows(), fresh.cols(), fresh.pair_count(), fresh.level()), (6, 6, 4, 1));
        assert_ne!(fresh.endpoints(), g.endpoints());
        assert_eq!(fresh.selected(), None);
        assert!((0..fresh.pair_count()).all(|p| fresh.path(p).is_empty()));
        assert_eq!(fresh.outcome(), Outcome::Ongoing);
        // Deterministic for the same parameters.
        let again = g.fresh_state(123, 3);
        assert_eq!(fresh.endpoints(), again.endpoints());
        assert_eq!(fresh.rng_state(), again.rng_state());
    }

    #[test]
    fn deterministic_generation_per_seed() {
        assert_eq!(Flow::generate(42, 2), Flow::generate(42, 2));
        assert_eq!(Flow::new(42, 2), Flow::new(42, 2));
        assert_eq!(Flow::new(42, 2).rng_state(), Flow::new(42, 2).rng_state());
        // Different seeds can share a layout in principle; just assert the
        // seed is actually consumed (state differs after sampling often).
        let states: Vec<u64> = (0..8u64).map(|seed| Flow::new(seed, 0).rng_state()).collect();
        assert!(states.iter().collect::<std::collections::HashSet<_>>().len() > 1);
    }

    #[test]
    fn owner_reports_endpoints_and_paths() {
        let mut g = crafted_default();
        assert_eq!(g.owner(0), 0, "untouched endpoint");
        assert_eq!(g.owner(20), 1, "untouched endpoint of pair 1");
        assert_eq!(g.owner(12), -1, "empty centre");
        assert_eq!(g.owner(25), -1, "off the 5×5 board");
        play(&mut g, &[0, 5]);
        assert_eq!(g.owner(5), 0, "drawn path cell");
        assert_eq!(g.owner(0), 0);
    }

    #[test]
    fn level_is_clamped_and_sizes_match() {
        let hard = Flow::new(7, 99);
        assert_eq!(hard.level(), 2);
        assert_eq!((hard.rows(), hard.cols(), hard.pair_count()), (7, 7, 5));
        assert_eq!(hard, Flow::new(7, 2), "clamping matches level 2 exactly");
        assert_eq!((Flow::new(7, 0).rows(), Flow::new(7, 0).pair_count()), (5, 3));
        assert_eq!((Flow::new(7, 1).rows(), Flow::new(7, 1).pair_count()), (6, 4));
        assert_eq!(Flow::default(), Flow::new(DEFAULT_SEED, 1));
    }
}
