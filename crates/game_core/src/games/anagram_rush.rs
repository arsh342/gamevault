//! Anagram Rush: unscramble as many words as you can before the countdown
//! ends the run. See `tasks/wave6-specs.md` §12.
//!
//! Deadline-driven simulation (wave-5 §C5.2):
//! `advance(dt_micros)` jumps to the earliest of {next input timestamp,
//! `ends_at`}, applies inputs before the deadline at equal timestamps, and
//! so is independent of how the caller chunks time. Integer microseconds
//! only; the core never reads a clock. The word pool is Word Scramble's
//! anagram-unique list (`word_scramble::word_pool()`, made `pub(crate)` by
//! the wave-6 integrator per spec §C6); the answer is never exposed in a
//! snapshot while the run is still going (§C8).

use crate::rng::GameRng;
use crate::session::Difficulty;
use rand::RngExt;
use std::collections::VecDeque;

/// Longest word in the pool; the answer/tile capacity.
const MAX_WORD_LEN: usize = 8;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct Params {
    duration_micros: u64,
    target_solved: u8,
    min_word_len: usize,
    max_word_len: usize,
}

/// Difficulty table (spec §12): Easy 60 s / 5 words / len 4–5,
/// Medium 45 s / 7 / len 5–6, Hard 30 s / 9 / len 6–8.
const fn params(difficulty: Difficulty) -> Params {
    match difficulty {
        Difficulty::Easy => Params {
            duration_micros: 60_000_000,
            target_solved: 5,
            min_word_len: 4,
            max_word_len: 5,
        },
        Difficulty::Medium => Params {
            duration_micros: 45_000_000,
            target_solved: 7,
            min_word_len: 5,
            max_word_len: 6,
        },
        Difficulty::Hard => Params {
            duration_micros: 30_000_000,
            target_solved: 9,
            min_word_len: 6,
            max_word_len: 8,
        },
    }
}

/// Timestamped input. `micros` is sim-relative; the session layer converts
/// absolute monotonic stamps.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum AnagramInput {
    /// Tap tile `index` (`0..word_len`): appends it to the entry, or
    /// truncates the entry backtrack-style if it is already in it
    /// (FFI `ArcadeAction::TapCell`).
    TapTile { index: u8, micros: u64 },
    /// Check the entry against the answer (FFI `ArcadeAction::Press`).
    Submit { micros: u64 },
    /// Empty the entry tray (FFI `ArcadeAction::Direction{Up}`).
    ClearEntry { micros: u64 },
    /// Give up on this word and deal the next one (FFI
    /// `ArcadeAction::Direction{Down}`).
    Skip { micros: u64 },
}

impl AnagramInput {
    fn micros(&self) -> u64 {
        match *self {
            AnagramInput::TapTile { micros, .. }
            | AnagramInput::Submit { micros }
            | AnagramInput::ClearEntry { micros }
            | AnagramInput::Skip { micros } => micros,
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct AnagramRush {
    /// Current answer, lowercase ASCII, zero-padded past `word_len`.
    answer: [u8; MAX_WORD_LEN],
    word_len: u8,
    /// Tile `i`'s letter, lowercase ASCII, zero-padded past `word_len`.
    tiles: [u8; MAX_WORD_LEN],
    /// Tile indices in tap order (≤ `word_len`).
    entry: Vec<u8>,
    solved: u8,
    target_solved: u8,
    streak: u8,
    wrong_submits: u16,
    skipped: u16,
    score: u32,
    /// Round duration of the last solve, ms (HUD flavour).
    last_solve_ms: Option<u32>,
    ends_at: u64,
    /// Simulated microseconds elapsed.
    time: u64,
    round_started_at: u64,
    params: Params,
    rng: GameRng,
    inputs: VecDeque<AnagramInput>,
    game_over: bool,
    won: bool,
}

impl AnagramRush {
    /// Medium difficulty (test/default constructor).
    pub fn new(seed: u64) -> Self {
        Self::with_difficulty(seed, Difficulty::Medium)
    }

    pub fn with_difficulty(seed: u64, difficulty: Difficulty) -> Self {
        let params = params(difficulty);
        let mut game = Self {
            answer: [0; MAX_WORD_LEN],
            word_len: 0,
            tiles: [0; MAX_WORD_LEN],
            entry: Vec::new(),
            solved: 0,
            target_solved: params.target_solved,
            streak: 0,
            wrong_submits: 0,
            skipped: 0,
            score: 0,
            last_solve_ms: None,
            ends_at: params.duration_micros,
            time: 0,
            round_started_at: 0,
            params,
            rng: crate::rng::seeded(seed),
            inputs: VecDeque::new(),
            game_over: false,
            won: false,
        };
        game.deal_next(0);
        game
    }

    /// Deal a fresh round at sim time `at`: pick an answer from the pool
    /// words in this difficulty's length range (retrying up to 10 picks to
    /// avoid repeating the previous answer) and scramble its tiles.
    fn deal_next(&mut self, at: u64) {
        let pool_all = super::word_scramble::word_pool();
        let filtered: Vec<&str> = pool_all
            .iter()
            .copied()
            .filter(|word| {
                (self.params.min_word_len..=self.params.max_word_len).contains(&word.len())
            })
            .collect();
        let pool: &[&str] = if filtered.is_empty() { pool_all } else { &filtered };

        let previous: Option<Vec<u8>> = if self.word_len > 0 {
            Some(self.answer[..self.word_len as usize].to_vec())
        } else {
            None
        };
        let mut word: &[u8] = pool[0].as_bytes();
        for _ in 0..10 {
            word = pool[self.rng.random_range(0..pool.len())].as_bytes();
            if previous.as_deref() != Some(word) {
                break;
            }
        }

        self.answer = [0; MAX_WORD_LEN];
        self.answer[..word.len()].copy_from_slice(word);
        self.word_len = word.len() as u8;
        self.tiles = self.scramble(word);
        self.entry.clear();
        self.round_started_at = at;
    }

    /// Fisher–Yates over letter indices with the sim's `GameRng`,
    /// reshuffling (at most 100 attempts, then rotating by 1, 2, …) while
    /// the result still spells the answer (WordScramble `scramble()`
    /// adapted to `GameRng`).
    fn scramble(&mut self, answer: &[u8]) -> [u8; MAX_WORD_LEN] {
        let len = answer.len();
        let mut tiles = [0u8; MAX_WORD_LEN];
        for _attempt in 0..100 {
            let mut indices = [0usize; MAX_WORD_LEN];
            for (slot, index) in indices.iter_mut().take(len).enumerate() {
                *index = slot;
            }
            for i in (1..len).rev() {
                let j = self.rng.random_range(0..=i);
                indices.swap(i, j);
            }
            for (slot, &index) in indices.iter().take(len).enumerate() {
                tiles[slot] = answer[index];
            }
            if tiles[..len] != *answer {
                return tiles;
            }
        }
        for shift in 1..len {
            for slot in 0..len {
                tiles[slot] = answer[(slot + shift) % len];
            }
            if tiles[..len] != *answer {
                return tiles;
            }
        }
        tiles
    }

    /// Queue an input event (sorted by timestamp, Stackfall style).
    /// Terminal games ignore input (§C5.5).
    pub fn input(&mut self, ev: AnagramInput) {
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

    /// Advance the simulation by `dt_micros` microseconds.
    pub fn advance(&mut self, dt_micros: u64) {
        if self.game_over {
            return;
        }
        let target_time = self.time.saturating_add(dt_micros);
        loop {
            let mut next = target_time;
            if let Some(ev) = self.inputs.front() {
                next = next.min(ev.micros().max(self.time));
            }
            next = next.min(self.ends_at.max(self.time));

            self.time = next;

            // At equal timestamps, input is applied before the deadline,
            // so a submit stamped exactly at `ends_at` counts.
            while self.inputs.front().is_some_and(|ev| ev.micros() <= self.time) {
                if let Some(ev) = self.inputs.pop_front() {
                    self.apply_input(ev);
                }
                if self.game_over {
                    return;
                }
            }

            if self.time >= self.ends_at {
                self.time = self.ends_at;
                self.game_over = true;
                self.won = self.solved >= self.target_solved;
                return;
            }
            if self.time == target_time {
                break;
            }
        }
    }

    fn apply_input(&mut self, ev: AnagramInput) {
        if self.game_over {
            return;
        }
        let now = self.time;
        match ev {
            AnagramInput::TapTile { index, .. } => {
                if index >= self.word_len {
                    return;
                }
                match self.entry.iter().position(|&tile| tile == index) {
                    // Re-tapping an entered tile removes it and everything
                    // tapped after it (predictable backtrack).
                    Some(position) => self.entry.truncate(position),
                    None => self.entry.push(index),
                }
            }
            AnagramInput::ClearEntry { .. } => self.entry.clear(),
            AnagramInput::Submit { .. } => {
                let len = self.word_len as usize;
                let letters: Vec<u8> =
                    self.entry.iter().map(|&tile| self.tiles[tile as usize]).collect();
                if letters.as_slice() == &self.answer[..len] {
                    let points =
                        u32::from(self.word_len) * 20 + u32::from(self.streak.min(10)) * 10;
                    self.score = self.score.saturating_add(points);
                    self.streak = self.streak.saturating_add(1);
                    self.solved = self.solved.saturating_add(1);
                    self.last_solve_ms =
                        Some(((now.saturating_sub(self.round_started_at)) / 1000) as u32);
                    if self.solved >= self.target_solved {
                        // Keep the final answer/tiles for the reveal.
                        self.game_over = true;
                        self.won = true;
                    } else {
                        self.deal_next(now);
                    }
                } else {
                    self.wrong_submits = self.wrong_submits.saturating_add(1);
                    self.streak = 0;
                    self.entry.clear();
                }
            }
            AnagramInput::Skip { .. } => {
                self.skipped = self.skipped.saturating_add(1);
                self.streak = 0;
                self.deal_next(now);
            }
        }
    }

    /// Current frame snapshot for the UI. `answer` is empty while the run
    /// is ongoing (§C8) and holds the final word once the game is over, so
    /// the FFI layer can map it straight onto `ArcadeView::AnagramRush`.
    pub fn snapshot(&self) -> AnagramRushSnapshot {
        let len = self.word_len as usize;
        AnagramRushSnapshot {
            tiles: self.tiles[..len].to_vec(),
            entry: self.entry.iter().map(|&tile| self.tiles[tile as usize]).collect(),
            entry_tiles: self.entry.clone(),
            word_length: self.word_len,
            solved: self.solved,
            target_solved: self.target_solved,
            streak: self.streak,
            wrong_submits: self.wrong_submits,
            skipped: self.skipped,
            time_left_ms: (self.ends_at.saturating_sub(self.time) / 1000) as u32,
            answer: if self.game_over { self.answer[..len].to_vec() } else { Vec::new() },
            score: self.score,
            game_over: self.game_over,
            won: self.won,
            time_ms: self.time / 1000,
            last_solve_ms: self.last_solve_ms,
        }
    }

    /// Whether the run has ended (cheap alternative to `snapshot()`).
    pub fn game_over(&self) -> bool {
        self.game_over
    }

    /// Whether the run ended by solving at least the target count.
    pub fn won(&self) -> bool {
        self.won
    }

    /// Current score (cheap alternative to `snapshot()`).
    pub fn score(&self) -> u32 {
        self.score
    }

    /// Time of the last advance call (for input timestamping).
    pub fn time_micros(&self) -> u64 {
        self.time
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct AnagramRushSnapshot {
    /// Current tile letters in tile order, trimmed to `word_length`.
    pub tiles: Vec<u8>,
    /// Letters currently in the entry tray, in tap order.
    pub entry: Vec<u8>,
    /// Tile indices in entry order.
    pub entry_tiles: Vec<u8>,
    pub word_length: u8,
    pub solved: u8,
    pub target_solved: u8,
    pub streak: u8,
    pub wrong_submits: u16,
    pub skipped: u16,
    /// Countdown remaining.
    pub time_left_ms: u32,
    /// Empty while ongoing; the final word once over (§C8).
    pub answer: Vec<u8>,
    pub score: u32,
    pub game_over: bool,
    pub won: bool,
    pub time_ms: u64,
    pub last_solve_ms: Option<u32>,
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Queue the taps that spell the current answer, in tile order, plus a
    /// submit — all stamped `at`, without advancing.
    fn queue_solve(game: &mut AnagramRush, at: u64) {
        let len = game.word_len as usize;
        let answer: Vec<u8> = game.answer[..len].to_vec();
        let tiles: Vec<u8> = game.tiles[..len].to_vec();
        let mut used = vec![false; len];
        for &want in &answer {
            let index = tiles
                .iter()
                .enumerate()
                .find(|&(i, t)| *t == want && !used[i])
                .map(|(i, _)| i)
                .expect("the tiles are a permutation of the answer");
            used[index] = true;
            game.input(AnagramInput::TapTile { index: index as u8, micros: at });
        }
        game.input(AnagramInput::Submit { micros: at });
    }

    /// Queue a full solve at the current sim time and advance past it.
    fn solve_current_round(game: &mut AnagramRush) {
        let at = game.time_micros();
        queue_solve(game, at);
        game.advance(1);
    }

    #[test]
    fn deterministic_first_word_and_scramble() {
        let a = AnagramRush::new(7);
        let b = AnagramRush::new(7);
        assert_eq!(a.answer, b.answer, "same seed, same answer");
        assert_eq!(a.tiles, b.tiles, "same seed, same scramble");
        let len = a.word_len as usize;
        assert!((5..=6).contains(&len), "Medium words are 5-6 letters, got {len}");
        let mut tiles = a.tiles[..len].to_vec();
        let mut answer = a.answer[..len].to_vec();
        tiles.sort_unstable();
        answer.sort_unstable();
        assert_eq!(tiles, answer, "scramble is a permutation of the answer");
        assert_ne!(a.tiles[..len], a.answer[..len], "scramble differs from the answer");
        assert_eq!(a.snapshot().word_length, a.word_len);
        assert_eq!(a.snapshot().tiles.len(), len);
    }

    #[test]
    fn tap_appends_and_retap_truncates_entry() {
        let mut game = AnagramRush::new(7);
        let at = game.time_micros();
        for index in [0u8, 1, 2] {
            game.input(AnagramInput::TapTile { index, micros: at });
        }
        game.advance(1);
        assert_eq!(game.snapshot().entry_tiles, vec![0, 1, 2]);
        assert_eq!(game.snapshot().entry.len(), 3);

        // Out-of-range indices are ignored (spec: index >= word_len).
        let now = game.time_micros();
        for index in [game.word_len, 8, 255] {
            game.input(AnagramInput::TapTile { index, micros: now });
        }
        game.advance(1);
        assert_eq!(game.snapshot().entry_tiles, vec![0, 1, 2], "bad indices change nothing");

        // Re-tapping the middle tile truncates to just before it.
        let now = game.time_micros();
        game.input(AnagramInput::TapTile { index: 1, micros: now });
        game.advance(1);
        assert_eq!(game.snapshot().entry_tiles, vec![0]);

        // Tapping a fresh tile appends again; ClearEntry empties the tray.
        let now = game.time_micros();
        game.input(AnagramInput::TapTile { index: 2, micros: now });
        game.advance(1);
        assert_eq!(game.snapshot().entry_tiles, vec![0, 2]);
        let now = game.time_micros();
        game.input(AnagramInput::ClearEntry { micros: now });
        game.advance(1);
        assert!(game.snapshot().entry_tiles.is_empty());
        assert!(game.snapshot().entry.is_empty());
    }

    #[test]
    fn correct_submit_scores_streaks_and_deals_next_word() {
        let mut game = AnagramRush::new(7);
        let first_len = u32::from(game.snapshot().word_length);
        solve_current_round(&mut game);
        let snap = game.snapshot();
        assert_eq!(snap.solved, 1);
        assert_eq!(snap.streak, 1);
        assert_eq!(snap.score, first_len * 20, "streak-0 points are word_len*20");
        assert!(snap.entry_tiles.is_empty(), "the new round starts with an empty tray");
        assert!(!snap.game_over);
        assert_eq!(snap.word_length, game.word_len);
        let mut tiles = game.tiles[..game.word_len as usize].to_vec();
        let mut answer = game.answer[..game.word_len as usize].to_vec();
        tiles.sort_unstable();
        answer.sort_unstable();
        assert_eq!(tiles, answer, "the dealt word is scrambled from its answer");

        // Streak bonus caps at 10: stage streak 15, solve again.
        game.streak = 15;
        let second_len = u32::from(game.snapshot().word_length);
        let score_before = game.score();
        solve_current_round(&mut game);
        assert_eq!(game.score(), score_before + second_len * 20 + 100, "+10*10 cap");
        assert_eq!(game.snapshot().streak, 16);
        assert_eq!(game.snapshot().solved, 2);
    }

    #[test]
    fn wrong_submit_clears_entry_resets_streak_counts() {
        let mut game = AnagramRush::new(7);
        game.streak = 3;
        let at = game.time_micros();
        game.input(AnagramInput::TapTile { index: 0, micros: at });
        game.advance(1);
        assert_eq!(game.snapshot().entry_tiles, vec![0]);
        // A partial entry can never spell the answer: a guaranteed miss.
        let at = game.time_micros();
        game.input(AnagramInput::Submit { micros: at });
        game.advance(1);
        let snap = game.snapshot();
        assert_eq!(snap.wrong_submits, 1);
        assert_eq!(snap.streak, 0);
        assert!(snap.entry_tiles.is_empty(), "wrong submit clears the tray");
        assert_eq!(snap.solved, 0);
        assert_eq!(snap.score, 0);
        assert!(!snap.game_over);
    }

    #[test]
    fn skip_resets_streak_and_deals_next() {
        let mut game = AnagramRush::new(7);
        game.streak = 2;
        let at = game.time_micros();
        game.input(AnagramInput::TapTile { index: 0, micros: at });
        game.advance(1);
        let at = game.time_micros();
        game.input(AnagramInput::Skip { micros: at });
        game.advance(1);
        let snap = game.snapshot();
        assert_eq!(snap.skipped, 1);
        assert_eq!(snap.streak, 0);
        assert_eq!(snap.solved, 0);
        assert_eq!(snap.wrong_submits, 0);
        assert!(snap.entry_tiles.is_empty(), "skip deals a round with an empty tray");
        assert!(!snap.game_over);
    }

    #[test]
    fn win_at_target_solved_before_deadline() {
        let mut game = AnagramRush::with_difficulty(3, Difficulty::Easy); // target 5
        for _ in 0..4 {
            assert!(!game.game_over());
            solve_current_round(&mut game);
        }
        let final_answer = game.answer[..game.word_len as usize].to_vec();
        assert!(!game.game_over());
        solve_current_round(&mut game);
        let snap = game.snapshot();
        assert!(snap.game_over && snap.won);
        assert_eq!(snap.solved, 5);
        assert_eq!(snap.target_solved, 5);
        assert!(game.time_micros() < game.ends_at, "won before the countdown ended");
        assert_eq!(snap.answer, final_answer, "the final word is kept for the reveal");
        // Terminal freeze: further advance/input are no-ops.
        let frozen = game.snapshot();
        game.advance(10_000_000);
        game.input(AnagramInput::Submit { micros: game.time_micros() });
        game.advance(1);
        assert_eq!(game.snapshot(), frozen);
    }

    #[test]
    fn deadline_ends_run_unwon_below_target() {
        let mut game = AnagramRush::new(7); // Medium: 45 s, target 7
        game.advance(44_999_999);
        assert!(!game.game_over(), "still running 1us before the deadline");
        game.advance(1);
        assert!(game.game_over() && !game.won());
        assert_eq!(game.time_micros(), 45_000_000);
        assert_eq!(game.snapshot().time_left_ms, 0);

        // Solving some words but missing the target still loses at the buzzer.
        let mut partial = AnagramRush::new(11);
        solve_current_round(&mut partial);
        assert_eq!(partial.snapshot().solved, 1);
        partial.advance(45_000_000);
        assert!(partial.game_over() && !partial.won());
        assert_eq!(partial.time_micros(), 45_000_000);
    }

    #[test]
    fn submit_stamped_exactly_at_ends_at_counts() {
        let mut game = AnagramRush::new(13); // Medium ends_at = 45_000_000
        let len = u32::from(game.snapshot().word_length);
        queue_solve(&mut game, 45_000_000);
        game.advance(45_000_000);
        let snap = game.snapshot();
        assert_eq!(snap.solved, 1, "input-before-deadline: the solve counts");
        assert_eq!(snap.score, len * 20);
        assert!(snap.game_over && !snap.won, "the deadline ends the run right after");
        assert!(!snap.answer.is_empty(), "the dealt word is revealed once over");
    }

    #[test]
    fn chunking_independence() {
        // Fixed script of word-agnostic inputs (partial entries, a wrong
        // submit, a skip) at fixed timestamps.
        fn script(game: &mut AnagramRush) {
            game.input(AnagramInput::TapTile { index: 0, micros: 100_000 });
            game.input(AnagramInput::TapTile { index: 1, micros: 200_000 });
            game.input(AnagramInput::TapTile { index: 0, micros: 300_000 });
            game.input(AnagramInput::TapTile { index: 2, micros: 400_000 });
            game.input(AnagramInput::ClearEntry { micros: 500_000 });
            game.input(AnagramInput::Submit { micros: 600_000 });
            game.input(AnagramInput::TapTile { index: 3, micros: 700_000 });
            game.input(AnagramInput::Skip { micros: 800_000 });
            game.input(AnagramInput::TapTile { index: 0, micros: 900_000 });
            game.input(AnagramInput::TapTile { index: 1, micros: 1_000_000 });
        }
        let mut one_shot = AnagramRush::new(9);
        script(&mut one_shot);
        one_shot.advance(10_000_000);

        let mut sliced = AnagramRush::new(9);
        script(&mut sliced);
        for _ in 0..625 {
            sliced.advance(16_000);
        }

        assert_eq!(one_shot.snapshot(), sliced.snapshot());
        assert_eq!(one_shot.answer, sliced.answer);
        assert_eq!(one_shot.tiles, sliced.tiles);
        assert_eq!(one_shot.entry, sliced.entry);
        assert_eq!(one_shot.snapshot().wrong_submits, 1);
        assert_eq!(one_shot.snapshot().skipped, 1);
    }

    #[test]
    fn answer_revealed_only_when_over() {
        // Core-level half of the spec's FFI-side test: the snapshot never
        // carries the answer while the run is ongoing (§C8).
        let mut game = AnagramRush::new(7);
        assert!(game.snapshot().answer.is_empty(), "hidden while playing");
        let dealt: Vec<u8> = game.answer[..game.word_len as usize].to_vec();
        game.advance(45_000_000);
        assert!(game.game_over());
        assert_eq!(game.snapshot().answer, dealt, "revealed once over");
    }

    #[test]
    fn difficulty_table() {
        assert_eq!(
            params(Difficulty::Easy),
            Params {
                duration_micros: 60_000_000,
                target_solved: 5,
                min_word_len: 4,
                max_word_len: 5
            }
        );
        assert_eq!(
            params(Difficulty::Medium),
            Params {
                duration_micros: 45_000_000,
                target_solved: 7,
                min_word_len: 5,
                max_word_len: 6
            }
        );
        assert_eq!(
            params(Difficulty::Hard),
            Params {
                duration_micros: 30_000_000,
                target_solved: 9,
                min_word_len: 6,
                max_word_len: 8
            }
        );
        for (difficulty, seconds, target, range) in [
            (Difficulty::Easy, 60_000u32, 5u8, 4u8..=5u8),
            (Difficulty::Medium, 45_000, 7, 5..=6),
            (Difficulty::Hard, 30_000, 9, 6..=8),
        ] {
            for seed in [0u64, 1, 7, 42, 12345] {
                let game = AnagramRush::with_difficulty(seed, difficulty);
                let snap = game.snapshot();
                assert_eq!(snap.time_left_ms, seconds, "{difficulty:?} seed {seed}");
                assert_eq!(snap.target_solved, target, "{difficulty:?} seed {seed}");
                assert!(range.contains(&snap.word_length), "{difficulty:?} seed {seed} word len");
                assert!(!snap.game_over);
            }
        }
    }
}
