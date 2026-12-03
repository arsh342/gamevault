//! Shared pieces for the single-player puzzles (Memory Match, Minesweeper,
//! Sudoku, Word Search): difficulty, status, a pausable timer, the finished
//! result and small grid helpers.
//!
//! # Time
//! The core never reads a clock. Every call that cares about time takes
//! `now_ms`, a monotonic millisecond counter supplied by the app (for example
//! milliseconds since app launch). Only differences between values matter. If
//! the app passes a value smaller than an earlier one, the difference is
//! treated as zero rather than panicking.

use serde::{Deserialize, Serialize};

/// Difficulty of a puzzle. Not every game uses every level: Sudoku uses
/// Easy..=Expert, Minesweeper uses Easy..=Hard plus Custom, Memory Match and
/// Word Search use Easy..=Hard.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, PartialOrd, Ord, Serialize, Deserialize)]
pub enum PuzzleDifficulty {
    Easy,
    Medium,
    Hard,
    Expert,
    /// A board size chosen by the player (Minesweeper only). Not ranked in stats.
    Custom,
}

impl PuzzleDifficulty {
    /// Stable id used to key saved stats (`"easy"`, `"medium"`, ...).
    pub fn id(self) -> &'static str {
        match self {
            PuzzleDifficulty::Easy => "easy",
            PuzzleDifficulty::Medium => "medium",
            PuzzleDifficulty::Hard => "hard",
            PuzzleDifficulty::Expert => "expert",
            PuzzleDifficulty::Custom => "custom",
        }
    }
}

/// Where a puzzle is in its life.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub enum PuzzleStatus {
    /// Created, but the player hasn't acted yet and the timer hasn't started.
    Ready,
    Playing,
    Won,
    Lost,
}

impl PuzzleStatus {
    pub fn is_over(self) -> bool {
        matches!(self, PuzzleStatus::Won | PuzzleStatus::Lost)
    }
}

/// A stopwatch that can be paused, driven entirely by `now_ms` values.
///
/// Elapsed time only counts while the timer is started, not paused and not
/// stopped. Every method is idempotent: pausing twice or resuming a running
/// timer does nothing.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct PuzzleTimer {
    started: bool,
    paused: bool,
    stopped: bool,
    /// Time banked from earlier running stretches.
    accumulated_ms: u64,
    /// When the current running stretch began, if the timer is running.
    running_since: Option<u64>,
}

impl PuzzleTimer {
    pub fn new() -> Self {
        Self::default()
    }

    /// Starts the timer if it hasn't been started yet. If it was paused
    /// before starting, it stays paused until [`PuzzleTimer::resume`].
    pub fn start(&mut self, now_ms: u64) {
        if self.started || self.stopped {
            return;
        }
        self.started = true;
        if !self.paused {
            self.running_since = Some(now_ms);
        }
    }

    pub fn pause(&mut self, now_ms: u64) {
        if self.paused || self.stopped {
            return;
        }
        self.bank(now_ms);
        self.paused = true;
    }

    pub fn resume(&mut self, now_ms: u64) {
        if !self.paused || self.stopped {
            return;
        }
        self.paused = false;
        if self.started {
            self.running_since = Some(now_ms);
        }
    }

    /// Stops the timer for good (the puzzle is over). Elapsed time is frozen.
    pub fn stop(&mut self, now_ms: u64) {
        if self.stopped {
            return;
        }
        self.bank(now_ms);
        self.stopped = true;
        self.paused = false;
    }

    fn bank(&mut self, now_ms: u64) {
        if let Some(since) = self.running_since.take() {
            self.accumulated_ms += now_ms.saturating_sub(since);
        }
    }

    /// Time counted so far, excluding paused stretches.
    pub fn elapsed_ms(&self, now_ms: u64) -> u64 {
        self.accumulated_ms + self.running_since.map_or(0, |since| now_ms.saturating_sub(since))
    }

    pub fn is_started(&self) -> bool {
        self.started
    }

    pub fn is_paused(&self) -> bool {
        self.paused
    }

    pub fn is_running(&self) -> bool {
        self.running_since.is_some()
    }

    pub fn is_stopped(&self) -> bool {
        self.stopped
    }
}

/// What a finished puzzle reports, so the app can record stats.
///
/// Every finished game produces one, win or loss (the old Sudoku didn't count
/// losses; see PARITY.md §8). Abandoned games produce none.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct PuzzleResult {
    pub difficulty: PuzzleDifficulty,
    pub won: bool,
    /// Playing time, excluding pauses.
    pub elapsed_ms: u64,
    /// Game-specific count of player actions: pairs flipped (Memory), reveals
    /// and chords (Minesweeper), numbers entered (Sudoku), selections tried
    /// (Word Search).
    pub moves: u32,
    pub hints_used: u32,
    /// Wrong entries (Sudoku). Zero for games without mistakes.
    pub mistakes: u32,
}

impl PuzzleResult {
    /// True if this is a win faster than `previous_best_ms` (strictly: a tie
    /// is not a new best). `None` or `Some(0)` means no best yet.
    pub fn is_new_best_time(&self, previous_best_ms: Option<u64>) -> bool {
        self.won && improves_best(previous_best_ms, self.elapsed_ms)
    }
}

/// True if `candidate` strictly beats `previous` where lower is better (time,
/// moves). `None` and `Some(0)` both mean "not set" (the old app stored 0).
pub fn improves_best(previous: Option<u64>, candidate: u64) -> bool {
    match previous {
        None | Some(0) => true,
        Some(prev) => candidate < prev,
    }
}

/// A rectangular grid's size, with row-major cell indexing
/// (`index = row * cols + col`).
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub struct GridSize {
    pub rows: u8,
    pub cols: u8,
}

/// The eight compass directions as `(row step, col step)`, starting east and
/// going clockwise.
pub const DIRECTIONS_8: [(i8, i8); 8] =
    [(0, 1), (1, 1), (1, 0), (1, -1), (0, -1), (-1, -1), (-1, 0), (-1, 1)];

impl GridSize {
    pub const fn new(rows: u8, cols: u8) -> Self {
        Self { rows, cols }
    }

    pub const fn len(self) -> usize {
        self.rows as usize * self.cols as usize
    }

    pub const fn is_empty(self) -> bool {
        self.len() == 0
    }

    pub fn contains(self, row: u8, col: u8) -> bool {
        row < self.rows && col < self.cols
    }

    pub fn index(self, row: u8, col: u8) -> usize {
        debug_assert!(self.contains(row, col));
        row as usize * self.cols as usize + col as usize
    }

    pub fn row_col(self, index: usize) -> (u8, u8) {
        ((index / self.cols as usize) as u8, (index % self.cols as usize) as u8)
    }

    /// The cell one step from `(row, col)` in direction `(dr, dc)`, if it's on the grid.
    pub fn step(self, row: u8, col: u8, dr: i8, dc: i8) -> Option<(u8, u8)> {
        let r = row as i16 + dr as i16;
        let c = col as i16 + dc as i16;
        (r >= 0 && c >= 0 && r < self.rows as i16 && c < self.cols as i16)
            .then_some((r as u8, c as u8))
    }

    /// Indices of the up-to-8 cells around `index`.
    pub fn neighbours(self, index: usize) -> impl Iterator<Item = usize> {
        let (row, col) = self.row_col(index);
        DIRECTIONS_8
            .iter()
            .filter_map(move |&(dr, dc)| self.step(row, col, dr, dc))
            .map(move |(r, c)| self.index(r, c))
    }
}

/// The direction and length of a straight line (horizontal, vertical or 45°
/// diagonal) from `start` to `end`, as `(row step, col step, cell count)`.
/// A single cell is a line of length 1 with step `(0, 0)`. Returns `None` if
/// the two cells aren't on one straight line.
pub fn straight_line(start: (u8, u8), end: (u8, u8)) -> Option<(i8, i8, usize)> {
    let dr = end.0 as i16 - start.0 as i16;
    let dc = end.1 as i16 - start.1 as i16;
    if dr != 0 && dc != 0 && dr.abs() != dc.abs() {
        return None;
    }
    let len = dr.abs().max(dc.abs()) as usize + 1;
    Some((dr.signum() as i8, dc.signum() as i8, len))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn timer_excludes_paused_time() {
        let mut t = PuzzleTimer::new();
        assert_eq!(t.elapsed_ms(500), 0, "not started");
        t.start(1_000);
        assert_eq!(t.elapsed_ms(1_500), 500);
        t.pause(2_000);
        assert!(t.is_paused());
        assert_eq!(t.elapsed_ms(9_000), 1_000, "frozen while paused");
        t.pause(3_000); // idempotent
        t.resume(10_000);
        assert_eq!(t.elapsed_ms(10_250), 1_250);
        t.stop(11_000);
        assert_eq!(t.elapsed_ms(99_000), 2_000);
        t.resume(12_000);
        t.start(12_000);
        assert_eq!(t.elapsed_ms(99_000), 2_000, "stopped is final");
    }

    #[test]
    fn timer_paused_before_start_waits_for_resume() {
        let mut t = PuzzleTimer::new();
        t.pause(0);
        t.start(100);
        assert!(!t.is_running());
        t.resume(1_000);
        assert_eq!(t.elapsed_ms(1_400), 400);
    }

    #[test]
    fn timer_tolerates_clock_going_backwards() {
        let mut t = PuzzleTimer::new();
        t.start(1_000);
        assert_eq!(t.elapsed_ms(900), 0);
        t.pause(900);
        assert_eq!(t.elapsed_ms(2_000), 0);
    }

    #[test]
    fn best_scores_need_a_strict_improvement() {
        assert!(improves_best(None, 50));
        assert!(improves_best(Some(0), 50), "0 means unset");
        assert!(improves_best(Some(51), 50));
        assert!(!improves_best(Some(50), 50), "a tie is not a new best");
        assert!(!improves_best(Some(40), 50));
    }

    #[test]
    fn losses_are_never_a_best_time() {
        let r = PuzzleResult {
            difficulty: PuzzleDifficulty::Easy,
            won: false,
            elapsed_ms: 1,
            moves: 0,
            hints_used: 0,
            mistakes: 3,
        };
        assert!(!r.is_new_best_time(None));
        assert!(PuzzleResult { won: true, ..r }.is_new_best_time(Some(2)));
    }

    #[test]
    fn grid_neighbours_and_steps() {
        let g = GridSize::new(3, 4);
        assert_eq!(g.len(), 12);
        assert_eq!(g.row_col(g.index(2, 3)), (2, 3));
        assert_eq!(g.neighbours(0).count(), 3, "corner");
        assert_eq!(g.neighbours(g.index(0, 1)).count(), 5, "edge");
        assert_eq!(g.neighbours(g.index(1, 1)).count(), 8, "middle");
        assert_eq!(g.step(0, 0, -1, 0), None);
        assert_eq!(g.step(2, 3, 0, 1), None);
        assert_eq!(g.step(1, 1, 1, -1), Some((2, 0)));
    }

    #[test]
    fn straight_lines_in_eight_directions() {
        assert_eq!(straight_line((0, 0), (0, 4)), Some((0, 1, 5)));
        assert_eq!(straight_line((4, 4), (0, 0)), Some((-1, -1, 5)));
        assert_eq!(straight_line((2, 0), (0, 2)), Some((-1, 1, 3)));
        assert_eq!(straight_line((3, 3), (3, 3)), Some((0, 0, 1)));
        assert_eq!(straight_line((0, 0), (1, 2)), None);
    }
}
