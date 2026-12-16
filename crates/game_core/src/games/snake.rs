//! Snake: real-time grid snake with a deadline-stepped simulation.
//! See `tasks/wave5-arcade-specs.md` §4.
//!
//! The core never reads a clock: time advances only via `advance(dt_micros)`
//! and the timestamps carried by [`SnakeInput`] events, so results do not
//! depend on frame chunking. Food is drawn from `GameRng` (stored in-state,
//! §C5.4 — arcade sims are never replayed, unlike Pig's SplitMix state).

use crate::rng::GameRng;
use crate::session::Difficulty;
use rand::RngExt;
use std::collections::VecDeque;

/// Heading. Board coordinates are `(x, y)` with `y` growing downward, so
/// `Up = (0, -1)`.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub enum Dir {
    Up,
    Down,
    Left,
    Right,
}

/// Alias matching the FFI-side naming (`ArcadeDir` maps onto this).
pub type SnakeDir = Dir;

impl Dir {
    fn delta(self) -> (i16, i16) {
        match self {
            Dir::Up => (0, -1),
            Dir::Down => (0, 1),
            Dir::Left => (-1, 0),
            Dir::Right => (1, 0),
        }
    }

    fn opposite(self) -> Dir {
        match self {
            Dir::Up => Dir::Down,
            Dir::Down => Dir::Up,
            Dir::Left => Dir::Right,
            Dir::Right => Dir::Left,
        }
    }
}

/// Timestamped input events. Turns are edge events (no held-key state);
/// the pending queue absorbs fast play.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum SnakeInput {
    Turn { dir: Dir, micros: u64 },
}

impl SnakeInput {
    fn micros(&self) -> u64 {
        match self {
            SnakeInput::Turn { micros, .. } => *micros,
        }
    }
}

/// Per-difficulty parameters (§4): portrait board size, start step interval,
/// and the interval floor reached as food is eaten (-3 ms per food).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct Params {
    width: u8,
    height: u8,
    start_interval_ms: u32,
    floor_ms: u32,
}

fn params_for(difficulty: Difficulty) -> Params {
    match difficulty {
        Difficulty::Easy => Params { width: 15, height: 22, start_interval_ms: 240, floor_ms: 150 },
        Difficulty::Medium => {
            Params { width: 17, height: 25, start_interval_ms: 200, floor_ms: 125 }
        }
        Difficulty::Hard => Params { width: 19, height: 28, start_interval_ms: 160, floor_ms: 100 },
    }
}

/// Snake simulation state. `body` is head-first.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Snake {
    body: VecDeque<(u8, u8)>,
    dir: Dir,
    /// Queued turns awaiting a step (max 2).
    pending: VecDeque<Dir>,
    food: (u8, u8),
    width: u8,
    height: u8,
    /// Simulated micros at which the next step fires.
    next_step_at: u64,
    step_interval_ms: u32,
    min_interval_ms: u32,
    score: u32,
    rng: GameRng,
    /// Simulated microseconds elapsed.
    time: u64,
    inputs: VecDeque<SnakeInput>,
    game_over: bool,
    won: bool,
}

impl Snake {
    /// Medium difficulty (test/default constructor, §C4).
    pub fn new(seed: u64) -> Self {
        Self::with_difficulty(seed, Difficulty::Medium)
    }

    /// Production constructor: board size and speed from `difficulty`.
    pub fn with_difficulty(seed: u64, difficulty: Difficulty) -> Self {
        let params = params_for(difficulty);
        // Spawn at the left third, heading Right with the body trailing
        // left: >= ~40% of the width of runway ahead before the far wall
        // (device QA: a centre spawn died unattended in ~1 s, often before
        // the first steer). `max(2)` keeps the trailing body on-board.
        let cx = (params.width / 3).max(2);
        let cy = params.height / 2;
        let mut snake = Self {
            body: VecDeque::from([(cx, cy), (cx - 1, cy), (cx - 2, cy)]),
            dir: Dir::Right,
            pending: VecDeque::new(),
            food: (0, 0),
            width: params.width,
            height: params.height,
            next_step_at: params.start_interval_ms as u64 * 1_000,
            step_interval_ms: params.start_interval_ms,
            min_interval_ms: params.floor_ms,
            score: 0,
            rng: crate::rng::seeded(seed),
            time: 0,
            inputs: VecDeque::new(),
            game_over: false,
            won: false,
        };
        snake.spawn_food();
        snake
    }

    /// Alias for [`Self::with_difficulty`].
    pub fn new_with_difficulty(seed: u64, difficulty: Difficulty) -> Self {
        Self::with_difficulty(seed, difficulty)
    }

    /// Queue a timestamped input event (sorted insert, Stackfall style).
    /// No-op once the game is over (terminal freeze, §C5.5).
    pub fn input(&mut self, ev: SnakeInput) {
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

    /// Advance the simulation by `dt_micros` microseconds (deadline-driven,
    /// §C5.2): repeatedly jump to the earliest of {next input timestamp,
    /// next step deadline, target}; inputs apply before a step at the same
    /// timestamp. Chunking-independent: `advance` in slices ends in the
    /// identical state as one long `advance` with the same inputs.
    pub fn advance(&mut self, dt_micros: u64) {
        if self.game_over {
            return;
        }
        let target = self.time.saturating_add(dt_micros);
        loop {
            let mut next = target;
            if let Some(ev) = self.inputs.front() {
                next = next.min(ev.micros().max(self.time));
            }
            if !self.game_over {
                next = next.min(self.next_step_at.max(self.time));
            }
            if next > target {
                break;
            }
            self.time = next;

            // At equal timestamps, input is applied before the step.
            while self.inputs.front().is_some_and(|ev| ev.micros() <= self.time) {
                if let Some(ev) = self.inputs.pop_front() {
                    self.apply_input(ev);
                }
            }

            while !self.game_over && self.next_step_at <= self.time {
                self.step();
                if self.game_over {
                    // Terminal freeze: time stops at the fatal/winning step.
                    return;
                }
            }

            if self.time == target {
                let due_input = self.inputs.front().is_some_and(|ev| ev.micros() <= target);
                let due_step = !self.game_over && self.next_step_at <= target;
                if !due_input && !due_step {
                    break;
                }
            }
        }
        self.time = target;
    }

    fn apply_input(&mut self, ev: SnakeInput) {
        match ev {
            SnakeInput::Turn { dir, .. } => self.queue_turn(dir),
        }
    }

    /// Validate a turn against the last queued direction (or the current
    /// heading when the queue is empty): reject the same direction and the
    /// exact reversal; drop turns beyond the 2-deep queue.
    fn queue_turn(&mut self, dir: Dir) {
        let last = self.pending.back().copied().unwrap_or(self.dir);
        if dir == last || dir == last.opposite() {
            return;
        }
        if self.pending.len() < 2 {
            self.pending.push_back(dir);
        }
    }

    /// One grid step at `next_step_at`.
    fn step(&mut self) {
        if let Some(dir) = self.pending.pop_front() {
            self.dir = dir;
        }
        let head = self.body.front().copied().unwrap_or((0, 0));
        let (dx, dy) = self.dir.delta();
        let nx = head.0 as i16 + dx;
        let ny = head.1 as i16 + dy;
        if nx < 0 || ny < 0 || nx >= self.width as i16 || ny >= self.height as i16 {
            self.game_over = true;
            self.won = false;
            return;
        }
        let new_head = (nx as u8, ny as u8);
        let eating = new_head == self.food;
        // Self-collision, excluding the tail cell when not eating: the
        // tail vacates on this very step.
        let checked = if eating { self.body.len() } else { self.body.len().saturating_sub(1) };
        if self.body.iter().take(checked).any(|&cell| cell == new_head) {
            self.game_over = true;
            self.won = false;
            return;
        }

        self.body.push_front(new_head);
        if eating {
            self.score = self.score.saturating_add(10);
            self.step_interval_ms =
                self.step_interval_ms.saturating_sub(3).max(self.min_interval_ms);
            if self.body.len() == self.width as usize * self.height as usize {
                // Board filled: won. No food spawn (no empty cell exists;
                // `food` keeps its last cell, now the head).
                self.won = true;
                self.game_over = true;
                return;
            }
            self.spawn_food();
        } else {
            self.body.pop_back();
        }
        self.next_step_at = self.next_step_at.saturating_add(self.step_interval_ms as u64 * 1_000);
    }

    /// Pick food uniformly from the empty cells (row-major), rejection-free.
    fn spawn_food(&mut self) {
        let mut empty: Vec<(u8, u8)> = Vec::new();
        for y in 0..self.height {
            for x in 0..self.width {
                if !self.body.contains(&(x, y)) {
                    empty.push((x, y));
                }
            }
        }
        if empty.is_empty() {
            return;
        }
        let index = self.rng.random_range(0..empty.len());
        self.food = empty[index];
    }

    fn pack(&self, cell: (u8, u8)) -> u16 {
        cell.1 as u16 * self.width as u16 + cell.0 as u16
    }

    /// Current frame snapshot for the UI / FFI layer.
    pub fn snapshot(&self) -> SnakeSnapshot {
        SnakeSnapshot {
            width: self.width,
            height: self.height,
            body: self.body.iter().map(|&cell| self.pack(cell)).collect(),
            food: self.pack(self.food),
            dir: self.dir,
            length: self.body.len() as u16,
            score: self.score,
            game_over: self.game_over,
            won: self.won,
            time_micros: self.time,
            time_ms: self.time / 1_000,
            step_interval_ms: self.step_interval_ms,
        }
    }

    /// Whether the game has ended (cheap alternative to snapshot()).
    pub fn game_over(&self) -> bool {
        self.game_over
    }

    /// Whether the snake filled the board (the only win state).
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

    pub fn width(&self) -> u8 {
        self.width
    }

    pub fn height(&self) -> u8 {
        self.height
    }

    pub fn dir(&self) -> Dir {
        self.dir
    }

    pub fn step_interval_ms(&self) -> u32 {
        self.step_interval_ms
    }

    pub fn head(&self) -> (u8, u8) {
        self.body.front().copied().unwrap_or((0, 0))
    }

    pub fn food_cell(&self) -> (u8, u8) {
        self.food
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct SnakeSnapshot {
    pub width: u8,
    pub height: u8,
    /// Packed cell indices `y * width + x`, head-first. `u16` because a
    /// Hard board (19x19) has indices up to 360, which overflow `u8`.
    pub body: Vec<u16>,
    /// Packed food cell `y * width + x`.
    pub food: u16,
    pub dir: Dir,
    /// `body.len()` denormalized for HUD.
    pub length: u16,
    pub score: u32,
    pub game_over: bool,
    pub won: bool,
    pub time_micros: u64,
    /// `time_micros / 1000` (StackfallSnapshot parity).
    pub time_ms: u64,
    /// Current step interval (shrinks 3 ms per food, floored per difficulty).
    pub step_interval_ms: u32,
}

#[cfg(test)]
mod tests {
    use super::*;

    fn head(snake: &Snake) -> (u8, u8) {
        *snake.body.front().expect("body is never empty")
    }

    /// A 17x17 (Medium) snake with a hand-built body, no pending inputs,
    /// food parked at (0, 0), and a 100 ms step interval.
    fn custom(body: [(u8, u8); 4], dir: Dir) -> Snake {
        let mut snake = Snake::new(9);
        snake.body = body.into_iter().collect();
        snake.dir = dir;
        snake.pending.clear();
        snake.inputs.clear();
        snake.food = (0, 0);
        snake.step_interval_ms = 100;
        snake.next_step_at = 100_000;
        snake.time = 0;
        snake.game_over = false;
        snake.won = false;
        snake
    }

    #[test]
    fn difficulty_table() {
        let easy = Snake::with_difficulty(1, Difficulty::Easy);
        assert_eq!(
            (easy.width, easy.height, easy.step_interval_ms, easy.min_interval_ms),
            (15, 22, 240, 150)
        );
        assert_eq!(head(&easy), (5, 11));

        let medium = Snake::new(1); // Medium by default.
        assert_eq!(
            (medium.width, medium.height, medium.step_interval_ms, medium.min_interval_ms),
            (17, 25, 200, 125)
        );
        assert_eq!(head(&medium), (5, 12));

        let hard = Snake::with_difficulty(1, Difficulty::Hard);
        assert_eq!(
            (hard.width, hard.height, hard.step_interval_ms, hard.min_interval_ms),
            (19, 28, 160, 100)
        );
        assert_eq!(head(&hard), (6, 14));

        // Start: length 3 at the left third heading Right (runway ahead),
        // no pending, food off-body.
        assert_eq!(medium.body.len(), 3);
        assert_eq!(medium.body.iter().copied().collect::<Vec<_>>(), vec![(5, 12), (4, 12), (3, 12)]);
        assert_eq!(medium.dir, Dir::Right);
        assert!(medium.pending.is_empty());
        assert!(!medium.body.contains(&medium.food));
    }

    #[test]
    fn spawn_runway_invariants_per_board_size() {
        // (difficulty, expected head) — spawn is width/3, height/2.
        let cases = [
            (Difficulty::Easy, (5u8, 11u8)),
            (Difficulty::Medium, (5u8, 12u8)),
            (Difficulty::Hard, (6u8, 14u8)),
        ];
        for (difficulty, expected_head) in cases {
            let snake = Snake::with_difficulty(1, difficulty);
            let (hx, hy) = head(&snake);
            assert_eq!((hx, hy), expected_head, "{difficulty:?} spawn head");
            // Heading Right at the left third: a >=40%-of-width runway ahead
            // and the head in the left 60% of the board.
            assert_eq!(snake.dir, Dir::Right, "{difficulty:?} spawn direction");
            assert!(
                (hx as u16) * 5 <= (snake.width as u16) * 3,
                "{difficulty:?}: head x {hx} must be <= 60% of width {}",
                snake.width
            );
            let runway = snake.width - 1 - hx;
            assert!(
                (runway as u16) * 5 >= (snake.width as u16) * 2,
                "{difficulty:?}: runway {runway} must be >= 40% of width {}",
                snake.width
            );
            // Length-3 body contiguous, trailing left from the head on the
            // centre row, entirely on-board with no duplicate cells.
            let body: Vec<(u8, u8)> = snake.body.iter().copied().collect();
            assert_eq!(
                body,
                vec![(hx, hy), (hx - 1, hy), (hx - 2, hy)],
                "{difficulty:?} spawn body trails left from the head"
            );
            assert_eq!(hy, snake.height / 2, "{difficulty:?} spawn row");
            for &(x, y) in &body {
                assert!(x < snake.width && y < snake.height, "{difficulty:?}: ({x}, {y}) on-board");
            }
            let mut deduped = body.clone();
            deduped.sort_unstable();
            deduped.dedup();
            assert_eq!(deduped.len(), body.len(), "{difficulty:?}: no overlapping body cells");
            // Food spawns off-body (spawn_food excludes body cells).
            assert!(!snake.body.contains(&snake.food), "{difficulty:?}: food off-body");
            assert!(snake.pending.is_empty(), "{difficulty:?}: no pending turns at spawn");
        }
    }

    #[test]
    fn moves_straight_and_step_cadence() {
        let mut snake = Snake::new(1);
        snake.food = (0, 0); // keep the path clear of eats
        snake.advance(199_999);
        assert_eq!(head(&snake), (5, 12), "no move 1 µs before the first deadline");
        snake.advance(1);
        assert_eq!(head(&snake), (6, 12));
        snake.advance(400_000);
        assert_eq!(head(&snake), (8, 12), "one head cell per 200 ms interval");
        assert_eq!(snake.body.len(), 3);
    }

    #[test]
    fn turn_queue_rejects_reversal() {
        let mut snake = Snake::new(1);
        snake.food = (0, 0);
        snake.input(SnakeInput::Turn { dir: Dir::Up, micros: 10_000 });
        // Down is the opposite of the last queued direction (Up): rejected.
        snake.input(SnakeInput::Turn { dir: Dir::Down, micros: 20_000 });
        snake.advance(200_000);
        assert_eq!(snake.dir, Dir::Up);
        assert_eq!(head(&snake), (5, 11));
        assert!(snake.pending.is_empty(), "the rejected Down must never queue");
    }

    #[test]
    fn turn_queue_caps_at_two() {
        let mut snake = Snake::new(1);
        snake.food = (0, 0);
        snake.input(SnakeInput::Turn { dir: Dir::Up, micros: 10_000 });
        snake.input(SnakeInput::Turn { dir: Dir::Left, micros: 20_000 });
        // Valid against Left, but the queue already holds 2: dropped.
        snake.input(SnakeInput::Turn { dir: Dir::Down, micros: 30_000 });
        snake.advance(200_000);
        assert_eq!(snake.dir, Dir::Up);
        assert_eq!(snake.pending.iter().copied().collect::<Vec<_>>(), vec![Dir::Left]);
        snake.advance(200_000);
        assert_eq!(snake.dir, Dir::Left, "the dropped Down must not apply later");
        assert_eq!(head(&snake), (4, 11));
    }

    #[test]
    fn turn_at_step_timestamp_applies_before_step() {
        let mut snake = Snake::new(1);
        snake.food = (0, 0);
        snake.input(SnakeInput::Turn { dir: Dir::Up, micros: 200_000 });
        snake.advance(200_000);
        assert_eq!(head(&snake), (5, 11), "input at the deadline beats the step");
    }

    #[test]
    fn eat_grows_and_scores() {
        let mut snake = Snake::new(42);
        snake.food = (6, 12); // directly ahead of the head
        snake.advance(200_000);
        assert_eq!(head(&snake), (6, 12));
        assert_eq!(snake.body.len(), 4, "eating keeps the tail");
        assert_eq!(snake.score, 10);
        assert_eq!(snake.step_interval_ms, 197, "per-food shrink of 3 ms");
        assert_eq!(snake.next_step_at, 200_000 + 197_000);
        assert!(!snake.body.contains(&snake.food), "new food must spawn off-body");
    }

    #[test]
    fn wall_death() {
        let mut snake = Snake::new(3);
        snake.food = (0, 0);
        snake.advance(3_000_000);
        assert!(snake.game_over());
        assert!(!snake.won());
        assert_eq!(head(&snake), (16, 12), "the fatal step does not move the head");
        assert_eq!(snake.time_micros(), 12 * 200_000, "time freezes at the fatal step");
        let frozen = snake.snapshot();
        snake.advance(1_000_000);
        snake.input(SnakeInput::Turn { dir: Dir::Up, micros: snake.time_micros() });
        assert_eq!(snake.snapshot(), frozen, "terminal freeze: advance/input are no-ops");
    }

    #[test]
    fn self_collision_excludes_vacating_tail() {
        // 2x2 loop: head (1,1) heading Down into the tail cell (1,2).
        let loop_body = [(1, 1), (2, 1), (2, 2), (1, 2)];
        let mut snake = custom(loop_body, Dir::Down);
        snake.advance(100_000);
        assert!(!snake.game_over(), "the tail vacates this step, so (1,2) is free");
        assert_eq!(
            snake.body.iter().copied().collect::<Vec<_>>(),
            vec![(1, 2), (1, 1), (2, 1), (2, 2)]
        );
    }

    #[test]
    fn self_hit_on_mid_body_dies() {
        // Same loop heading Right into (2,1): a mid-body cell, not the tail.
        let loop_body = [(1, 1), (2, 1), (2, 2), (1, 2)];
        let mut snake = custom(loop_body, Dir::Right);
        snake.advance(100_000);
        assert!(snake.game_over());
        assert!(!snake.won());
        assert_eq!(head(&snake), (1, 1), "death leaves the body untouched");
    }

    #[test]
    fn deterministic_food() {
        fn food_sequence(seed: u64) -> Vec<(u8, u8)> {
            let mut snake = Snake::new(seed);
            let mut sequence = Vec::new();
            for _ in 0..5 {
                // Place food one cell ahead so the next step always eats.
                let h = head(&snake);
                snake.food = (h.0 + 1, h.1);
                let dt = snake.next_step_at - snake.time;
                snake.advance(dt);
                assert!(!snake.body.contains(&snake.food));
                sequence.push(snake.food);
            }
            assert_eq!(snake.score, 50);
            sequence
        }
        assert_eq!(food_sequence(42), food_sequence(42), "same seed, same food");
        assert_eq!(Snake::new(42).snapshot(), Snake::new(42).snapshot());
    }

    #[test]
    fn fills_board_wins() {
        let mut snake = Snake::new(5);
        snake.width = 2;
        snake.height = 2;
        snake.min_interval_ms = 10;
        snake.step_interval_ms = 100;
        snake.body = VecDeque::from([(0, 0), (1, 0)]);
        snake.dir = Dir::Down;
        snake.pending.clear();
        snake.inputs.clear();
        snake.food = (0, 1);
        snake.next_step_at = 100_000;
        snake.time = 0;

        snake.advance(100_000); // eats (0,1); only (1,1) remains for food
        assert_eq!(snake.food, (1, 1));
        assert_eq!(snake.body.len(), 3);

        snake.input(SnakeInput::Turn { dir: Dir::Right, micros: 150_000 });
        snake.advance(97_000); // shrunk interval: step at 197_000 eats (1,1)
        assert!(snake.won(), "filling the board wins");
        assert!(snake.game_over());
        assert_eq!(snake.body.len(), 4);
        assert_eq!(snake.score, 20);
    }

    #[test]
    fn chunking_independence() {
        fn run(sliced: bool) -> SnakeSnapshot {
            let mut snake = Snake::new(77);
            snake.food = (0, 0);
            snake.input(SnakeInput::Turn { dir: Dir::Down, micros: 50_000 });
            snake.input(SnakeInput::Turn { dir: Dir::Right, micros: 300_000 });
            snake.input(SnakeInput::Turn { dir: Dir::Up, micros: 600_000 });
            if sliced {
                let mut elapsed = 0u64;
                while elapsed < 1_000_000 {
                    let dt = (1_000_000 - elapsed).min(16_000);
                    snake.advance(dt);
                    elapsed += dt;
                }
            } else {
                snake.advance(1_000_000);
            }
            snake.snapshot()
        }
        assert_eq!(run(true), run(false));
        // The shared path from (5,12): Down 1, Right 1, Up 3 at 200 ms steps.
        let snap = run(false);
        assert_eq!(
            snap.body
                .first()
                .copied()
                .map(|packed| (packed % snap.width as u16, packed / snap.width as u16)),
            Some((6, 10))
        );
    }
}
