//! Whack-a-Mole: real-time 3×3 tap game (wave 5 arcade spec §3).
//!
//! Deadline-driven simulation in the Stackfall shape (spec §C5): the core
//! never reads a clock, time advances only via `advance(dt_micros)` plus the
//! timestamps carried by queued inputs, and results are independent of how
//! `advance` calls are chunked. At equal timestamps inputs are applied
//! before expiry/spawn/end processing (Stackfall's rule), so a tap stamped
//! exactly at a mole's `expires_at` still hits.
//!
//! Cells are `0..8` row-major. A hit scores 10 (normal) or 30 (golden)
//! plus `min(streak, 10)`, using the streak *before* the hit; an empty tap
//! subtracts 5 (saturating at 0) and resets the streak. Moles spawn on a
//! fixed cadence (`next_spawn_at` advances by the interval at every tick,
//! catching up when several ticks are due); a tick spawns only while fewer
//! than `max_up` moles are up. The first tick is due at time 0, so the
//! first mole appears on the first `advance`.
//!
//! Once `game_over` (win at `target_hits`, or the clock reaching
//! `ends_at`), `advance` and `input` are no-ops and `snapshot()` stays
//! callable forever (terminal freeze, spec §C5.5).

use crate::rng::GameRng;
use crate::session::Difficulty;
use rand::RngExt;
use std::collections::VecDeque;

/// One cell of the 3×3 grid. `kind`: 0 = normal mole, 1 = golden mole.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum CellState {
    Empty,
    Mole { kind: u8, expires_at: u64 },
}

/// Keyboard-cursor step direction (FFI `ArcadeDir` maps onto this).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum WhackDir {
    Up,
    Down,
    Left,
    Right,
}

/// Timestamped input events (spec §3): `TapCell` ← `ArcadeAction::TapCell`,
/// `TapSelected` ← `ArcadeAction::Press`, `MoveSelected` ←
/// `ArcadeAction::Direction`.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum WhackInput {
    TapCell { cell: u8, micros: u64 },
    TapSelected { micros: u64 },
    MoveSelected { dir: WhackDir, micros: u64 },
}

impl WhackInput {
    fn micros(&self) -> u64 {
        match self {
            WhackInput::TapCell { micros, .. } => *micros,
            WhackInput::TapSelected { micros } => *micros,
            WhackInput::MoveSelected { micros, .. } => *micros,
        }
    }
}

/// Per-difficulty parameters (spec §3 table). Difficulty changes patience
/// and pressure only; there is no mid-run ramp.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct Params {
    duration_micros: u64,
    target_hits: u16,
    spawn_interval_micros: u64,
    ttl_micros: u64,
    max_up: usize,
}

fn params(difficulty: Difficulty) -> Params {
    match difficulty {
        // Easy — 45 s, win at 15 hits, spawn every 900 ms, ttl 1300 ms, max 3 up.
        Difficulty::Easy => Params {
            duration_micros: 45_000_000,
            target_hits: 15,
            spawn_interval_micros: 900_000,
            ttl_micros: 1_300_000,
            max_up: 3,
        },
        // Medium — 40 s, win at 20 hits, spawn every 750 ms, ttl 1050 ms, max 3 up.
        Difficulty::Medium => Params {
            duration_micros: 40_000_000,
            target_hits: 20,
            spawn_interval_micros: 750_000,
            ttl_micros: 1_050_000,
            max_up: 3,
        },
        // Hard — 35 s, win at 25 hits, spawn every 600 ms, ttl 850 ms, max 4 up.
        Difficulty::Hard => Params {
            duration_micros: 35_000_000,
            target_hits: 25,
            spawn_interval_micros: 600_000,
            ttl_micros: 850_000,
            max_up: 4,
        },
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct WhackAMole {
    cells: [CellState; 9],
    next_spawn_at: u64,
    ends_at: u64,
    spawn_interval_micros: u64,
    ttl_micros: u64,
    max_up: usize,
    score: u32,
    hits: u16,
    target_hits: u16,
    empty_taps: u16,
    escapes: u16,
    streak: u8,
    selected_cell: u8,
    /// `(cell or -1, 0 none | 1 hit | 2 golden | 3 empty)` for UI feedback.
    last_tap: (i8, u8),
    rng: GameRng,
    /// Simulated microseconds elapsed.
    time: u64,
    inputs: VecDeque<WhackInput>,
    game_over: bool,
    won: bool,
}

impl WhackAMole {
    /// Medium difficulty (spec §C5).
    pub fn new(seed: u64) -> Self {
        Self::with_difficulty(seed, Difficulty::Medium)
    }

    pub fn with_difficulty(seed: u64, difficulty: Difficulty) -> Self {
        let p = params(difficulty);
        Self {
            cells: [CellState::Empty; 9],
            // First spawn tick is due immediately at time 0.
            next_spawn_at: 0,
            ends_at: p.duration_micros,
            spawn_interval_micros: p.spawn_interval_micros,
            ttl_micros: p.ttl_micros,
            max_up: p.max_up,
            score: 0,
            hits: 0,
            target_hits: p.target_hits,
            empty_taps: 0,
            escapes: 0,
            streak: 0,
            selected_cell: 4,
            last_tap: (-1, 0),
            rng: crate::rng::seeded(seed),
            time: 0,
            inputs: VecDeque::new(),
            game_over: false,
            won: false,
        }
    }

    /// Queue an input event (sorted insert, Stackfall house style).
    pub fn input(&mut self, ev: WhackInput) {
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

    /// Advance the simulation by `dt_micros` microseconds, processing
    /// inputs and deadlines (expiries, spawns, run end) in timestamp order.
    pub fn advance(&mut self, dt_micros: u64) {
        if self.game_over {
            return;
        }
        let target = self.time.saturating_add(dt_micros);
        loop {
            if self.game_over {
                return;
            }
            let next = self.next_deadline().min(target);
            self.time = next;

            // Inputs are applied before deadline processing at equal
            // timestamps (Stackfall rule; spec §3 tap-at-expiry).
            while self.inputs.front().is_some_and(|ev| ev.micros() <= self.time) {
                if let Some(ev) = self.inputs.pop_front() {
                    self.apply_input(ev);
                    if self.game_over {
                        return;
                    }
                }
            }
            self.process_deadlines();
            if self.game_over {
                return;
            }
            if self.next_deadline() > target {
                break;
            }
        }
        self.time = target;
    }

    /// Earliest of {next input, next expiry, next spawn tick, run end},
    /// never before the current time (stale inputs clamp to `time`).
    fn next_deadline(&self) -> u64 {
        let mut next = self.ends_at;
        if let Some(ev) = self.inputs.front() {
            next = next.min(ev.micros().max(self.time));
        }
        for cell in &self.cells {
            if let CellState::Mole { expires_at, .. } = cell {
                next = next.min((*expires_at).max(self.time));
            }
        }
        next.min(self.next_spawn_at.max(self.time))
    }

    /// Expiries first (freeing cells and counting escapes), then spawn
    /// ticks due at this timestamp, then the run-end deadline.
    fn process_deadlines(&mut self) {
        let mut escaped = 0u16;
        for cell in &mut self.cells {
            if let CellState::Mole { expires_at, .. } = cell {
                if *expires_at <= self.time {
                    *cell = CellState::Empty;
                    escaped = escaped.saturating_add(1);
                }
            }
        }
        if escaped > 0 {
            self.escapes = self.escapes.saturating_add(escaped);
            self.streak = 0;
        }
        // Spawn cadence: the tick advances by the interval whether or not
        // a mole could be placed, catching up when several ticks are due.
        while self.next_spawn_at <= self.time {
            self.next_spawn_at = self.next_spawn_at.saturating_add(self.spawn_interval_micros);
            if self.up_count() < self.max_up {
                self.spawn_one();
            }
        }
        if self.time >= self.ends_at {
            self.game_over = true;
        }
    }

    fn up_count(&self) -> usize {
        self.cells.iter().filter(|cell| matches!(cell, CellState::Mole { .. })).count()
    }

    fn spawn_one(&mut self) {
        let empty: Vec<u8> = self
            .cells
            .iter()
            .enumerate()
            .filter(|(_, cell)| matches!(cell, CellState::Empty))
            .map(|(index, _)| index as u8)
            .collect();
        if empty.is_empty() {
            return;
        }
        // Cell choice first, then the golden roll (spec §3 order: the
        // deterministic spawn sequence depends on it).
        let cell = empty[self.rng.random_range(0..empty.len())];
        let kind = if self.rng.random_range(0..10u8) == 0 { 1 } else { 0 };
        self.cells[cell as usize] =
            CellState::Mole { kind, expires_at: self.time.saturating_add(self.ttl_micros) };
    }

    fn apply_input(&mut self, ev: WhackInput) {
        match ev {
            WhackInput::TapCell { cell, .. } => self.apply_tap(cell),
            WhackInput::TapSelected { .. } => {
                let cell = self.selected_cell;
                self.apply_tap(cell);
            }
            WhackInput::MoveSelected { dir, .. } => {
                let row = self.selected_cell / 3;
                let col = self.selected_cell % 3;
                let (row, col) = match dir {
                    WhackDir::Up => (row.saturating_sub(1), col),
                    WhackDir::Down => ((row + 1).min(2), col),
                    WhackDir::Left => (row, col.saturating_sub(1)),
                    WhackDir::Right => (row, (col + 1).min(2)),
                };
                self.selected_cell = row * 3 + col;
            }
        }
    }

    fn apply_tap(&mut self, cell: u8) {
        if self.game_over || cell > 8 {
            return;
        }
        match self.cells[cell as usize] {
            CellState::Empty => {
                self.empty_taps = self.empty_taps.saturating_add(1);
                self.streak = 0;
                self.score = self.score.saturating_sub(5);
                self.last_tap = (cell as i8, 3);
            }
            CellState::Mole { kind, .. } => {
                let golden = kind == 1;
                // Streak bonus uses the streak before this hit (spec §3).
                let points = (if golden { 30 } else { 10 }) + u32::from(self.streak.min(10));
                self.score = self.score.saturating_add(points);
                self.hits = self.hits.saturating_add(1);
                self.streak = self.streak.saturating_add(1);
                self.cells[cell as usize] = CellState::Empty;
                self.last_tap = (cell as i8, if golden { 2 } else { 1 });
                if self.hits >= self.target_hits {
                    self.won = true;
                    self.game_over = true;
                }
            }
        }
    }

    /// Current frame snapshot for the UI (fields mirror the FFI
    /// `ArcadeView::WhackAMole` table plus score/flags/time).
    pub fn snapshot(&self) -> WhackSnapshot {
        let mut cells = Vec::with_capacity(9);
        let mut ttl_permille = Vec::with_capacity(9);
        for cell in &self.cells {
            match cell {
                CellState::Empty => {
                    cells.push(0);
                    ttl_permille.push(0);
                }
                CellState::Mole { kind, expires_at } => {
                    // View encoding: 1 = mole, 2 = golden (internal kind 0/1).
                    cells.push(if *kind == 1 { 2 } else { 1 });
                    let remaining = expires_at.saturating_sub(self.time);
                    let permille = remaining.saturating_mul(1000) / self.ttl_micros;
                    ttl_permille.push(permille.min(1000) as u16);
                }
            }
        }
        WhackSnapshot {
            cells,
            ttl_permille,
            selected_cell: self.selected_cell,
            hits: self.hits,
            target_hits: self.target_hits,
            empty_taps: self.empty_taps,
            escapes: self.escapes,
            streak: self.streak,
            time_left_ms: (self.ends_at.saturating_sub(self.time) / 1000) as u32,
            last_tap_cell: self.last_tap.0,
            last_tap_result: self.last_tap.1,
            score: self.score,
            game_over: self.game_over,
            won: self.won,
            time_ms: self.time / 1000,
        }
    }

    /// Whether the game has ended (cheap alternative to snapshot()).
    pub fn game_over(&self) -> bool {
        self.game_over
    }

    /// Whether the run was won (target hits reached before the clock).
    pub fn won(&self) -> bool {
        self.won
    }

    /// Current score (cheap alternative to snapshot()).
    pub fn score(&self) -> u32 {
        self.score
    }

    /// Time of the last advance call (for input timestamping).
    pub fn time_micros(&self) -> u64 {
        self.time
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct WhackSnapshot {
    /// 9 entries, view encoding: 0 empty, 1 mole, 2 golden.
    pub cells: Vec<u8>,
    /// Per-cell remaining-life permille (0 if empty, 1000 just spawned).
    pub ttl_permille: Vec<u16>,
    pub selected_cell: u8,
    pub hits: u16,
    pub target_hits: u16,
    pub empty_taps: u16,
    pub escapes: u16,
    pub streak: u8,
    pub time_left_ms: u32,
    /// `-1` none, else `0..8`.
    pub last_tap_cell: i8,
    /// 0 none, 1 hit, 2 golden, 3 empty.
    pub last_tap_result: u8,
    pub score: u32,
    pub game_over: bool,
    pub won: bool,
    pub time_ms: u64,
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Smallest seed whose first spawn (at time 0) is a normal mole
    /// (view cell value 1) — Pig `seed_first_face` style seed search.
    fn seed_first_spawn_normal() -> u64 {
        (0..10_000u64)
            .find(|&seed| {
                let mut s = WhackAMole::new(seed);
                s.advance(0);
                s.snapshot().cells.contains(&1)
            })
            .expect("some seed spawns a normal mole first")
    }

    /// Smallest seed whose first spawn is golden.
    fn seed_first_spawn_golden() -> u64 {
        (0..10_000u64)
            .find(|&seed| {
                let mut s = WhackAMole::new(seed);
                s.advance(0);
                s.snapshot().cells.contains(&2)
            })
            .expect("some seed spawns a golden mole first")
    }

    /// A fresh Medium sim advanced to the first spawn tick (time 0),
    /// plus the index (0..8) of the spawned mole.
    fn with_first_mole(seed: u64) -> (WhackAMole, u8) {
        let mut s = WhackAMole::new(seed);
        s.advance(0);
        let cell = s
            .snapshot()
            .cells
            .iter()
            .position(|&value| value != 0)
            .expect("a mole spawns at time 0") as u8;
        (s, cell)
    }

    fn expires_at(s: &WhackAMole, cell: u8) -> u64 {
        match s.cells[cell as usize] {
            CellState::Mole { expires_at, .. } => expires_at,
            CellState::Empty => panic!("cell {cell} holds no mole"),
        }
    }

    #[test]
    fn deterministic_spawn_sequence() {
        let mut a = WhackAMole::new(42);
        let mut b = WhackAMole::new(42);
        a.advance(0);
        b.advance(0);
        assert_eq!(a.snapshot(), b.snapshot(), "same seed -> same first spawn");
        let occupied: Vec<u8> = a
            .snapshot()
            .cells
            .iter()
            .enumerate()
            .filter(|&(_, &v)| v != 0)
            .map(|(i, _)| i as u8)
            .collect();
        assert_eq!(occupied.len(), 1, "exactly one mole after the first tick");
        assert!(occupied[0] < 9, "spawned cell in 0..8");
        // The whole spawn/expiry cadence stays deterministic over time.
        a.advance(10_000_000);
        b.advance(10_000_000);
        assert_eq!(a.snapshot(), b.snapshot());
    }

    #[test]
    fn tap_mole_scores_and_empties() {
        let (mut s, cell) = with_first_mole(seed_first_spawn_normal());
        assert_eq!(s.hits, 0);
        s.input(WhackInput::TapCell { cell, micros: s.time_micros() });
        s.advance(0);
        assert_eq!(s.hits, 1);
        assert_eq!(s.score(), 10, "normal mole: 10 + streak bonus 0");
        assert_eq!(s.streak, 1);
        assert_eq!(s.snapshot().cells[cell as usize], 0, "cell empties on hit");
        assert_eq!(s.last_tap, (cell as i8, 1));
    }

    #[test]
    fn golden_scores_30() {
        let (mut s, cell) = with_first_mole(seed_first_spawn_golden());
        assert_eq!(s.snapshot().cells[cell as usize], 2, "first spawn is golden");
        s.input(WhackInput::TapCell { cell, micros: s.time_micros() });
        s.advance(0);
        assert_eq!(s.hits, 1);
        assert_eq!(s.score(), 30, "golden mole: 30 + streak bonus 0");
        assert_eq!(s.streak, 1);
        assert_eq!(s.last_tap, (cell as i8, 2));
    }

    #[test]
    fn empty_tap_penalty() {
        let (mut s, _mole_cell) = with_first_mole(seed_first_spawn_normal());
        s.streak = 3;
        let empty = s.snapshot().cells.iter().position(|&v| v == 0).expect("a hole is empty") as u8;
        s.input(WhackInput::TapCell { cell: empty, micros: s.time_micros() });
        s.advance(0);
        assert_eq!(s.empty_taps, 1);
        assert_eq!(s.streak, 0, "empty tap resets the streak");
        assert_eq!(s.score(), 0, "score saturates at 0 after -5");
        assert_eq!(s.last_tap, (empty as i8, 3));
    }

    #[test]
    fn expiry_counts_escape() {
        let (mut s, cell) = with_first_mole(seed_first_spawn_normal());
        s.streak = 3;
        let expires = expires_at(&s, cell);
        s.advance(expires); // time 0 -> expires_at, no tap
        assert_eq!(s.escapes, 1);
        assert_eq!(s.streak, 0, "escape resets the streak");
        assert_eq!(s.snapshot().cells[cell as usize], 0, "expired cell empties");
        assert_eq!(s.hits, 0);
    }

    #[test]
    fn tap_at_expiry_timestamp_still_hits() {
        let (mut s, cell) = with_first_mole(seed_first_spawn_normal());
        let expires = expires_at(&s, cell);
        // Stamp the tap exactly at expires_at: input is applied before
        // expiry processing at equal timestamps, so it hits.
        s.input(WhackInput::TapCell { cell, micros: expires });
        s.advance(expires);
        assert_eq!(s.hits, 1, "tap at expires_at hits, does not escape");
        assert_eq!(s.escapes, 0);
        assert_eq!(s.last_tap, (cell as i8, 1));
    }

    #[test]
    fn win_at_target_hits() {
        let mut s = WhackAMole::new(1);
        s.target_hits = 1;
        s.next_spawn_at = u64::MAX / 2; // keep the cadence out of this test
        s.cells[4] = CellState::Mole { kind: 0, expires_at: 1_000_000 };
        s.input(WhackInput::TapCell { cell: 4, micros: 0 });
        s.advance(0);
        assert!(s.won(), "reaching target_hits wins at once");
        assert!(s.game_over());
        // Terminal freeze: further input/advance changes nothing.
        let frozen = s.snapshot();
        s.input(WhackInput::TapCell { cell: 0, micros: 0 });
        s.advance(1_000_000);
        assert_eq!(s.snapshot(), frozen);
    }

    #[test]
    fn lose_at_time_when_idle() {
        let mut s = WhackAMole::new(1);
        s.advance(s.ends_at);
        assert!(s.game_over());
        assert!(!s.won(), "clock expiry without target hits loses");
        assert_eq!(s.snapshot().time_left_ms, 0);
        assert_eq!(s.time_micros(), s.ends_at);
    }

    #[test]
    fn concurrent_cap_respected() {
        let mut s = WhackAMole::with_difficulty(7, Difficulty::Hard);
        let mut elapsed = 0u64;
        while elapsed < s.ends_at {
            s.advance(50_000);
            elapsed += 50_000;
            let up = s.snapshot().cells.iter().filter(|&&v| v != 0).count();
            assert!(up <= 4, "never more than 4 moles up on Hard (saw {up} at {elapsed}µs)");
        }
        assert!(s.game_over() && !s.won());
    }

    #[test]
    fn selected_cell_moves_clamped_and_press_taps_selected() {
        let (mut s, _mole) = with_first_mole(seed_first_spawn_normal());
        // Cursor starts at 4 (centre); moves clamp at the edges, no wrap.
        for (dir, expect) in [
            (WhackDir::Left, 3u8),
            (WhackDir::Left, 3), // col 0: clamped
            (WhackDir::Up, 0),
            (WhackDir::Up, 0), // row 0: clamped
            (WhackDir::Right, 1),
            (WhackDir::Down, 4),
            (WhackDir::Down, 7),
            (WhackDir::Down, 7), // row 2: clamped
        ] {
            s.input(WhackInput::MoveSelected { dir, micros: s.time_micros() });
            s.advance(0);
            assert_eq!(s.selected_cell, expect, "after {dir:?}");
        }
        // Press = tap at the selected cell: aim the cursor at a known hole.
        let empty = s.snapshot().cells.iter().position(|&v| v == 0).expect("a hole is empty") as u8;
        s.selected_cell = empty;
        s.input(WhackInput::TapSelected { micros: s.time_micros() });
        s.advance(0);
        assert_eq!(s.empty_taps, 1);
        assert_eq!(s.last_tap, (empty as i8, 3));
    }

    #[test]
    fn chunking_independence() {
        let queued = [
            WhackInput::TapCell { cell: 0, micros: 100_000 },
            WhackInput::MoveSelected { dir: WhackDir::Right, micros: 200_000 },
            WhackInput::TapSelected { micros: 300_000 },
            WhackInput::TapCell { cell: 8, micros: 5_000_000 },
            WhackInput::TapCell { cell: 4, micros: 5_500_000 },
        ];
        let total = 10_000_000u64;

        let mut one_shot = WhackAMole::new(99);
        for &ev in &queued {
            one_shot.input(ev);
        }
        one_shot.advance(total);

        let mut sliced = WhackAMole::new(99);
        for &ev in &queued {
            sliced.input(ev);
        }
        let mut elapsed = 0u64;
        while elapsed < total {
            let step = 16_000u64.min(total - elapsed);
            sliced.advance(step);
            elapsed += step;
        }

        assert_eq!(one_shot.snapshot(), sliced.snapshot(), "chunking must not change the outcome");
    }
}
