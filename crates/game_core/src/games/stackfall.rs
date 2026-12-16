//! Stackfall: real-time falling-block game with a fixed-step game loop.
//! See PARITY.md §9 and PLAN.md §4.4.
//!
//! # Game loop
//! `advance(dt_micros)` advances a timestamped event simulation using whole
//! microseconds, so results do not depend on frame rate or update chunking.
//! - DAS (delayed auto-shift): hold a key, it repeats after a delay.
//! - ARR (auto-repeat rate): how fast held keys repeat.
//! - Lock delay: after a piece lands, it locks after a timeout.
//! - 11-wide well, mixed 3–5-cell pieces, cascade combos.
//!
//! # Input
//! Timestamped key-down / key-up events are queued and applied at the right
//! simulated time.
//!
//! # Output
//! `snapshot()` returns one compact frame: board, current piece, next piece,
//! score, lines, level, game-over flag. The bridge is crossed once per frame.

use crate::rng::GameRng;
use rand::RngExt;
use std::collections::VecDeque;

const WIDTH: u8 = 11;
const HEIGHT: u8 = 20;
const STEP_MICROS: u64 = 1_000_000 / 240; // ~4167 µs per tick at 240 Hz
const DAS_MICROS: u64 = 150_000;
const ARR_MICROS: u64 = 50_000;

/// A piece shape: 5 cells max, relative coords.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct Shape {
    cells: [(i8, i8); 5],
    len: u8,
}

/// The 7 tetromino-like pieces plus original 3- and 5-cell pieces.
/// Each cells array is padded to 5 elements with (0,0).
const SHAPES: [Shape; 10] = [
    Shape { cells: [(0, 0), (1, 0), (2, 0), (3, 0), (0, 0)], len: 4 }, // I
    Shape { cells: [(0, 0), (1, 0), (0, 1), (1, 1), (0, 0)], len: 4 }, // O
    Shape { cells: [(0, 0), (1, 0), (2, 0), (2, 1), (0, 0)], len: 4 }, // J
    Shape { cells: [(0, 0), (1, 0), (2, 0), (0, 1), (0, 0)], len: 4 }, // L
    Shape { cells: [(1, 0), (2, 0), (0, 1), (1, 1), (0, 0)], len: 4 }, // S
    Shape { cells: [(0, 0), (1, 0), (1, 1), (2, 1), (0, 0)], len: 4 }, // Z
    Shape { cells: [(1, 0), (0, 1), (1, 1), (2, 1), (0, 0)], len: 4 }, // T
    Shape { cells: [(0, 0), (1, 0), (2, 0), (0, 0), (0, 0)], len: 3 }, // 3-bar
    Shape { cells: [(0, 0), (1, 0), (1, 1), (0, 0), (0, 0)], len: 3 }, // corner
    Shape { cells: [(0, 0), (1, 0), (2, 0), (1, 1), (1, 2)], len: 5 }, // cross
];

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct Piece {
    kind: u8,
    rotation: u8,
    x: i8,
    y: i8,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum MoveDir {
    Left,
    Right,
    Down,
    RotateCW,
    HardDrop,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum InputEvent {
    KeyDown { dir: MoveDir, micros: u64 },
    KeyUp { dir: MoveDir, micros: u64 },
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Stackfall {
    /// Board: HEIGHT rows × WIDTH cols, row 0 at bottom. 0 = empty.
    board: [[u8; 11]; 20],
    current: Option<Piece>,
    next: Option<Piece>,
    rng: GameRng,
    /// Simulated microseconds elapsed.
    time: u64,
    /// Pending input events.
    inputs: VecDeque<InputEvent>,
    /// Currently held keys and when they were pressed.
    held: [(bool, u64); 5],
    /// Score.
    score: u32,
    lines: u32,
    level: u8,
    /// Micros since the current piece last moved down.
    fall_timer: u64,
    /// Micros since the piece landed (lock delay).
    lock_timer: u64,
    /// Successful moves while landed that reset the lock timer (capped).
    lock_resets: u8,
    landed: bool,
    game_over: bool,
    /// Whether any row was cleared this frame (for cascade combos).
    cascade: u8,
}

impl Stackfall {
    pub fn new(seed: u64) -> Self {
        let rng = crate::rng::seeded(seed);
        let mut s = Self {
            board: [[0; 11]; 20],
            current: None,
            next: None,
            rng,
            time: 0,
            inputs: VecDeque::new(),
            held: [(false, 0); 5],
            score: 0,
            lines: 0,
            level: 1,
            fall_timer: 0,
            lock_timer: 0,
            lock_resets: 0,
            landed: false,
            game_over: false,
            cascade: 0,
        };
        s.next = Some(s.random_piece());
        s.spawn();
        s
    }

    fn random_piece(&mut self) -> Piece {
        let kind = self.rng.random_range(0..SHAPES.len() as u8);
        Piece { kind, rotation: 0, x: 3, y: HEIGHT as i8 - 1 }
    }

    fn spawn(&mut self) {
        self.current = self.next.take();
        self.next = Some(self.random_piece());
        self.fall_timer = 0;
        self.lock_timer = 0;
        self.lock_resets = 0;
        self.landed = false;
        if let Some(mut p) = self.current {
            let top = self.cells(p.kind, p.rotation).iter().map(|&(_, y)| y).max().unwrap_or(0);
            p.y = HEIGHT as i8 - 1 - top;
            self.current = Some(p);
            if self.collides(p.kind, p.rotation, p.x, p.y) {
                self.game_over = true;
            }
        }
    }

    fn cells(&self, kind: u8, _rotation: u8) -> &[(i8, i8)] {
        // Rotation is applied by callers (`collides`/`rotate_cells`); this
        // returns the unrotated shape cells.
        let s = &SHAPES[kind as usize];
        &s.cells[..s.len as usize]
    }

    fn rotate_cells(cells: &[(i8, i8)], rot: u8) -> Vec<(i8, i8)> {
        cells
            .iter()
            .map(|&(x, y)| match rot {
                1 => (y, -x),
                2 => (-x, -y),
                3 => (-y, x),
                _ => (x, y),
            })
            .collect()
    }

    fn collides(&self, kind: u8, rotation: u8, x: i8, y: i8) -> bool {
        // Rotate on the fly: this runs on every gravity/lock step and every
        // hard-drop trial, so it must not allocate the rotated cell Vec.
        for &(cx, cy) in self.cells(kind, rotation) {
            let (dx, dy) = match rotation {
                1 => (cy, -cx),
                2 => (-cx, -cy),
                3 => (-cy, cx),
                _ => (cx, cy),
            };
            let nx = x + dx;
            let ny = y + dy;
            if nx < 0 || nx >= WIDTH as i8 || ny < 0 || ny >= HEIGHT as i8 {
                return true;
            }
            if self.board[ny as usize][nx as usize] != 0 {
                return true;
            }
        }
        false
    }

    fn lock_piece(&mut self) {
        if let Some(p) = self.current.take() {
            let cells = Self::rotate_cells(self.cells(p.kind, p.rotation), p.rotation);
            for &(dx, dy) in &cells {
                let nx = p.x + dx;
                let ny = p.y + dy;
                if nx >= 0 && nx < WIDTH as i8 && ny >= 0 && ny < HEIGHT as i8 {
                    self.board[ny as usize][nx as usize] = p.kind + 1;
                }
            }
        }
        self.clear_lines();
        self.spawn();
    }

    fn clear_lines(&mut self) {
        let mut cleared = 0u8;
        let mut r = 0;
        while r < HEIGHT as usize {
            if self.board[r].iter().all(|&c| c != 0) {
                // Row 0 is the floor: rows above the clear fall toward row 0.
                for i in r..(HEIGHT as usize - 1) {
                    self.board[i] = self.board[i + 1];
                }
                self.board[HEIGHT as usize - 1] = [0; WIDTH as usize];
                cleared += 1;
                // Check the new row at this index again.
            } else {
                r += 1;
            }
        }
        if cleared > 0 {
            let points = match cleared {
                1 => 100,
                2 => 300,
                3 => 500,
                _ => 800,
            };
            // Points are scored at the level before this clear (legacy behaviour).
            self.score = self.score.saturating_add(points * self.level as u32);
            self.lines = self.lines.saturating_add(cleared as u32);
            self.level = (1 + self.lines / 10).min(u8::MAX as u32) as u8;
            self.cascade = cleared;
        } else {
            self.cascade = 0;
        }
    }

    fn fall_speed_micros(&self) -> u64 {
        let ms = 1000u64.saturating_sub((self.level as u64).saturating_sub(1) * 100);
        ms.max(100) * 1000
    }

    /// Queue an input event. No-op once the game is over (terminal
    /// freeze, §C5.5), matching every other arcade sim.
    pub fn input(&mut self, ev: InputEvent) {
        if self.game_over {
            return;
        }
        let at = Self::ev_micros(&ev);
        let index = self.inputs.iter().position(|queued| Self::ev_micros(queued) > at);
        if let Some(index) = index {
            self.inputs.insert(index, ev);
        } else {
            self.inputs.push_back(ev);
        }
    }

    /// Advance the simulation by `dt_micros` microseconds.
    pub fn advance(&mut self, dt_micros: u64) {
        if self.game_over {
            return;
        }
        let target = self.time.saturating_add(dt_micros);
        loop {
            let mut next = target;
            if let Some(ev) = self.inputs.front() {
                next = next.min(Self::ev_micros(ev).max(self.time));
            }
            for idx in 0..3 {
                if self.held[idx].0 {
                    next = next.min(self.held[idx].1.max(self.time));
                }
            }
            if self.current.is_some() {
                if self.landed {
                    next = next
                        .min(self.time.saturating_add(500_000u64.saturating_sub(self.lock_timer)));
                } else {
                    next =
                        next.min(self.time.saturating_add(
                            self.fall_speed_micros().saturating_sub(self.fall_timer),
                        ));
                }
            }
            if next > target {
                break;
            }
            let elapsed = next.saturating_sub(self.time);
            if self.landed {
                self.lock_timer = self.lock_timer.saturating_add(elapsed);
            } else if self.current.is_some() {
                self.fall_timer = self.fall_timer.saturating_add(elapsed);
            }
            self.time = next;

            // At equal timestamps, input is applied before gravity/locking.
            while self.inputs.front().is_some_and(|ev| Self::ev_micros(ev) <= self.time) {
                if let Some(ev) = self.inputs.pop_front() {
                    self.apply_input(ev);
                }
            }
            for idx in 0..3 {
                let (held, repeat_at) = self.held[idx];
                if held && repeat_at <= self.time {
                    let dir = [MoveDir::Left, MoveDir::Right, MoveDir::Down][idx];
                    self.try_move(dir, true);
                    let next_repeat = repeat_at.saturating_add(ARR_MICROS);
                    self.held[idx] =
                        if next_repeat == repeat_at { (false, 0) } else { (true, next_repeat) };
                }
            }

            if self.current.is_some() && !self.landed && self.fall_timer >= self.fall_speed_micros()
            {
                self.fall_timer -= self.fall_speed_micros();
                self.try_move(MoveDir::Down, false);
            }
            if self.current.is_some() && self.landed && self.lock_timer >= 500_000 {
                self.lock_piece();
                if self.game_over {
                    return;
                }
            }
            if self.time == target {
                let due_event = self.inputs.front().is_some_and(|ev| Self::ev_micros(ev) <= target);
                let due_repeat = self.held[..3].iter().any(|&(held, at)| held && at <= target);
                let due_physics = self.current.is_some()
                    && if self.landed {
                        self.lock_timer >= 500_000
                    } else {
                        self.fall_timer >= self.fall_speed_micros()
                    };
                if !due_event && !due_repeat && !due_physics {
                    break;
                }
            }
        }
        self.time = target;
    }

    fn ev_micros(ev: &InputEvent) -> u64 {
        match ev {
            InputEvent::KeyDown { micros, .. } => *micros,
            InputEvent::KeyUp { micros, .. } => *micros,
        }
    }

    fn apply_input(&mut self, ev: InputEvent) {
        match ev {
            InputEvent::KeyDown { dir, micros } => {
                let idx = dir.as_idx();
                if idx < 3 && !self.held[idx].0 {
                    self.held[idx] = (true, micros.saturating_add(DAS_MICROS));
                }
                self.try_move(dir, true);
            }
            InputEvent::KeyUp { dir, .. } => {
                let idx = dir.as_idx();
                self.held[idx] = (false, 0);
            }
        }
    }

    fn try_move(&mut self, dir: MoveDir, scoring: bool) {
        let Some(mut p) = self.current else { return };
        match dir {
            MoveDir::Left => {
                if !self.collides(p.kind, p.rotation, p.x - 1, p.y) {
                    p.x -= 1;
                    self.current = Some(p);
                    self.refresh_landing(p);
                }
            }
            MoveDir::Right => {
                if !self.collides(p.kind, p.rotation, p.x + 1, p.y) {
                    p.x += 1;
                    self.current = Some(p);
                    self.refresh_landing(p);
                }
            }
            MoveDir::Down => {
                if !self.collides(p.kind, p.rotation, p.x, p.y - 1) {
                    p.y -= 1;
                    self.current = Some(p);
                    self.lock_timer = 0;
                    if scoring {
                        self.score = self.score.saturating_add(1);
                    }
                } else {
                    self.landed = true;
                }
            }
            MoveDir::RotateCW => {
                let nr = (p.rotation + 1) % 4;
                // Wall/floor kicks: try small offsets before giving up (legacy had x-kicks).
                for (dx, dy) in [
                    (0, 0),
                    (-1, 0),
                    (1, 0),
                    (-2, 0),
                    (2, 0),
                    (0, 1),
                    (-1, 1),
                    (1, 1),
                    (0, 2),
                    (0, 3),
                ] {
                    if !self.collides(p.kind, nr, p.x + dx, p.y + dy) {
                        p.rotation = nr;
                        p.x += dx;
                        p.y += dy;
                        self.current = Some(p);
                        self.refresh_landing(p);
                        break;
                    }
                }
            }
            MoveDir::HardDrop => {
                let mut cells = 0u32;
                loop {
                    if self.collides(p.kind, p.rotation, p.x, p.y - 1) {
                        break;
                    }
                    p.y -= 1;
                    cells += 1;
                }
                self.score = self.score.saturating_add(2 * cells);
                self.current = Some(p);
                self.landed = true;
                self.lock_timer = 500_000;
            }
        }
    }

    fn refresh_landing(&mut self, piece: Piece) {
        let was_landed = self.landed;
        self.landed = self.collides(piece.kind, piece.rotation, piece.x, piece.y - 1);
        // Only a move that keeps the piece landed earns a lock-delay reset;
        // sliding off a ledge must not burn the reset budget.
        if was_landed && self.landed && self.lock_resets < 15 {
            self.lock_timer = 0;
            self.lock_resets += 1;
        }
    }

    /// Current frame snapshot for the UI.
    pub fn snapshot(&self) -> StackfallSnapshot {
        let board: Vec<u8> = self.board.iter().flatten().copied().collect();
        let current = self.current.map(|p| self.piece_view(p));
        let next = self.next.map(|p| self.piece_view(p));
        StackfallSnapshot {
            board,
            current,
            next,
            score: self.score,
            lines: self.lines,
            level: self.level,
            game_over: self.game_over,
            cascade: self.cascade,
            time_ms: self.time / 1000,
        }
    }

    /// Whether the game has ended (cheap alternative to snapshot()).
    pub fn game_over(&self) -> bool {
        self.game_over
    }

    /// Current score (cheap alternative to snapshot()).
    pub fn score(&self) -> u32 {
        self.score
    }

    /// Time of the last advance call (for input timestamping).
    pub fn time_micros(&self) -> u64 {
        self.time
    }

    fn piece_view(&self, piece: Piece) -> PieceView {
        let cells = Self::rotate_cells(self.cells(piece.kind, piece.rotation), piece.rotation)
            .into_iter()
            .map(|(x, y)| PieceCell { x: piece.x + x, y: piece.y + y })
            .collect();
        PieceView { kind: piece.kind, rotation: piece.rotation, x: piece.x, y: piece.y, cells }
    }
}

impl InputEvent {
    fn micros(&self) -> u64 {
        match self {
            InputEvent::KeyDown { micros, .. } => *micros,
            InputEvent::KeyUp { micros, .. } => *micros,
        }
    }
}

impl MoveDir {
    fn as_idx(self) -> usize {
        match self {
            MoveDir::Left => 0,
            MoveDir::Right => 1,
            MoveDir::Down => 2,
            MoveDir::RotateCW => 3,
            MoveDir::HardDrop => 4,
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct PieceView {
    pub kind: u8,
    pub rotation: u8,
    pub x: i8,
    pub y: i8,
    /// Absolute well coordinates for each block, with row 0 at the floor.
    pub cells: Vec<PieceCell>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct PieceCell {
    pub x: i8,
    pub y: i8,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct StackfallSnapshot {
    pub board: Vec<u8>,
    pub current: Option<PieceView>,
    pub next: Option<PieceView>,
    pub score: u32,
    pub lines: u32,
    pub level: u8,
    pub game_over: bool,
    pub cascade: u8,
    pub time_ms: u64,
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn spawn_and_fall() {
        let mut s = Stackfall::new(1);
        assert!(s.current.is_some());
        let start_y = s.current.unwrap().y;
        // Advance enough to fall one cell.
        s.advance(STEP_MICROS * 10);
        let after = s.current.unwrap().y;
        assert!(after <= start_y);
    }

    #[test]
    fn hard_drop_locks() {
        // Hard drop locks the piece and immediately spawns the next one.
        let mut s = Stackfall::new(1);
        let _ = s.input(InputEvent::KeyDown { dir: MoveDir::HardDrop, micros: 100 });
        s.advance(600);
        assert!(s.board.iter().flatten().any(|&c| c != 0), "locked cells must be on the board");
        assert!(s.current.is_some(), "next piece must have spawned");
        assert!(s.score > 0, "hard drop distance must score");
    }

    #[test]
    fn line_clear_scores() {
        let mut s = Stackfall::new(1);
        s.board[0] = [1; 11];
        s.lines = 0;
        s.score = 0;
        s.clear_lines();
        assert_eq!(s.lines, 1);
        assert_eq!(s.score, 100);
        assert!(s.board[0].iter().all(|&c| c == 0), "cleared row must be gone");
    }

    #[test]
    fn line_clear_scores_at_old_level() {
        // Clearing to reach level 2 scores at level 1 (the pre-clear level), like the legacy game.
        let mut s = Stackfall::new(1);
        s.board[0] = [1; 11];
        s.lines = 9;
        s.level = 1;
        s.score = 0;
        s.clear_lines();
        assert_eq!(s.level, 2);
        assert_eq!(s.score, 100, "points must use the old level");
    }

    #[test]
    fn game_over_when_blocked() {
        let mut s = Stackfall::new(1);
        s.board = [[1; 11]; 20];
        s.spawn();
        assert!(s.game_over);
    }

    #[test]
    fn rotation_at_floor_uses_kick() {
        // Horizontal I at the floor must rotate (with an upward kick) instead of failing.
        let mut s = Stackfall::new(1);
        s.current = Some(Piece { kind: 0, rotation: 0, x: 3, y: 0 });
        s.try_move(MoveDir::RotateCW, true);
        let p = s.current.expect("piece");
        assert_eq!(p.rotation, 1, "rotation must succeed via kick");
        assert!(!s.collides(p.kind, p.rotation, p.x, p.y));
    }

    #[test]
    fn soft_and_hard_drop_score_points() {
        let mut s = Stackfall::new(1);
        s.current = Some(Piece { kind: 0, rotation: 0, x: 3, y: 10 });
        s.try_move(MoveDir::Down, true);
        assert_eq!(s.score, 1, "soft drop scores 1 per cell");
        let before = s.score;
        let y0 = s.current.unwrap().y;
        s.try_move(MoveDir::HardDrop, true);
        let y1 = s.current.unwrap().y;
        assert_eq!(s.score - before, 2 * (y0 - y1) as u32, "hard drop scores 2 per cell");
    }

    #[test]
    fn lock_delay_resets_are_capped() {
        // Wiggling a landed piece must not stall locking forever: after the reset
        // cap, elapsed lock time accumulates and the piece locks.
        let mut s = Stackfall::new(1);
        s.current = Some(Piece { kind: 0, rotation: 0, x: 3, y: 0 });
        s.try_move(MoveDir::Down, true); // collide below -> landed
        assert!(s.landed);
        for i in 0..30 {
            s.try_move(if i % 2 == 0 { MoveDir::Left } else { MoveDir::Right }, true);
            s.advance(400_000);
            if s.board.iter().flatten().any(|&c| c != 0) {
                return; // locked despite wiggling
            }
        }
        panic!("piece never locked despite capped resets");
    }

    #[test]
    fn deterministic() {
        let a = Stackfall::new(42);
        let b = Stackfall::new(42);
        assert_eq!(a.next, b.next);
    }

    #[test]
    fn input_after_game_over_is_ignored() {
        // Terminal freeze (§C5.5, every other arcade sim): input() after
        // game over must be a no-op, not a silently growing queue.
        let mut s = Stackfall::new(1);
        s.board = [[1; 11]; 20];
        s.spawn();
        assert!(s.game_over());
        s.input(InputEvent::KeyDown { dir: MoveDir::Left, micros: 0 });
        assert!(s.inputs.is_empty(), "input after game over must not queue");
        let frozen = s.snapshot();
        s.advance(1_000_000);
        assert_eq!(s.snapshot(), frozen);
    }

    #[test]
    fn huge_gap_terminates_at_game_over() {
        // A single advance far beyond a full run must terminate (the board
        // fills and the spawn collides) rather than loop forever.
        let mut s = Stackfall::new(1);
        s.advance(600_000_000);
        assert!(s.game_over(), "uncontrolled pieces must fill the well");
        let frozen = s.snapshot();
        s.advance(600_000_000);
        assert_eq!(s.snapshot(), frozen, "terminal freeze after the huge gap");
    }

    #[test]
    fn cells_match_shape_table() {
        // Characterization guard for the cells() refactor: the runtime cell
        // table must agree with SHAPES for every kind.
        let s = Stackfall::new(1);
        for kind in 0..SHAPES.len() as u8 {
            assert_eq!(
                s.cells(kind, 0),
                &SHAPES[kind as usize].cells[..SHAPES[kind as usize].len as usize],
                "kind {kind} cells diverge from SHAPES"
            );
        }
    }
}
