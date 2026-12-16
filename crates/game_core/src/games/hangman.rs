//! Hangman: guess the hidden word one letter at a time.
//!
//! # Rules
//! - One seat (solo). The answer is picked deterministically from the
//!   embedded word list at construction; the player guesses letters
//!   A–Z, each at most once.
//! - A correct guess reveals every occurrence of the letter; a wrong
//!   guess costs one miss. Six misses ([`MAX_MISSES`]) loses; revealing
//!   every letter wins.
//!
//! # Moves
//! A move is a letter index: `0` = a, …, `25` = z. Move codes are the
//! identity, so they cross the FFI boundary unchanged.
//!
//! # Dice and replay
//!
//! The word is chosen only in [`Hangman::new`] and [`Rules::fresh_state`],
//! from a SplitMix64 generator whose state is carried in the game state
//! (like Pig's dice), so a position plus its move log rebuilds
//! byte-for-byte. The finaliser constants match `crate::rng::derive_seed`;
//! it is not `crate::rng::GameRng`, whose ChaCha8 mid-stream state cannot
//! be carried in a single `u64`.

use crate::rng::{GameRng, derive_seed};
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};

/// Number of wrong guesses that loses the game.
pub const MAX_MISSES: u8 = 6;

/// Longest word in the embedded list; the answer capacity.
const MAX_WORD_LEN: usize = 10;

const WORD_LIST: &str = include_str!("../../data/hangman/hangman_words.txt");

/// The word pool, split once and cached. Only well-formed entries count:
/// 3–10 lowercase ASCII letters, one per line.
fn word_list() -> &'static [&'static str] {
    static WORDS: std::sync::OnceLock<Vec<&'static str>> = std::sync::OnceLock::new();
    WORDS.get_or_init(|| {
        WORD_LIST
            .lines()
            .map(str::trim)
            .filter(|word| {
                (3..=MAX_WORD_LEN).contains(&word.len())
                    && word.bytes().all(|b| b.is_ascii_lowercase())
            })
            .collect()
    })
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
pub struct Hangman {
    /// The answer word, lowercase ASCII, padded with zeroes past `answer_len`.
    answer: [u8; MAX_WORD_LEN],
    answer_len: u8,
    /// Letters guessed so far, by index (0 = a, …, 25 = z).
    guessed: [bool; 26],
    misses: u8,
    /// SplitMix64 state, advanced once at construction to pick the word.
    rng_state: u64,
}

impl Default for Hangman {
    fn default() -> Self {
        Self::new(0)
    }
}

impl Hangman {
    /// New game whose word is picked from `seed` by one SplitMix64 step.
    pub fn new(seed: u64) -> Self {
        let words = word_list();
        let mut rng_state = seed;
        let idx = (next_u64(&mut rng_state) % words.len() as u64) as usize;
        let word = words[idx].as_bytes();
        debug_assert!((3..=MAX_WORD_LEN).contains(&word.len()));
        let mut answer = [0u8; MAX_WORD_LEN];
        answer[..word.len()].copy_from_slice(word);
        Self { answer, answer_len: word.len() as u8, guessed: [false; 26], misses: 0, rng_state }
    }

    /// The answer word (lowercase ASCII bytes). For the FFI reveal once
    /// the game is over; the board view hides it while play continues.
    pub fn answer(&self) -> &[u8] {
        &self.answer[..self.answer_len as usize]
    }

    pub fn word_length(&self) -> u8 {
        self.answer_len
    }

    /// The reveal pattern: one byte per letter, `0` while hidden, else
    /// the (lowercase ASCII) answer byte.
    pub fn pattern(&self) -> Vec<u8> {
        self.answer()
            .iter()
            .map(|&b| if self.guessed[(b - b'a') as usize] { b } else { 0 })
            .collect()
    }

    /// Which letters have been guessed, by index (0 = a, …, 25 = z).
    pub fn guessed(&self) -> [bool; 26] {
        self.guessed
    }

    pub fn is_guessed(&self, letter: u8) -> bool {
        letter < 26 && self.guessed[letter as usize]
    }

    /// Wrong guesses so far.
    pub fn misses(&self) -> u8 {
        self.misses
    }

    /// Wrong guesses that lose the game ([`MAX_MISSES`]).
    pub fn max_misses(&self) -> u8 {
        MAX_MISSES
    }

    /// Current SplitMix64 state (the state the next word pick would
    /// advance from; word choice happens only at construction/restart).
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }

    fn all_revealed(&self) -> bool {
        self.answer().iter().all(|&b| self.guessed[(b - b'a') as usize])
    }
}

impl Rules for Hangman {
    type Move = u8;

    fn seats(&self) -> u8 {
        1
    }

    fn to_move(&self) -> Seat {
        0
    }

    fn legal_moves(&self, out: &mut Vec<u8>) {
        if self.outcome().is_over() {
            return;
        }
        out.extend((0..26u8).filter(|&i| !self.guessed[i as usize]));
    }

    fn apply(&mut self, mv: u8) {
        if self.outcome().is_over() || mv >= 26 || self.guessed[mv as usize] {
            return;
        }
        debug_assert!(self.is_legal(mv), "illegal hangman guess {mv} in {self:?}");
        self.guessed[mv as usize] = true;
        if !self.answer().contains(&(b'a' + mv)) {
            self.misses = self.misses.saturating_add(1);
        }
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // Each restart deals a new word (never the initial game's word),
        // deriving the pick from the restart count as WordHunch does.
        for attempt in 0..1000u64 {
            let candidate = Hangman::new(derive_seed(
                seed,
                games_started.wrapping_mul(1000).wrapping_add(attempt),
            ));
            if candidate.answer() != self.answer() {
                return candidate;
            }
        }
        Hangman::new(derive_seed(seed, games_started))
    }

    fn outcome(&self) -> Outcome {
        if self.all_revealed() {
            Outcome::Won(0)
        } else if self.misses >= MAX_MISSES {
            Outcome::Lost(0)
        } else {
            Outcome::Ongoing
        }
    }

    fn is_legal(&self, mv: u8) -> bool {
        mv < 26 && !self.guessed[mv as usize] && !self.outcome().is_over()
    }

    fn encode_move(&self, mv: u8) -> u32 {
        mv as u32
    }

    fn decode_move(&self, code: u32) -> Option<u8> {
        (code < 26).then_some(code as u8)
    }
}

impl AiPlayer for Hangman {
    // Hangman is solo; there's no AI. Return a legal guess instead of a
    // dummy illegal move so an AI seat can never panic Session::play_ai
    // (the FFI layer rejects AI seats for Hangman regardless).
    fn choose_move(&self, _difficulty: Difficulty, _rng: &mut GameRng) -> u8 {
        let mut legal = Vec::new();
        self.legal_moves(&mut legal);
        legal.first().copied().unwrap_or(0)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn letter_index(byte: u8) -> u8 {
        byte - b'a'
    }

    /// Distinct letter indices in the answer, in alphabetical order.
    fn answer_letters(g: &Hangman) -> Vec<u8> {
        let mut letters: Vec<u8> = g.answer().iter().map(|&b| letter_index(b)).collect();
        letters.sort_unstable();
        letters.dedup();
        letters
    }

    /// Letter indices that do not occur in the answer.
    fn absent_letters(g: &Hangman) -> Vec<u8> {
        let present = answer_letters(g);
        (0..26u8).filter(|i| !present.contains(i)).collect()
    }

    #[test]
    fn word_pick_is_deterministic_for_a_fixed_seed() {
        let first = Hangman::new(42);
        let second = Hangman::new(42);
        assert_eq!(first.answer(), second.answer(), "same seed, same word");
        assert_eq!(first.rng_state(), second.rng_state());
        let word = std::str::from_utf8(first.answer()).expect("answer is ASCII");
        assert!(word_list().contains(&word), "{word:?} must come from the embedded list");
        assert!((3..=MAX_WORD_LEN).contains(&(first.word_length() as usize)));
    }

    #[test]
    fn correct_guess_reveals_every_occurrence() {
        // Find a game whose word repeats a letter, so one guess must
        // reveal more than one position.
        let (mut g, repeated) = (0..500u64)
            .find_map(|seed| {
                let game = Hangman::new(seed);
                let bytes = game.answer();
                bytes
                    .iter()
                    .position(|&b| bytes.iter().filter(|&&x| x == b).count() > 1)
                    .map(|pos| (game, letter_index(bytes[pos])))
            })
            .expect("some seed deals a word with a repeated letter");
        assert!(g.is_legal(repeated));
        g.apply(repeated);
        let letter = b'a' + repeated;
        for (placed, &expected) in g.pattern().iter().zip(g.answer().iter()) {
            if expected == letter {
                assert_eq!(*placed, letter, "every occurrence is revealed");
            } else {
                assert_eq!(*placed, 0, "other letters stay hidden");
            }
        }
        assert_eq!(g.misses(), 0, "a correct guess costs no miss");
        assert!(g.guessed()[repeated as usize]);
    }

    #[test]
    fn wrong_guess_costs_one_miss_and_reveals_nothing() {
        let mut g = Hangman::new(7);
        let wrong = absent_letters(&g)[0];
        assert!(g.is_legal(wrong));
        g.apply(wrong);
        assert_eq!(g.misses(), 1);
        assert!(g.pattern().iter().all(|&b| b == 0), "nothing is revealed");
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert!(g.guessed()[wrong as usize]);
    }

    #[test]
    fn duplicate_guess_is_illegal() {
        let mut g = Hangman::new(7);
        let letter = absent_letters(&g)[0];
        g.apply(letter);
        assert!(!g.is_legal(letter), "a guessed letter cannot be guessed again");
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(!moves.contains(&letter));
        // Re-applying changes nothing (and cannot double the miss).
        let before = g;
        g.apply(letter);
        assert_eq!(g, before);
    }

    #[test]
    fn win_at_full_reveal() {
        let mut g = Hangman::new(3);
        for letter in answer_letters(&g) {
            assert!(g.is_legal(letter));
            g.apply(letter);
        }
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert_eq!(g.pattern(), g.answer().to_vec());
        assert!(!g.is_legal(absent_letters(&g)[0]), "no moves after a win");
    }

    #[test]
    fn loss_at_six_misses() {
        let mut g = Hangman::new(3);
        let wrong = absent_letters(&g);
        assert!(wrong.len() >= MAX_MISSES as usize);
        for &letter in &wrong[..MAX_MISSES as usize] {
            assert!(g.is_legal(letter));
            g.apply(letter);
        }
        assert_eq!(g.misses(), MAX_MISSES);
        assert_eq!(g.outcome(), Outcome::Lost(0));
        assert!(g.pattern().iter().all(|&b| b == 0));
        // A seventh guess is a harmless no-op, not a panic or an extra miss.
        let before = g;
        g.apply(wrong[MAX_MISSES as usize]);
        assert_eq!(g, before);
    }

    #[test]
    fn fresh_state_is_deterministic_for_the_same_parameters() {
        // Which word a restart deals depends on the seed and restart
        // count, so assert determinism rather than a particular word.
        let g = Hangman::new(11);
        let first = g.fresh_state(123, 3);
        let second = g.fresh_state(123, 3);
        assert_eq!(first.answer(), second.answer());
        assert_eq!(first.rng_state(), second.rng_state());
        // And a different restart count derives a different stream.
        assert_ne!(g.fresh_state(123, 3).rng_state(), g.fresh_state(123, 4).rng_state());
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = Hangman::new(1);
        for letter in 0..26u8 {
            assert_eq!(g.decode_move(g.encode_move(letter)), Some(letter));
        }
        assert_eq!(g.decode_move(26), None);
        assert_eq!(g.decode_move(u32::MAX), None);
        assert!(!g.is_legal(26), "letters run 0..26 (a..z)");
    }
}
