//! Nonogram (Picross): paint cells so the filled set matches the hidden
//! picture, guided only by the row/column run-length clues.
//!
//! # Rules
//! - One seat (solo). A picture is picked at construction from the embedded
//!   pictures for the level's size; the player toggles cells between empty,
//!   filled and cross marks.
//! - A filled-toggle sets a filled cell back to empty and anything else
//!   (empty or cross) to filled; a cross-toggle sets a crossed cell back to
//!   empty and anything else to cross. Crosses are scratch marks: they do
//!   not affect the win check, which compares the filled set against the
//!   solution exactly.
//! - The game is won ([`Outcome::Won`]) when every cell's filled-ness
//!   matches the solution. There is no losing outcome.
//!
//! # Moves
//! Move codes are `u16`: `0..cells-1` toggles filled on a cell
//! (`row * cols + col`), `1000..1000 + cells - 1` toggles a cross on a
//! cell. Encoding is the identity; the UI picks the tool (Fill or X),
//! there is no cycle-on-tap.
//!
//! # Randomness and replay
//! The picture is chosen only in [`Nonogram::new`] and
//! [`Rules::fresh_state`], from a SplitMix64 step whose advanced state is
//! carried in the game state (the same step/finaliser as `crate::rng`).
//! Nothing in `apply` consumes randomness, so a position plus its move log
//! rebuilds byte-for-byte (undo/restart). The solution itself is never
//! exposed to the board view while playing; only the player cells and the
//! solution's run-length clues cross the FFI.

use crate::rng::derive_seed;
use crate::rules::{Outcome, Rules, Seat};

/// Clue numbers reserved per row/column in the board view. At 15 wide the
/// worst line alternates `1,1,…,1` (8 runs), so 8 slots always suffice.
pub const CLUE_SLOTS: usize = 8;

/// Largest board (15×15), the capacity of the fixed-size state arrays.
pub const MAX_CELLS: usize = 225;

/// Fixed seed [`Nonogram::default`] deals from (the Pig precedent).
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

/// Cell mark: untouched.
pub const CELL_EMPTY: u8 = 0;
/// Cell mark: filled by the player.
pub const CELL_FILLED: u8 = 1;
/// Cell mark: crossed out by the player (a scratch mark, not a fill).
pub const CELL_CROSS: u8 = 2;

/// First move code of the cross-toggle range (`1000 + cell`).
const CROSS_OFFSET: u16 = 1000;

/// Board size `(rows, cols)` for a difficulty `level` (0 = Easy, 1 =
/// Medium, 2 = Hard; clamped to at most 2): 5×5, 10×10, 15×15.
pub fn size_for_level(level: u8) -> (u8, u8) {
    match level.min(2) {
        0 => (5, 5),
        1 => (10, 10),
        _ => (15, 15),
    }
}

/// Shipped 5×5 pictures, one string per row: `'#'` filled, `'.'` empty.
pub const PICTURES_5: &[&[&str]] = &[
    // Diamond.
    &["..#..", ".###.", "#####", ".###.", "..#.."],
    // Plus.
    &["..#..", "..#..", "#####", "..#..", "..#.."],
    // Frame.
    &["#####", "#...#", "#...#", "#...#", "#####"],
];

/// Shipped 10×10 pictures.
pub const PICTURES_10: &[&[&str]] = &[
    // Mushroom.
    &[
        "..######..",
        ".########.",
        "##########",
        "##########",
        "..######..",
        "....##....",
        "....##....",
        "....##....",
        "...####...",
        "...####...",
    ],
    // Heart.
    &[
        ".##....##.",
        "####..####",
        "##########",
        "##########",
        ".########.",
        "..######..",
        "...####...",
        "....##....",
        "....##....",
        "....##....",
    ],
    // Arrow.
    &[
        "....#.....",
        "....##....",
        "....###...",
        "....####..",
        "##########",
        "##########",
        "....####..",
        "....###...",
        "....##....",
        "....#.....",
    ],
];

/// Shipped 15×15 pictures.
pub const PICTURES_15: &[&[&str]] = &[
    // Heart.
    &[
        "..###.....###..",
        ".#####...#####.",
        ".#############.",
        "###############",
        "###############",
        ".#############.",
        ".#############.",
        "..###########..",
        "..###########..",
        "...#########...",
        "...#########...",
        "....#######....",
        "....#######....",
        ".....#####.....",
        "......###......",
    ],
    // Diamond.
    &[
        ".......#.......",
        "......###......",
        ".....#####.....",
        "....#######....",
        "...#########...",
        "..###########..",
        ".#############.",
        "###############",
        ".#############.",
        "..###########..",
        "...#########...",
        "....#######....",
        ".....#####.....",
        "......###......",
        ".......#.......",
    ],
];

/// The shipped pictures for a clamped `level`.
fn pictures_for_level(level: u8) -> &'static [&'static [&'static str]] {
    match level.min(2) {
        0 => PICTURES_5,
        1 => PICTURES_10,
        _ => PICTURES_15,
    }
}

/// Next SplitMix64 output, advancing `rng_state` (the same step and
/// finaliser as Pig's dice and `crate::rng::derive_seed`).
fn next_u64(rng_state: &mut u64) -> u64 {
    *rng_state = rng_state.wrapping_add(0x9E37_79B9_7F4A_7C15);
    let mut z = *rng_state;
    z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    z ^ (z >> 31)
}

/// Run-lengths of the `true` runs in `cells`, in order. A line with no
/// filled cell is `[0]`, so it compares equal to an all-empty clue.
fn run_lengths<I: Iterator<Item = bool>>(cells: I) -> Vec<u8> {
    let mut runs = Vec::new();
    let mut current: u8 = 0;
    for filled in cells {
        if filled {
            current = current.saturating_add(1);
        } else if current > 0 {
            runs.push(current);
            current = 0;
        }
    }
    if current > 0 {
        runs.push(current);
    }
    if runs.is_empty() {
        runs.push(0);
    }
    runs
}

/// Nonogram position: the hidden solution, the player's marks, the board
/// size/level, the picture index and the SplitMix64 state left over from
/// picking the picture. Only the first `rows * cols` entries of the fixed
/// arrays are used.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub struct Nonogram {
    /// The hidden picture: `true` where a cell must be filled.
    solution: [bool; MAX_CELLS],
    /// Player marks (0 empty, 1 filled, 2 cross) over the first
    /// `rows * cols` entries.
    cells: [u8; MAX_CELLS],
    rows: u8,
    cols: u8,
    /// Difficulty level the board was sized for (0, 1 or 2).
    level: u8,
    /// Index of the picked picture within its level's list (the
    /// `fresh_state` anti-repeat key).
    picture: u8,
    /// SplitMix64 state, advanced once at construction to pick the picture.
    rng_state: u64,
}

impl Default for Nonogram {
    fn default() -> Self {
        Self::new(DEFAULT_SEED, 1)
    }
}

impl Nonogram {
    /// New game: board sized by `level` (clamped to at most 2), picture
    /// picked from `seed` by one SplitMix64 step.
    pub fn new(seed: u64, level: u8) -> Self {
        let level = level.min(2);
        let pictures = pictures_for_level(level);
        let mut rng_state = seed;
        let idx = (next_u64(&mut rng_state) % pictures.len() as u64) as usize;
        Self::from_picture_rows(pictures[idx], idx as u8, rng_state, level)
    }

    /// Convenience for tests: a Medium (level 1) game from `seed`. The FFI
    /// layer always passes the level explicitly.
    pub fn with_seed(seed: u64) -> Self {
        Self::new(seed, 1)
    }

    /// Builds a position from explicit picture rows (`'#'` filled,
    /// `'.'` empty, all rows the same length). Used by [`Nonogram::new`]
    /// and by tests crafting known boards.
    fn from_picture_rows(picture_rows: &[&str], picture: u8, rng_state: u64, level: u8) -> Self {
        let rows = picture_rows.len() as u8;
        let cols = picture_rows.first().map_or(0, |row| row.len()) as u8;
        debug_assert!(
            picture_rows.iter().all(|row| row.len() == cols as usize),
            "every picture row must match the first row's length"
        );
        debug_assert!(
            (rows as usize) * (cols as usize) <= MAX_CELLS,
            "picture exceeds the {MAX_CELLS}-cell capacity"
        );
        let mut solution = [false; MAX_CELLS];
        for (r, row) in picture_rows.iter().enumerate() {
            for (c, byte) in row.bytes().enumerate() {
                debug_assert!(
                    byte == b'#' || byte == b'.',
                    "picture cells are '#' or '.', got {byte:?}"
                );
                solution[r * cols as usize + c] = byte == b'#';
            }
        }
        Self { solution, cells: [CELL_EMPTY; MAX_CELLS], rows, cols, level, picture, rng_state }
    }

    pub fn rows(&self) -> u8 {
        self.rows
    }

    pub fn cols(&self) -> u8 {
        self.cols
    }

    pub fn level(&self) -> u8 {
        self.level
    }

    /// Index of the current picture within its level's list.
    pub fn picture_index(&self) -> u8 {
        self.picture
    }

    /// Active cell count (`rows * cols`).
    pub fn cell_count(&self) -> usize {
        self.rows as usize * self.cols as usize
    }

    /// Player mark on cell `i` (0 empty, 1 filled, 2 cross); `0` outside
    /// the board.
    pub fn cell(&self, i: usize) -> u8 {
        if i < self.cell_count() { self.cells[i] } else { CELL_EMPTY }
    }

    /// Player marks over the active cells, row-major (0/1/2 as in
    /// [`Nonogram::cell`]).
    pub fn cells(&self) -> &[u8] {
        &self.cells[..self.cell_count()]
    }

    /// Whether cell `i` is filled in the hidden solution. For tests and
    /// the `fresh_state` comparison only; never part of the board view
    /// while playing.
    pub fn solution_cell(&self, i: usize) -> bool {
        i < self.cell_count() && self.solution[i]
    }

    /// Current SplitMix64 state (left over from picking the picture).
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }

    /// How many cells the player has filled.
    pub fn filled_count(&self) -> u16 {
        self.cells[..self.cell_count()].iter().filter(|&&mark| mark == CELL_FILLED).count() as u16
    }

    /// Solution clue runs per row, left to right; an all-empty row is
    /// `[0]`.
    pub fn row_clues(&self) -> Vec<Vec<u8>> {
        (0..self.rows).map(|r| self.solution_row_runs(r)).collect()
    }

    /// Solution clue runs per column, top to bottom; an all-empty column
    /// is `[0]`.
    pub fn col_clues(&self) -> Vec<Vec<u8>> {
        (0..self.cols).map(|c| self.solution_col_runs(c)).collect()
    }

    /// Whether row `r`'s filled runs already match its clue. Crosses and
    /// empties are ignored, so trailing crosses never block a done line,
    /// but a wrongly filled cell does.
    pub fn row_done(&self, r: u8) -> bool {
        if r >= self.rows {
            return false;
        }
        let player = run_lengths((0..self.cols).map(|c| self.cell_at(r, c) == CELL_FILLED));
        player == self.solution_row_runs(r)
    }

    /// Whether column `c`'s filled runs already match its clue; see
    /// [`Nonogram::row_done`].
    pub fn col_done(&self, c: u8) -> bool {
        if c >= self.cols {
            return false;
        }
        let player = run_lengths((0..self.rows).map(|r| self.cell_at(r, c) == CELL_FILLED));
        player == self.solution_col_runs(c)
    }

    fn cell_at(&self, r: u8, c: u8) -> u8 {
        self.cells[r as usize * self.cols as usize + c as usize]
    }

    fn solution_row_runs(&self, r: u8) -> Vec<u8> {
        let base = r as usize * self.cols as usize;
        run_lengths((0..self.cols).map(|c| self.solution[base + c as usize]))
    }

    fn solution_col_runs(&self, c: u8) -> Vec<u8> {
        let cols = self.cols as usize;
        run_lengths((0..self.rows).map(|r| self.solution[r as usize * cols + c as usize]))
    }
}

impl Rules for Nonogram {
    type Move = u16;

    fn seats(&self) -> u8 {
        1
    }

    fn to_move(&self) -> Seat {
        0
    }

    fn legal_moves(&self, out: &mut Vec<u16>) {
        if self.outcome().is_over() {
            return;
        }
        let cells = self.cell_count() as u16;
        out.extend(0..cells);
        out.extend(CROSS_OFFSET..CROSS_OFFSET + cells);
    }

    fn apply(&mut self, mv: u16) {
        if self.outcome().is_over() {
            return;
        }
        if mv >= CROSS_OFFSET {
            let idx = (mv - CROSS_OFFSET) as usize;
            if idx >= self.cell_count() {
                return;
            }
            debug_assert!(self.is_legal(mv), "illegal nonogram cross {mv} in {self:?}");
            self.cells[idx] = if self.cells[idx] == CELL_CROSS { CELL_EMPTY } else { CELL_CROSS };
        } else {
            let idx = mv as usize;
            if idx >= self.cell_count() {
                return;
            }
            debug_assert!(self.is_legal(mv), "illegal nonogram fill {mv} in {self:?}");
            self.cells[idx] = if self.cells[idx] == CELL_FILLED { CELL_EMPTY } else { CELL_FILLED };
        }
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // Each restart deals a different picture of the same level,
        // deriving the pick from the restart count as Hangman does.
        for attempt in 0..1000u64 {
            let candidate = Nonogram::new(
                derive_seed(seed, games_started.wrapping_mul(1000).wrapping_add(attempt)),
                self.level,
            );
            if candidate.picture != self.picture {
                return candidate;
            }
        }
        Nonogram::new(derive_seed(seed, games_started), self.level)
    }

    fn outcome(&self) -> Outcome {
        // Crosses never block the win: only each cell's filled-ness vs.
        // the solution matters (a cross on a solution cell blocks only
        // because that cell is not filled).
        let won =
            (0..self.cell_count()).all(|i| (self.cells[i] == CELL_FILLED) == self.solution[i]);
        if won { Outcome::Won(0) } else { Outcome::Ongoing }
    }

    fn is_legal(&self, mv: u16) -> bool {
        if self.outcome().is_over() {
            return false;
        }
        if mv >= CROSS_OFFSET {
            usize::from(mv - CROSS_OFFSET) < self.cell_count()
        } else {
            (mv as usize) < self.cell_count()
        }
    }

    fn encode_move(&self, mv: u16) -> u32 {
        u32::from(mv)
    }

    fn decode_move(&self, code: u32) -> Option<u16> {
        let cells = self.cell_count() as u32;
        if code < u32::from(CROSS_OFFSET) {
            (code < cells).then_some(code as u16)
        } else {
            let offset = code - u32::from(CROSS_OFFSET);
            (offset < cells).then_some(code as u16)
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Board with an empty row and single-gap splits, so the expected
    /// clues below are known by hand:
    ///
    /// ```text
    /// ##.##      row clues: 2 2 / 0 / 1 / 3 / 1 1
    /// .....      col clues: 1 1 / 1 1 / 2 / 1 1 / 1 1
    /// #....
    /// .###.
    /// ..#.#
    /// ```
    fn crafted() -> Nonogram {
        Nonogram::from_picture_rows(&["##.##", ".....", "#....", ".###.", "..#.#"], 0, 0, 0)
    }

    fn solution_indices(g: &Nonogram) -> Vec<u16> {
        (0..g.cell_count()).filter(|&i| g.solution_cell(i)).map(|i| i as u16).collect()
    }

    #[test]
    fn clues_computed_for_known_picture() {
        let g = crafted();
        assert_eq!(g.row_clues(), vec![vec![2, 2], vec![0], vec![1], vec![3], vec![1, 1],]);
        assert_eq!(g.col_clues(), vec![vec![1, 1], vec![1, 1], vec![2], vec![1, 1], vec![1, 1],]);
    }

    #[test]
    fn toggle_filled_and_cross_cycle() {
        let mut g = crafted();
        // Filled toggle: empty -> filled -> empty.
        g.apply(0);
        assert_eq!(g.cell(0), CELL_FILLED);
        g.apply(0);
        assert_eq!(g.cell(0), CELL_EMPTY);
        // Cross toggle: empty -> cross -> empty.
        g.apply(1000);
        assert_eq!(g.cell(0), CELL_CROSS);
        g.apply(1000);
        assert_eq!(g.cell(0), CELL_EMPTY);
        // Each tool overwrites the other mark.
        g.apply(0);
        g.apply(1000);
        assert_eq!(g.cell(0), CELL_CROSS, "cross overwrites a fill");
        g.apply(0);
        assert_eq!(g.cell(0), CELL_FILLED, "fill overwrites a cross");
    }

    #[test]
    fn win_when_filled_matches_solution_exactly() {
        // Crosses on solution-empty cells do not block the win.
        let mut g = crafted();
        for i in 0..g.cell_count() {
            if !g.solution_cell(i) {
                g.apply(1000 + i as u16);
            }
        }
        assert_eq!(g.outcome(), Outcome::Ongoing, "crosses alone never win");
        for mv in solution_indices(&g) {
            g.apply(mv);
        }
        assert_eq!(g.outcome(), Outcome::Won(0));
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.is_empty(), "no moves once won");
        assert!(!g.is_legal(0));

        // One wrong fill blocks the win until it is toggled off.
        let mut g = crafted();
        g.apply(2); // row 0, column 2 is '.' in the solution
        for mv in solution_indices(&g) {
            g.apply(mv);
        }
        assert_eq!(g.outcome(), Outcome::Ongoing, "a wrong fill blocks the win");
        g.apply(2);
        assert_eq!(g.outcome(), Outcome::Won(0));

        // A cross on a solution cell blocks only because it is not filled.
        let mut g = crafted();
        g.apply(1000); // cross cell 0, which the solution fills
        for mv in solution_indices(&g) {
            if mv != 0 {
                g.apply(mv);
            }
        }
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert!(!g.row_done(0));
        g.apply(1000); // clear the cross: still not filled
        assert_eq!(g.outcome(), Outcome::Ongoing);
        g.apply(0);
        assert_eq!(g.outcome(), Outcome::Won(0));
    }

    #[test]
    fn row_done_ignores_crosses_but_not_wrong_fills() {
        let mut g = crafted();
        // Row 1 is all-empty in the solution: with nothing filled it is
        // already done.
        assert!(g.row_done(1));
        assert!(!g.row_done(0));
        for mv in [0u16, 1, 3, 4] {
            g.apply(mv);
        }
        assert!(g.row_done(0));
        g.apply(1002); // cross the gap cell: ignored by the check
        assert!(g.row_done(0), "a cross in the gap keeps the line done");

        let mut g = crafted();
        for mv in [0u16, 1, 2, 3, 4] {
            g.apply(mv);
        }
        assert!(!g.row_done(0), "filling the gap breaks the line");
        g.apply(2);
        assert!(g.row_done(0));
        assert!(!g.col_done(2), "column 2 still misses its lower fills");
        assert!(!g.row_done(99), "out-of-range rows are never done");
    }

    #[test]
    fn every_shipped_picture_has_valid_dimensions_and_clues() {
        assert_eq!(PICTURES_5.len(), 3);
        assert_eq!(PICTURES_10.len(), 3);
        assert!(PICTURES_15.len() >= 2);
        for (pictures, level) in [(PICTURES_5, 0u8), (PICTURES_10, 1u8), (PICTURES_15, 2u8)] {
            let (rows, cols) = size_for_level(level);
            for picture in pictures {
                assert_eq!(picture.len(), rows as usize);
                let mut any_filled = false;
                let mut any_empty = false;
                for row in *picture {
                    assert_eq!(row.len(), cols as usize, "{row:?}");
                    assert!(
                        row.bytes().all(|b| b == b'#' || b == b'.'),
                        "only '#' and '.' in {row:?}"
                    );
                    any_filled |= row.contains('#');
                    any_empty |= row.contains('.');
                    assert!(
                        run_lengths(row.bytes().map(|b| b == b'#')).len() <= CLUE_SLOTS,
                        "row clues of {row:?} fit {CLUE_SLOTS} slots"
                    );
                }
                for c in 0..cols as usize {
                    let column: Vec<bool> =
                        picture.iter().map(|row| row.as_bytes()[c] == b'#').collect();
                    assert!(
                        run_lengths(column.into_iter()).len() <= CLUE_SLOTS,
                        "column {c} clues fit {CLUE_SLOTS} slots"
                    );
                }
                assert!(any_filled, "no shipped picture is all-empty");
                assert!(any_empty, "no shipped picture is all-full");
            }
        }
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = crafted(); // 25 cells
        for mv in 0..25u16 {
            assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv));
            assert!(g.is_legal(mv));
        }
        for mv in 1000..1025u16 {
            assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv));
            assert!(g.is_legal(mv));
        }
        assert_eq!(g.encode_move(1024), 1024, "encoding is the identity");
        assert_eq!(g.decode_move(25), None);
        assert_eq!(g.decode_move(999), None);
        assert_eq!(g.decode_move(1025), None);
        assert_eq!(g.decode_move(u32::MAX), None);
        assert!(!g.is_legal(25));
        assert!(!g.is_legal(1025));

        let g = Nonogram::new(7, 2); // 225 cells
        assert_eq!(g.decode_move(224), Some(224));
        assert_eq!(g.decode_move(225), None);
        assert_eq!(g.decode_move(1224), Some(1224));
        assert_eq!(g.decode_move(1225), None);
    }

    #[test]
    fn fresh_state_keeps_level_changes_picture() {
        for level in 0..=2u8 {
            for seed in 0..10u64 {
                let g = Nonogram::new(seed, level);
                for games_started in [1u64, 2, 3, 123] {
                    let fresh = g.fresh_state(seed, games_started);
                    assert_eq!(fresh.level(), level);
                    assert_eq!((fresh.rows(), fresh.cols()), size_for_level(level));
                    assert_ne!(
                        fresh.picture_index(),
                        g.picture_index(),
                        "level {level} seed {seed} restart {games_started} repeats a picture"
                    );
                    // Deterministic for the same parameters.
                    assert_eq!(fresh, g.fresh_state(seed, games_started));
                }
            }
        }
    }

    #[test]
    fn deterministic_replay_same_seed_same_moves() {
        let mut a = Nonogram::new(42, 1);
        let initial = a.clone();
        let mut b = a;
        assert_eq!(Nonogram::new(42, 1), b, "same seed, same opening");
        let moves = [0u16, 5, 1000, 1005, 55, 1055, 9, 1009];
        for &mv in &moves {
            assert!(a.is_legal(mv), "move {mv} is legal while playing");
            a.apply(mv);
            b.apply(mv);
            assert_eq!(a, b, "identical seeds stay identical after move {mv}");
        }
        // Replaying the move log from the initial position rebuilds it.
        let mut replay = initial;
        for &mv in &moves {
            replay.apply(mv);
        }
        assert_eq!(replay, a);
    }

    #[test]
    fn sizes_follow_level_and_level_is_clamped() {
        assert_eq!(size_for_level(0), (5, 5));
        assert_eq!(size_for_level(1), (10, 10));
        assert_eq!(size_for_level(2), (15, 15));
        assert_eq!(size_for_level(u8::MAX), (15, 15));
        let g = Nonogram::new(1, 99);
        assert_eq!(g.level(), 2);
        assert_eq!(g.cell_count(), MAX_CELLS);
        assert_eq!(g.filled_count(), 0);
        assert_eq!(Nonogram::with_seed(3), Nonogram::new(3, 1));
        assert_eq!(Nonogram::default(), Nonogram::new(DEFAULT_SEED, 1));
    }
}
