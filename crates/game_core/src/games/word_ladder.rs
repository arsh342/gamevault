//! Word Ladder: change one letter at a time from the start word to the
//! target word.
//!
//! # Rules
//! - One seat (solo). The start and target words are shown; both are
//!   4-letter dictionary words at BFS distance 3–5 over the dictionary
//!   graph (edges join words differing in exactly one letter), so every
//!   deal is solvable in its `par` steps.
//! - Each submission must be a dictionary word differing from the current
//!   word in exactly one position, and must not repeat a word already used
//!   this game (the start word counts as used). Reaching the target wins;
//!   exhausting [`MAX_STEPS`] submissions without reaching it loses.
//! - A dead-end position (no legal step, target not reached, steps left)
//!   is not an automatic loss: the player escapes with session undo.
//!   There is no pass or hint move in v1.
//!
//! # Moves
//! A move is the submitted word packed into a `u32`, five bits per letter:
//! `code = Σ (letter_i - b'a' + 1) << (5*i)` for `i` in `0..LEN`
//! (letter codes 1–26 in slots 0–3; slot 0 is the first letter and sits in
//! the lowest bits). `encode_move` is the identity on these codes;
//! `decode_move` accepts exactly the codes whose four slots are each
//! 1–26 and whose bits above bit 20 are zero (the WordHunch packing
//! shape, low-slot-first). Dictionary/Hamming/used checks happen in
//! [`Rules::is_legal`], not in decoding.
//!
//! # Restart and replay
//! The start/target pair is picked only in [`WordLadder::new`] and
//! [`Rules::fresh_state`], by one SplitMix64 step over the sorted
//! candidate-pair list, from a state carried in the game (the same step
//! and finaliser as Pig's dice and Hangman's word pick — never
//! `crate::rng::GameRng`, whose ChaCha8 mid-stream state cannot be
//! carried in a `u64`). Play itself consumes no RNG, so a position plus
//! its move log rebuilds byte-for-byte. The candidate list is cached in
//! a `OnceLock`; it is a pure function of the embedded dictionary, so
//! caching it does not affect replay.

use std::collections::VecDeque;

use crate::rng::derive_seed;
use crate::rules::{Outcome, Rules, Seat};

/// Letters per word. Fixed by the embedded dictionary.
pub const LEN: usize = 4;

/// Submissions allowed per game (the start word is not a submission).
/// Reaching the target on the 12th submission still wins.
pub const MAX_STEPS: u8 = 12;

/// Seed [`WordLadder::default`] deals from (the Pig `DEFAULT_SEED` value).
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

/// Capacity of the used-word history: the start word plus every submission.
const USED_CAPACITY: usize = MAX_STEPS as usize + 1;

const WORD_LIST: &str = include_str!("../../data/word_ladder/word_ladder_words.txt");

/// The dictionary: well-formed entries only (4 lowercase ASCII letters),
/// sorted alphabetically and deduplicated, split once and cached.
fn word_list() -> &'static [&'static str] {
    static WORDS: std::sync::OnceLock<Vec<&'static str>> = std::sync::OnceLock::new();
    WORDS
        .get_or_init(|| {
            let mut words: Vec<&'static str> = WORD_LIST
                .lines()
                .map(str::trim)
                .filter(|word| word.len() == LEN && word.bytes().all(|b| b.is_ascii_lowercase()))
                .collect();
            words.sort_unstable();
            words.dedup();
            words
        })
        .as_slice()
}

/// Next SplitMix64 output, advancing `rng_state` (verbatim Hangman step).
fn next_u64(rng_state: &mut u64) -> u64 {
    *rng_state = rng_state.wrapping_add(0x9E37_79B9_7F4A_7C15);
    let mut z = *rng_state;
    z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    z ^ (z >> 31)
}

/// True iff `a` and `b` differ in exactly one position.
fn hamming_one(a: &[u8], b: &[u8]) -> bool {
    a.len() == b.len() && a.iter().zip(b).filter(|(x, y)| x != y).count() == 1
}

/// Packs a 4-letter lowercase word into its move code (see module docs).
pub fn pack_word(word: &[u8; LEN]) -> u32 {
    debug_assert!(
        word.iter().all(|b| b.is_ascii_lowercase()),
        "word ladder move letters must be lowercase a-z: {word:?}"
    );
    let mut code: u32 = 0;
    for (i, &b) in word.iter().enumerate() {
        code |= u32::from(b.wrapping_sub(b'a') + 1) << (5 * i);
    }
    code
}

/// Unpacks a move code into its 4 lowercase letters, or `None` when any
/// slot is outside 1–26 or any bit at or above bit 20 is set.
pub fn unpack_word(code: u32) -> Option<[u8; LEN]> {
    if code >> (5 * LEN) != 0 {
        return None;
    }
    let mut word = [0u8; LEN];
    for i in 0..LEN {
        let slot = ((code >> (5 * i)) & 0x1F) as u8;
        if !(1..=26).contains(&slot) {
            return None;
        }
        word[i] = b'a' + slot - 1;
    }
    Some(word)
}

/// Ordered candidate pairs `(start, target, distance)` with BFS distance
/// 3–5 over the dictionary graph, in lexicographic order (the dictionary
/// is sorted, and pairs are enumerated start-major, target-minor).
/// Computed once and cached; pure function of the embedded word list.
fn candidate_pairs() -> &'static [(usize, usize, u8)] {
    static PAIRS: std::sync::OnceLock<Vec<(usize, usize, u8)>> = std::sync::OnceLock::new();
    PAIRS
        .get_or_init(|| {
            let words = word_list();
            // Adjacency: dictionary words at Hamming distance exactly 1.
            let mut adjacency: Vec<Vec<usize>> = vec![Vec::new(); words.len()];
            for i in 0..words.len() {
                for j in (i + 1)..words.len() {
                    if hamming_one(words[i].as_bytes(), words[j].as_bytes()) {
                        adjacency[i].push(j);
                        adjacency[j].push(i);
                    }
                }
            }
            let mut pairs = Vec::new();
            let mut distance = vec![-1i32; words.len()];
            let mut queue: VecDeque<usize> = VecDeque::new();
            for start in 0..words.len() {
                distance.fill(-1);
                distance[start] = 0;
                queue.clear();
                queue.push_back(start);
                while let Some(u) = queue.pop_front() {
                    for &v in &adjacency[u] {
                        if distance[v] < 0 {
                            distance[v] = distance[u] + 1;
                            queue.push_back(v);
                        }
                    }
                }
                for (target, &dist) in distance.iter().enumerate() {
                    if (3..=5).contains(&dist) {
                        pairs.push((start, target, dist as u8));
                    }
                }
            }
            pairs
        })
        .as_slice()
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub struct WordLadder {
    start_w: [u8; LEN],
    target: [u8; LEN],
    current: [u8; LEN],
    /// Words visited this game, start word at index 0; only the first
    /// `used_len` entries are meaningful (the rest are zero-padded).
    used: [[u8; LEN]; USED_CAPACITY],
    /// Length of the used history, start word included (`1..=13`).
    used_len: u8,
    /// Optimal ladder length (submissions) for this deal.
    par: u8,
    /// SplitMix64 state, advanced once at construction to pick the pair.
    rng_state: u64,
}

impl Default for WordLadder {
    fn default() -> Self {
        Self::new(DEFAULT_SEED)
    }
}

impl WordLadder {
    /// New game whose (start, target) pair is picked from `seed` by one
    /// SplitMix64 step over the candidate pairs at BFS distance 3–5.
    pub fn new(seed: u64) -> Self {
        let words = word_list();
        let candidates = candidate_pairs();
        debug_assert!(
            !candidates.is_empty(),
            "word ladder dictionary must contain a distance 3-5 pair"
        );
        let mut rng_state = seed;
        let (start_idx, target_idx, par) = if candidates.is_empty() {
            // Unreachable with the shipped dictionary (the candidate test
            // pins it); deal the first two words rather than panic.
            (0, 1, 1)
        } else {
            let pick = (next_u64(&mut rng_state) % candidates.len() as u64) as usize;
            candidates[pick]
        };
        let to_word = |idx: usize| {
            <[u8; LEN]>::try_from(words[idx].as_bytes()).expect("dictionary words are LEN letters")
        };
        let start_w = to_word(start_idx);
        let target = to_word(target_idx);
        let mut used = [[0u8; LEN]; USED_CAPACITY];
        used[0] = start_w;
        Self { start_w, target, current: start_w, used, used_len: 1, par, rng_state }
    }

    /// The current word (lowercase ASCII bytes).
    pub fn current(&self) -> &[u8] {
        &self.current
    }

    /// The goal word (lowercase ASCII bytes). Public — it is the point
    /// of the game.
    pub fn target(&self) -> &[u8] {
        &self.target
    }

    /// The first word of this deal (lowercase ASCII bytes).
    pub fn start(&self) -> &[u8] {
        &self.start_w
    }

    /// Optimal ladder length (submissions) for this deal.
    pub fn par(&self) -> u8 {
        self.par
    }

    /// Submissions allowed per game ([`MAX_STEPS`]).
    pub fn max_steps(&self) -> u8 {
        MAX_STEPS
    }

    /// Submissions used so far (`used_len - 1`, the start word included).
    pub fn steps_used(&self) -> u8 {
        self.used_len.saturating_sub(1)
    }

    /// Words visited this game, start word first, in order.
    pub fn used_words(&self) -> Vec<String> {
        self.used[..self.used_len as usize]
            .iter()
            .map(|word| std::str::from_utf8(word).unwrap_or_default().to_owned())
            .collect()
    }

    /// The full dictionary, alphabetical (the FFI puts it in the board
    /// view so the UI can pre-validate submissions; the core remains
    /// the authority via [`WordLadder::is_valid_step`]).
    pub fn dictionary(&self) -> Vec<String> {
        word_list().iter().map(|word| (*word).to_owned()).collect()
    }

    /// True iff `word` is a dictionary word one letter away from the
    /// current word that has not been used this game. (Game-over is not
    /// checked here; [`Rules::is_legal`] adds that.)
    pub fn is_valid_step(&self, word: &[u8]) -> bool {
        if word.len() != LEN || !hamming_one(word, &self.current) {
            return false;
        }
        let Ok(word) = std::str::from_utf8(word) else {
            return false;
        };
        word_list().contains(&word)
            && !self.used[..self.used_len as usize]
                .iter()
                .any(|used| used.as_slice() == word.as_bytes())
    }

    /// Current SplitMix64 state (advanced once at construction to pick
    /// the pair; play consumes no RNG).
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }
}

impl Rules for WordLadder {
    /// The submitted word packed 5 bits/letter (see module docs).
    type Move = u32;

    fn seats(&self) -> u8 {
        1
    }

    fn to_move(&self) -> Seat {
        0
    }

    fn legal_moves(&self, out: &mut Vec<u32>) {
        if self.outcome().is_over() {
            return;
        }
        for word in word_list() {
            let bytes = word.as_bytes();
            if self.is_valid_step(bytes) {
                let word: &[u8; LEN] = bytes.try_into().expect("dictionary words are LEN letters");
                out.push(pack_word(word));
            }
        }
    }

    fn apply(&mut self, mv: u32) {
        if self.outcome().is_over() {
            return;
        }
        debug_assert!(self.is_legal(mv), "illegal word ladder step {mv} in {self:?}");
        let Some(word) = unpack_word(mv) else {
            return;
        };
        if !self.is_valid_step(&word) {
            return;
        }
        // `is_valid_step` passed, so the game is ongoing and steps used
        // is below the cap: there is always a free slot for this word.
        debug_assert!((self.used_len as usize) < self.used.len());
        if (self.used_len as usize) >= self.used.len() {
            return;
        }
        self.used[self.used_len as usize] = word;
        self.used_len += 1;
        self.current = word;
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // Each restart deals a new pair (never the current game's pair),
        // deriving the pick from the restart count as Hangman does.
        for attempt in 0..1000u64 {
            let candidate = WordLadder::new(derive_seed(
                seed,
                games_started.wrapping_mul(1000).wrapping_add(attempt),
            ));
            if candidate.start_w != self.start_w || candidate.target != self.target {
                return candidate;
            }
        }
        WordLadder::new(derive_seed(seed, games_started))
    }

    fn outcome(&self) -> Outcome {
        // Win first: reaching the target on the 12th submission wins.
        if self.current == self.target {
            Outcome::Won(0)
        } else if self.steps_used() >= MAX_STEPS {
            Outcome::Lost(0)
        } else {
            Outcome::Ongoing
        }
    }

    fn is_legal(&self, mv: u32) -> bool {
        !self.outcome().is_over() && unpack_word(mv).is_some_and(|word| self.is_valid_step(&word))
    }

    fn encode_move(&self, mv: u32) -> u32 {
        mv
    }

    fn decode_move(&self, code: u32) -> Option<u32> {
        unpack_word(code).map(|_| code)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::{HashSet, VecDeque};

    fn as_str(word: &[u8]) -> &str {
        std::str::from_utf8(word).expect("game words are ASCII")
    }

    /// A game staged white-box at `current` with the given head target
    /// and used history (`used[0]` is the start word by convention).
    fn staged(current: &[u8; LEN], target: &[u8; LEN], used: &[[u8; LEN]]) -> WordLadder {
        let mut game = WordLadder::new(0);
        game.current = *current;
        game.target = *target;
        game.used = [[0u8; LEN]; USED_CAPACITY];
        for (slot, word) in game.used.iter_mut().zip(used.iter()) {
            *slot = *word;
        }
        game.used_len = used.len() as u8;
        game
    }

    /// Independent BFS distance over the dictionary graph (test-side
    /// recomputation, not the production candidate cache).
    fn bfs_distance(from: &str, to: &str) -> Option<u8> {
        let words = word_list();
        let mut distance: std::collections::HashMap<&str, u8> = std::collections::HashMap::new();
        let mut queue: VecDeque<&str> = VecDeque::new();
        distance.insert(from, 0);
        queue.push_back(from);
        while let Some(word) = queue.pop_front() {
            let dist = distance[word];
            if word == to {
                return Some(dist);
            }
            for &next in words {
                if !distance.contains_key(next) && hamming_one(word.as_bytes(), next.as_bytes()) {
                    distance.insert(next, dist + 1);
                    queue.push_back(next);
                }
            }
        }
        None
    }

    #[test]
    fn dictionary_file_is_well_formed() {
        let mut seen = HashSet::new();
        for line in WORD_LIST.lines() {
            let word = line.trim();
            if word.is_empty() {
                continue;
            }
            assert_eq!(word.len(), LEN, "{word:?} must be {LEN} letters");
            assert!(
                word.bytes().all(|b| b.is_ascii_lowercase()),
                "{word:?} must be lowercase ASCII letters"
            );
            assert!(seen.insert(word), "{word:?} must not repeat in the file");
        }
        assert!(seen.len() >= 20, "dictionary must not be threadbare");
        // The loader presents the same set, alphabetically.
        let loaded = word_list();
        assert_eq!(loaded.len(), seen.len());
        assert!(loaded.windows(2).all(|pair| pair[0] < pair[1]));
    }

    #[test]
    fn candidate_pairs_exist_and_have_distance_3_to_5() {
        let candidates = candidate_pairs();
        assert!(candidates.len() >= 20, "need at least 20 candidate pairs");
        let words = word_list();
        for &(start, target, dist) in candidates {
            assert!((3..=5).contains(&dist));
            assert_eq!(
                bfs_distance(words[start], words[target]),
                Some(dist),
                "stored distance for {} -> {}",
                words[start],
                words[target]
            );
        }
        // The seed-0 deal is one of the candidates, at its par distance.
        let game = WordLadder::new(0);
        assert!((3..=5).contains(&game.par()));
        assert_eq!(bfs_distance(as_str(game.start()), as_str(game.target())), Some(game.par()));
        assert!(candidates.contains(&(
            words.iter().position(|&w| w == as_str(game.start())).unwrap(),
            words.iter().position(|&w| w == as_str(game.target())).unwrap(),
            game.par(),
        )));
    }

    #[test]
    fn constructor_is_deterministic_per_seed() {
        for seed in [0u64, 1, 42, u64::MAX] {
            let first = WordLadder::new(seed);
            let second = WordLadder::new(seed);
            assert_eq!(first, second, "same seed, same deal");
            assert_eq!(first.rng_state(), second.rng_state());
            assert_ne!(first.start(), first.target());
            assert_eq!(first.current(), first.start());
            assert_eq!(first.steps_used(), 0);
            assert_eq!(first.outcome(), Outcome::Ongoing);
        }
        // Different seeds deal (almost surely) different pairs; at least
        // the dealt pairs vary across a seed scan (no fixed deal).
        let pairs: HashSet<([u8; LEN], [u8; LEN])> = (0..50u64)
            .map(|seed| {
                let game = WordLadder::new(seed);
                (
                    <[u8; LEN]>::try_from(game.start()).unwrap(),
                    <[u8; LEN]>::try_from(game.target()).unwrap(),
                )
            })
            .collect();
        assert!(pairs.len() > 1, "deals must vary with the seed");
    }

    #[test]
    fn legal_steps_are_exactly_hamming_one_dictionary_words() {
        let game = staged(b"cold", b"warm", &[*b"cold"]);
        let mut legal = Vec::new();
        game.legal_moves(&mut legal);
        let expected: Vec<u32> = word_list()
            .iter()
            .filter(|word| hamming_one(word.as_bytes(), b"cold") && **word != "cold")
            .map(|word| pack_word(&<[u8; LEN]>::try_from(word.as_bytes()).unwrap()))
            .collect();
        let mut legal_sorted = legal.clone();
        legal_sorted.sort_unstable();
        let mut expected_sorted = expected.clone();
        expected_sorted.sort_unstable();
        assert_eq!(legal_sorted, expected_sorted);
        assert!(!expected.is_empty(), "cold must have dictionary neighbours");
        for code in &legal {
            assert!(game.is_legal(*code));
        }
        // One letter different but not a dictionary word is illegal, as
        // is the current word itself (distance 0).
        assert!(!game.is_valid_step(b"cxld"));
        assert!(!game.is_valid_step(b"cold"));
        assert!(!game.is_legal(pack_word(b"cxld")));
    }

    #[test]
    fn used_words_are_excluded_from_legal_steps() {
        // At "cord" having visited cold -> cord: cold is a dictionary
        // neighbour but already used, so stepping back is illegal.
        let game = staged(b"cord", b"warm", &[*b"cold", *b"cord"]);
        assert!(hamming_one(b"cold", b"cord"));
        assert!(!game.is_valid_step(b"cold"), "used words cannot repeat");
        assert!(!game.is_legal(pack_word(b"cold")));
        let mut legal = Vec::new();
        game.legal_moves(&mut legal);
        assert!(!legal.contains(&pack_word(b"cold")));
        assert!(!legal.contains(&pack_word(b"cord")));
        // An unused neighbour is still offered.
        assert!(game.is_valid_step(b"card"));
        assert!(legal.contains(&pack_word(b"card")));
    }

    #[test]
    fn apply_advances_current_and_counts_step() {
        let mut game = staged(b"cold", b"warm", &[*b"cold"]);
        let code = pack_word(b"cord");
        assert!(game.is_legal(code));
        game.apply(code);
        assert_eq!(game.current(), b"cord");
        assert_eq!(game.steps_used(), 1);
        assert_eq!(game.used_words(), ["cold", "cord"]);
        assert_eq!(game.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn win_on_reaching_target_and_loss_at_cap() {
        // 11 steps used, at "cold", target "cord" one step away: the
        // 12th submission reaches the target and wins.
        let filler: Vec<[u8; LEN]> = word_list()
            .iter()
            .map(|word| <[u8; LEN]>::try_from(word.as_bytes()).unwrap())
            .filter(|word| word != b"cold" && word != b"cord")
            .take(11)
            .collect();
        let mut used = vec![*b"cold"];
        used.extend_from_slice(&filler);
        assert_eq!(used.len(), 12);
        let mut winning = staged(b"cold", b"cord", &used);
        assert_eq!(winning.steps_used(), 11);
        winning.apply(pack_word(b"cord"));
        assert_eq!(winning.steps_used(), MAX_STEPS);
        assert_eq!(winning.outcome(), Outcome::Won(0));

        // Same position, target elsewhere: the 12th submission spends
        // the last step without reaching "warm" and loses.
        let mut losing_used = vec![*b"cold"];
        losing_used.extend_from_slice(&filler);
        let mut losing = staged(b"cold", b"warm", &losing_used);
        losing.apply(pack_word(b"cord"));
        assert_eq!(losing.outcome(), Outcome::Lost(0));
        let mut legal = Vec::new();
        losing.legal_moves(&mut legal);
        assert!(legal.is_empty(), "no moves after a loss");
        // Applying after the loss is a harmless no-op (no panic, the
        // history does not grow past its capacity).
        let before = losing;
        losing.apply(pack_word(b"card"));
        assert_eq!(losing, before);
    }

    #[test]
    fn packed_word_round_trips() {
        let game = WordLadder::new(1);
        for word in [b"aaaa", b"zzzz", b"abce", b"cold", b"warm"] {
            let code = pack_word(word);
            assert_eq!(unpack_word(code), Some(*word));
            assert_eq!(game.encode_move(code), code);
            assert_eq!(game.decode_move(code), Some(code));
        }
        // Slot value 0 (padding) anywhere is not a word.
        assert_eq!(game.decode_move(0), None);
        assert_eq!(game.decode_move(1 | (1 << 5) | (1 << 15)), None);
        // Slot value 27 is past 'z'.
        assert_eq!(game.decode_move(27), None);
        assert_eq!(game.decode_move(27 << 10), None);
        // Any bit at or above bit 20 (slots are 4 x 5 = 20 bits) is invalid.
        assert_eq!(game.decode_move(1 << 20), None);
        assert_eq!(game.decode_move(u32::MAX), None);
        assert!(!game.is_legal(0));
        assert!(!game.is_legal(1 << 20));
    }

    #[test]
    fn slot_packing_matches_spec_example() {
        // "abce": a=1, b=2, c=3, e=5 ->
        // 1 + (2 << 5) + (3 << 10) + (5 << 15) = 166_977, by hand.
        let expected: u32 = 1 + (2 << 5) + (3 << 10) + (5 << 15);
        assert_eq!(expected, 166_977);
        assert_eq!(pack_word(b"abce"), expected);
        assert_eq!(unpack_word(expected), Some(*b"abce"));
        // Slot 0 is the first letter and sits in the lowest bits.
        assert_eq!(pack_word(b"baaa"), 2 + (1 << 5) + (1 << 10) + (1 << 15));
    }

    #[test]
    fn fresh_state_avoids_same_pair() {
        let game = WordLadder::new(7);
        let first = game.fresh_state(123, 3);
        let second = game.fresh_state(123, 3);
        assert_eq!(first, second, "fresh_state is deterministic");
        assert!(
            first.start() != game.start() || first.target() != game.target(),
            "restart must deal a different pair"
        );
        assert_eq!(first.steps_used(), 0);
        assert_eq!(first.current(), first.start());
        assert_eq!(first.used_words(), [as_str(first.start()).to_owned()]);
    }

    #[test]
    fn dictionary_accessor_is_alphabetical_and_complete() {
        let game = WordLadder::new(3);
        let dictionary = game.dictionary();
        assert_eq!(dictionary.len(), word_list().len());
        assert!(dictionary.windows(2).all(|pair| pair[0] < pair[1]));
        assert!(dictionary.iter().all(|word| game.is_valid_step(word.as_bytes())
            || !hamming_one(word.as_bytes(), game.current())));
        assert_eq!(game.max_steps(), MAX_STEPS);
    }
}
