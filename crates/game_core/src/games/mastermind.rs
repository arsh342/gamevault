//! Mastermind: crack a hidden four-peg colour code in at most ten guesses.
//!
//! # Rules
//! - One seat (solo). The secret code is four pegs, each a colour
//!   `0..NUM_COLORS` (six colours, repeats allowed), picked
//!   deterministically at construction. Each guess scores *black* pegs
//!   (right colour, right position) and *white* pegs (right colour,
//!   wrong position), counting each peg at most once even with
//!   duplicates. Four black pegs wins immediately; ten guesses
//!   ([`MAX_GUESSES`]) without a win loses.
//!
//! # Moves
//! A move is a guess packed in base six: `((c0 * 6 + c1) * 6 + c2) * 6 + c3`,
//! so codes run `0..1296`. Move codes cross the FFI boundary as the
//! identity `u32`.
//!
//! # Dice and replay
//!
//! The code is chosen only in [`Mastermind::new`] and
//! [`Rules::fresh_state`], from a SplitMix64 generator whose state is
//! carried in the game state (like Pig's dice and Hangman's word pick),
//! so a position plus its move log rebuilds byte-for-byte. The finaliser
//! constants match `crate::rng::derive_seed`; it is not
//! `crate::rng::GameRng`, whose ChaCha8 mid-stream state cannot be
//! carried in a single `u64`.

use crate::rng::{GameRng, derive_seed};
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};

/// Pegs in a code.
pub const CODE_LEN: usize = 4;

/// Number of colours a peg can be (colours are `0..NUM_COLORS`).
pub const NUM_COLORS: u8 = 6;

/// Guesses allowed before the game is lost.
pub const MAX_GUESSES: u8 = 10;

/// Total distinct codes: `6^4`. Move codes at or above this are invalid.
const CODE_SPACE: u16 = 1296;

/// Next SplitMix64 output, advancing `rng_state` (the same step and
/// finaliser as Pig's dice, Hangman and `crate::rng::derive_seed`).
fn next_u64(rng_state: &mut u64) -> u64 {
    *rng_state = rng_state.wrapping_add(0x9E37_79B9_7F4A_7C15);
    let mut z = *rng_state;
    z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    z ^ (z >> 31)
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub struct Mastermind {
    /// The hidden code: one colour (`0..NUM_COLORS`) per peg.
    secret: [u8; CODE_LEN],
    /// Guesses made so far, in order; only `guesses[..guess_count]` count.
    guesses: [[u8; CODE_LEN]; MAX_GUESSES as usize],
    /// `(black, white)` per guess, parallel to `guesses`.
    feedback: [(u8, u8); MAX_GUESSES as usize],
    guess_count: u8,
    /// SplitMix64 state, advanced four times at construction to pick
    /// the code (one step per peg).
    rng_state: u64,
}

impl Default for Mastermind {
    fn default() -> Self {
        Self::new(0)
    }
}

impl Mastermind {
    /// New game whose code is picked from `seed` by four SplitMix64
    /// steps (one per peg, each `% NUM_COLORS`).
    pub fn new(seed: u64) -> Self {
        let mut rng_state = seed;
        let mut secret = [0u8; CODE_LEN];
        for peg in &mut secret {
            *peg = (next_u64(&mut rng_state) % u64::from(NUM_COLORS)) as u8;
        }
        Self {
            secret,
            guesses: [[0u8; CODE_LEN]; MAX_GUESSES as usize],
            feedback: [(0, 0); MAX_GUESSES as usize],
            guess_count: 0,
            rng_state,
        }
    }

    /// The hidden code. For tests and the FFI reveal once the game is
    /// over; the board view hides it while play continues.
    pub fn secret(&self) -> &[u8; CODE_LEN] {
        &self.secret
    }

    /// Guesses made so far, in order.
    pub fn guesses(&self) -> &[[u8; CODE_LEN]] {
        &self.guesses[..self.guess_count as usize]
    }

    /// `(black, white)` feedback per guess, in order.
    pub fn feedback(&self) -> Vec<(u8, u8)> {
        self.feedback[..self.guess_count as usize].to_vec()
    }

    /// Feedback for guess `index` (0-based), if that guess has been made.
    pub fn feedback_at(&self, index: usize) -> Option<(u8, u8)> {
        self.feedback[..self.guess_count as usize].get(index).copied()
    }

    /// Feedback for the most recent guess, if any.
    pub fn current_feedback(&self) -> Option<(u8, u8)> {
        self.feedback_at(self.guess_count.checked_sub(1)? as usize)
    }

    /// Guesses made so far.
    pub fn guesses_used(&self) -> u8 {
        self.guess_count
    }

    /// Guesses remaining before the game is lost.
    pub fn guesses_remaining(&self) -> u8 {
        MAX_GUESSES - self.guess_count
    }

    /// Guesses that lose the game ([`MAX_GUESSES`]).
    pub fn max_guesses(&self) -> u8 {
        MAX_GUESSES
    }

    /// Current SplitMix64 state (the state the next code pick would
    /// advance from; code choice happens only at construction/restart).
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }

    /// Packs a code into its base-six move code:
    /// `((c0 * 6 + c1) * 6 + c2) * 6 + c3`. Colours must be `< NUM_COLORS`.
    pub fn encode_code(code: &[u8; CODE_LEN]) -> u16 {
        debug_assert!(
            code.iter().all(|&c| c < NUM_COLORS),
            "mastermind colours run 0..{NUM_COLORS}"
        );
        code.iter().fold(0u16, |packed, &c| packed * u16::from(NUM_COLORS) + u16::from(c))
    }

    /// Unpacks a base-six move code. Returns `None` for codes at or
    /// above `6^4` (1296), which cannot name a code.
    pub fn decode_code(code: u16) -> Option<[u8; CODE_LEN]> {
        if code >= CODE_SPACE {
            return None;
        }
        let mut remaining = code;
        let mut pegs = [0u8; CODE_LEN];
        for peg in pegs.iter_mut().rev() {
            *peg = (remaining % u16::from(NUM_COLORS)) as u8;
            remaining /= u16::from(NUM_COLORS);
        }
        Some(pegs)
    }

    /// Scores `guess` against `secret`: black pegs are right colour and
    /// position; white pegs are right colour in the wrong position.
    /// Duplicates are handled by counting, per colour, only the pegs
    /// left over after the blacks are removed, so a colour can never be
    /// credited more times than it appears on either side.
    pub fn score_guess(secret: &[u8; CODE_LEN], guess: &[u8; CODE_LEN]) -> (u8, u8) {
        let mut black = 0u8;
        let mut secret_remaining = [0u8; NUM_COLORS as usize];
        let mut guess_remaining = [0u8; NUM_COLORS as usize];
        for i in 0..CODE_LEN {
            if secret[i] == guess[i] {
                black += 1;
            } else {
                if secret[i] < NUM_COLORS {
                    secret_remaining[secret[i] as usize] += 1;
                }
                if guess[i] < NUM_COLORS {
                    guess_remaining[guess[i] as usize] += 1;
                }
            }
        }
        let mut white = 0u8;
        for colour in 0..NUM_COLORS as usize {
            white += secret_remaining[colour].min(guess_remaining[colour]);
        }
        (black, white)
    }

    fn won(&self) -> bool {
        self.feedback[..self.guess_count as usize]
            .iter()
            .any(|&(black, _)| black as usize == CODE_LEN)
    }
}

impl Rules for Mastermind {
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
        out.extend(0..CODE_SPACE);
    }

    fn apply(&mut self, mv: u16) {
        if self.outcome().is_over() || mv >= CODE_SPACE {
            return;
        }
        debug_assert!(self.is_legal(mv), "illegal mastermind guess {mv} in {self:?}");
        if let Some(guess) = Self::decode_code(mv) {
            let index = self.guess_count as usize;
            self.feedback[index] = Self::score_guess(&self.secret, &guess);
            self.guesses[index] = guess;
            self.guess_count += 1;
        }
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // Each restart deals a new code (never the initial game's code),
        // deriving the pick from the restart count as Hangman does.
        for attempt in 0..1000u64 {
            let candidate = Mastermind::new(derive_seed(
                seed,
                games_started.wrapping_mul(1000).wrapping_add(attempt),
            ));
            if candidate.secret != self.secret {
                return candidate;
            }
        }
        Mastermind::new(derive_seed(seed, games_started))
    }

    fn outcome(&self) -> Outcome {
        if self.won() {
            Outcome::Won(0)
        } else if self.guess_count >= MAX_GUESSES {
            Outcome::Lost(0)
        } else {
            Outcome::Ongoing
        }
    }

    fn is_legal(&self, mv: u16) -> bool {
        mv < CODE_SPACE && !self.outcome().is_over()
    }

    fn encode_move(&self, mv: u16) -> u32 {
        u32::from(mv)
    }

    fn decode_move(&self, code: u32) -> Option<u16> {
        u16::try_from(code).ok().filter(|&mv| mv < CODE_SPACE)
    }
}

impl AiPlayer for Mastermind {
    // Mastermind is solo; there's no AI. Return a legal guess instead of a
    // dummy illegal move so an AI seat can never panic Session::play_ai
    // (the FFI layer rejects AI seats for Mastermind regardless).
    fn choose_move(&self, _difficulty: Difficulty, _rng: &mut GameRng) -> u16 {
        let mut legal = Vec::new();
        self.legal_moves(&mut legal);
        legal.first().copied().unwrap_or(0)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn game_with_secret(secret: [u8; CODE_LEN]) -> Mastermind {
        Mastermind {
            secret,
            guesses: [[0u8; CODE_LEN]; MAX_GUESSES as usize],
            feedback: [(0, 0); MAX_GUESSES as usize],
            guess_count: 0,
            rng_state: 0,
        }
    }

    fn code_of(guess: [u8; CODE_LEN]) -> u16 {
        Mastermind::encode_code(&guess)
    }

    /// A guess that cannot win: its first peg differs from the secret's.
    fn wrong_guess(secret: &[u8; CODE_LEN]) -> [u8; CODE_LEN] {
        let mut wrong = *secret;
        wrong[0] = (wrong[0] + 1) % NUM_COLORS;
        wrong
    }

    #[test]
    fn feedback_table_matches_standard_scoring() {
        // (secret, guess, (black, white))
        let cases: [([u8; CODE_LEN], [u8; CODE_LEN], (u8, u8)); 10] = [
            ([0, 1, 2, 3], [0, 1, 2, 3], (4, 0)), // exact
            ([0, 1, 2, 3], [3, 2, 1, 0], (0, 4)), // colour only, all displaced
            ([0, 1, 2, 3], [1, 0, 4, 4], (0, 2)), // colour only, partial
            ([0, 1, 2, 3], [4, 5, 4, 5], (0, 0)), // no match
            ([0, 1, 2, 3], [0, 0, 0, 0], (1, 0)), // duplicates in guess only
            ([0, 0, 1, 2], [0, 1, 0, 3], (1, 2)), // duplicates in secret
            ([1, 1, 2, 3], [1, 2, 1, 1], (1, 2)), // duplicates on both sides
            ([0, 0, 1, 1], [1, 1, 0, 0], (0, 4)), // swapped duplicate pairs
            ([0, 0, 0, 1], [0, 0, 1, 1], (3, 0)), // spare guess peg earns no white
            ([5, 5, 5, 5], [5, 5, 0, 0], (2, 0)), // uniform secret, partly right
        ];
        for (secret, guess, expected) in cases {
            assert_eq!(
                Mastermind::score_guess(&secret, &guess),
                expected,
                "secret {secret:?} vs guess {guess:?}"
            );
        }
    }

    #[test]
    fn scoring_matches_reference_for_every_secret_and_guess() {
        // Exhaustive duplicate check against the independent reference:
        // total colour matches (sum over colours of the min count) minus
        // blacks must equal whites, for all 1296 x 1296 pairs.
        fn reference(secret: &[u8; CODE_LEN], guess: &[u8; CODE_LEN]) -> (u8, u8) {
            let black = secret.iter().zip(guess.iter()).filter(|(s, g)| s == g).count() as u8;
            let mut total = 0u8;
            for colour in 0..NUM_COLORS {
                let in_secret = secret.iter().filter(|&&c| c == colour).count() as u8;
                let in_guess = guess.iter().filter(|&&c| c == colour).count() as u8;
                total += in_secret.min(in_guess);
            }
            (black, total - black)
        }
        for code in 0..CODE_SPACE {
            let secret = Mastermind::decode_code(code).expect("code in range");
            for guess_code in 0..CODE_SPACE {
                let guess = Mastermind::decode_code(guess_code).expect("code in range");
                assert_eq!(
                    Mastermind::score_guess(&secret, &guess),
                    reference(&secret, &guess),
                    "secret {secret:?} vs guess {guess:?}"
                );
            }
        }
    }

    #[test]
    fn apply_records_guess_feedback_and_current_feedback() {
        let mut game = game_with_secret([0, 0, 1, 2]);
        assert_eq!(game.guesses_used(), 0);
        assert!(game.feedback().is_empty());
        assert_eq!(game.current_feedback(), None);

        let guess = [0, 1, 0, 3];
        game.apply(code_of(guess));

        assert_eq!(game.guesses(), [guess].as_slice());
        assert_eq!(game.feedback(), vec![(1, 2)]);
        assert_eq!(game.feedback_at(0), Some((1, 2)));
        assert_eq!(game.feedback_at(1), None);
        assert_eq!(game.current_feedback(), Some((1, 2)));
        assert_eq!(game.guesses_used(), 1);
        assert_eq!(game.guesses_remaining(), MAX_GUESSES - 1);
        assert_eq!(game.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn win_is_immediate_and_no_moves_follow() {
        let mut game = game_with_secret([2, 0, 5, 1]);
        let secret_code = code_of(*game.secret());
        game.apply(secret_code);

        assert_eq!(game.outcome(), Outcome::Won(0));
        assert_eq!(game.guesses_used(), 1);
        assert_eq!(game.current_feedback(), Some((4, 0)));
        assert!(!game.is_legal(0), "no moves after a win");
        let mut moves = Vec::new();
        game.legal_moves(&mut moves);
        assert!(moves.is_empty());

        let before = game;
        game.apply(0);
        assert_eq!(game, before, "applying a move after a win changes nothing");
    }

    #[test]
    fn win_on_the_tenth_guess_is_a_win_not_a_loss() {
        let mut game = game_with_secret([3, 1, 4, 1]);
        let wrong = wrong_guess(game.secret());
        for _ in 0..(MAX_GUESSES - 1) {
            game.apply(code_of(wrong));
        }
        assert_eq!(game.outcome(), Outcome::Ongoing);
        assert_eq!(game.guesses_used(), MAX_GUESSES - 1);

        game.apply(code_of(*game.secret()));

        assert_eq!(game.outcome(), Outcome::Won(0));
        assert_eq!(game.guesses_used(), MAX_GUESSES);
        assert_eq!(game.current_feedback(), Some((4, 0)));
    }

    #[test]
    fn loss_after_ten_wrong_guesses_and_no_moves_follow() {
        let mut game = game_with_secret([3, 1, 4, 1]);
        let wrong = wrong_guess(game.secret());
        for _ in 0..MAX_GUESSES {
            assert!(game.is_legal(code_of(wrong)));
            game.apply(code_of(wrong));
        }

        assert_eq!(game.outcome(), Outcome::Lost(0));
        assert_eq!(game.guesses_used(), MAX_GUESSES);
        assert_eq!(game.guesses_remaining(), 0);
        assert_eq!(game.feedback().len(), MAX_GUESSES as usize);
        assert!(!game.is_legal(code_of(*game.secret())), "no moves after a loss");
        let mut moves = Vec::new();
        game.legal_moves(&mut moves);
        assert!(moves.is_empty());

        // An eleventh guess is a harmless no-op, not a panic or a lost win.
        let before = game;
        game.apply(code_of(*game.secret()));
        assert_eq!(game, before);
    }

    #[test]
    fn packing_matches_the_base6_formula() {
        assert_eq!(Mastermind::encode_code(&[0, 0, 0, 0]), 0);
        assert_eq!(Mastermind::encode_code(&[0, 0, 0, 1]), 1);
        assert_eq!(Mastermind::encode_code(&[1, 0, 0, 0]), 216);
        assert_eq!(Mastermind::encode_code(&[5, 5, 5, 5]), 1295);
        assert_eq!(Mastermind::encode_code(&[1, 2, 3, 4]), 310);
        assert_eq!(Mastermind::decode_code(310), Some([1, 2, 3, 4]));
    }

    #[test]
    fn every_code_round_trips_through_encode_and_decode() {
        let game = Mastermind::new(1);
        for code in 0..CODE_SPACE {
            let decoded = Mastermind::decode_code(code).expect("in-range code decodes");
            assert_eq!(Mastermind::encode_code(&decoded), code);
            assert_eq!(game.decode_move(game.encode_move(code)), Some(code));
        }
    }

    #[test]
    fn decode_rejects_codes_at_or_above_1296() {
        let game = Mastermind::new(1);
        assert_eq!(Mastermind::decode_code(CODE_SPACE), None);
        assert_eq!(Mastermind::decode_code(u16::MAX), None);
        assert_eq!(game.decode_move(u32::from(CODE_SPACE)), None);
        assert_eq!(game.decode_move(u32::MAX), None);
        assert!(!game.is_legal(CODE_SPACE));
        assert!(game.is_legal(CODE_SPACE - 1));

        // Applying an out-of-range code records nothing.
        let mut fresh = Mastermind::new(1);
        let before = fresh;
        fresh.apply(CODE_SPACE);
        assert_eq!(fresh, before);
        assert_eq!(fresh.guesses_used(), 0);
    }

    #[test]
    fn legal_moves_are_every_code_while_ongoing() {
        let game = Mastermind::new(1);
        let mut moves = Vec::new();
        game.legal_moves(&mut moves);
        assert_eq!(moves.len(), CODE_SPACE as usize);
        assert!(moves.contains(&0));
        assert!(moves.contains(&(CODE_SPACE - 1)));
        assert!(moves.contains(&code_of(*game.secret())));
    }

    #[test]
    fn code_pick_is_deterministic_for_a_fixed_seed_and_in_range() {
        let first = Mastermind::new(42);
        let second = Mastermind::new(42);
        assert_eq!(first.secret(), second.secret(), "same seed, same code");
        assert_eq!(first.rng_state(), second.rng_state());
        for seed in 0..100u64 {
            let game = Mastermind::new(seed);
            assert!(
                game.secret().iter().all(|&colour| colour < NUM_COLORS),
                "seed {seed} dealt an out-of-range colour"
            );
        }
    }

    #[test]
    fn fresh_state_is_deterministic_and_deals_a_new_code() {
        // Deterministic for these parameters: seed 11 deals [3, 1, 3, 2]
        // and the (123, 3) restart stream deals [5, 3, 5, 0] first try,
        // so the differs-assertion below is exact, not probabilistic.
        let game = Mastermind::new(11);
        let first = game.fresh_state(123, 3);
        let second = game.fresh_state(123, 3);
        assert_eq!(first.secret(), second.secret());
        assert_eq!(first.rng_state(), second.rng_state());
        assert_ne!(first.secret(), game.secret(), "restart must deal a new code");
        assert_eq!(first.guesses_used(), 0);
        assert_eq!(first.outcome(), Outcome::Ongoing);
        // And a different restart count derives a different stream.
        assert_ne!(game.fresh_state(123, 3).rng_state(), game.fresh_state(123, 4).rng_state());
    }
}
