//! Number Guess: find the secret number in at most a few guesses.
//!
//! # Rules
//! - One seat (solo). The secret is picked deterministically at
//!   construction from the difficulty level's range; the player submits
//!   distinct guesses inside that range.
//! - Level 0 (Easy): `1..=100`, at most 10 guesses. Level 1 (Medium):
//!   `1..=1000`, at most 10. Level 2 (Hard): `1..=1000`, at most 7.
//!   Levels above 2 are clamped to 2.
//! - Each guess reports too low / too high / correct, whether it is
//!   warmer or colder than the previous guess, and a proximity band.
//!   Guessing the secret wins (even on the last allowed guess); using
//!   up every guess without finding it loses.
//!
//! # Moves
//! A move is the guessed value itself (`u16`). Move codes are the
//! identity in `u32`; decoding accepts any code up to 10_000 as a
//! structural bound, while range/history legality is checked separately.
//!
//! # Randomness and replay
//! The secret is chosen only in [`NumberGuess::new`] and
//! [`Rules::fresh_state`], by one SplitMix64 step whose advanced state
//! is carried in the game state, so a position plus its move log
//! rebuilds byte-for-byte. Play consumes no randomness.

use crate::rng::derive_seed;
use crate::rules::{Outcome, Rules, Seat};

/// Seed [`NumberGuess::default`] deals from (the Pig `DEFAULT_SEED` value).
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

/// No guess yet this game.
pub const FEEDBACK_NONE: u8 = 0;
/// The last guess was below the secret ("too low").
pub const FEEDBACK_TOO_LOW: u8 = 1;
/// The last guess was above the secret ("too high").
pub const FEEDBACK_TOO_HIGH: u8 = 2;
/// The last guess equalled the secret.
pub const FEEDBACK_CORRECT: u8 = 3;

/// No previous guess to compare against.
pub const WARMTH_NONE: u8 = 0;
/// The last guess was closer to the secret than the previous one.
pub const WARMER: u8 = 1;
/// The last guess was farther from the secret than the previous one.
pub const COLDER: u8 = 2;
/// The last guess was the same distance from the secret as the previous one.
pub const SAME: u8 = 3;

/// No guess yet this game.
pub const PROXIMITY_NONE: u8 = 0;
/// The last guess is within `max(1, range / 50)` of the secret (or correct).
pub const PROXIMITY_HOT: u8 = 1;
/// The last guess is within `range / 10` of the secret.
pub const PROXIMITY_WARM: u8 = 2;
/// The last guess is farther than `range / 10` from the secret.
pub const PROXIMITY_COLD: u8 = 3;

/// Capacity of the fixed guess history: the largest `max_guesses` (level 0/1).
const HISTORY_CAPACITY: usize = 10;

/// `(min, max, max_guesses)` per clamped level (0 Easy, 1 Medium, 2 Hard).
fn level_params(level: u8) -> (u16, u16, u8) {
    match level.min(2) {
        0 => (1, 100, 10),
        2 => (1, 1000, 7),
        _ => (1, 1000, 10),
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

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub struct NumberGuess {
    secret: u16,
    /// Lowest legal guess (always 1 today; stored so a level is self-describing).
    min_guess: u16,
    max_guess: u16,
    /// Guesses in submission order; only the first `history_len` entries count.
    history: [u16; HISTORY_CAPACITY],
    history_len: u8,
    max_guesses: u8,
    /// Difficulty tier: 0 Easy, 1 Medium, 2 Hard.
    level: u8,
    /// One of the `FEEDBACK_*` constants, for the most recent guess.
    last_feedback: u8,
    /// One of the `WARMTH_*` constants, for the most recent guess.
    warmth: u8,
    /// SplitMix64 state, advanced once at construction to pick the secret.
    rng_state: u64,
}

impl Default for NumberGuess {
    fn default() -> Self {
        Self::new(DEFAULT_SEED, 1)
    }
}

impl NumberGuess {
    /// New game at `level` (clamped to at most 2) whose secret is picked
    /// from `seed` by one SplitMix64 step.
    pub fn new(seed: u64, level: u8) -> Self {
        let level = level.min(2);
        let (min_guess, max_guess, max_guesses) = level_params(level);
        let mut rng_state = seed;
        let span = (max_guess - min_guess + 1) as u64;
        let secret = min_guess + (next_u64(&mut rng_state) % span) as u16;
        Self {
            secret,
            min_guess,
            max_guess,
            history: [0; HISTORY_CAPACITY],
            history_len: 0,
            max_guesses,
            level,
            last_feedback: FEEDBACK_NONE,
            warmth: WARMTH_NONE,
            rng_state,
        }
    }

    /// Convenience for tests: a Medium (level 1) game from `seed`. The FFI
    /// layer always passes the level explicitly.
    pub fn with_seed(seed: u64) -> Self {
        Self::new(seed, 1)
    }

    /// The secret number. For the FFI reveal once the game is over; the
    /// board view hides it while play continues.
    pub fn secret(&self) -> u16 {
        self.secret
    }

    pub fn min_guess(&self) -> u16 {
        self.min_guess
    }

    pub fn max_guess(&self) -> u16 {
        self.max_guess
    }

    pub fn level(&self) -> u8 {
        self.level
    }

    pub fn max_guesses(&self) -> u8 {
        self.max_guesses
    }

    /// Guesses submitted so far this game.
    pub fn guesses_used(&self) -> u8 {
        self.history_len
    }

    /// Guesses in submission order.
    pub fn guess_history(&self) -> &[u16] {
        &self.history[..self.history_len as usize]
    }

    /// The most recent guess, or 0 before the first guess.
    pub fn last_guess(&self) -> u16 {
        if self.history_len == 0 { 0 } else { self.history[(self.history_len - 1) as usize] }
    }

    /// One of the `FEEDBACK_*` constants for the most recent guess.
    pub fn last_feedback(&self) -> u8 {
        self.last_feedback
    }

    /// One of the `WARMTH_*` constants for the most recent guess.
    pub fn warmth(&self) -> u8 {
        self.warmth
    }

    /// Proximity band of the most recent guess: one of the
    /// `PROXIMITY_*` constants. A correct guess is hot (distance 0).
    pub fn proximity_band(&self) -> u8 {
        if self.history_len == 0 {
            return PROXIMITY_NONE;
        }
        let dist = (i32::from(self.last_guess()) - i32::from(self.secret)).unsigned_abs();
        let range = u32::from(self.max_guess - self.min_guess);
        if dist <= (range / 50).max(1) {
            PROXIMITY_HOT
        } else if dist <= range / 10 {
            PROXIMITY_WARM
        } else {
            PROXIMITY_COLD
        }
    }

    /// Current SplitMix64 state (advanced once at construction; play
    /// consumes no randomness).
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }
}

impl Rules for NumberGuess {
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
        let history = self.guess_history();
        out.extend((self.min_guess..=self.max_guess).filter(|guess| !history.contains(guess)));
    }

    fn apply(&mut self, mv: u16) {
        if !self.is_legal(mv) {
            return;
        }
        debug_assert!(self.is_legal(mv), "illegal number guess {mv} in {self:?}");

        // Distance of the previous guess, for the warmth comparison.
        let prev_dist = if self.history_len == 0 {
            None
        } else {
            let prev = self.history[(self.history_len - 1) as usize];
            Some((i32::from(prev) - i32::from(self.secret)).unsigned_abs())
        };

        self.history[self.history_len as usize] = mv;
        self.history_len += 1;

        self.last_feedback = if mv < self.secret {
            FEEDBACK_TOO_LOW
        } else if mv > self.secret {
            FEEDBACK_TOO_HIGH
        } else {
            FEEDBACK_CORRECT
        };

        self.warmth = match prev_dist {
            None => WARMTH_NONE,
            Some(prev_dist) => {
                let dist = (i32::from(mv) - i32::from(self.secret)).unsigned_abs();
                if dist < prev_dist {
                    WARMER
                } else if dist > prev_dist {
                    COLDER
                } else {
                    SAME
                }
            }
        };
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // Each restart deals a new secret at the same level (never the
        // current game's), deriving the pick from the restart count as
        // Hangman does; restart 0 is a plain reseed from `seed`.
        for attempt in 0..1000u64 {
            let candidate_seed = if games_started == 0 && attempt == 0 {
                seed
            } else {
                derive_seed(seed, games_started.wrapping_mul(1000).wrapping_add(attempt))
            };
            let candidate = Self::new(candidate_seed, self.level);
            if candidate.secret != self.secret {
                return candidate;
            }
        }
        Self::new(derive_seed(seed, games_started), self.level)
    }

    fn outcome(&self) -> Outcome {
        // Checked first: winning on the last allowed guess still wins.
        if self.last_feedback == FEEDBACK_CORRECT {
            Outcome::Won(0)
        } else if self.history_len >= self.max_guesses {
            Outcome::Lost(0)
        } else {
            Outcome::Ongoing
        }
    }

    fn is_legal(&self, mv: u16) -> bool {
        !self.outcome().is_over()
            && (self.min_guess..=self.max_guess).contains(&mv)
            && !self.guess_history().contains(&mv)
    }

    fn encode_move(&self, mv: u16) -> u32 {
        u32::from(mv)
    }

    fn decode_move(&self, code: u32) -> Option<u16> {
        // Structural bound only: 0 decodes here but is illegal in-game
        // (the range starts at 1), which legality checks separately.
        (code <= 10_000).then_some(code as u16)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A game at `level` with its secret staged to a known value.
    fn staged(secret: u16, level: u8) -> NumberGuess {
        let mut game = NumberGuess::new(0, level);
        game.secret = secret;
        game
    }

    #[test]
    fn secret_in_range_and_deterministic_per_level() {
        let expected: [(u16, u16, u8); 3] = [(1, 100, 10), (1, 1000, 10), (1, 1000, 7)];
        for level in 0..=2u8 {
            let (min, max, max_guesses) = expected[level as usize];
            for seed in [0u64, 1, 42, DEFAULT_SEED, u64::MAX] {
                let game = NumberGuess::new(seed, level);
                assert_eq!(game.seats(), 1);
                assert_eq!(game.to_move(), 0);
                assert_eq!(game.level(), level, "level {level}");
                assert_eq!(game.min_guess(), min, "level {level}");
                assert_eq!(game.max_guess(), max, "level {level}");
                assert_eq!(game.max_guesses(), max_guesses, "level {level}");
                assert!(
                    (min..=max).contains(&game.secret()),
                    "seed {seed} level {level}: secret {} out of range",
                    game.secret()
                );
                assert_eq!(game, NumberGuess::new(seed, level), "same seed, same game");
                // One SplitMix64 step advanced the state exactly once.
                assert_eq!(
                    game.rng_state(),
                    seed.wrapping_add(0x9E37_79B9_7F4A_7C15),
                    "seed {seed} level {level}"
                );
                assert_eq!(game.guesses_used(), 0);
                assert_eq!(game.last_guess(), 0);
                assert_eq!(game.last_feedback(), FEEDBACK_NONE);
                assert_eq!(game.warmth(), WARMTH_NONE);
                assert_eq!(game.proximity_band(), PROXIMITY_NONE);
                assert!(game.guess_history().is_empty());
            }
        }
        // Levels clamp to Hard; the defaults are Medium from DEFAULT_SEED.
        assert_eq!(NumberGuess::new(7, 99), NumberGuess::new(7, 2));
        assert_eq!(NumberGuess::new(7, 99).level(), 2);
        assert_eq!(NumberGuess::default(), NumberGuess::new(DEFAULT_SEED, 1));
        assert_eq!(NumberGuess::with_seed(7), NumberGuess::new(7, 1));
    }

    #[test]
    fn feedback_low_high_correct() {
        let mut game = staged(500, 1);
        game.apply(499);
        assert_eq!(game.last_feedback(), FEEDBACK_TOO_LOW);
        assert_eq!(game.last_guess(), 499);
        assert_eq!(game.outcome(), Outcome::Ongoing);

        let mut game = staged(500, 1);
        game.apply(501);
        assert_eq!(game.last_feedback(), FEEDBACK_TOO_HIGH);
        assert_eq!(game.outcome(), Outcome::Ongoing);

        let mut game = staged(500, 1);
        game.apply(500);
        assert_eq!(game.last_feedback(), FEEDBACK_CORRECT);
        assert_eq!(game.outcome(), Outcome::Won(0));
    }

    #[test]
    fn warmth_transitions_warmer_colder_same() {
        // Warmer: each guess lands closer to the secret.
        let mut game = staged(500, 1);
        game.apply(400);
        assert_eq!(game.warmth(), WARMTH_NONE, "first guess has no comparison");
        game.apply(450);
        assert_eq!(game.warmth(), WARMER);
        game.apply(480);
        assert_eq!(game.warmth(), WARMER);

        // Colder: the second guess is farther away than the first.
        let mut game = staged(500, 1);
        game.apply(450);
        assert_eq!(game.warmth(), WARMTH_NONE);
        game.apply(300);
        assert_eq!(game.warmth(), COLDER);

        // Same distance on opposite sides of the secret.
        let mut game = staged(500, 1);
        game.apply(450);
        game.apply(550);
        assert_eq!(game.warmth(), SAME, "both guesses are 50 away");

        // Same distance on the same side is impossible (repeats are
        // illegal), so equidistant only happens across the secret.
        let mut game = staged(500, 1);
        game.apply(550);
        game.apply(450);
        assert_eq!(game.warmth(), SAME);
    }

    #[test]
    fn proximity_bands_at_boundaries() {
        // Level 1: range = 999, hot at dist <= max(1, 999/50) = 19,
        // warm at dist <= 999/10 = 99, cold beyond.
        assert_eq!(staged(500, 1).proximity_band(), PROXIMITY_NONE);
        for (guess, expected, label) in [
            (500u16, PROXIMITY_HOT, "correct is hot"),
            (481, PROXIMITY_HOT, "dist == range/50 is hot"),
            (519, PROXIMITY_HOT, "dist == range/50 above is hot"),
            (480, PROXIMITY_WARM, "range/50 + 1 is warm"),
            (401, PROXIMITY_WARM, "dist == range/10 is warm"),
            (599, PROXIMITY_WARM, "range/10 above is warm"),
            (400, PROXIMITY_COLD, "range/10 + 1 is cold"),
            (1, PROXIMITY_COLD, "far below is cold"),
            (1000, PROXIMITY_COLD, "far above is cold"),
        ] {
            let mut game = staged(500, 1);
            game.apply(guess);
            assert_eq!(game.proximity_band(), expected, "{label} (guess {guess})");
        }

        // Level 0: range = 99, hot at dist <= max(1, 1) = 1, warm at <= 9.
        for (guess, expected) in [
            (51u16, PROXIMITY_HOT),
            (52, PROXIMITY_WARM),
            (59, PROXIMITY_WARM),
            (60, PROXIMITY_COLD),
        ] {
            let mut game = staged(50, 0);
            game.apply(guess);
            assert_eq!(game.proximity_band(), expected, "easy guess {guess}");
        }
    }

    #[test]
    fn repeat_and_out_of_range_guesses_are_illegal() {
        let mut game = staged(500, 1);
        assert!(game.is_legal(500));
        assert!(!game.is_legal(0), "below the range");
        assert!(!game.is_legal(1001), "above the range");
        // Out-of-range applies are no-ops.
        let before = game;
        game.apply(0);
        game.apply(1001);
        assert_eq!(game, before);

        game.apply(400);
        assert!(!game.is_legal(400), "a guess cannot be repeated");
        let mut moves = Vec::new();
        game.legal_moves(&mut moves);
        assert_eq!(moves.len(), 999, "1000 values minus the one guess");
        assert!(!moves.contains(&400));
        assert!(moves.contains(&500));
        // Re-applying changes nothing.
        let before = game;
        game.apply(400);
        assert_eq!(game, before);
        assert_eq!(game.guess_history(), &[400]);

        // Easy range boundaries.
        let mut game = staged(50, 0);
        assert!(game.is_legal(1));
        assert!(game.is_legal(100));
        assert!(!game.is_legal(101));
        game.apply(1);
        let mut moves = Vec::new();
        game.legal_moves(&mut moves);
        assert_eq!(moves.len(), 99);
    }

    #[test]
    fn win_on_last_allowed_guess_beats_loss() {
        // Hard allows 7 guesses; the 7th finds the secret.
        let mut game = staged(500, 2);
        for guess in 1..=6u16 {
            assert!(game.is_legal(guess));
            game.apply(guess);
            assert_eq!(game.outcome(), Outcome::Ongoing);
        }
        assert_eq!(game.guesses_used(), 6);
        game.apply(500);
        assert_eq!(game.guesses_used(), 7);
        assert_eq!(game.last_feedback(), FEEDBACK_CORRECT);
        assert_eq!(game.outcome(), Outcome::Won(0));

        let mut moves = Vec::new();
        game.legal_moves(&mut moves);
        assert!(moves.is_empty(), "no moves after a win");
        assert!(!game.is_legal(501));
    }

    #[test]
    fn loss_at_max_guesses() {
        let mut game = staged(500, 2);
        for guess in 1..=7u16 {
            assert!(game.is_legal(guess));
            game.apply(guess);
        }
        assert_eq!(game.guesses_used(), 7);
        assert_eq!(game.last_feedback(), FEEDBACK_TOO_LOW);
        assert_eq!(game.outcome(), Outcome::Lost(0));
        assert_eq!(game.guess_history(), &[1, 2, 3, 4, 5, 6, 7]);

        let mut moves = Vec::new();
        game.legal_moves(&mut moves);
        assert!(moves.is_empty(), "no moves after a loss");
        let before = game;
        game.apply(500);
        assert_eq!(game, before, "even the secret is a no-op once over");
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let game = NumberGuess::new(1, 1);
        for code in [0u32, 1, 50, 100, 999, 1000, 10_000] {
            let mv = game.decode_move(code).expect("code within the structural bound");
            assert_eq!(game.encode_move(mv), code, "code {code} round-trips");
            assert_eq!(game.decode_move(game.encode_move(mv)), Some(mv));
        }
        // 0 decodes (structural bound) but is illegal in-game: range starts at 1.
        assert_eq!(game.decode_move(0), Some(0));
        assert!(!game.is_legal(0));
        // 10_000 is the last decodable code, even above every level's range.
        assert_eq!(game.decode_move(10_000), Some(10_000));
        assert!(!game.is_legal(10_000));
        assert_eq!(game.decode_move(10_001), None);
        assert_eq!(game.decode_move(u32::MAX), None);
    }

    #[test]
    fn fresh_state_same_level_new_secret() {
        for seed in 0..50u64 {
            for level in 0..=2u8 {
                let game = NumberGuess::new(10_000 + seed, level);
                let fresh = game.fresh_state(777 + seed, 1);
                assert_eq!(fresh.level(), level, "seed {seed} level {level}");
                assert_ne!(fresh.secret(), game.secret(), "seed {seed} level {level}");
                assert_eq!(fresh.guesses_used(), 0);
                assert_eq!(fresh.last_feedback(), FEEDBACK_NONE);
                assert_eq!(fresh.warmth(), WARMTH_NONE);
                // Deterministic for the same parameters.
                assert_eq!(fresh, game.fresh_state(777 + seed, 1));
            }
        }
        // Restart 0 is a plain reseed when it deals a different secret.
        let game = NumberGuess::new(3, 1);
        let fresh = game.fresh_state(42, 0);
        assert_eq!(fresh.level(), 1);
        assert_ne!(fresh.secret(), game.secret());
    }

    #[test]
    fn replay_determinism_same_seed_same_guesses() {
        let scripted = [123u16, 456, 789, 42, 999, 500, 750, 250];
        let mut first = NumberGuess::new(42, 1);
        let mut codes = Vec::new();
        for &guess in &scripted {
            if first.outcome().is_over() {
                break;
            }
            assert!(first.is_legal(guess), "guess {guess} must be legal");
            codes.push(first.encode_move(guess));
            first.apply(guess);
        }

        let mut replay = NumberGuess::new(42, 1);
        for code in &codes {
            let mv = replay.decode_move(*code).expect("own code decodes");
            assert!(replay.is_legal(mv));
            replay.apply(mv);
        }
        assert_eq!(first, replay, "same seed + same codes rebuild the same game");
        let expected_history: Vec<u16> = codes.iter().map(|&c| c as u16).collect();
        assert_eq!(first.guess_history(), expected_history.as_slice());
    }
}
