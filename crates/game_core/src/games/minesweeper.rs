//! Minesweeper. See PARITY.md §11.
//!
//! # Board
//! `rows × cols` cells, addressed by `(row, col)`. Presets (kept from the old app):
//!
//! | Difficulty | Rows × cols | Mines |
//! |---|---|---|
//! | Easy | 8 × 8 | 10 |
//! | Medium | 12 × 10 | 25 |
//! | Hard | 16 × 12 | 50 |
//!
//! plus [`MinesweeperConfig::custom`].
//!
//! # Rules
//! - Mines are placed on the first reveal, so the first cell and its 8
//!   neighbours are always safe. The timer starts then too.
//! - Revealing a cell with no adjacent mines opens its neighbours, spreading
//!   through the whole empty area. Flagged cells are never opened
//!   automatically; "?" cells are.
//! - [`Minesweeper::toggle_mark`] cycles a hidden cell: hidden → flag → "?" →
//!   hidden (or hidden → flag → hidden with question marks turned off).
//! - Chording ([`Minesweeper::chord`]): on a revealed number whose adjacent
//!   flags equal the number, opens every other hidden neighbour. A wrong flag
//!   means a mine gets opened and the game is lost.
//! - Win: every non-mine cell is revealed (mines are then shown flagged).
//!   Loss: opening a mine; every mine is shown, the one that went off is
//!   marked, and wrong flags are marked.
//! - The mine counter is `mines − flags` and may go negative.
//!
//! # No-guess mode
//! With [`MinesweeperConfig::with_no_guess`], boards are regenerated (with a
//! bounded number of tries) until a logic solver can clear the board from the
//! first click without guessing. The solver uses single-cell rules (a number
//! whose hidden neighbours must all be mines or all safe), the subset rule
//! (one number's hidden neighbours inside another's) and the total mine
//! count. If no board passes in time, the board the solver got furthest on
//! is used and [`Minesweeper::no_guess_verified`] reports `Some(false)`.

use crate::puzzle::{GridSize, PuzzleDifficulty, PuzzleResult, PuzzleStatus, PuzzleTimer};
use crate::rng::{GameRng, seeded};
use rand::RngExt;
use rand::seq::SliceRandom;
use serde::{Deserialize, Serialize};

/// Smallest and largest custom side length.
pub const MIN_SIDE: u8 = 5;
pub const MAX_SIDE: u8 = 30;

/// Solver runs allowed in no-guess mode before falling back.
const NO_GUESS_ATTEMPTS: u32 = 1_000;
/// Mine moves tried on one layout before starting a fresh one.
const PERTURBATIONS: u32 = 50;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct MinesweeperConfig {
    difficulty: PuzzleDifficulty,
    size: GridSize,
    mines: u16,
    no_guess: bool,
    question_marks: bool,
}

impl MinesweeperConfig {
    fn preset(difficulty: PuzzleDifficulty, rows: u8, cols: u8, mines: u16) -> Self {
        Self {
            difficulty,
            size: GridSize::new(rows, cols),
            mines,
            no_guess: false,
            question_marks: true,
        }
    }

    /// 8 × 8 with 10 mines.
    pub fn easy() -> Self {
        Self::preset(PuzzleDifficulty::Easy, 8, 8, 10)
    }

    /// 12 rows × 10 columns with 25 mines.
    pub fn medium() -> Self {
        Self::preset(PuzzleDifficulty::Medium, 12, 10, 25)
    }

    /// 16 rows × 12 columns with 50 mines.
    pub fn hard() -> Self {
        Self::preset(PuzzleDifficulty::Hard, 16, 12, 50)
    }

    /// The preset for Easy, Medium or Hard.
    pub fn for_difficulty(difficulty: PuzzleDifficulty) -> Result<Self, MinesweeperError> {
        match difficulty {
            PuzzleDifficulty::Easy => Ok(Self::easy()),
            PuzzleDifficulty::Medium => Ok(Self::medium()),
            PuzzleDifficulty::Hard => Ok(Self::hard()),
            _ => Err(MinesweeperError::InvalidConfig),
        }
    }

    /// A custom board: sides of [`MIN_SIDE`]–[`MAX_SIDE`] cells, and at least
    /// one mine with room left for the 9 safe cells around the first click.
    pub fn custom(rows: u8, cols: u8, mines: u16) -> Result<Self, MinesweeperError> {
        let side_ok = |s: u8| (MIN_SIDE..=MAX_SIDE).contains(&s);
        let cells = rows as usize * cols as usize;
        if !side_ok(rows) || !side_ok(cols) || mines == 0 || mines as usize > cells - 9 {
            return Err(MinesweeperError::InvalidConfig);
        }
        Ok(Self::preset(PuzzleDifficulty::Custom, rows, cols, mines))
    }

    /// Turns "no guessing needed" boards on or off (off by default).
    pub fn with_no_guess(mut self, on: bool) -> Self {
        self.no_guess = on;
        self
    }

    /// Turns the "?" mark on or off (on by default).
    pub fn with_question_marks(mut self, on: bool) -> Self {
        self.question_marks = on;
        self
    }

    pub fn difficulty(&self) -> PuzzleDifficulty {
        self.difficulty
    }
    pub fn size(&self) -> GridSize {
        self.size
    }
    pub fn mines(&self) -> u16 {
        self.mines
    }
    pub fn no_guess(&self) -> bool {
        self.no_guess
    }
    pub fn question_marks(&self) -> bool {
        self.question_marks
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum MinesweeperError {
    /// A custom size or mine count out of range.
    InvalidConfig,
    GameOver,
    /// The game is paused; call [`Minesweeper::resume`] first.
    Paused,
    OutOfBounds,
    AlreadyRevealed,
    /// Flagged cells can't be revealed; remove the flag first.
    Flagged,
    /// Marks only go on hidden cells.
    NotHidden,
    /// Chording needs a revealed number with exactly that many adjacent flags
    /// and at least one other hidden neighbour.
    CannotChord,
}

/// A player's mark on a hidden cell.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub enum Mark {
    None,
    Flag,
    Question,
}

/// What the UI draws for one cell.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub enum MineCell {
    Hidden,
    Flagged,
    Questioned,
    /// Opened; the number of adjacent mines (0 draws as an empty cell).
    Revealed(u8),
    /// An unflagged mine, shown after a loss.
    Mine,
    /// The mine that was opened and lost the game.
    Exploded,
    /// A flag on a cell without a mine, shown after a loss.
    WrongFlag,
}

/// What a reveal or chord did.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum RevealOutcome {
    /// Opened this many cells; the game goes on.
    Opened(u32),
    Won,
    Lost,
}

#[derive(Clone, Debug)]
pub struct Minesweeper {
    config: MinesweeperConfig,
    seed: u64,
    mines: Vec<bool>,
    /// Adjacent mine count of every cell (valid once mines are placed).
    adjacent: Vec<u8>,
    revealed: Vec<bool>,
    marks: Vec<Mark>,
    mines_placed: bool,
    revealed_count: usize,
    flags: u16,
    exploded: Option<usize>,
    status: PuzzleStatus,
    timer: PuzzleTimer,
    moves: u32,
    result: Option<PuzzleResult>,
    no_guess_verified: Option<bool>,
}

impl Minesweeper {
    /// Number of cells revealed so far.
    pub fn revealed_count(&self) -> u32 {
        self.revealed_count as u32
    }

    /// A new board. Mines are placed on the first reveal, from `seed` and the
    /// first cell, so a daily seed gives everyone the same board for the same
    /// first tap.
    pub fn new(config: MinesweeperConfig, seed: u64) -> Self {
        let n = config.size.len();
        Self {
            config,
            seed,
            mines: vec![false; n],
            adjacent: vec![0; n],
            revealed: vec![false; n],
            marks: vec![Mark::None; n],
            mines_placed: false,
            revealed_count: 0,
            flags: 0,
            exploded: None,
            status: PuzzleStatus::Ready,
            timer: PuzzleTimer::new(),
            moves: 0,
            result: None,
            no_guess_verified: None,
        }
    }

    // ----- Read access for the UI -----

    pub fn config(&self) -> &MinesweeperConfig {
        &self.config
    }

    pub fn size(&self) -> GridSize {
        self.config.size
    }

    pub fn status(&self) -> PuzzleStatus {
        self.status
    }

    /// The mine counter: mines minus flags placed. Can go negative.
    pub fn mines_remaining(&self) -> i32 {
        self.config.mines as i32 - self.flags as i32
    }

    pub fn flags_placed(&self) -> u16 {
        self.flags
    }

    /// Successful reveals and chords so far.
    pub fn moves(&self) -> u32 {
        self.moves
    }

    /// In no-guess mode, once mines are placed: whether the solver proved the
    /// board needs no guessing. `None` before the first reveal or with the
    /// mode off.
    pub fn no_guess_verified(&self) -> Option<bool> {
        self.no_guess_verified
    }

    pub fn result(&self) -> Option<PuzzleResult> {
        self.result
    }

    /// What to draw at `(row, col)`. Out-of-range coordinates read as hidden.
    pub fn cell(&self, row: u8, col: u8) -> MineCell {
        let size = self.size();
        if !size.contains(row, col) {
            return MineCell::Hidden;
        }
        let Some(i) = usize::from(row)
            .checked_mul(usize::from(size.cols))
            .and_then(|r| r.checked_add(usize::from(col)))
        else {
            return MineCell::Hidden;
        };
        if i >= self.revealed.len() {
            return MineCell::Hidden;
        }
        let lost = self.status == PuzzleStatus::Lost;
        if self.revealed[i] {
            return MineCell::Revealed(self.adjacent[i]);
        }
        if lost {
            if self.exploded == Some(i) {
                return MineCell::Exploded;
            }
            match (self.mines[i], self.marks[i]) {
                (true, Mark::Flag) => return MineCell::Flagged,
                (true, _) => return MineCell::Mine,
                (false, Mark::Flag) => return MineCell::WrongFlag,
                _ => {}
            }
        }
        match self.marks[i] {
            Mark::None => MineCell::Hidden,
            Mark::Flag => MineCell::Flagged,
            Mark::Question => MineCell::Questioned,
        }
    }

    /// Every cell, row by row.
    pub fn cells(&self) -> Vec<MineCell> {
        let size = self.size();
        (0..size.len())
            .map(|i| {
                let (r, c) = size.row_col(i);
                self.cell(r, c)
            })
            .collect()
    }

    // ----- Time -----

    /// Timer since the first reveal, excluding pauses; frozen when the game ends.
    pub fn elapsed_ms(&self, now_ms: u64) -> u64 {
        self.timer.elapsed_ms(now_ms)
    }

    /// Pauses the timer; actions are refused until [`Minesweeper::resume`].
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

    // ----- Actions -----

    fn check(&self, row: u8, col: u8) -> Result<usize, MinesweeperError> {
        if self.status.is_over() {
            return Err(MinesweeperError::GameOver);
        }
        if self.is_paused() {
            return Err(MinesweeperError::Paused);
        }
        if !self.size().contains(row, col) {
            return Err(MinesweeperError::OutOfBounds);
        }
        Ok(self.size().index(row, col))
    }

    /// Opens a hidden cell. The first reveal places the mines and starts the timer.
    pub fn reveal(
        &mut self,
        row: u8,
        col: u8,
        now_ms: u64,
    ) -> Result<RevealOutcome, MinesweeperError> {
        let i = self.check(row, col)?;
        if self.revealed[i] {
            return Err(MinesweeperError::AlreadyRevealed);
        }
        if self.marks[i] == Mark::Flag {
            return Err(MinesweeperError::Flagged);
        }
        if !self.mines_placed {
            self.place_mines(i);
            self.status = PuzzleStatus::Playing;
            self.timer.start(now_ms);
        }
        self.moves += 1;
        Ok(self.open_cells(&[i], now_ms))
    }

    /// Chords on a revealed number: if its adjacent flags equal its number,
    /// opens every other hidden neighbour (wrong flags can lose the game).
    pub fn chord(
        &mut self,
        row: u8,
        col: u8,
        now_ms: u64,
    ) -> Result<RevealOutcome, MinesweeperError> {
        let i = self.check(row, col)?;
        if !self.revealed[i] || self.adjacent[i] == 0 {
            return Err(MinesweeperError::CannotChord);
        }
        let size = self.size();
        let flags = size.neighbours(i).filter(|&n| self.marks[n] == Mark::Flag).count();
        let targets: Vec<usize> = size
            .neighbours(i)
            .filter(|&n| !self.revealed[n] && self.marks[n] != Mark::Flag)
            .collect();
        if flags != self.adjacent[i] as usize || targets.is_empty() {
            return Err(MinesweeperError::CannotChord);
        }
        self.moves += 1;
        Ok(self.open_cells(&targets, now_ms))
    }

    /// Cycles the mark on a hidden cell (hidden → flag → "?" → hidden) and
    /// returns the new mark. Allowed before the first reveal.
    pub fn toggle_mark(&mut self, row: u8, col: u8) -> Result<Mark, MinesweeperError> {
        let i = self.check(row, col)?;
        if self.revealed[i] {
            return Err(MinesweeperError::NotHidden);
        }
        let next = match self.marks[i] {
            Mark::None => Mark::Flag,
            Mark::Flag if self.config.question_marks => Mark::Question,
            Mark::Flag | Mark::Question => Mark::None,
        };
        self.set_mark(i, next);
        Ok(next)
    }

    fn set_mark(&mut self, i: usize, mark: Mark) {
        if self.marks[i] == Mark::Flag {
            self.flags -= 1;
        }
        if mark == Mark::Flag {
            self.flags += 1;
        }
        self.marks[i] = mark;
    }

    /// Opens `start` cells and floods through zeros. Ends the game on a mine
    /// or when every safe cell is open.
    fn open_cells(&mut self, start: &[usize], now_ms: u64) -> RevealOutcome {
        if let Some(&mine) = start.iter().find(|&&i| self.mines[i]) {
            self.exploded = Some(mine);
            self.finish(false, now_ms);
            return RevealOutcome::Lost;
        }
        let size = self.size();
        let before = self.revealed_count;
        let mut stack: Vec<usize> = start.to_vec();
        while let Some(i) = stack.pop() {
            if self.revealed[i] || self.marks[i] == Mark::Flag {
                continue;
            }
            self.revealed[i] = true;
            self.revealed_count += 1;
            self.set_mark(i, Mark::None);
            if self.adjacent[i] == 0 {
                stack.extend(size.neighbours(i).filter(|&n| !self.revealed[n]));
            }
        }
        if self.revealed_count == size.len() - self.config.mines as usize {
            for i in 0..size.len() {
                if self.mines[i] {
                    self.set_mark(i, Mark::Flag);
                }
            }
            self.finish(true, now_ms);
            return RevealOutcome::Won;
        }
        RevealOutcome::Opened((self.revealed_count - before) as u32)
    }

    fn finish(&mut self, won: bool, now_ms: u64) {
        self.status = if won { PuzzleStatus::Won } else { PuzzleStatus::Lost };
        self.timer.stop(now_ms);
        self.result = Some(PuzzleResult {
            difficulty: self.config.difficulty,
            won,
            elapsed_ms: self.timer.elapsed_ms(now_ms),
            moves: self.moves,
            hints_used: 0,
            mistakes: 0,
        });
    }

    // ----- Generation -----

    fn place_mines(&mut self, first: usize) {
        let size = self.size();
        let mut rng = seeded(self.seed);
        if self.config.no_guess {
            // Start from a random layout and, when the solver gets stuck, move
            // a mine it couldn't decide and try again; start over from a fresh
            // layout every PERTURBATIONS tries. Keep the best board seen.
            let safe = size.len() - self.config.mines as usize;
            let mut best: Option<(usize, Vec<bool>)> = None;
            let mut mines = random_layout(size, self.config.mines, first, &mut rng);
            for attempt in 1..=NO_GUESS_ATTEMPTS {
                let (cleared, known) = solve(size, &mines, self.config.mines, first);
                if best.as_ref().is_none_or(|(b, _)| cleared > *b) {
                    best = Some((cleared, mines.clone()));
                }
                if cleared == safe {
                    self.no_guess_verified = Some(true);
                    break;
                }
                if attempt % PERTURBATIONS == 0 || !perturb(size, &mut mines, &known, &mut rng) {
                    mines = random_layout(size, self.config.mines, first, &mut rng);
                }
            }
            self.no_guess_verified.get_or_insert(false);
            self.mines = best.expect("at least one attempt").1;
        } else {
            self.mines = random_layout(size, self.config.mines, first, &mut rng);
        }
        self.adjacent = adjacent_counts(size, &self.mines);
        self.mines_placed = true;
    }
}

/// Places `count` mines anywhere except `first` and its neighbours.
fn random_layout(size: GridSize, count: u16, first: usize, rng: &mut GameRng) -> Vec<bool> {
    let mut safe = vec![false; size.len()];
    safe[first] = true;
    for n in size.neighbours(first) {
        safe[n] = true;
    }
    let mut candidates: Vec<usize> = (0..size.len()).filter(|&i| !safe[i]).collect();
    let (chosen, _) = candidates.partial_shuffle(rng, count as usize);
    let mut mines = vec![false; size.len()];
    for &i in chosen.iter() {
        mines[i] = true;
    }
    mines
}

fn adjacent_counts(size: GridSize, mines: &[bool]) -> Vec<u8> {
    (0..size.len()).map(|i| size.neighbours(i).filter(|&n| mines[n]).count() as u8).collect()
}

// ---------------------------------------------------------------------------
// No-guess solver
// ---------------------------------------------------------------------------

#[derive(Clone, Copy, PartialEq, Eq)]
enum Known {
    Unknown,
    Safe,
    Mine,
}

/// A number's hidden, not-yet-deduced neighbours and how many of them are mines.
struct Constraint {
    cells: [u16; 8],
    len: u8,
    mines: u8,
}

impl Constraint {
    fn cells(&self) -> &[u16] {
        &self.cells[..self.len as usize]
    }
    fn is_subset_of(&self, other: &Constraint) -> bool {
        self.cells().iter().all(|c| other.cells().contains(c))
    }
}

/// Plays the board like a careful human who never guesses, starting from
/// `first`. Returns how many safe cells it opened (all of them means the
/// board needs no guessing).
#[cfg(test)]
fn solve_without_guessing(size: GridSize, mines: &[bool], mine_total: u16, first: usize) -> usize {
    solve(size, mines, mine_total, first).0
}

/// [`solve_without_guessing`], also returning what the solver knows about each cell.
fn solve(size: GridSize, mines: &[bool], mine_total: u16, first: usize) -> (usize, Vec<Known>) {
    let n = size.len();
    let adjacent = adjacent_counts(size, mines);
    let mut known = vec![Known::Unknown; n];
    let mut opened = 0usize;
    let mut known_mines = 0usize;

    let open = |start: usize, known: &mut Vec<Known>, opened: &mut usize| {
        let mut stack = vec![start];
        while let Some(i) = stack.pop() {
            if known[i] != Known::Unknown {
                continue;
            }
            debug_assert!(!mines[i], "solver only opens proven-safe cells");
            known[i] = Known::Safe;
            *opened += 1;
            if adjacent[i] == 0 {
                stack.extend(size.neighbours(i));
            }
        }
    };
    open(first, &mut known, &mut opened);

    let safe_total = n - mine_total as usize;
    let mut constraints: Vec<Constraint> = Vec::new();
    while opened < safe_total {
        let mut to_open: Vec<usize> = Vec::new();
        let mut to_flag: Vec<usize> = Vec::new();

        // Single-cell rules, collecting constraints for the subset rule.
        constraints.clear();
        for i in 0..n {
            if known[i] != Known::Safe || adjacent[i] == 0 {
                continue;
            }
            let mut c = Constraint { cells: [0; 8], len: 0, mines: adjacent[i] };
            for nb in size.neighbours(i) {
                match known[nb] {
                    Known::Unknown => {
                        c.cells[c.len as usize] = nb as u16;
                        c.len += 1;
                    }
                    Known::Mine => c.mines -= 1,
                    Known::Safe => {}
                }
            }
            if c.len == 0 {
                continue;
            }
            if c.mines == 0 {
                to_open.extend(c.cells().iter().map(|&x| x as usize));
            } else if c.mines == c.len {
                to_flag.extend(c.cells().iter().map(|&x| x as usize));
            } else {
                constraints.push(c);
            }
        }

        // Subset rule: if A's cells are inside B's, B's other cells hold
        // exactly B.mines − A.mines mines.
        if to_open.is_empty() && to_flag.is_empty() {
            for a in &constraints {
                for b in &constraints {
                    if a.len >= b.len || !a.is_subset_of(b) {
                        continue;
                    }
                    let rest = b.cells().iter().filter(|c| !a.cells().contains(c));
                    let extra = b.mines - a.mines;
                    if extra == 0 {
                        to_open.extend(rest.map(|&x| x as usize));
                    } else if extra == b.len - a.len {
                        to_flag.extend(rest.map(|&x| x as usize));
                    }
                }
            }
        }

        // Mine count: no mines left means every unknown cell is safe, and as
        // many mines as unknown cells means they're all mines.
        if to_open.is_empty() && to_flag.is_empty() {
            let unknown: Vec<usize> = (0..n).filter(|&i| known[i] == Known::Unknown).collect();
            let mines_left = mine_total as usize - known_mines;
            if mines_left == 0 {
                to_open = unknown;
            } else if mines_left == unknown.len() {
                to_flag = unknown;
            }
        }

        if to_open.is_empty() && to_flag.is_empty() {
            break;
        }
        for i in to_flag {
            if known[i] == Known::Unknown {
                known[i] = Known::Mine;
                known_mines += 1;
            }
        }
        for i in to_open {
            open(i, &mut known, &mut opened);
        }
    }
    (opened, known)
}

/// Nudges a board the solver got stuck on: swaps a mine and a safe cell
/// among the cells the solver couldn't decide, preferring to move a mine off
/// the frontier (unknown cells next to an opened number) into the interior.
/// Opened cells, including the first click's safe area, never change.
/// Returns false if there's nothing to swap.
fn perturb(size: GridSize, mines: &mut [bool], known: &[Known], rng: &mut GameRng) -> bool {
    let unknown = |i: usize| known[i] == Known::Unknown;
    let frontier = |i: usize| unknown(i) && size.neighbours(i).any(|n| known[n] == Known::Safe);
    let pick = |cells: Vec<usize>, rng: &mut GameRng| -> Option<usize> {
        (!cells.is_empty()).then(|| cells[rng.random_range(0..cells.len())])
    };
    let n = size.len();
    let frontier_mines: Vec<usize> = (0..n).filter(|&i| mines[i] && frontier(i)).collect();
    let interior_free: Vec<usize> =
        (0..n).filter(|&i| !mines[i] && unknown(i) && !frontier(i)).collect();
    let (from, to) = match (pick(frontier_mines, rng), pick(interior_free, rng)) {
        (Some(from), Some(to)) => (from, to),
        _ => {
            // Fall back to any undecided mine and any undecided safe cell.
            let undecided_mines: Vec<usize> = (0..n).filter(|&i| mines[i] && unknown(i)).collect();
            let undecided_free: Vec<usize> = (0..n).filter(|&i| !mines[i] && unknown(i)).collect();
            match (pick(undecided_mines, rng), pick(undecided_free, rng)) {
                (Some(from), Some(to)) => (from, to),
                _ => return false,
            }
        }
    };
    mines[from] = false;
    mines[to] = true;
    true
}

#[cfg(test)]
mod tests {
    use super::*;
    use proptest::prelude::*;

    /// A game with a fixed mine layout given as rows of `*` (mine) and `.`.
    fn fixed(rows: &[&str]) -> Minesweeper {
        let r = rows.len() as u8;
        let c = rows[0].len() as u8;
        let mines: Vec<bool> =
            rows.iter().flat_map(|row| row.chars().map(|ch| ch == '*')).collect();
        let count = mines.iter().filter(|&&m| m).count() as u16;
        let config = MinesweeperConfig::preset(PuzzleDifficulty::Custom, r, c, count);
        let mut g = Minesweeper::new(config, 0);
        g.adjacent = adjacent_counts(config.size, &mines);
        g.mines = mines;
        g.mines_placed = true;
        g.status = PuzzleStatus::Playing;
        g.timer.start(0);
        g
    }

    fn mine_count(g: &Minesweeper) -> usize {
        g.mines.iter().filter(|&&m| m).count()
    }

    #[test]
    fn presets_match_the_old_app() {
        for (cfg, rows, cols, mines) in [
            (MinesweeperConfig::easy(), 8, 8, 10),
            (MinesweeperConfig::medium(), 12, 10, 25),
            (MinesweeperConfig::hard(), 16, 12, 50),
        ] {
            assert_eq!((cfg.size().rows, cfg.size().cols, cfg.mines()), (rows, cols, mines));
            assert_eq!(MinesweeperConfig::for_difficulty(cfg.difficulty()), Ok(cfg));
        }
    }

    #[test]
    fn custom_config_is_validated() {
        assert!(MinesweeperConfig::custom(9, 9, 10).is_ok());
        assert!(MinesweeperConfig::custom(5, 5, 16).is_ok());
        assert_eq!(MinesweeperConfig::custom(5, 5, 17), Err(MinesweeperError::InvalidConfig));
        assert_eq!(MinesweeperConfig::custom(4, 9, 3), Err(MinesweeperError::InvalidConfig));
        assert_eq!(MinesweeperConfig::custom(9, 31, 3), Err(MinesweeperError::InvalidConfig));
        assert_eq!(MinesweeperConfig::custom(9, 9, 0), Err(MinesweeperError::InvalidConfig));
        assert_eq!(
            MinesweeperConfig::custom(9, 9, 5).unwrap().difficulty(),
            PuzzleDifficulty::Custom
        );
    }

    #[test]
    fn first_reveal_and_neighbours_are_safe() {
        for seed in 0..50 {
            let mut g = Minesweeper::new(MinesweeperConfig::hard(), seed);
            assert_eq!(g.status(), PuzzleStatus::Ready);
            let outcome = g.reveal(0, 5, 1_000).unwrap();
            assert!(matches!(outcome, RevealOutcome::Opened(n) if n >= 1));
            let i = g.size().index(0, 5);
            assert!(!g.mines[i]);
            assert!(g.size().neighbours(i).all(|n| !g.mines[n]));
            assert_eq!(g.adjacent[i], 0, "first click always opens an area");
            assert_eq!(mine_count(&g), 50);
        }
    }

    #[test]
    fn same_seed_and_click_same_board() {
        let mut a = Minesweeper::new(MinesweeperConfig::medium(), 77);
        let mut b = Minesweeper::new(MinesweeperConfig::medium(), 77);
        a.reveal(3, 3, 0).unwrap();
        b.reveal(3, 3, 0).unwrap();
        assert_eq!(a.mines, b.mines);
    }

    #[test]
    fn flood_reveals_zero_regions_but_not_flags() {
        let mut g = fixed(&[
            ".....", //
            ".....", ".....", "...**", "...*.",
        ]);
        g.toggle_mark(0, 4).unwrap(); // flag a safe cell inside the empty area
        // Everything but the 3 mines, the flag and the enclosed 3 at (4,4).
        assert_eq!(g.reveal(0, 0, 0), Ok(RevealOutcome::Opened(20)));
        assert_eq!(g.cell(0, 0), MineCell::Revealed(0));
        assert_eq!(g.cell(2, 3), MineCell::Revealed(2));
        assert_eq!(g.cell(0, 4), MineCell::Flagged, "flags are not opened by the flood");
        assert_eq!(g.cell(4, 4), MineCell::Hidden);
    }

    #[test]
    fn question_marks_are_opened_by_the_flood() {
        let mut g = fixed(&["....", "....", "...*"]);
        g.toggle_mark(0, 3).unwrap();
        g.toggle_mark(0, 3).unwrap();
        assert_eq!(g.cell(0, 3), MineCell::Questioned);
        g.reveal(0, 0, 0).unwrap();
        assert_eq!(g.cell(0, 3), MineCell::Revealed(0));
    }

    #[test]
    fn marks_cycle_and_count() {
        let mut g = Minesweeper::new(MinesweeperConfig::easy(), 1);
        assert_eq!(g.toggle_mark(0, 0), Ok(Mark::Flag));
        assert_eq!(g.mines_remaining(), 9);
        assert_eq!(g.cell(0, 0), MineCell::Flagged);
        assert_eq!(g.reveal(0, 0, 0), Err(MinesweeperError::Flagged));
        assert_eq!(g.toggle_mark(0, 0), Ok(Mark::Question));
        assert_eq!(g.mines_remaining(), 10);
        assert_eq!(g.cell(0, 0), MineCell::Questioned);
        assert_eq!(g.toggle_mark(0, 0), Ok(Mark::None));
        assert_eq!(g.cell(0, 0), MineCell::Hidden);

        let mut g = Minesweeper::new(MinesweeperConfig::easy().with_question_marks(false), 1);
        assert_eq!(g.toggle_mark(0, 0), Ok(Mark::Flag));
        assert_eq!(g.toggle_mark(0, 0), Ok(Mark::None));
    }

    #[test]
    fn mine_counter_can_go_negative() {
        let mut g = Minesweeper::new(MinesweeperConfig::custom(5, 5, 1).unwrap(), 1);
        g.toggle_mark(0, 0).unwrap();
        g.toggle_mark(0, 1).unwrap();
        g.toggle_mark(0, 2).unwrap();
        assert_eq!(g.mines_remaining(), -2);
    }

    #[test]
    fn chording_opens_neighbours_when_flags_match() {
        let mut g = fixed(&[
            "*..", //
            "...", "..*",
        ]);
        g.reveal(1, 1, 0).unwrap();
        assert_eq!(g.cell(1, 1), MineCell::Revealed(2));
        assert_eq!(g.chord(1, 1, 0), Err(MinesweeperError::CannotChord), "no flags yet");
        g.toggle_mark(0, 0).unwrap();
        assert_eq!(g.chord(1, 1, 0), Err(MinesweeperError::CannotChord), "one flag of two");
        g.toggle_mark(2, 2).unwrap();
        assert_eq!(g.chord(1, 1, 0), Ok(RevealOutcome::Won));
        assert_eq!(g.moves(), 2);
        assert_eq!(g.chord(1, 1, 0), Err(MinesweeperError::GameOver));
    }

    #[test]
    fn chording_with_a_wrong_flag_loses() {
        let mut g = fixed(&[
            "*..", //
            "...", "...",
        ]);
        g.reveal(1, 1, 0).unwrap();
        g.toggle_mark(2, 2).unwrap(); // wrong flag
        assert_eq!(g.chord(1, 1, 500), Ok(RevealOutcome::Lost));
        assert_eq!(g.cell(0, 0), MineCell::Exploded);
        assert_eq!(g.cell(2, 2), MineCell::WrongFlag);
        let r = g.result().unwrap();
        assert!(!r.won);
        assert_eq!(r.elapsed_ms, 500);
    }

    #[test]
    fn chord_needs_a_revealed_number() {
        let mut g = fixed(&["*...*", ".....", "....."]);
        g.toggle_mark(0, 2).unwrap(); // keeps the game from being won by the flood
        g.reveal(2, 2, 0).unwrap();
        assert_eq!(g.status(), PuzzleStatus::Playing);
        assert_eq!(g.chord(2, 2, 0), Err(MinesweeperError::CannotChord), "zero");
        assert_eq!(g.chord(0, 0, 0), Err(MinesweeperError::CannotChord), "hidden");
    }

    #[test]
    fn losing_shows_mines_and_wrong_flags() {
        let mut g = fixed(&[
            "*.*", //
            "...", "...",
        ]);
        g.toggle_mark(0, 0).unwrap(); // right flag
        g.toggle_mark(2, 0).unwrap(); // wrong flag
        assert_eq!(g.reveal(0, 2, 2_000), Ok(RevealOutcome::Lost));
        assert_eq!(g.status(), PuzzleStatus::Lost);
        assert_eq!(g.cell(0, 2), MineCell::Exploded);
        assert_eq!(g.cell(0, 0), MineCell::Flagged);
        assert_eq!(g.cell(2, 0), MineCell::WrongFlag);
        assert_eq!(g.cell(1, 1), MineCell::Hidden);
        assert_eq!(g.reveal(1, 1, 0), Err(MinesweeperError::GameOver));
        assert!(g.result().is_some());
    }

    #[test]
    fn winning_flags_every_mine_and_reports_time() {
        let mut g = Minesweeper::new(MinesweeperConfig::easy(), 5);
        g.reveal(4, 4, 10_000).unwrap();
        let size = g.size();
        let safe: Vec<usize> = (0..size.len()).filter(|&i| !g.mines[i]).collect();
        let mut last = None;
        for i in safe {
            if !g.revealed[i] {
                let (r, c) = size.row_col(i);
                last = Some(g.reveal(r, c, 70_000).unwrap());
            }
        }
        assert_eq!(last, Some(RevealOutcome::Won));
        assert_eq!(g.status(), PuzzleStatus::Won);
        assert_eq!(g.mines_remaining(), 0);
        assert!((0..size.len()).filter(|&i| g.mines[i]).all(|i| g.marks[i] == Mark::Flag));
        let r = g.result().unwrap();
        assert!(r.won && r.elapsed_ms == 60_000 && r.difficulty == PuzzleDifficulty::Easy);
        assert_eq!(r.moves, g.moves());
    }

    #[test]
    fn rejects_bad_actions() {
        let mut g = Minesweeper::new(MinesweeperConfig::easy(), 5);
        assert_eq!(g.reveal(8, 0, 0), Err(MinesweeperError::OutOfBounds));
        g.reveal(0, 0, 0).unwrap();
        assert_eq!(g.reveal(0, 0, 0), Err(MinesweeperError::AlreadyRevealed));
        assert_eq!(g.toggle_mark(0, 0), Err(MinesweeperError::NotHidden));
    }

    #[test]
    fn pause_stops_the_clock_and_blocks_moves() {
        let mut g = Minesweeper::new(MinesweeperConfig::easy(), 5);
        assert_eq!(g.elapsed_ms(5_000), 0, "timer waits for the first reveal");
        g.reveal(0, 0, 1_000).unwrap();
        g.pause(3_000);
        assert_eq!(g.reveal(7, 7, 4_000), Err(MinesweeperError::Paused));
        assert_eq!(g.toggle_mark(7, 7), Err(MinesweeperError::Paused));
        g.resume(10_000);
        assert_eq!(g.elapsed_ms(11_000), 3_000);
    }

    #[test]
    fn cell_out_of_range_is_hidden_not_a_panic() {
        let g = Minesweeper::new(MinesweeperConfig::easy(), 5);
        assert_eq!(g.cell(0, 8), MineCell::Hidden);
        assert_eq!(g.cell(8, 0), MineCell::Hidden);
        assert_eq!(g.cell(8, 8), MineCell::Hidden);
        assert_eq!(g.cell(u8::MAX, 0), MineCell::Hidden);
        assert_eq!(g.cell(0, u8::MAX), MineCell::Hidden);
        assert_eq!(g.cell(u8::MAX, u8::MAX), MineCell::Hidden);
        // In-range cells still report their real state.
        let mut opened = fixed(&["*..", "...", "..."]);
        opened.reveal(1, 1, 0).unwrap();
        assert!(matches!(opened.cell(1, 1), MineCell::Revealed(_)));
    }

    fn layout(size: GridSize, mines_at: &[(u8, u8)]) -> Vec<bool> {
        let mut mines = vec![false; size.len()];
        for &(r, c) in mines_at {
            mines[size.index(r, c)] = true;
        }
        mines
    }

    #[test]
    fn solver_uses_the_subset_rule() {
        // Row 0 hidden with mines at columns 1 and 3; row 1 shows 1 1 2 1 1.
        // No single number decides anything, but {h0,h1} ⊂ {h0,h1,h2} with the
        // same count proves h2 safe, and the rest follows.
        let size = GridSize::new(4, 5);
        let mines = layout(size, &[(0, 1), (0, 3)]);
        assert_eq!(solve_without_guessing(size, &mines, 2, size.index(3, 2)), 18);
    }

    #[test]
    fn solver_uses_the_mine_count() {
        // Same picture, but now the only unknowns left are mines.
        let size = GridSize::new(3, 3);
        let mines = layout(size, &[(0, 0)]);
        // From (2,2): everything except (0,0) opens by flood, then single rules.
        assert_eq!(solve_without_guessing(size, &mines, 1, size.index(2, 2)), 8);
    }

    #[test]
    fn solver_stops_at_a_fifty_fifty() {
        // (0,0) and (0,1): one is a mine, and every number sees both equally.
        let size = GridSize::new(5, 5);
        for mine in [(0, 0), (0, 1)] {
            let mines = layout(size, &[mine, (0, 2), (1, 2)]);
            assert_eq!(solve_without_guessing(size, &mines, 3, size.index(4, 4)), 21);
        }
    }

    #[test]
    fn no_guess_boards_are_verified() {
        for (cfg, seeds) in
            [(MinesweeperConfig::easy(), 0..20), (MinesweeperConfig::medium(), 0..10)]
        {
            for seed in seeds {
                let mut g = Minesweeper::new(cfg.with_no_guess(true), seed);
                g.reveal(3, 3, 0).unwrap();
                assert_eq!(g.no_guess_verified(), Some(true));
                let size = g.size();
                let first = size.index(3, 3);
                assert_eq!(
                    solve_without_guessing(size, &g.mines, cfg.mines(), first),
                    size.len() - cfg.mines() as usize
                );
                assert_eq!(mine_count(&g), cfg.mines() as usize);
            }
        }
        let mut plain = Minesweeper::new(MinesweeperConfig::easy(), 0);
        plain.reveal(0, 0, 0).unwrap();
        assert_eq!(plain.no_guess_verified(), None);
    }

    #[test]
    fn no_guess_falls_back_gracefully_when_impossible() {
        // 5×5 with 16 mines and a corner click: the 4 opened cells never give
        // enough information, so no board passes. The game still starts with
        // the right number of mines and a safe first click.
        let cfg = MinesweeperConfig::custom(5, 5, 16).unwrap().with_no_guess(true);
        let mut g = Minesweeper::new(cfg, 3);
        assert!(matches!(g.reveal(0, 0, 0), Ok(RevealOutcome::Opened(_))));
        assert_eq!(g.no_guess_verified(), Some(false));
        assert_eq!(mine_count(&g), 16);
    }

    #[test]
    fn perturbing_keeps_opened_cells_and_mine_count() {
        let size = GridSize::new(5, 5);
        let mut mines = layout(size, &[(0, 0), (0, 2), (1, 2)]);
        let (_, known) = solve(size, &mines, 3, size.index(4, 4));
        let mut rng = seeded(1);
        assert!(perturb(size, &mut mines, &known, &mut rng));
        assert_eq!(mines.iter().filter(|&&m| m).count(), 3);
        for i in 0..size.len() {
            if known[i] == Known::Safe {
                assert!(!mines[i]);
            }
        }
    }

    proptest! {
        #![proptest_config(ProptestConfig::with_cases(64))]

        #[test]
        fn prop_first_click_safe_and_mine_count_exact(
            seed: u64, level in 0usize..3, r in 0u8..16, c in 0u8..12, no_guess: bool
        ) {
            let cfg = [MinesweeperConfig::easy(), MinesweeperConfig::medium(), MinesweeperConfig::hard()][level]
                .with_no_guess(no_guess && level < 2);
            let (r, c) = (r % cfg.size().rows, c % cfg.size().cols);
            let mut g = Minesweeper::new(cfg, seed);
            let out = g.reveal(r, c, 0).unwrap();
            prop_assert!(out != RevealOutcome::Lost);
            prop_assert_eq!(mine_count(&g), cfg.mines() as usize);
            let i = g.size().index(r, c);
            prop_assert!(!g.mines[i] && g.adjacent[i] == 0);
        }

        #[test]
        fn prop_random_play_keeps_counts_consistent(
            seed: u64, actions in prop::collection::vec((0u8..8, 0u8..8, 0u8..3), 1..80)
        ) {
            let mut g = Minesweeper::new(MinesweeperConfig::easy(), seed);
            for (r, c, kind) in actions {
                let _ = match kind {
                    0 => g.reveal(r, c, 0).map(|_| ()),
                    1 => g.toggle_mark(r, c).map(|_| ()),
                    _ => g.chord(r, c, 0).map(|_| ()),
                };
                let flags = g.marks.iter().filter(|&&m| m == Mark::Flag).count();
                prop_assert_eq!(flags, g.flags_placed() as usize);
                prop_assert_eq!(g.revealed.iter().filter(|&&x| x).count(), g.revealed_count);
                prop_assert!((0..64).all(|i| !(g.revealed[i] && g.marks[i] != Mark::None)));
                if g.status() == PuzzleStatus::Playing {
                    prop_assert!((0..64).all(|i| !(g.revealed[i] && g.mines[i])));
                }
                prop_assert_eq!(g.result().is_some(), g.status().is_over());
            }
        }
    }
}
