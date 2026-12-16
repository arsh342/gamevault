//! Sudoku with exactly one solution. See PARITY.md §8.
//!
//! # Board
//! 81 cells, numbered 0–80 row by row; the public API takes `(row, col)` with
//! both in 0–8. Digits are 1–9; 0 means an empty cell.
//!
//! # Generation
//! 1. A random full grid is filled by a backtracking solver with shuffled digits.
//! 2. Clues are removed in symmetric groups (180° rotation, a left–right or
//!    top–bottom mirror, or the main diagonal, picked by the seed). A removal
//!    is kept only if the puzzle still has exactly one solution and stays
//!    within the difficulty's technique cap.
//! 3. The puzzle is graded by the human techniques a logical solver needs
//!    ([`SolveTier`]). Each difficulty sets a clue range and the tier the
//!    puzzle must need (so a Medium puzzle can't be finished with singles):
//!
//! | Difficulty | Clues | Techniques needed |
//! |---|---|---|
//! | Easy | 45–46 | singles only |
//! | Medium | 31–36 | locked candidates or naked/hidden pairs (Intermediate) |
//! | Hard | ≤ 30 | triples, X-Wing, Swordfish or XY-Wing (Advanced); about 4% fall back to Intermediate |
//! | Expert | ≤ 26 | Advanced or harder |
//!
//! Reaching a tier can overshoot. Medium may drop below 31 clues on the way to
//! needing Intermediate; clue groups are then added back, skipping any that
//! would make it singles-only. Advanced is a narrow band, so Hard removes
//! clues until the puzzle needs more than Advanced, then adds groups back
//! until it needs exactly Advanced; after 70 tries it settles for an
//! Intermediate puzzle with at most 30 clues.
//!
//! Uniqueness: a puzzle the logical solver finishes is unique (every step is a
//! sound deduction), and adding clues never breaks uniqueness. Anything else is
//! checked by a bitmask solver that counts solutions up to 2. If no attempt
//! meets the spec within a bounded number of tries, the closest unique puzzle
//! found is used; [`Sudoku::tier`] reports what it actually needs. Generation
//! takes under 50 ms in release even for the slowest seeds (see
//! `benches/puzzle_sudoku.rs`).
//!
//! # Play
//! - Givens are locked. Entering a digit either places it (correct, and then
//!   locked) or counts a mistake; a wrong digit stays on the board, marked
//!   wrong, until it's cleared or overwritten. [`MAX_MISTAKES`] mistakes lose
//!   the game.
//! - Notes (pencil marks) toggle per digit on empty cells. Placing a correct
//!   digit removes that digit's note from the cell's row, column and box.
//!   (A wrong digit doesn't touch other cells' notes.)
//! - Hints are unlimited and counted: a hint fills a cell with its solution
//!   digit. Finishing the grid with a hint is still a win.
//! - Pausing stops the timer; the UI must hide the board while
//!   [`Sudoku::is_paused`] is true, and actions are refused until resumed.
//! - Every finished game, win or loss, produces a [`PuzzleResult`].

use crate::puzzle::{PuzzleDifficulty, PuzzleResult, PuzzleStatus, PuzzleTimer};
use crate::rng::{GameRng, seeded};
use rand::RngExt;
use rand::seq::SliceRandom;
use serde::{Deserialize, Serialize};

/// Mistakes that end the game.
pub const MAX_MISTAKES: u8 = 3;

const CELLS: usize = 81;
const ALL: u16 = 0x1FF;

const fn bit(d: u8) -> u16 {
    1 << (d - 1)
}

/// The digit of a single-bit candidate mask.
fn digit_of(mask: u16) -> u8 {
    mask.trailing_zeros() as u8 + 1
}

const fn row_of(i: usize) -> usize {
    i / 9
}
const fn col_of(i: usize) -> usize {
    i % 9
}
const fn box_of(i: usize) -> usize {
    (i / 27) * 3 + (i % 9) / 3
}

/// True if two different cells share a row, column or box.
const fn sees(a: usize, b: usize) -> bool {
    a != b && (row_of(a) == row_of(b) || col_of(a) == col_of(b) || box_of(a) == box_of(b))
}

/// Every `m`-bit mask with exactly `k` bits set (`0 < k <= m <= 9`), in
/// increasing order (Gosper's hack).
fn subsets(m: usize, k: u32) -> impl Iterator<Item = u16> {
    let first: u16 = (1 << k) - 1;
    std::iter::successors(Some(first), move |&x| {
        let c = x.isolate_lowest_one();
        let r = x + c;
        let next = (((r ^ x) >> 2) / c) | r;
        (next < (1 << m)).then_some(next)
    })
    .filter(move |&x| x < (1 << m))
}

/// The 27 units: rows 0–8, columns 9–17, boxes 18–26.
const UNITS: [[u8; 9]; 27] = {
    let mut u = [[0u8; 9]; 27];
    let mut i = 0;
    while i < 9 {
        let mut j = 0;
        while j < 9 {
            u[i][j] = (i * 9 + j) as u8;
            u[9 + i][j] = (j * 9 + i) as u8;
            u[18 + i][j] = ((i / 3) * 27 + (i % 3) * 3 + (j / 3) * 9 + j % 3) as u8;
            j += 1;
        }
        i += 1;
    }
    u
};

/// The 20 cells sharing a row, column or box with each cell.
const PEERS: [[u8; 20]; CELLS] = {
    let mut peers = [[0u8; 20]; CELLS];
    let mut i = 0;
    while i < CELLS {
        let mut n = 0;
        let mut j = 0;
        while j < CELLS {
            if j != i
                && (row_of(i) == row_of(j) || col_of(i) == col_of(j) || box_of(i) == box_of(j))
            {
                peers[i][n] = j as u8;
                n += 1;
            }
            j += 1;
        }
        i += 1;
    }
    peers
};

// ---------------------------------------------------------------------------
// Grading: a logical solver that uses human techniques.
// ---------------------------------------------------------------------------

/// The hardest group of techniques a puzzle needs, as graded by the logical
/// solver. Ordered from easiest to hardest.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, PartialOrd, Ord, Serialize, Deserialize)]
pub enum SolveTier {
    /// Naked and hidden singles.
    Singles,
    /// Locked candidates (pointing and claiming), naked and hidden pairs.
    Intermediate,
    /// Naked and hidden triples, X-Wing, Swordfish, XY-Wing.
    Advanced,
    /// Needs something stronger (chains, trial and error). Still exactly one solution.
    BeyondLogic,
}

#[derive(Clone)]
struct Logic {
    values: [u8; CELLS],
    cand: [u16; CELLS],
    unsolved: u8,
}

/// The puzzle has no solution (found while solving).
struct Contradiction;

impl Logic {
    fn new(givens: &[u8; CELLS]) -> Option<Self> {
        let mut l = Logic { values: [0; CELLS], cand: [ALL; CELLS], unsolved: CELLS as u8 };
        for (i, &d) in givens.iter().enumerate() {
            if d != 0 {
                if l.cand[i] & bit(d) == 0 {
                    return None;
                }
                l.place(i, d);
            }
        }
        Some(l)
    }

    fn place(&mut self, i: usize, d: u8) {
        self.values[i] = d;
        self.cand[i] = 0;
        self.unsolved -= 1;
        let b = bit(d);
        for &p in &PEERS[i] {
            self.cand[p as usize] &= !b;
        }
    }

    fn eliminate(&mut self, i: usize, mask: u16) -> bool {
        if self.values[i] == 0 && self.cand[i] & mask != 0 {
            self.cand[i] &= !mask;
            true
        } else {
            false
        }
    }

    fn singles(&mut self) -> Result<bool, Contradiction> {
        let mut progress = false;
        for i in 0..CELLS {
            if self.values[i] == 0 {
                match self.cand[i].count_ones() {
                    0 => return Err(Contradiction),
                    1 => {
                        self.place(i, digit_of(self.cand[i]));
                        progress = true;
                    }
                    _ => {}
                }
            }
        }
        for unit in &UNITS {
            for d in 1..=9u8 {
                let b = bit(d);
                let mut count = 0;
                let mut last = 0;
                let mut placed = false;
                for &c in unit {
                    let c = c as usize;
                    if self.values[c] == d {
                        placed = true;
                        break;
                    }
                    if self.cand[c] & b != 0 {
                        count += 1;
                        last = c;
                    }
                }
                if placed {
                    continue;
                }
                match count {
                    0 => return Err(Contradiction),
                    1 => {
                        self.place(last, d);
                        progress = true;
                    }
                    _ => {}
                }
            }
        }
        Ok(progress)
    }

    /// Pointing: a digit's candidates in a box all lie on one line, so the rest
    /// of the line can't have it. Claiming: a digit's candidates in a line all
    /// lie in one box, so the rest of the box can't have it.
    fn locked_candidates(&mut self) -> bool {
        let mut progress = false;
        for b in 0..9 {
            for d in 1..=9u8 {
                let bd = bit(d);
                let (mut rows, mut cols, mut any) = (0u16, 0u16, false);
                for &c in &UNITS[18 + b] {
                    let c = c as usize;
                    if self.cand[c] & bd != 0 {
                        rows |= 1 << row_of(c);
                        cols |= 1 << col_of(c);
                        any = true;
                    }
                }
                if !any {
                    continue;
                }
                if rows.count_ones() == 1 {
                    for &c in &UNITS[rows.trailing_zeros() as usize] {
                        if box_of(c as usize) != b {
                            progress |= self.eliminate(c as usize, bd);
                        }
                    }
                }
                if cols.count_ones() == 1 {
                    for &c in &UNITS[9 + cols.trailing_zeros() as usize] {
                        if box_of(c as usize) != b {
                            progress |= self.eliminate(c as usize, bd);
                        }
                    }
                }
            }
        }
        for (line, unit) in UNITS.iter().enumerate().take(18) {
            for d in 1..=9u8 {
                let bd = bit(d);
                let mut boxes = 0u16;
                for &c in unit {
                    if self.cand[c as usize] & bd != 0 {
                        boxes |= 1 << box_of(c as usize);
                    }
                }
                if boxes.count_ones() == 1 {
                    for &c in &UNITS[18 + boxes.trailing_zeros() as usize] {
                        let c = c as usize;
                        let on_line =
                            if line < 9 { row_of(c) == line } else { col_of(c) == line - 9 };
                        if !on_line {
                            progress |= self.eliminate(c, bd);
                        }
                    }
                }
            }
        }
        progress
    }

    /// Naked subsets of size `k`: `k` cells of a unit whose candidates together
    /// are only `k` digits; those digits leave the unit's other cells.
    fn naked_subsets(&mut self, k: u32) -> bool {
        let mut progress = false;
        for unit in &UNITS {
            let mut cells = [0usize; 9];
            let mut m = 0;
            for &c in unit {
                if self.values[c as usize] == 0 {
                    cells[m] = c as usize;
                    m += 1;
                }
            }
            if m <= k as usize {
                continue;
            }
            for sel in subsets(m, k) {
                let mut union = 0u16;
                for (j, &c) in cells[..m].iter().enumerate() {
                    if sel & (1 << j) != 0 {
                        union |= self.cand[c];
                    }
                }
                if union.count_ones() == k {
                    for (j, &c) in cells[..m].iter().enumerate() {
                        if sel & (1 << j) == 0 {
                            progress |= self.eliminate(c, union);
                        }
                    }
                }
            }
        }
        progress
    }

    /// Hidden subsets of size `k`: `k` digits that, within a unit, fit only in
    /// the same `k` cells; those cells lose every other candidate.
    fn hidden_subsets(&mut self, k: u32) -> bool {
        let mut progress = false;
        for unit in &UNITS {
            // positions[d] = unit slots where digit d+1 is still a candidate.
            let mut positions = [0u16; 9];
            for (slot, &c) in unit.iter().enumerate() {
                let cand = self.cand[c as usize];
                for (d, pos) in positions.iter_mut().enumerate() {
                    if cand & (1 << d) != 0 {
                        *pos |= 1 << slot;
                    }
                }
            }
            let mut digits = [0usize; 9];
            let mut m = 0;
            for (d, &pos) in positions.iter().enumerate() {
                if pos != 0 {
                    digits[m] = d;
                    m += 1;
                }
            }
            if m <= k as usize {
                continue;
            }
            for sel in subsets(m, k) {
                let (mut slots, mut allowed) = (0u16, 0u16);
                for (j, &d) in digits[..m].iter().enumerate() {
                    if sel & (1 << j) != 0 {
                        slots |= positions[d];
                        allowed |= 1 << d;
                    }
                }
                if slots.count_ones() == k {
                    for (slot, &c) in unit.iter().enumerate() {
                        if slots & (1 << slot) != 0 {
                            progress |= self.eliminate(c as usize, !allowed & ALL);
                        }
                    }
                }
            }
        }
        progress
    }

    /// Fish of `size` lines (2 = X-Wing, 3 = Swordfish): in `size` rows a
    /// digit fits only within the same `size` columns, so it leaves those
    /// columns' other cells (and the same with rows and columns swapped).
    fn fish(&mut self, size: u32) -> bool {
        let mut progress = false;
        for d in 1..=9u8 {
            let bd = bit(d);
            for lines_are_rows in [true, false] {
                let cell = |line: usize, x: usize| {
                    if lines_are_rows { line * 9 + x } else { x * 9 + line }
                };
                // Lines where the digit has 2..=size places.
                let mut lines = [0usize; 9];
                let mut pos = [0u16; 9];
                let mut m = 0;
                for line in 0..9 {
                    let mut p = 0u16;
                    for x in 0..9 {
                        if self.cand[cell(line, x)] & bd != 0 {
                            p |= 1 << x;
                        }
                    }
                    if (2..=size).contains(&p.count_ones()) {
                        lines[m] = line;
                        pos[m] = p;
                        m += 1;
                    }
                }
                if m < size as usize {
                    continue;
                }
                for sel in subsets(m, size) {
                    let (mut cover, mut chosen) = (0u16, 0u16);
                    for j in 0..m {
                        if sel & (1 << j) != 0 {
                            cover |= pos[j];
                            chosen |= 1 << lines[j];
                        }
                    }
                    if cover.count_ones() != size {
                        continue;
                    }
                    for x in 0..9 {
                        if cover & (1 << x) == 0 {
                            continue;
                        }
                        for line in 0..9 {
                            if chosen & (1 << line) == 0 {
                                progress |= self.eliminate(cell(line, x), bd);
                            }
                        }
                    }
                }
            }
        }
        progress
    }

    /// XY-Wing: a pivot with candidates {x, y} sees one cell with {x, z} and
    /// another with {y, z}. One of the two pincers must be z, so z leaves every
    /// cell that sees both pincers.
    fn xy_wing(&mut self) -> bool {
        for pivot in 0..CELLS {
            let pc = self.cand[pivot];
            if self.values[pivot] != 0 || pc.count_ones() != 2 {
                continue;
            }
            let mut pincers = [0usize; 20];
            let mut n = 0;
            for &p in &PEERS[pivot] {
                let c = self.cand[p as usize];
                if self.values[p as usize] == 0 && c.count_ones() == 2 && (c & pc).count_ones() == 1
                {
                    pincers[n] = p as usize;
                    n += 1;
                }
            }
            for i in 0..n {
                for j in i + 1..n {
                    let (a, b) = (pincers[i], pincers[j]);
                    let (ca, cb) = (self.cand[a], self.cand[b]);
                    let z = ca & !pc;
                    if z != cb & !pc || ca & pc == cb & pc {
                        continue;
                    }
                    let mut progress = false;
                    for &c in &PEERS[a] {
                        let c = c as usize;
                        if c != b && sees(c, b) {
                            progress |= self.eliminate(c, z);
                        }
                    }
                    if progress {
                        return true;
                    }
                }
            }
        }
        false
    }

    fn intermediate(&mut self) -> bool {
        self.locked_candidates() || self.naked_subsets(2) || self.hidden_subsets(2)
    }

    fn advanced(&mut self) -> bool {
        self.naked_subsets(3)
            || self.hidden_subsets(3)
            || self.fish(2)
            || self.fish(3)
            || self.xy_wing()
    }
}

/// Grades a puzzle, using techniques no harder than `cap`. Returns the tier
/// it needed, `BeyondLogic` if techniques up to `cap` get stuck, or `None` if
/// the givens contradict each other.
fn grade_capped(givens: &[u8; CELLS], cap: SolveTier) -> Option<SolveTier> {
    let mut l = Logic::new(givens)?;
    let mut needed = SolveTier::Singles;
    loop {
        if l.unsolved == 0 {
            return Some(needed);
        }
        match l.singles() {
            Err(Contradiction) => return None,
            Ok(true) => continue,
            Ok(false) => {}
        }
        if cap >= SolveTier::Intermediate && l.intermediate() {
            needed = needed.max(SolveTier::Intermediate);
            continue;
        }
        if cap >= SolveTier::Advanced && l.advanced() {
            needed = needed.max(SolveTier::Advanced);
            continue;
        }
        return Some(SolveTier::BeyondLogic);
    }
}

// ---------------------------------------------------------------------------
// Bitmask backtracking solver: counts solutions and fills random grids.
// ---------------------------------------------------------------------------

#[derive(Clone)]
struct Bits {
    grid: [u8; CELLS],
    rows: [u16; 9],
    cols: [u16; 9],
    boxes: [u16; 9],
}

impl Bits {
    fn new(givens: &[u8; CELLS]) -> Option<Self> {
        let mut s = Bits { grid: [0; CELLS], rows: [0; 9], cols: [0; 9], boxes: [0; 9] };
        for (i, &d) in givens.iter().enumerate() {
            if d != 0 {
                if s.candidates(i) & bit(d) == 0 {
                    return None;
                }
                s.set(i, d);
            }
        }
        Some(s)
    }

    fn candidates(&self, i: usize) -> u16 {
        !(self.rows[row_of(i)] | self.cols[col_of(i)] | self.boxes[box_of(i)]) & ALL
    }

    fn set(&mut self, i: usize, d: u8) {
        let b = bit(d);
        self.grid[i] = d;
        self.rows[row_of(i)] |= b;
        self.cols[col_of(i)] |= b;
        self.boxes[box_of(i)] |= b;
    }

    fn unset(&mut self, i: usize, d: u8) {
        let b = !bit(d);
        self.grid[i] = 0;
        self.rows[row_of(i)] &= b;
        self.cols[col_of(i)] &= b;
        self.boxes[box_of(i)] &= b;
    }

    /// The empty cell with the fewest candidates, and its candidates. `None`
    /// when the grid is full.
    fn most_constrained(&self) -> Option<(usize, u16)> {
        let mut best: Option<(usize, u16)> = None;
        let mut best_n = 10;
        for i in 0..CELLS {
            if self.grid[i] == 0 {
                let c = self.candidates(i);
                let n = c.count_ones();
                if n < best_n {
                    best = Some((i, c));
                    best_n = n;
                    if n <= 1 {
                        break;
                    }
                }
            }
        }
        best
    }

    /// Counts solutions, stopping once `limit` are found.
    fn count_solutions(&mut self, limit: u32) -> u32 {
        let mut count = 0;
        self.count_into(limit, &mut count);
        count
    }

    fn count_into(&mut self, limit: u32, count: &mut u32) {
        let Some((i, mut cands)) = self.most_constrained() else {
            *count += 1;
            return;
        };
        while cands != 0 {
            let d = digit_of(cands);
            cands &= cands - 1;
            self.set(i, d);
            self.count_into(limit, count);
            self.unset(i, d);
            if *count >= limit {
                return;
            }
        }
    }

    /// Completes the grid, trying digits in random order. Returns false if
    /// the grid can't be completed.
    fn fill_random(&mut self, rng: &mut GameRng) -> bool {
        let Some((i, cands)) = self.most_constrained() else {
            return true;
        };
        let mut digits = [0u8; 9];
        let mut n = 0;
        for d in 1..=9u8 {
            if cands & bit(d) != 0 {
                digits[n] = d;
                n += 1;
            }
        }
        digits[..n].shuffle(rng);
        for &d in &digits[..n] {
            self.set(i, d);
            if self.fill_random(rng) {
                return true;
            }
            self.unset(i, d);
        }
        false
    }
}

/// Number of solutions of `givens`, counting no further than `limit`.
fn count_solutions(givens: &[u8; CELLS], limit: u32) -> u32 {
    Bits::new(givens).map_or(0, |mut b| b.count_solutions(limit))
}

// ---------------------------------------------------------------------------
// Generator
// ---------------------------------------------------------------------------

struct Spec {
    /// Remove clues until at most this many remain...
    max_clues: usize,
    /// ...but never fewer than this many.
    min_clues: usize,
    /// The puzzle must need at least this tier...
    min_tier: SolveTier,
    /// ...and no more than this one.
    max_tier: SolveTier,
    /// Attempts (fresh grid each) before settling for the closest puzzle.
    attempts: u32,
}

fn spec(difficulty: PuzzleDifficulty) -> Spec {
    use SolveTier::*;
    let (max_clues, min_clues, min_tier, max_tier, attempts) = match difficulty {
        PuzzleDifficulty::Easy => (46, 0, Singles, Singles, 150),
        PuzzleDifficulty::Medium => (36, 31, Intermediate, Intermediate, 150),
        PuzzleDifficulty::Hard => (30, 0, Advanced, Advanced, HARD_ATTEMPTS),
        PuzzleDifficulty::Expert | PuzzleDifficulty::Custom => (26, 0, Advanced, BeyondLogic, 150),
    };
    Spec { max_clues, min_clues, min_tier, max_tier, attempts }
}

/// Hard looks this many times for a puzzle that needs Advanced techniques
/// (they're rare), then uses an Intermediate one with at most 30 clues.
const HARD_ATTEMPTS: u32 = 70;

#[derive(Clone, Copy)]
enum Symmetry {
    Rotate180,
    MirrorLeftRight,
    MirrorTopBottom,
    MainDiagonal,
}

impl Symmetry {
    fn partner(self, i: usize) -> usize {
        let (r, c) = (row_of(i), col_of(i));
        match self {
            Symmetry::Rotate180 => 80 - i,
            Symmetry::MirrorLeftRight => r * 9 + (8 - c),
            Symmetry::MirrorTopBottom => (8 - r) * 9 + c,
            Symmetry::MainDiagonal => c * 9 + r,
        }
    }

    /// Groups of one or two cells that are removed together.
    fn orbits(self) -> Vec<[usize; 2]> {
        (0..CELLS).filter(|&i| self.partner(i) >= i).map(|i| [i, self.partner(i)]).collect()
    }
}

struct Generated {
    givens: [u8; CELLS],
    solution: [u8; CELLS],
    tier: SolveTier,
}

fn clue_count(grid: &[u8; CELLS]) -> usize {
    grid.iter().filter(|&&d| d != 0).count()
}

/// How far a puzzle is from the spec: 0 meets it, lower is closer. Missing
/// the tier counts far more than missing the clue range.
fn miss(spec: &Spec, g: &Generated) -> u32 {
    let clues = clue_count(&g.givens);
    let tier_gap = (spec.min_tier as u32).saturating_sub(g.tier as u32)
        + (g.tier as u32).saturating_sub(spec.max_tier as u32);
    tier_gap * 100
        + clues.saturating_sub(spec.max_clues) as u32
        + spec.min_clues.saturating_sub(clues) as u32
}

fn generate(difficulty: PuzzleDifficulty, rng: &mut GameRng) -> Generated {
    let spec = spec(difficulty);
    let mut best: Option<(u32, Generated)> = None;
    for _ in 0..spec.attempts {
        let candidates =
            if spec.min_tier == SolveTier::Advanced && spec.max_tier == SolveTier::Advanced {
                generate_advanced(&spec, rng)
            } else {
                vec![generate_attempt(&spec, rng)]
            };
        for candidate in candidates {
            let m = miss(&spec, &candidate);
            if m == 0 {
                return candidate;
            }
            if best.as_ref().is_none_or(|(b, _)| m < *b) {
                best = Some((m, candidate));
            }
        }
    }
    if let Some((_, g)) = best {
        return g;
    }
    // Hard found neither an Advanced nor an Intermediate puzzle: fall back to
    // plain removal capped at Advanced, which nearly always gives Intermediate.
    let fallback = Spec { min_tier: SolveTier::Intermediate, attempts: 150, ..spec };
    generate_with(&fallback, rng)
}

/// Plain removal attempts until one meets `spec`, else the closest.
fn generate_with(spec: &Spec, rng: &mut GameRng) -> Generated {
    let mut best: Option<(u32, Generated)> = None;
    for _ in 0..spec.attempts {
        let candidate = generate_attempt(spec, rng);
        let m = miss(spec, &candidate);
        if m == 0 {
            return candidate;
        }
        if best.as_ref().is_none_or(|(b, _)| m < *b) {
            best = Some((m, candidate));
        }
    }
    best.expect("at least one attempt").1
}

/// A random solution grid and the order its symmetric clue groups get removed in.
fn random_start(rng: &mut GameRng) -> ([u8; CELLS], Vec<[usize; 2]>) {
    let mut filler = Bits::new(&[0; CELLS]).expect("empty grid is valid");
    let filled = filler.fill_random(rng);
    debug_assert!(filled);
    let symmetry = match rng.random_range(0..4) {
        0 => Symmetry::Rotate180,
        1 => Symmetry::MirrorLeftRight,
        2 => Symmetry::MirrorTopBottom,
        _ => Symmetry::MainDiagonal,
    };
    let mut orbits = symmetry.orbits();
    orbits.shuffle(rng);
    (filler.grid, orbits)
}

fn orbit_size(orbit: [usize; 2]) -> usize {
    if orbit[0] == orbit[1] { 1 } else { 2 }
}

/// Removes clues in random order until the spec's clue count and minimum
/// tier are met, keeping every removal unique and within the tier cap.
fn generate_attempt(spec: &Spec, rng: &mut GameRng) -> Generated {
    let (solution, orbits) = random_start(rng);
    let mut puzzle = solution;
    let mut clues = CELLS;
    let mut tier = SolveTier::Singles;
    let mut removed = Vec::new();
    for orbit in orbits {
        if clues <= spec.max_clues && tier >= spec.min_tier {
            break;
        }
        let trial_clues = clues - orbit_size(orbit);
        let mut trial = puzzle;
        trial[orbit[0]] = 0;
        trial[orbit[1]] = 0;
        let trial_tier = if spec.max_tier == SolveTier::BeyondLogic {
            // Any technique is allowed: only uniqueness matters, and counting
            // solutions is cheaper than grading. Grade once the clue target is met.
            if count_solutions(&trial, 2) != 1 {
                continue;
            }
            if trial_clues <= spec.max_clues {
                match grade_capped(&trial, SolveTier::BeyondLogic) {
                    Some(t) => t,
                    None => continue,
                }
            } else {
                SolveTier::Singles
            }
        } else {
            // Finishing with the capped logical solver proves the solution is
            // unique (every step is a sound deduction).
            match grade_capped(&trial, spec.max_tier) {
                Some(t) if t < SolveTier::BeyondLogic => t,
                _ => continue,
            }
        };
        puzzle = trial;
        clues = trial_clues;
        tier = trial_tier;
        removed.push(orbit);
    }
    // Reaching the tier may have taken the puzzle below the clue floor: add
    // clue groups back, skipping any that would make it too easy. Adding
    // clues never breaks uniqueness.
    if clues < spec.min_clues && tier >= spec.min_tier {
        removed.shuffle(rng);
        for orbit in removed {
            if clues >= spec.min_clues {
                break;
            }
            let mut trial = puzzle;
            trial[orbit[0]] = solution[orbit[0]];
            trial[orbit[1]] = solution[orbit[1]];
            let Some(trial_tier) = grade_capped(&trial, spec.max_tier) else { continue };
            if trial_tier >= spec.min_tier {
                puzzle = trial;
                clues += orbit_size(orbit);
                tier = trial_tier;
            }
        }
    }
    if spec.max_tier == SolveTier::BeyondLogic && clues > spec.max_clues {
        tier = grade_capped(&puzzle, SolveTier::BeyondLogic).unwrap_or(tier);
    }
    Generated { givens: puzzle, solution, tier }
}

/// Looks for a puzzle that needs exactly the Advanced tier, which random
/// removal rarely stops on:
/// 1. Remove clues (keeping one solution) until the puzzle needs more than
///    Advanced, or no more can go.
/// 2. Add removed clue groups back one at a time, keeping additions that
///    leave it harder than Advanced and skipping ones that make it easier,
///    until it grades exactly Advanced.
///
/// Returns the Advanced puzzle if found, plus the first Intermediate puzzle
/// with few enough clues seen on the way (the fallback).
fn generate_advanced(spec: &Spec, rng: &mut GameRng) -> Vec<Generated> {
    let (solution, orbits) = random_start(rng);
    let mut out = Vec::new();
    let mut fallback: Option<[u8; CELLS]> = None;
    let mut note = |grid: &[u8; CELLS], clues: usize, tier: SolveTier| {
        if tier == SolveTier::Intermediate && clues <= spec.max_clues && fallback.is_none() {
            fallback = Some(*grid);
        }
    };

    let mut puzzle = solution;
    let mut clues = CELLS;
    let mut removed = Vec::new();
    let mut tier = SolveTier::Singles;
    for orbit in orbits {
        let mut trial = puzzle;
        trial[orbit[0]] = 0;
        trial[orbit[1]] = 0;
        if count_solutions(&trial, 2) != 1 {
            continue;
        }
        puzzle = trial;
        clues -= orbit_size(orbit);
        removed.push(orbit);
        if clues <= spec.max_clues + 2 {
            if let Some(t) = grade_capped(&puzzle, SolveTier::Advanced) {
                tier = t;
                note(&puzzle, clues, tier);
                if tier >= SolveTier::Advanced {
                    break;
                }
            }
        }
    }

    if tier == SolveTier::BeyondLogic {
        removed.shuffle(rng);
        for orbit in removed {
            let mut trial = puzzle;
            trial[orbit[0]] = solution[orbit[0]];
            trial[orbit[1]] = solution[orbit[1]];
            let trial_clues = clues + orbit_size(orbit);
            if trial_clues > spec.max_clues {
                continue;
            }
            let Some(trial_tier) = grade_capped(&trial, SolveTier::Advanced) else { continue };
            note(&trial, trial_clues, trial_tier);
            if trial_tier >= SolveTier::Advanced {
                // Still too hard, or exactly right: keep the clue.
                puzzle = trial;
                clues = trial_clues;
                tier = trial_tier;
                if tier == SolveTier::Advanced {
                    break;
                }
            }
        }
    }

    if tier == SolveTier::Advanced && clues <= spec.max_clues {
        out.push(Generated { givens: puzzle, solution, tier });
    }
    if let Some(givens) = fallback {
        out.push(Generated { givens, solution, tier: SolveTier::Intermediate });
    }
    out
}

// ---------------------------------------------------------------------------
// Play
// ---------------------------------------------------------------------------

/// How to build a puzzle. Sudoku supports Easy, Medium, Hard and Expert.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct SudokuConfig {
    difficulty: PuzzleDifficulty,
}

impl SudokuConfig {
    /// Fails for [`PuzzleDifficulty::Custom`].
    pub fn new(difficulty: PuzzleDifficulty) -> Result<Self, SudokuError> {
        match difficulty {
            PuzzleDifficulty::Custom => Err(SudokuError::UnsupportedDifficulty),
            _ => Ok(Self { difficulty }),
        }
    }

    pub fn difficulty(&self) -> PuzzleDifficulty {
        self.difficulty
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum SudokuError {
    GameOver,
    /// The game is paused; call [`Sudoku::resume`] first.
    Paused,
    /// Row or column outside 0–8.
    OutOfBounds,
    /// Digit outside 1–9.
    InvalidDigit,
    /// The cell is a given and can't change.
    GivenCell,
    /// The cell already holds its correct digit and is locked.
    CellSolved,
    /// Notes only go on empty cells; clear the wrong digit first.
    CellFilled,
    /// Clearing a cell that has no wrong digit and no notes.
    NothingToClear,
    UnsupportedDifficulty,
    /// Givens that break the rules or have no solution.
    InvalidPuzzle,
    /// Givens with more than one solution.
    NotUnique,
}

/// What entering a digit did.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Entry {
    /// The digit is correct and is now locked in place.
    Correct,
    /// The digit is wrong: one more mistake. It stays shown as wrong.
    Wrong,
    /// The cell already showed this wrong digit; nothing changed.
    Unchanged,
}

/// Everything the UI needs to draw one cell.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct SudokuCell {
    /// 1–9, or 0 when empty.
    pub value: u8,
    pub given: bool,
    /// The value is a wrong entry (drawn in the error colour).
    pub wrong: bool,
    /// Pencil marks: bit `d - 1` set means note `d` is shown. Always 0 when `value != 0`.
    pub notes: u16,
}

#[derive(Clone, Debug)]
pub struct Sudoku {
    difficulty: PuzzleDifficulty,
    tier: SolveTier,
    givens: [u8; CELLS],
    solution: [u8; CELLS],
    /// What's shown in each cell: givens, correct entries and wrong entries.
    values: [u8; CELLS],
    notes: [u16; CELLS],
    status: PuzzleStatus,
    timer: PuzzleTimer,
    mistakes: u8,
    hints_used: u32,
    moves: u32,
    result: Option<PuzzleResult>,
}

impl Sudoku {
    /// Generates a new puzzle with exactly one solution. The same seed and
    /// difficulty always give the same puzzle (used for the daily puzzle).
    pub fn new(config: SudokuConfig, seed: u64) -> Self {
        let mut rng = seeded(seed);
        let g = generate(config.difficulty, &mut rng);
        Self::from_parts(config.difficulty, g)
    }

    /// Builds a game from fixed givens (0 = empty), for imported or
    /// hand-made puzzles. Fails unless they have exactly one solution.
    pub fn from_givens(
        givens: [u8; CELLS],
        difficulty: PuzzleDifficulty,
    ) -> Result<Self, SudokuError> {
        if givens.iter().any(|&d| d > 9) {
            return Err(SudokuError::InvalidDigit);
        }
        let mut solver = Bits::new(&givens).ok_or(SudokuError::InvalidPuzzle)?;
        let mut first = solver.clone();
        match solver.count_solutions(2) {
            0 => return Err(SudokuError::InvalidPuzzle),
            1 => {}
            _ => return Err(SudokuError::NotUnique),
        }
        first.fill_random(&mut seeded(0));
        let tier =
            grade_capped(&givens, SolveTier::BeyondLogic).ok_or(SudokuError::InvalidPuzzle)?;
        Ok(Self::from_parts(difficulty, Generated { givens, solution: first.grid, tier }))
    }

    fn from_parts(difficulty: PuzzleDifficulty, g: Generated) -> Self {
        Self {
            difficulty,
            tier: g.tier,
            givens: g.givens,
            solution: g.solution,
            values: g.givens,
            notes: [0; CELLS],
            status: PuzzleStatus::Ready,
            timer: PuzzleTimer::new(),
            mistakes: 0,
            hints_used: 0,
            moves: 0,
            result: None,
        }
    }

    // ----- Time -----

    /// Starts the timer (call when the board is first shown). Any action also
    /// starts it.
    pub fn start(&mut self, now_ms: u64) {
        if self.status == PuzzleStatus::Ready {
            self.status = PuzzleStatus::Playing;
            self.timer.start(now_ms);
        }
    }

    /// Pauses the timer. While paused the UI hides the board and every action
    /// returns [`SudokuError::Paused`].
    pub fn pause(&mut self, now_ms: u64) {
        if !self.status.is_over() {
            self.timer.pause(now_ms);
        }
    }

    pub fn resume(&mut self, now_ms: u64) {
        self.timer.resume(now_ms);
    }

    pub fn is_paused(&self) -> bool {
        self.timer.is_paused()
    }

    /// Playing time so far, excluding pauses. Frozen once the game ends.
    pub fn elapsed_ms(&self, now_ms: u64) -> u64 {
        self.timer.elapsed_ms(now_ms)
    }

    // ----- Read access for the UI -----

    pub fn difficulty(&self) -> PuzzleDifficulty {
        self.difficulty
    }

    /// The techniques this puzzle needs.
    pub fn tier(&self) -> SolveTier {
        self.tier
    }

    pub fn status(&self) -> PuzzleStatus {
        self.status
    }

    /// The cell at `(row, col)`. Out-of-range coordinates read as an empty cell.
    pub fn cell(&self, row: u8, col: u8) -> SudokuCell {
        let index = if row < 9 && col < 9 {
            usize::from(row)
                .checked_mul(9)
                .and_then(|r| r.checked_add(usize::from(col)))
                .filter(|&i| i < CELLS)
        } else {
            None
        };
        let Some(i) = index else {
            return SudokuCell { value: 0, given: false, wrong: false, notes: 0 };
        };
        let value = self.values[i];
        SudokuCell {
            value,
            given: self.givens[i] != 0,
            wrong: value != 0 && value != self.solution[i],
            notes: self.notes[i],
        }
    }

    /// Number of clues the puzzle started with.
    pub fn clue_count(&self) -> usize {
        clue_count(&self.givens)
    }

    /// The starting grid, row by row (0 = empty).
    pub fn givens(&self) -> &[u8; CELLS] {
        &self.givens
    }

    /// How many more of `digit` (1–9) must be placed: 9 minus the correct
    /// copies on the board. Wrong entries don't count. 0 for invalid digits.
    pub fn remaining(&self, digit: u8) -> u8 {
        if !(1..=9).contains(&digit) {
            return 0;
        }
        let placed =
            (0..CELLS).filter(|&i| self.values[i] == digit && self.solution[i] == digit).count();
        9 - placed as u8
    }

    /// [`Sudoku::remaining`] for digits 1–9 (index 0 is digit 1).
    pub fn remaining_counts(&self) -> [u8; 9] {
        // Single pass (was 9 full-board scans per snapshot).
        let mut placed = [0u8; 9];
        for i in 0..CELLS {
            let d = self.values[i];
            if (1..=9).contains(&d) && self.solution[i] == d {
                placed[(d - 1) as usize] += 1;
            }
        }
        std::array::from_fn(|k| 9 - placed[k])
    }

    pub fn mistakes(&self) -> u8 {
        self.mistakes
    }

    pub fn hints_used(&self) -> u32 {
        self.hints_used
    }

    /// Digits entered so far (correct or wrong); hints aren't counted here.
    pub fn moves(&self) -> u32 {
        self.moves
    }

    /// Set once the game ends, win or loss.
    pub fn result(&self) -> Option<PuzzleResult> {
        self.result
    }

    // ----- Actions -----

    fn check_playable(&mut self, row: u8, col: u8, now_ms: u64) -> Result<usize, SudokuError> {
        if self.status.is_over() {
            return Err(SudokuError::GameOver);
        }
        if self.is_paused() {
            return Err(SudokuError::Paused);
        }
        if row >= 9 || col >= 9 {
            return Err(SudokuError::OutOfBounds);
        }
        self.start(now_ms);
        let i = row as usize * 9 + col as usize;
        if self.givens[i] != 0 {
            return Err(SudokuError::GivenCell);
        }
        Ok(i)
    }

    fn is_correct(&self, i: usize) -> bool {
        self.values[i] == self.solution[i]
    }

    /// Enters `digit` (1–9) in a cell. Correct digits lock the cell and clear
    /// the digit's notes from the cell's row, column and box. Wrong digits
    /// count a mistake; the third mistake loses the game.
    pub fn enter(
        &mut self,
        row: u8,
        col: u8,
        digit: u8,
        now_ms: u64,
    ) -> Result<Entry, SudokuError> {
        if !(1..=9).contains(&digit) {
            return Err(SudokuError::InvalidDigit);
        }
        let i = self.check_playable(row, col, now_ms)?;
        if self.is_correct(i) {
            return Err(SudokuError::CellSolved);
        }
        if self.values[i] == digit {
            return Ok(Entry::Unchanged);
        }
        self.moves += 1;
        self.values[i] = digit;
        self.notes[i] = 0;
        if digit == self.solution[i] {
            self.placed_correct(i, now_ms);
            Ok(Entry::Correct)
        } else {
            self.mistakes += 1;
            if self.mistakes >= MAX_MISTAKES {
                self.finish(false, now_ms);
            }
            Ok(Entry::Wrong)
        }
    }

    fn placed_correct(&mut self, i: usize, now_ms: u64) {
        let b = bit(self.solution[i]);
        for &p in &PEERS[i] {
            self.notes[p as usize] &= !b;
        }
        if (0..CELLS).all(|j| self.is_correct(j)) {
            self.finish(true, now_ms);
        }
    }

    fn finish(&mut self, won: bool, now_ms: u64) {
        self.status = if won { PuzzleStatus::Won } else { PuzzleStatus::Lost };
        self.timer.stop(now_ms);
        self.result = Some(PuzzleResult {
            difficulty: self.difficulty,
            won,
            elapsed_ms: self.timer.elapsed_ms(now_ms),
            moves: self.moves,
            hints_used: self.hints_used,
            mistakes: self.mistakes as u32,
        });
    }

    /// Toggles pencil mark `digit` on an empty cell. Returns whether the note
    /// is now shown.
    pub fn toggle_note(
        &mut self,
        row: u8,
        col: u8,
        digit: u8,
        now_ms: u64,
    ) -> Result<bool, SudokuError> {
        if !(1..=9).contains(&digit) {
            return Err(SudokuError::InvalidDigit);
        }
        let i = self.check_playable(row, col, now_ms)?;
        if self.is_correct(i) {
            return Err(SudokuError::CellSolved);
        }
        if self.values[i] != 0 {
            return Err(SudokuError::CellFilled);
        }
        self.notes[i] ^= bit(digit);
        Ok(self.notes[i] & bit(digit) != 0)
    }

    /// Clears a wrong digit, or else the cell's notes.
    pub fn clear(&mut self, row: u8, col: u8, now_ms: u64) -> Result<(), SudokuError> {
        let i = self.check_playable(row, col, now_ms)?;
        if self.is_correct(i) {
            return Err(SudokuError::CellSolved);
        }
        if self.values[i] != 0 {
            self.values[i] = 0;
        } else if self.notes[i] != 0 {
            self.notes[i] = 0;
        } else {
            return Err(SudokuError::NothingToClear);
        }
        Ok(())
    }

    /// Reveals the solution digit of a cell (the selected one). Counts a hint;
    /// never a mistake. Returns the digit. Completing the grid this way is a win.
    pub fn hint(&mut self, row: u8, col: u8, now_ms: u64) -> Result<u8, SudokuError> {
        let i = self.check_playable(row, col, now_ms)?;
        if self.is_correct(i) {
            return Err(SudokuError::CellSolved);
        }
        self.hints_used += 1;
        self.values[i] = self.solution[i];
        self.notes[i] = 0;
        self.placed_correct(i, now_ms);
        Ok(self.solution[i])
    }

    /// Hint without a selected cell: fixes a wrong entry if there is one,
    /// otherwise fills the empty cell with the fewest possibilities. Returns
    /// the cell's `(row, col)`.
    pub fn hint_anywhere(&mut self, now_ms: u64) -> Result<(u8, u8), SudokuError> {
        if self.status.is_over() {
            return Err(SudokuError::GameOver);
        }
        if self.is_paused() {
            return Err(SudokuError::Paused);
        }
        let mut correct = [0u8; CELLS];
        for (i, c) in correct.iter_mut().enumerate() {
            if self.is_correct(i) {
                *c = self.values[i];
            }
        }
        // Subset of the solution, so conflict-free by construction; handled
        // as an error rather than a panic if that invariant ever breaks.
        let bits = Bits::new(&correct).ok_or(SudokuError::GameOver)?;
        let target = (0..CELLS)
            .find(|&i| self.values[i] != 0 && !self.is_correct(i))
            .or_else(|| {
                (0..CELLS)
                    .filter(|&i| self.values[i] == 0)
                    .min_by_key(|&i| bits.candidates(i).count_ones())
            })
            .ok_or(SudokuError::GameOver)?;
        let (row, col) = ((target / 9) as u8, (target % 9) as u8);
        self.hint(row, col, now_ms)?;
        Ok((row, col))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use proptest::prelude::*;

    fn parse(s: &str) -> [u8; CELLS] {
        let digits: Vec<u8> = s
            .chars()
            .filter(|c| !c.is_whitespace())
            .map(|c| if c == '.' { 0 } else { c.to_digit(10).unwrap() as u8 })
            .collect();
        digits.try_into().unwrap()
    }

    /// A well-known puzzle solvable with singles.
    const EASY: &str =
        "53..7.... 6..195... .98....6. 8...6...3 4..8.3..1 7...2...6 .6....28. ...419..5 ....8..79";

    fn is_valid_solution(grid: &[u8; CELLS]) -> bool {
        UNITS.iter().all(|u| u.iter().fold(0u16, |m, &c| m | bit(grid[c as usize].max(1))) == ALL)
            && grid.iter().all(|&d| (1..=9).contains(&d))
    }

    fn game() -> Sudoku {
        Sudoku::from_givens(parse(EASY), PuzzleDifficulty::Easy).unwrap()
    }

    /// First empty cell and its solution digit.
    fn first_empty(g: &Sudoku) -> (u8, u8, u8) {
        let i = (0..CELLS).find(|&i| g.values[i] == 0).unwrap();
        ((i / 9) as u8, (i % 9) as u8, g.solution[i])
    }

    fn wrong_digit(right: u8) -> u8 {
        right % 9 + 1
    }

    #[test]
    fn tables_are_consistent() {
        for (i, peers) in PEERS.iter().enumerate() {
            assert!(!peers.contains(&(i as u8)));
            let mut sorted = *peers;
            sorted.sort_unstable();
            assert!(sorted.windows(2).all(|w| w[0] < w[1]), "20 distinct peers");
        }
        let mut seen = [0; CELLS];
        for u in &UNITS {
            for &c in u {
                seen[c as usize] += 1;
            }
        }
        assert!(seen.iter().all(|&n| n == 3));
    }

    #[test]
    fn counts_solutions() {
        assert_eq!(count_solutions(&parse(EASY), 2), 1);
        assert_eq!(count_solutions(&[0; CELLS], 2), 2);
        let mut bad = parse(EASY);
        bad[2] = 5; // two 5s in row 0
        assert_eq!(count_solutions(&bad, 2), 0);
    }

    #[test]
    fn grades_by_technique() {
        assert_eq!(grade_capped(&parse(EASY), SolveTier::BeyondLogic), Some(SolveTier::Singles));
        let expert = Sudoku::new(SudokuConfig::new(PuzzleDifficulty::Expert).unwrap(), 1);
        assert_eq!(grade_capped(&expert.givens, SolveTier::Singles), Some(SolveTier::BeyondLogic));
        assert_eq!(
            grade_capped(&expert.givens, SolveTier::Intermediate),
            Some(SolveTier::BeyondLogic)
        );
        assert!(grade_capped(&expert.givens, SolveTier::BeyondLogic) >= Some(SolveTier::Advanced));
    }

    /// BUG (PARITY §8): a puzzle could have more than one solution.
    #[test]
    fn generated_puzzles_have_one_solution_at_every_difficulty() {
        for (seed, d) in [
            PuzzleDifficulty::Easy,
            PuzzleDifficulty::Medium,
            PuzzleDifficulty::Hard,
            PuzzleDifficulty::Expert,
        ]
        .into_iter()
        .enumerate()
        {
            let g = Sudoku::new(SudokuConfig::new(d).unwrap(), seed as u64);
            assert_eq!(count_solutions(&g.givens, 2), 1, "{d:?}");
            assert!(is_valid_solution(&g.solution));
        }
    }

    fn sample(d: PuzzleDifficulty) -> Vec<Sudoku> {
        (0..24).map(|seed| Sudoku::new(SudokuConfig::new(d).unwrap(), seed)).collect()
    }

    /// The tier stored for a puzzle is what a full, uncapped grading says.
    fn assert_tier_is_honest(g: &Sudoku) {
        assert_eq!(grade_capped(&g.givens, SolveTier::BeyondLogic), Some(g.tier()));
    }

    #[test]
    fn easy_needs_only_singles() {
        for g in sample(PuzzleDifficulty::Easy) {
            assert_tier_is_honest(&g);
            assert_eq!(g.tier(), SolveTier::Singles);
            assert!((45..=46).contains(&g.clue_count()), "{} clues", g.clue_count());
        }
    }

    #[test]
    fn medium_requires_intermediate_techniques() {
        for g in sample(PuzzleDifficulty::Medium) {
            assert_tier_is_honest(&g);
            assert_eq!(g.tier(), SolveTier::Intermediate);
            assert_eq!(
                grade_capped(&g.givens, SolveTier::Singles),
                Some(SolveTier::BeyondLogic),
                "singles alone must get stuck"
            );
            assert!((31..=36).contains(&g.clue_count()), "{} clues", g.clue_count());
        }
    }

    #[test]
    fn hard_requires_advanced_techniques_where_reachable() {
        let puzzles = sample(PuzzleDifficulty::Hard);
        for g in &puzzles {
            assert_tier_is_honest(g);
            assert!(g.tier() == SolveTier::Advanced || g.tier() == SolveTier::Intermediate);
            assert_eq!(grade_capped(&g.givens, SolveTier::Singles), Some(SolveTier::BeyondLogic));
            assert!(g.clue_count() <= 30, "{} clues", g.clue_count());
        }
        let advanced = puzzles.iter().filter(|g| g.tier() == SolveTier::Advanced).count();
        assert!(
            advanced * 10 >= puzzles.len() * 8,
            "only {advanced}/{} need Advanced",
            puzzles.len()
        );
    }

    #[test]
    fn expert_needs_advanced_or_more() {
        for g in sample(PuzzleDifficulty::Expert) {
            assert_tier_is_honest(&g);
            assert!(g.tier() >= SolveTier::Advanced, "expert tier {:?}", g.tier());
            assert_eq!(
                grade_capped(&g.givens, SolveTier::Intermediate),
                Some(SolveTier::BeyondLogic)
            );
            assert!(g.clue_count() <= 26);
        }
    }

    #[test]
    fn subsets_enumerates_combinations() {
        assert_eq!(
            subsets(4, 2).collect::<Vec<_>>(),
            [0b0011, 0b0101, 0b0110, 0b1001, 0b1010, 0b1100]
        );
        assert_eq!(subsets(9, 3).count(), 84);
        assert!(subsets(9, 3).all(|x| x.count_ones() == 3 && x < 512));
        assert_eq!(subsets(2, 3).count(), 0);
    }

    #[test]
    fn same_seed_same_puzzle() {
        let cfg = SudokuConfig::new(PuzzleDifficulty::Medium).unwrap();
        assert_eq!(Sudoku::new(cfg, 9).givens, Sudoku::new(cfg, 9).givens);
        assert_ne!(Sudoku::new(cfg, 9).givens, Sudoku::new(cfg, 10).givens);
    }

    #[test]
    fn givens_are_symmetric() {
        let g = Sudoku::new(SudokuConfig::new(PuzzleDifficulty::Hard).unwrap(), 3);
        let symmetric = [
            Symmetry::Rotate180,
            Symmetry::MirrorLeftRight,
            Symmetry::MirrorTopBottom,
            Symmetry::MainDiagonal,
        ]
        .iter()
        .any(|s| (0..CELLS).all(|i| (g.givens[i] == 0) == (g.givens[s.partner(i)] == 0)));
        assert!(symmetric);
    }

    #[test]
    fn rejects_custom_difficulty_and_bad_givens() {
        assert_eq!(
            SudokuConfig::new(PuzzleDifficulty::Custom),
            Err(SudokuError::UnsupportedDifficulty)
        );
        assert_eq!(
            Sudoku::from_givens([0; CELLS], PuzzleDifficulty::Easy).unwrap_err(),
            SudokuError::NotUnique
        );
        let mut bad = parse(EASY);
        bad[2] = 5;
        assert_eq!(
            Sudoku::from_givens(bad, PuzzleDifficulty::Easy).unwrap_err(),
            SudokuError::InvalidPuzzle
        );
    }

    #[test]
    fn givens_are_locked_and_correct_entries_lock() {
        let mut g = game();
        assert_eq!(g.enter(0, 0, 1, 0), Err(SudokuError::GivenCell));
        let (r, c, d) = first_empty(&g);
        assert_eq!(g.enter(r, c, d, 0), Ok(Entry::Correct));
        assert_eq!(g.enter(r, c, wrong_digit(d), 0), Err(SudokuError::CellSolved));
        assert_eq!(g.clear(r, c, 0), Err(SudokuError::CellSolved));
        assert_eq!(g.cell(r, c), SudokuCell { value: d, given: false, wrong: false, notes: 0 });
    }

    #[test]
    fn wrong_entries_count_mistakes_and_stay_until_cleared() {
        let mut g = game();
        let (r, c, d) = first_empty(&g);
        let w = wrong_digit(d);
        assert_eq!(g.enter(r, c, w, 0), Ok(Entry::Wrong));
        assert_eq!(g.mistakes(), 1);
        assert!(g.cell(r, c).wrong);
        assert_eq!(g.cell(r, c).value, w);
        assert_eq!(
            g.enter(r, c, w, 0),
            Ok(Entry::Unchanged),
            "same wrong digit isn't a new mistake"
        );
        assert_eq!(g.mistakes(), 1);
        assert_eq!(g.toggle_note(r, c, 1, 0), Err(SudokuError::CellFilled));
        g.clear(r, c, 0).unwrap();
        assert_eq!(g.cell(r, c).value, 0);
        assert_eq!(g.clear(r, c, 0), Err(SudokuError::NothingToClear));
        // Overwriting a wrong digit with the right one works.
        g.enter(r, c, w, 0).unwrap();
        assert_eq!(g.enter(r, c, d, 0), Ok(Entry::Correct));
        assert_eq!(g.mistakes(), 2);
    }

    /// BUG (PARITY §8): losses weren't counted. Three mistakes end the game with a result.
    #[test]
    fn three_mistakes_lose_with_a_result() {
        let mut g = game();
        g.start(1_000);
        let (r, c, d) = first_empty(&g);
        let wrongs: Vec<u8> = (1..=9).filter(|&x| x != d).take(3).collect();
        for &w in &wrongs[..2] {
            g.enter(r, c, w, 2_000).unwrap();
        }
        assert_eq!(g.status(), PuzzleStatus::Playing);
        g.enter(r, c, wrongs[2], 5_000).unwrap();
        assert_eq!(g.status(), PuzzleStatus::Lost);
        let res = g.result().expect("a loss produces a result");
        assert!(!res.won);
        assert_eq!(res.mistakes, 3);
        assert_eq!(res.elapsed_ms, 4_000);
        assert_eq!(g.enter(r, c, d, 6_000), Err(SudokuError::GameOver));
    }

    /// BUG (PARITY §8): finishing with a hint wasn't recorded.
    #[test]
    fn finishing_with_a_hint_is_a_win() {
        let mut g = game();
        let empties: Vec<usize> = (0..CELLS).filter(|&i| g.values[i] == 0).collect();
        let (last, rest) = empties.split_last().unwrap();
        for &i in rest {
            g.enter((i / 9) as u8, (i % 9) as u8, g.solution[i], 10).unwrap();
        }
        assert_eq!(g.status(), PuzzleStatus::Playing);
        assert_eq!(g.hint((*last / 9) as u8, (*last % 9) as u8, 20), Ok(g.solution[*last]));
        let res = g.result().expect("win via hint produces a result");
        assert!(res.won);
        assert_eq!(res.hints_used, 1);
        assert_eq!(res.moves, rest.len() as u32);
    }

    #[test]
    fn notes_toggle_and_are_cleared_from_peers() {
        let mut g = game();
        let (r, c, d) = first_empty(&g);
        let i = r as usize * 9 + c as usize;
        // A peer in the same row that is empty.
        let peer = PEERS[i].iter().map(|&p| p as usize).find(|&p| g.values[p] == 0).unwrap();
        let (pr, pc) = ((peer / 9) as u8, (peer % 9) as u8);
        assert_eq!(g.toggle_note(pr, pc, d, 0), Ok(true));
        assert_eq!(g.toggle_note(pr, pc, 9, 0), Ok(true));
        assert_eq!(g.toggle_note(r, c, 4, 0), Ok(true));
        assert_eq!(g.toggle_note(pr, pc, 9, 0), Ok(false));
        assert_eq!(g.toggle_note(pr, pc, 9, 0), Ok(true));
        assert_eq!(g.toggle_note(0, 0, 1, 0), Err(SudokuError::GivenCell));
        assert_eq!(g.toggle_note(0, 2, 0, 0), Err(SudokuError::InvalidDigit));

        g.enter(r, c, d, 0).unwrap();
        assert_eq!(g.cell(r, c).notes, 0, "placing clears the cell's own notes");
        assert_eq!(g.cell(pr, pc).notes, bit(9), "digit {d} note removed from peer");
    }

    #[test]
    fn wrong_entry_does_not_touch_peer_notes() {
        let mut g = game();
        let (r, c, d) = first_empty(&g);
        let i = r as usize * 9 + c as usize;
        let peer = PEERS[i].iter().map(|&p| p as usize).find(|&p| g.values[p] == 0).unwrap();
        let w = wrong_digit(d);
        g.toggle_note((peer / 9) as u8, (peer % 9) as u8, w, 0).unwrap();
        g.enter(r, c, w, 0).unwrap();
        assert_eq!(g.notes[peer], bit(w));
    }

    #[test]
    fn hints_reveal_and_fix_cells() {
        let mut g = game();
        let (r, c, d) = first_empty(&g);
        g.enter(r, c, wrong_digit(d), 0).unwrap();
        // hint_anywhere fixes the wrong entry first.
        assert_eq!(g.hint_anywhere(0), Ok((r, c)));
        assert_eq!(g.cell(r, c).value, d);
        assert_eq!(g.hint(r, c, 0), Err(SudokuError::CellSolved));
        assert_eq!(g.hint(0, 0, 0), Err(SudokuError::GivenCell));
        let (r2, c2) = g.hint_anywhere(0).unwrap();
        assert!(!g.cell(r2, c2).wrong && g.cell(r2, c2).value != 0);
        assert_eq!(g.hints_used(), 2);
        assert_eq!(g.mistakes(), 1);
    }

    #[test]
    fn pause_blocks_actions_and_time() {
        let mut g = game();
        g.start(0);
        g.pause(1_000);
        assert!(g.is_paused());
        let (r, c, d) = first_empty(&g);
        assert_eq!(g.enter(r, c, d, 1_500), Err(SudokuError::Paused));
        assert_eq!(g.hint_anywhere(1_500), Err(SudokuError::Paused));
        assert_eq!(g.elapsed_ms(60_000), 1_000);
        g.resume(60_000);
        assert!(!g.is_paused());
        assert_eq!(g.enter(r, c, d, 60_500), Ok(Entry::Correct));
        assert_eq!(g.elapsed_ms(61_000), 2_000);
    }

    #[test]
    fn timer_starts_on_first_action() {
        let mut g = game();
        assert_eq!(g.status(), PuzzleStatus::Ready);
        let (r, c, _) = first_empty(&g);
        g.toggle_note(r, c, 1, 5_000).unwrap();
        assert_eq!(g.status(), PuzzleStatus::Playing);
        assert_eq!(g.elapsed_ms(7_000), 2_000);
    }

    #[test]
    fn remaining_counts_ignore_wrong_entries() {
        let mut g = game();
        let before = g.remaining_counts();
        assert_eq!(before.iter().map(|&n| n as usize).sum::<usize>(), CELLS - g.clue_count());
        let (r, c, d) = first_empty(&g);
        let w = wrong_digit(d);
        g.enter(r, c, w, 0).unwrap();
        assert_eq!(g.remaining(w), before[w as usize - 1]);
        g.enter(r, c, d, 0).unwrap();
        assert_eq!(g.remaining(d), before[d as usize - 1] - 1);
        assert_eq!(g.remaining(0), 0);
        assert_eq!(g.remaining(10), 0);
    }

    #[test]
    fn rejects_bad_input() {
        let mut g = game();
        assert_eq!(g.enter(9, 0, 1, 0), Err(SudokuError::OutOfBounds));
        assert_eq!(g.enter(0, 2, 0, 0), Err(SudokuError::InvalidDigit));
        assert_eq!(g.enter(0, 2, 10, 0), Err(SudokuError::InvalidDigit));
    }

    #[test]
    fn cell_out_of_range_is_empty_not_a_panic() {
        let g = game();
        let empty = SudokuCell { value: 0, given: false, wrong: false, notes: 0 };
        assert_eq!(g.cell(0, 9), empty);
        assert_eq!(g.cell(9, 0), empty);
        assert_eq!(g.cell(9, 9), empty);
        assert_eq!(g.cell(u8::MAX, 0), empty);
        assert_eq!(g.cell(0, u8::MAX), empty);
        assert_eq!(g.cell(u8::MAX, u8::MAX), empty);
        // In-range cells keep reporting the board values unchanged.
        assert_eq!(g.cell(0, 0).value, g.givens()[0]);
        assert_eq!(g.cell(8, 8).value, g.givens()[80]);
    }

    #[test]
    fn logic_techniques_are_sound_and_used() {
        // Apply the techniques one at a time to generated puzzles, checking the
        // solution digit is never eliminated, and that each technique fires
        // somewhere in the sample.
        type Step = fn(&mut Logic) -> bool;
        let steps: [(&str, Step); 7] = [
            ("locked candidates", |l| l.locked_candidates()),
            ("naked pairs", |l| l.naked_subsets(2)),
            ("hidden pairs", |l| l.hidden_subsets(2)),
            // A hidden triple is a naked subset of the unit's other cells (and
            // vice versa), so whichever runs first takes the deduction.
            ("triples", |l| l.naked_subsets(3) || l.hidden_subsets(3)),
            ("x-wing", |l| l.fish(2)),
            ("swordfish", |l| l.fish(3)),
            ("xy-wing", |l| l.xy_wing()),
        ];
        let mut fired = [false; 7];
        for seed in 0..40 {
            let d = if seed % 2 == 0 { PuzzleDifficulty::Hard } else { PuzzleDifficulty::Expert };
            let g = Sudoku::new(SudokuConfig::new(d).unwrap(), seed);
            let mut l = Logic::new(&g.givens).unwrap();
            loop {
                let mut progressed = l.singles().ok().unwrap();
                if !progressed {
                    for (k, (_, step)) in steps.iter().enumerate() {
                        if step(&mut l) {
                            fired[k] = true;
                            progressed = true;
                            break;
                        }
                    }
                }
                for i in 0..CELLS {
                    if l.values[i] == 0 {
                        assert!(l.cand[i] & bit(g.solution[i]) != 0, "seed {seed} cell {i}");
                    } else {
                        assert_eq!(l.values[i], g.solution[i]);
                    }
                }
                if !progressed || l.unsolved == 0 {
                    break;
                }
            }
        }
        for (k, (name, _)) in steps.iter().enumerate() {
            assert!(fired[k], "{name} never used");
        }
    }

    proptest! {
        #![proptest_config(ProptestConfig::with_cases(24))]

        #[test]
        fn prop_generated_puzzle_is_unique_and_consistent(seed: u64, level in 0usize..4) {
            let d = [PuzzleDifficulty::Easy, PuzzleDifficulty::Medium, PuzzleDifficulty::Hard, PuzzleDifficulty::Expert][level];
            let g = Sudoku::new(SudokuConfig::new(d).unwrap(), seed);
            prop_assert!(is_valid_solution(&g.solution));
            prop_assert_eq!(count_solutions(&g.givens, 2), 1);
            for i in 0..CELLS {
                prop_assert!(g.givens[i] == 0 || g.givens[i] == g.solution[i]);
            }
        }

        #[test]
        fn prop_random_play_keeps_invariants(seed: u64, actions in prop::collection::vec((0u8..9, 0u8..9, 1u8..=9, 0u8..4), 1..120)) {
            let mut g = Sudoku::new(SudokuConfig::new(PuzzleDifficulty::Easy).unwrap(), seed);
            for (t, (r, c, d, kind)) in actions.into_iter().enumerate() {
                let now = t as u64 * 100;
                let _ = match kind {
                    0 | 1 => g.enter(r, c, d, now).map(|_| ()),
                    2 => g.toggle_note(r, c, d, now).map(|_| ()),
                    _ => g.hint(r, c, now).map(|_| ()),
                };
                prop_assert!(g.mistakes() <= MAX_MISTAKES);
                for i in 0..CELLS {
                    if g.givens[i] != 0 { prop_assert_eq!(g.values[i], g.givens[i]); }
                    if g.values[i] != 0 { prop_assert_eq!(g.notes[i], 0); }
                }
                prop_assert_eq!(g.result().is_some(), g.status().is_over());
            }
        }
    }
}
