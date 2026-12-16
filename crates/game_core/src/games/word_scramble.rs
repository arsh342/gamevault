//! Word Scramble: unscramble the shown letters into a word.
//!
//! # Rules
//! - One seat (solo). A word is picked from the embedded list at
//!   construction and shown as a scrambled row of letter tiles.
//! - Swapping tiles is free and unlimited. The player wins only by
//!   pressing Check ([`WordScrambleMove::Submit`]) while the tiles spell
//!   the answer: arriving at the correct arrangement by swapping alone
//!   does not win. Each wrong Check costs one strike; [`MAX_WRONG`]
//!   wrong submits loses.
//!
//! # Moves
//! [`WordScrambleMove::Submit`] is code `0`; `Swap(from, to)` is code
//! `1 + from * 8 + to` (canonical form `from < to` in `legal_moves`).
//! Decoding only checks the packing (`code - 1 < 64`); whether both
//! positions exist in the current word is a legality question.
//!
//! # Dice and replay
//!
//! The word pick and the scramble happen only in [`WordScramble::new`]
//! and [`Rules::fresh_state`], from a SplitMix64 generator whose state
//! is carried in the game state (like Hangman's word pick), so a
//! position plus its move log rebuilds byte-for-byte. Play consumes no
//! RNG. The finaliser constants match `crate::rng::derive_seed`; it is
//! not `crate::rng::GameRng`, whose ChaCha8 mid-stream state cannot be
//! carried in a single `u64`.

use crate::rng::derive_seed;
use crate::rules::{Outcome, Rules, Seat};
use std::collections::HashMap;
use std::sync::OnceLock;

/// Wrong submits that lose the game.
pub const MAX_WRONG: u8 = 3;

/// Longest word in the embedded list; the answer/tile capacity.
pub const MAX_WORD_LEN: usize = 8;

/// Fixed seed for [`WordScramble::default`]: games constructed without an
/// explicit seed (tests, defaults) still get a deterministic word.
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

const WORD_LIST: &str = include_str!("../../data/word_scramble/word_scramble_words.txt");

/// A move in Word Scramble: swap two tiles, or check the arrangement.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub enum WordScrambleMove {
    /// Check the current arrangement: wins iff the tiles spell the
    /// answer, otherwise costs one wrong submit. Code `0`.
    Submit,
    /// Swap the tiles at positions `from` and `to`. The generated form
    /// is canonical (`from < to`); code `1 + from * 8 + to`.
    Swap(u8, u8),
}

/// The word's bytes in sorted order (its anagram signature).
fn sorted_letters(word: &str) -> Vec<u8> {
    let mut bytes: Vec<u8> = word.bytes().collect();
    bytes.sort_unstable();
    bytes
}

/// Whether the word uses at least two distinct letters (a one-letter
/// word can never be scrambled away from itself).
fn has_two_distinct_letters(word: &str) -> bool {
    let mut distinct = 0usize;
    let mut seen = [false; 26];
    for b in word.bytes() {
        if b.is_ascii_lowercase() && !seen[(b - b'a') as usize] {
            seen[(b - b'a') as usize] = true;
            distinct += 1;
            if distinct >= 2 {
                return true;
            }
        }
    }
    false
}

/// The word pool, built once and cached. Only well-formed entries count:
/// 4–8 lowercase ASCII letters with at least two distinct letters, and
/// anagram-unique (its sorted letters occur for no other pool word, so
/// a scramble never admits a second correct answer).
pub(crate) fn word_pool() -> &'static [&'static str] {
    static POOL: OnceLock<Vec<&'static str>> = OnceLock::new();
    POOL.get_or_init(|| {
        let candidates: Vec<&'static str> = WORD_LIST
            .lines()
            .map(str::trim)
            .filter(|word| {
                (4..=MAX_WORD_LEN).contains(&word.len())
                    && word.bytes().all(|b| b.is_ascii_lowercase())
                    && has_two_distinct_letters(word)
            })
            .collect();
        let mut signature_counts: HashMap<Vec<u8>, usize> = HashMap::new();
        for word in &candidates {
            *signature_counts.entry(sorted_letters(word)).or_insert(0) += 1;
        }
        candidates
            .into_iter()
            .filter(|word| signature_counts.get(&sorted_letters(word)) == Some(&1))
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

/// Scramble `answer` by Fisher–Yates over letter indices, reshuffling
/// (at most 100 attempts, then rotating by 1, 2, …) while the result
/// still spells the answer. Duplicate letters can make a non-identity
/// permutation spell the answer, so the comparison is on letters.
fn scramble(answer: &[u8], rng_state: &mut u64) -> [u8; MAX_WORD_LEN] {
    let len = answer.len();
    let mut tiles = [0u8; MAX_WORD_LEN];
    for _attempt in 0..100 {
        let mut indices = [0usize; MAX_WORD_LEN];
        for (slot, index) in indices.iter_mut().take(len).enumerate() {
            *index = slot;
        }
        for i in (1..len).rev() {
            let j = (next_u64(rng_state) % (i as u64 + 1)) as usize;
            indices.swap(i, j);
        }
        for (slot, &index) in indices.iter().take(len).enumerate() {
            tiles[slot] = answer[index];
        }
        if tiles[..len] != *answer {
            return tiles;
        }
    }
    // Rotation fallback: rotating a string by 1 can only spell itself
    // when every letter is the same, which the pool filter excludes;
    // the wider shift range keeps this total regardless.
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

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub struct WordScramble {
    /// The answer word, lowercase ASCII, padded with zeroes past
    /// `word_length`.
    answer: [u8; MAX_WORD_LEN],
    word_length: u8,
    /// The current letter order, by position, padded with zeroes past
    /// `word_length`.
    tiles: [u8; MAX_WORD_LEN],
    /// Wrong submits so far.
    wrong: u8,
    /// Set only by a correct [`WordScrambleMove::Submit`]. Winning is
    /// derived from this flag, not from the arrangement alone, so
    /// swapping into the answer without checking still plays on.
    submitted_correct: bool,
    /// SplitMix64 state, advanced at construction to pick the word and
    /// scramble it; play consumes no RNG.
    rng_state: u64,
}

impl Default for WordScramble {
    fn default() -> Self {
        Self::new(DEFAULT_SEED)
    }
}

impl WordScramble {
    /// New game whose word is picked from `seed` by one SplitMix64 step
    /// and scrambled by continued steps.
    pub fn new(seed: u64) -> Self {
        let words = word_pool();
        let mut rng_state = seed;
        let idx = (next_u64(&mut rng_state) % words.len() as u64) as usize;
        let word = words[idx].as_bytes();
        debug_assert!((4..=MAX_WORD_LEN).contains(&word.len()));
        let mut answer = [0u8; MAX_WORD_LEN];
        answer[..word.len()].copy_from_slice(word);
        let tiles = scramble(word, &mut rng_state);
        Self {
            answer,
            word_length: word.len() as u8,
            tiles,
            wrong: 0,
            submitted_correct: false,
            rng_state,
        }
    }

    /// The answer word (lowercase ASCII bytes). For the FFI reveal once
    /// the game is over; the board view hides it while play continues.
    pub fn answer(&self) -> &[u8] {
        &self.answer[..self.word_length as usize]
    }

    /// The current letter order, by position (lowercase ASCII bytes).
    pub fn tiles(&self) -> &[u8] {
        &self.tiles[..self.word_length as usize]
    }

    pub fn word_length(&self) -> u8 {
        self.word_length
    }

    /// Wrong submits so far.
    pub fn wrong(&self) -> u8 {
        self.wrong
    }

    /// Wrong submits that lose the game ([`MAX_WRONG`]).
    pub fn max_wrong(&self) -> u8 {
        MAX_WRONG
    }

    /// Whether the tiles currently spell the answer. This alone does
    /// not win the game — a correct submit is also required.
    pub fn is_correct_arrangement(&self) -> bool {
        self.tiles() == self.answer()
    }

    /// Whether a correct submit has been made (the win flag).
    pub fn submitted_correct(&self) -> bool {
        self.submitted_correct
    }

    /// Current SplitMix64 state (advanced only at construction/restart;
    /// word choice and scrambling never happen during play).
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }
}

impl Rules for WordScramble {
    type Move = WordScrambleMove;

    fn seats(&self) -> u8 {
        1
    }

    fn to_move(&self) -> Seat {
        0
    }

    fn legal_moves(&self, out: &mut Vec<WordScrambleMove>) {
        if self.outcome().is_over() {
            return;
        }
        out.push(WordScrambleMove::Submit);
        for from in 0..self.word_length {
            for to in (from + 1)..self.word_length {
                out.push(WordScrambleMove::Swap(from, to));
            }
        }
    }

    fn apply(&mut self, mv: WordScrambleMove) {
        if self.outcome().is_over() {
            return;
        }
        if let WordScrambleMove::Swap(from, to) = mv {
            if from == to || from >= self.word_length || to >= self.word_length {
                return;
            }
        }
        debug_assert!(self.is_legal(mv), "illegal word scramble move {mv:?} in {self:?}");
        match mv {
            WordScrambleMove::Submit => {
                if self.is_correct_arrangement() {
                    self.submitted_correct = true;
                } else {
                    self.wrong = self.wrong.saturating_add(1);
                }
            }
            WordScrambleMove::Swap(from, to) => {
                self.tiles.swap(from as usize, to as usize);
            }
        }
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // Each restart deals a new word (never the current game's word),
        // deriving the pick from the restart count as Hangman does.
        for attempt in 0..1000u64 {
            let candidate = WordScramble::new(derive_seed(
                seed,
                games_started.wrapping_mul(1000).wrapping_add(attempt),
            ));
            if candidate.answer() != self.answer() {
                return candidate;
            }
        }
        WordScramble::new(derive_seed(seed, games_started))
    }

    fn outcome(&self) -> Outcome {
        if self.submitted_correct {
            Outcome::Won(0)
        } else if self.wrong >= MAX_WRONG {
            Outcome::Lost(0)
        } else {
            Outcome::Ongoing
        }
    }

    fn is_legal(&self, mv: WordScrambleMove) -> bool {
        if self.outcome().is_over() {
            return false;
        }
        match mv {
            WordScrambleMove::Submit => true,
            WordScrambleMove::Swap(from, to) => {
                from != to && from < self.word_length && to < self.word_length
            }
        }
    }

    fn encode_move(&self, mv: WordScrambleMove) -> u32 {
        match mv {
            WordScrambleMove::Submit => 0,
            WordScrambleMove::Swap(from, to) => 1 + u32::from(from) * 8 + u32::from(to),
        }
    }

    fn decode_move(&self, code: u32) -> Option<WordScrambleMove> {
        // State-independent packing check only: positions at or past
        // `word_length` decode fine and are rejected by `is_legal`.
        if code == 0 {
            return Some(WordScrambleMove::Submit);
        }
        let packed = code - 1;
        (packed < 64).then_some(WordScrambleMove::Swap((packed / 8) as u8, (packed % 8) as u8))
    }

    fn move_squares(&self, mv: WordScrambleMove) -> Vec<u8> {
        match mv {
            WordScrambleMove::Submit => Vec::new(),
            WordScrambleMove::Swap(from, to) => vec![from, to],
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Swap tiles (through `apply`) until they spell the answer.
    fn arrange_to_answer(g: &mut WordScramble) {
        for i in 0..g.word_length() {
            if g.tiles()[i as usize] == g.answer()[i as usize] {
                continue;
            }
            let j = (i + 1..g.word_length())
                .find(|&j| g.tiles()[j as usize] == g.answer()[i as usize])
                .expect("the tiles are a permutation of the answer");
            g.apply(WordScrambleMove::Swap(i, j));
        }
        assert!(g.is_correct_arrangement());
    }

    #[test]
    fn pool_words_are_anagram_unique_and_4_to_8_letters() {
        let raw: Vec<&str> =
            WORD_LIST.lines().map(str::trim).filter(|word| !word.is_empty()).collect();
        assert!(raw.len() >= 100, "the pool must be substantial, got {}", raw.len());
        let mut signatures = std::collections::HashSet::new();
        for word in &raw {
            assert!((4..=MAX_WORD_LEN).contains(&word.len()), "{word:?} must be 4..=8 letters");
            assert!(
                word.bytes().all(|b| b.is_ascii_lowercase()),
                "{word:?} must be lowercase ASCII"
            );
            assert!(
                has_two_distinct_letters(word),
                "{word:?} must use at least two distinct letters"
            );
            assert!(
                signatures.insert(sorted_letters(word)),
                "{word:?} shares its letters with another pool word"
            );
        }
        // The runtime pool is exactly the file's well-formed entries.
        assert_eq!(word_pool(), raw.as_slice());
    }

    #[test]
    fn scramble_is_a_permutation_of_answer_and_not_equal_to_it() {
        for seed in 0..100u64 {
            let g = WordScramble::new(seed);
            assert_eq!(g.tiles().len(), g.word_length() as usize);
            assert_eq!(g.answer().len(), g.word_length() as usize);
            assert!((4..=MAX_WORD_LEN).contains(&(g.word_length() as usize)));
            let mut tiles = g.tiles().to_vec();
            let mut answer = g.answer().to_vec();
            tiles.sort_unstable();
            answer.sort_unstable();
            assert_eq!(tiles, answer, "seed {seed}: tiles permute the answer");
            assert_ne!(g.tiles(), g.answer(), "seed {seed}: scramble differs from the answer");
            assert_eq!(g.outcome(), Outcome::Ongoing);
            assert_eq!(g.wrong(), 0);
        }
    }

    #[test]
    fn swap_exchanges_positions_and_is_its_own_inverse() {
        let mut g = WordScramble::new(7);
        let len = g.word_length();
        let (from, to) = (0..len)
            .flat_map(|a| (a + 1..len).map(move |b| (a, b)))
            .find(|&(a, b)| g.tiles()[a as usize] != g.tiles()[b as usize])
            .expect("some pair of tiles shows different letters");
        let before = g.tiles().to_vec();
        let mv = WordScrambleMove::Swap(from, to);
        assert!(g.is_legal(mv));
        g.apply(mv);
        assert_eq!(g.tiles()[from as usize], before[to as usize]);
        assert_eq!(g.tiles()[to as usize], before[from as usize]);
        assert_eq!(g.outcome(), Outcome::Ongoing, "swapping never wins by itself");
        g.apply(mv);
        assert_eq!(g.tiles(), before.as_slice(), "a second swap restores the order");
        assert_eq!(g.wrong(), 0, "swaps are free");
    }

    #[test]
    fn submit_wins_only_on_exact_arrangement() {
        let mut g = WordScramble::new(3);
        arrange_to_answer(&mut g);
        assert!(g.is_correct_arrangement());
        assert!(!g.submitted_correct());
        assert_eq!(
            g.outcome(),
            Outcome::Ongoing,
            "the correct arrangement without a submit is not a win yet"
        );
        assert!(g.is_legal(WordScrambleMove::Submit));
        g.apply(WordScrambleMove::Submit);
        assert!(g.submitted_correct());
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert_eq!(g.wrong(), 0, "a correct submit costs nothing");
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.is_empty(), "no moves after a win");
    }

    #[test]
    fn wrong_submits_count_and_lose_at_max() {
        let mut g = WordScramble::new(3);
        // The initial scramble never spells the answer, so each submit
        // below is wrong.
        for expected_wrong in 1..=MAX_WRONG {
            assert!(g.is_legal(WordScrambleMove::Submit));
            g.apply(WordScrambleMove::Submit);
            assert_eq!(g.wrong(), expected_wrong);
            if expected_wrong < MAX_WRONG {
                assert_eq!(g.outcome(), Outcome::Ongoing);
            }
        }
        assert_eq!(g.outcome(), Outcome::Lost(0));
        assert!(!g.is_legal(WordScrambleMove::Submit));
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.is_empty(), "no legal moves once lost");
        // Applying anything after the loss is a harmless no-op.
        let before = g;
        g.apply(WordScrambleMove::Submit);
        g.apply(WordScrambleMove::Swap(0, 1));
        assert_eq!(g, before);
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = WordScramble::new(1);
        let len = g.word_length();
        assert_eq!(g.encode_move(WordScrambleMove::Submit), 0);
        assert_eq!(g.decode_move(0), Some(WordScrambleMove::Submit));
        for from in 0..len {
            for to in 0..len {
                if from != to {
                    let mv = WordScrambleMove::Swap(from, to);
                    assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv));
                }
            }
        }
        // `from == to` packs and decodes, but is never legal or generated.
        assert_eq!(g.decode_move(1), Some(WordScrambleMove::Swap(0, 0)));
        assert!(!g.is_legal(WordScrambleMove::Swap(0, 0)));
        assert_eq!(g.decode_move(1 + 7 * 8 + 7), Some(WordScrambleMove::Swap(7, 7)));
        assert!(!g.is_legal(WordScrambleMove::Swap(7, 7)));
        // Packing bounds: `code - 1` must stay below 64.
        assert_eq!(g.decode_move(1 + 8 * 8), None);
        assert_eq!(g.decode_move(u32::MAX), None);
        // A position past this word's length decodes but is illegal.
        if len < 8 {
            assert_eq!(g.decode_move(1 + 7), Some(WordScrambleMove::Swap(0, 7)));
            assert!(!g.is_legal(WordScrambleMove::Swap(0, 7)));
        }
        // Legal moves are exactly Submit plus the canonical swaps.
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert_eq!(moves.first(), Some(&WordScrambleMove::Submit));
        assert!(
            moves.iter().all(|mv| matches!(mv, WordScrambleMove::Submit)
                || matches!(mv, WordScrambleMove::Swap(a, b) if a < b && *b < len)),
            "generated swaps are canonical and in range: {moves:?}"
        );
        assert_eq!(moves.len(), 1 + (len as usize) * (len as usize - 1) / 2);
    }

    #[test]
    fn fresh_state_new_word_same_rules() {
        let mut g = WordScramble::new(11);
        g.apply(WordScrambleMove::Submit); // one strike on the old game
        assert_eq!(g.wrong(), 1);
        let fresh = g.fresh_state(123, 3);
        assert_ne!(fresh.answer(), g.answer(), "a restart deals a different word");
        let again = g.fresh_state(123, 3);
        assert_eq!(fresh, again, "fresh_state is deterministic for its parameters");
        assert_eq!(fresh.seats(), 1);
        assert_eq!(fresh.to_move(), 0);
        assert_eq!(fresh.wrong(), 0, "the new game starts with no strikes");
        assert!(!fresh.submitted_correct());
        assert_eq!(fresh.outcome(), Outcome::Ongoing);
        assert_eq!(fresh.max_wrong(), MAX_WRONG);
        assert_ne!(fresh.tiles(), fresh.answer(), "the new game starts scrambled");
        let mut tiles = fresh.tiles().to_vec();
        let mut answer = fresh.answer().to_vec();
        tiles.sort_unstable();
        answer.sort_unstable();
        assert_eq!(tiles, answer);
    }

    #[test]
    fn deterministic_per_seed() {
        let first = WordScramble::new(42);
        let second = WordScramble::new(42);
        assert_eq!(first.answer(), second.answer(), "same seed, same word");
        assert_eq!(first.tiles(), second.tiles(), "same seed, same scramble");
        assert_eq!(first.rng_state(), second.rng_state());
        assert_eq!(first, second);
        let word = std::str::from_utf8(first.answer()).expect("answer is ASCII");
        assert!(word_pool().contains(&word), "{word:?} must come from the embedded list");
    }
}
