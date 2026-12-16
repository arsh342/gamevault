//! Spelling Bee: the hive hunt (NYT-style, generated from our own
//! dictionary — no NYT puzzle is copied).
//!
//! # Rules
//! - One seat (solo, untimed). Seven hive letters are dealt: a centre
//!   letter ([`letters`]\[0]) and six outer letters. Every word must
//!   be at least [`MIN_WORD_LEN`] letters, use only hive letters
//!   (repeats allowed), include the centre letter, be in the core
//!   dictionary, and not have been found already.
//! - Scoring (NYT): a 4-letter word scores 1; a longer word scores
//!   1 point per letter; a pangram (a word using all seven hive
//!   letters) adds a [`PANGRAM_BONUS`] bonus on top of its length.
//! - The game ends in a win either by finding every valid answer
//!   (auto-win on the last one) or by pressing Finish at any score,
//!   including 0 (solo scoring precedent). There is no lose state.
//! - A failed submit costs nothing but one [`invalid`] count; the
//!   rejection reason is kept in `last_invalid` for UI feedback.
//! - `Hint` reveals the first letter and length of one randomly
//!   chosen still-missing word (non-pangrams preferred; the pangram
//!   is used only when it is the sole missing answer). Repeated
//!   hints draw independently, so they usually name a new word. It
//!   never reveals a whole word, the number of missing words, or
//!   the total attainable score.
//!
//! # Moves
//! [`SpellingBeeMove`] is a small `Copy` enum encoded as:
//! - `Tap(i)` for hive position `i` in `0..7`: append that letter to
//!   the current entry (repeats allowed; entry capped at
//!   [`MAX_WORD_LEN`]).
//! - `Delete` (7): pop the last letter of the entry.
//! - `Submit` (8): submit the current entry. Legal whenever the
//!   entry is non-empty; a valid word is banked and every submit
//!   clears the entry, and an invalid word increments `invalid`.
//! - `Shuffle` (9): reorder the six outer letters (centre stays).
//! - `Hint` (10): reveal a missing word's first letter + length.
//! - `Finish` (11): end the game as a win at the current score.
//!
//! The candidate spec sketched the submit as a WordHunch-style
//! packed word; a variable-length word of up to 10 letters needs
//! 50 bits and cannot cross the shared `u32` FFI move code, so the
//! entry is held in-core and built tap by tap (accumulated tap
//! path), with `Submit` submitting the built word.
//!
//! # Hive generation
//! Candidate hives are precomputed once from the merged dictionary:
//! every dictionary word with exactly seven distinct letters is a
//! pangram seed; for each choice of centre letter in its letter
//! set, the valid answers are the dictionary words of length ≥ 4
//! using only those seven letters and containing the centre. A
//! (centre, letter-set) pair is kept only when it has at least
//! [`MIN_ANSWERS`] answers totalling at least [`MIN_TOTAL_SCORE`]
//! points — so the seed pangram itself is always an answer, the
//! hive always keeps the centre choice well supplied, and several
//! hundred hives are available. [`SpellingBee::new`] picks one
//! candidate with a single SplitMix64 step over the cached list
//! and shuffles the outer display order with continued steps.
//! The dictionary is the union of the four embedded word lists in
//! `crates/game_core/data/<game>/` (`data/hangman/hangman_words.txt`,
//! `data/word_hunch/word_hunch_words.txt`,
//! `data/word_scramble/word_scramble_words.txt`,
//! `data/word_ladder/word_ladder_words.txt` via
//! `include_str!`), normalised to lowercase, filtered to 4–10
//! ASCII letters, deduplicated and sorted — no new word file.
//!
//! # Dice and replay
//! All randomness (the hive pick, the outer shuffle order, and
//! mid-game `Shuffle` moves) comes from a SplitMix64 generator
//! whose state is carried in the game state (Pig's dice precedent),
//! so a position plus its move log rebuilds byte-for-byte. It is
//! not `crate::rng::GameRng`, whose ChaCha8 mid-stream state
//! cannot be carried in a single `u64`.

use std::collections::BTreeSet;

use crate::rng::derive_seed;
use crate::rules::{Outcome, Rules, Seat};

/// Minimum word length: Spelling Bee words have at least 4 letters.
pub const MIN_WORD_LEN: usize = 4;

/// Longest dictionary word accepted, and the entry length cap:
/// an entry longer than this could never be a dictionary word.
pub const MAX_WORD_LEN: usize = 10;

/// Extra points for a pangram, on top of its length points.
pub const PANGRAM_BONUS: u32 = 7;

/// A hive is dealt only when it has at least this many valid answers.
pub const MIN_ANSWERS: u16 = 20;

/// A hive is dealt only when its answers total at least this score.
pub const MIN_TOTAL_SCORE: u32 = 80;

/// Fixed seed for `Default`: games constructed without an explicit
/// seed (tests, defaults) still get a deterministic, playable hive.
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

/// `last_invalid` value: no rejection (or a word just succeeded).
pub const INVALID_NONE: u8 = 0;
/// Rejection: fewer than [`MIN_WORD_LEN`] letters.
pub const INVALID_TOO_SHORT: u8 = 1;
/// Rejection: the centre letter is missing.
pub const INVALID_NO_CENTER: u8 = 2;
/// Rejection: a letter outside the hive (unreachable via taps).
pub const INVALID_OUTSIDE_LETTER: u8 = 3;
/// Rejection: not a dictionary word.
pub const INVALID_NOT_WORD: u8 = 4;
/// Rejection: already found.
pub const INVALID_ALREADY_FOUND: u8 = 5;

const HANGMAN_WORDS: &str = include_str!("../../data/hangman/hangman_words.txt");
const WORD_HUNCH_WORDS: &str = include_str!("../../data/word_hunch/word_hunch_words.txt");
const WORD_SCRAMBLE_WORDS: &str = include_str!("../../data/word_scramble/word_scramble_words.txt");
const WORD_LADDER_WORDS: &str = include_str!("../../data/word_ladder/word_ladder_words.txt");

/// A move in Spelling Bee. Encoding: `Tap(i)` is `i` (0..=6),
/// `Delete` is 7, `Submit` is 8, `Shuffle` is 9, `Hint` is 10,
/// `Finish` is 11.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub enum SpellingBeeMove {
    /// Append hive position `i`'s letter to the current entry.
    Tap(u8),
    /// Pop the last letter of the current entry.
    Delete,
    /// Submit the current entry (banked if valid, else `invalid` +1).
    Submit,
    /// Reorder the six outer letters; the centre letter stays.
    Shuffle,
    /// Reveal the first letter and length of a random missing word.
    Hint,
    /// Finish the game as a win at the current score.
    Finish,
}

/// The merged dictionary, built once and cached: all four embedded
/// lists normalised to lowercase, filtered to 4–10 lowercase ASCII
/// letters, deduplicated (`BTreeSet`) and sorted.
fn dictionary_words() -> &'static [String] {
    static WORDS: std::sync::OnceLock<Vec<String>> = std::sync::OnceLock::new();
    WORDS
        .get_or_init(|| {
            let mut words: BTreeSet<String> = BTreeSet::new();
            for line in HANGMAN_WORDS
                .lines()
                .chain(WORD_HUNCH_WORDS.lines())
                .chain(WORD_SCRAMBLE_WORDS.lines())
                .chain(WORD_LADDER_WORDS.lines())
            {
                let word = line.trim().to_ascii_lowercase();
                if (MIN_WORD_LEN..=MAX_WORD_LEN).contains(&word.len())
                    && word.bytes().all(|b| b.is_ascii_lowercase())
                {
                    words.insert(word);
                }
            }
            words.into_iter().collect()
        })
        .as_slice()
}

/// Next SplitMix64 output, advancing `rng_state` (the same step and
/// finaliser as Pig's dice, Hangman's word pick and
/// `crate::rng::derive_seed`).
fn next_u64(rng_state: &mut u64) -> u64 {
    *rng_state = rng_state.wrapping_add(0x9E37_79B9_7F4A_7C15);
    let mut z = *rng_state;
    z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    z ^ (z >> 31)
}

/// Bit `b - b'a'` set per distinct lowercase letter in `bytes`.
fn letter_mask(bytes: &[u8]) -> u32 {
    let mut mask: u32 = 0;
    for &b in bytes {
        if b.is_ascii_lowercase() {
            mask |= 1 << (b - b'a');
        }
    }
    mask
}

/// Pack a hint (word length + first letter) into the single `u8`
/// the board view transports as `hint_length` (0 = no hint showing):
/// `1 + ((len - 4) << 5 | first - b'a')` — length codes 0..=6 in
/// the top three bits, first-letter index 0..=25 below them, plus
/// one so 0 stays reserved for "none". The Android screen decodes
/// with the mirror of [`unpack_hint`]; a dedicated
/// `hint_first_letter` board-view field should replace this packing
/// when the FFI shape next changes.
pub fn pack_hint(len: u8, first_letter: u8) -> u8 {
    if len == 0 || first_letter == 0 {
        return 0;
    }
    debug_assert!((MIN_WORD_LEN as u8..=MAX_WORD_LEN as u8).contains(&len), "hint length {len}");
    debug_assert!(first_letter.is_ascii_lowercase(), "hint first letter {first_letter}");
    let len_code = len - MIN_WORD_LEN as u8;
    let letter_idx = first_letter - b'a';
    1 + ((len_code << 5) | letter_idx)
}

/// Inverse of [`pack_hint`]: `(length, first_letter)`, both 0 when
/// `packed` is 0 (no hint showing).
pub fn unpack_hint(packed: u8) -> (u8, u8) {
    if packed == 0 {
        return (0, 0);
    }
    let v = packed - 1;
    (MIN_WORD_LEN as u8 + (v >> 5), b'a' + (v & 31))
}

/// NYT points for a word of `len` letters with no pangram bonus:
/// 4 → 1, longer → its length, shorter → 0.
pub fn score_for_len(len: usize) -> u32 {
    if len < MIN_WORD_LEN {
        0
    } else if len == MIN_WORD_LEN {
        1
    } else {
        len as u32
    }
}

/// Whether `word` uses every hive letter at least once.
pub fn is_pangram(word: &[u8], hive: &[u8; 7]) -> bool {
    hive.iter().all(|&letter| word.contains(&letter))
}

/// Full NYT score for `word` on `hive`: [`score_for_len`] plus the
/// [`PANGRAM_BONUS`] when the word is a pangram.
pub fn score_for_word(word: &[u8], hive: &[u8; 7]) -> u32 {
    score_for_len(word.len()).saturating_add(if is_pangram(word, hive) { PANGRAM_BONUS } else { 0 })
}

/// All valid answers for a hive with `center` and letter set
/// `hive_mask`: dictionary words using only hive letters and
/// containing the centre, alphabetical (dictionary order). This is
/// the solution set — kept out of any board view.
fn answers_for(center: u8, hive_mask: u32) -> Vec<&'static str> {
    dictionary_words()
        .iter()
        .filter(|word| {
            let bytes = word.as_bytes();
            bytes.contains(&center) && letter_mask(bytes) & !hive_mask == 0
        })
        .map(String::as_str)
        .collect()
}

/// One dealt-hive candidate: a centre letter plus the sorted
/// seven-letter set, with the answer count it guarantees.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct HiveCandidate {
    center: u8,
    /// The seven distinct hive letters, sorted ascending.
    letters: [u8; 7],
    /// Number of valid answers for this hive (≥ [`MIN_ANSWERS`]).
    answer_count: u16,
}

/// All playable hives, built once and cached (a pure function of
/// the embedded dictionary, so caching cannot affect replay):
/// pangram seeds × centre choices clearing [`MIN_ANSWERS`] and
/// [`MIN_TOTAL_SCORE`], deduplicated by (centre, letter set) in
/// dictionary order.
fn hive_candidates() -> &'static [HiveCandidate] {
    static CANDIDATES: std::sync::OnceLock<Vec<HiveCandidate>> = std::sync::OnceLock::new();
    CANDIDATES
        .get_or_init(|| {
            let words = dictionary_words();
            let masks: Vec<u32> = words.iter().map(|w| letter_mask(w.as_bytes())).collect();
            let mut seen: BTreeSet<(u8, u32)> = BTreeSet::new();
            let mut candidates: Vec<HiveCandidate> = Vec::new();
            for &set_mask in &masks {
                if set_mask.count_ones() != 7 {
                    continue;
                }
                let letters: [u8; 7] = {
                    let mut letters = [0u8; 7];
                    let mut slot = 0;
                    for bit in 0..26u8 {
                        if set_mask & (1 << bit) != 0 {
                            letters[slot] = b'a' + bit;
                            slot += 1;
                        }
                    }
                    letters
                };
                for &center in &letters {
                    if !seen.insert((center, set_mask)) {
                        continue;
                    }
                    let center_bit = 1u32 << (center - b'a');
                    let mut count: u32 = 0;
                    let mut total: u32 = 0;
                    let mut has_pangram = false;
                    for (word, &word_mask) in words.iter().zip(&masks) {
                        if word_mask & center_bit == 0 || word_mask & !set_mask != 0 {
                            continue;
                        }
                        count += 1;
                        let pangram = word_mask == set_mask;
                        has_pangram |= pangram;
                        total = total.saturating_add(
                            score_for_len(word.len()).saturating_add(if pangram {
                                PANGRAM_BONUS
                            } else {
                                0
                            }),
                        );
                    }
                    if has_pangram && count >= u32::from(MIN_ANSWERS) && total >= MIN_TOTAL_SCORE {
                        candidates.push(HiveCandidate {
                            center,
                            letters,
                            answer_count: count as u16,
                        });
                    }
                }
            }
            candidates
        })
        .as_slice()
}

#[derive(Clone, Debug, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
pub struct SpellingBee {
    /// Lowercase hive letters: `[0]` is the centre, `[1..]` the six
    /// outers in display order (shuffled by [`SpellingBeeMove::Shuffle`]).
    letters: [u8; 7],
    /// The entry being built, lowercase hive letters in tap order.
    current: Vec<u8>,
    /// Found words, lowercase, in submission order.
    found: Vec<String>,
    /// Running NYT score (see [`score_for_word`]).
    score: u32,
    /// Failed submits so far.
    invalid: u8,
    /// Rejection reason of the last submit ([`INVALID_NONE`] = none).
    last_invalid: u8,
    /// Whether any found word is a pangram.
    pangram_found: bool,
    /// Length revealed by the latest `Hint` (0 = none showing).
    hint_length: u8,
    /// First letter revealed by the latest `Hint`, lowercase
    /// (0 = none showing).
    hint_first_letter: u8,
    /// Hints taken so far.
    hints_used: u8,
    /// Set by the Finish move; the game is won iff this is set or
    /// every answer has been found.
    finished: bool,
    /// Valid answers for this hive (kept in-core only; the full
    /// answer list and this count stay out of any board view).
    answer_count: u16,
    /// SplitMix64 state, advanced at construction (hive pick and
    /// outer order) and by each Shuffle move.
    rng_state: u64,
}

impl Default for SpellingBee {
    fn default() -> Self {
        Self::new(DEFAULT_SEED)
    }
}

impl SpellingBee {
    /// New game: pick a candidate hive from `seed` by one
    /// SplitMix64 step over the cached candidate list, then shuffle
    /// the six outer letters with continued steps.
    pub fn new(seed: u64) -> Self {
        let candidates = hive_candidates();
        let mut rng_state = seed;
        // The shipped dictionary always yields candidates (a test
        // pins it); fall back to a known-good hive rather than
        // panic if the candidate list were ever empty.
        let fallback = HiveCandidate {
            center: b'e',
            letters: [b'a', b'e', b'g', b'l', b'r', b's', b't'],
            answer_count: answers_for(b'e', letter_mask(b"aeglrst")).len() as u16,
        };
        let candidate = if candidates.is_empty() {
            debug_assert!(false, "spelling bee dictionary must yield hive candidates");
            fallback
        } else {
            let pick = (next_u64(&mut rng_state) % candidates.len() as u64) as usize;
            candidates[pick]
        };
        let mut letters = [0u8; 7];
        letters[0] = candidate.center;
        let mut slot = 1;
        for &letter in &candidate.letters {
            if letter != candidate.center {
                letters[slot] = letter;
                slot += 1;
            }
        }
        debug_assert_eq!(slot, 7, "seven distinct letters, one centre");
        // Fisher–Yates over the six outers, descending (dice-shuffle
        // pattern), continuing the same stream.
        for i in (2..7usize).rev() {
            let j = 1 + (next_u64(&mut rng_state) % i as u64) as usize;
            letters.swap(i, j);
        }
        Self {
            letters,
            current: Vec::new(),
            found: Vec::new(),
            score: 0,
            invalid: 0,
            last_invalid: INVALID_NONE,
            pangram_found: false,
            hint_length: 0,
            hint_first_letter: 0,
            hints_used: 0,
            finished: false,
            answer_count: candidate.answer_count,
            rng_state,
        }
    }

    /// The hive letters, lowercase: `[0]` is the centre letter.
    pub fn letters(&self) -> [u8; 7] {
        self.letters
    }

    /// The required centre letter (lowercase byte).
    pub fn center_letter(&self) -> u8 {
        self.letters[0]
    }

    /// The six outer letters in display order (lowercase bytes).
    pub fn outer_letters(&self) -> &[u8] {
        &self.letters[1..]
    }

    /// The entry being built, lowercase bytes in tap order.
    pub fn current(&self) -> &[u8] {
        &self.current
    }

    /// The current entry as a (lowercase) string.
    pub fn current_word(&self) -> String {
        self.current.iter().map(|&b| b as char).collect()
    }

    /// Found words, lowercase, in submission order.
    pub fn found_words(&self) -> &[String] {
        &self.found
    }

    /// Current NYT score.
    pub fn score(&self) -> u32 {
        self.score
    }

    /// Failed submits so far.
    pub fn invalid(&self) -> u8 {
        self.invalid
    }

    /// Rejection reason of the last submit (see the `INVALID_*`
    /// consts); [`INVALID_NONE`] when there is nothing to report.
    pub fn last_invalid(&self) -> u8 {
        self.last_invalid
    }

    /// Whether a pangram has been found.
    pub fn pangram_found(&self) -> bool {
        self.pangram_found
    }

    /// The current hint packed for the board view's single `u8`
    /// `hint_length` transport (see [`pack_hint`]/[`unpack_hint`]);
    /// 0 = no hint showing. Core callers that want the plain parts
    /// should use [`SpellingBee::hint_word_length`] and
    /// [`SpellingBee::hint_first_letter`].
    pub fn hint_length(&self) -> u8 {
        pack_hint(self.hint_length, self.hint_first_letter)
    }

    /// Length revealed by the latest Hint (0 = none showing).
    pub fn hint_word_length(&self) -> u8 {
        self.hint_length
    }

    /// First letter revealed by the latest Hint, lowercase
    /// (0 = none showing).
    pub fn hint_first_letter(&self) -> u8 {
        self.hint_first_letter
    }

    /// Hints taken so far.
    pub fn hints_used(&self) -> u8 {
        self.hints_used
    }

    /// Whether Finish has been pressed.
    pub fn is_finished(&self) -> bool {
        self.finished
    }

    /// Current SplitMix64 state (advanced at construction and by
    /// each Shuffle; replays rebuild exactly from it).
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }

    /// The hive letter set mask (all seven letters, order-free).
    fn hive_mask(&self) -> u32 {
        letter_mask(&self.letters)
    }

    /// The hive letters sorted ascending (identity for restart
    /// comparison: same set + same centre = same hive).
    fn sorted_letters(&self) -> [u8; 7] {
        let mut letters = self.letters;
        letters.sort_unstable();
        letters
    }

    /// Why `word` cannot be submitted, as an `INVALID_*` code
    /// ([`INVALID_NONE`] when it can). Case-insensitive. Checks, in
    /// order: length ≥ [`MIN_WORD_LEN`], centre letter present,
    /// hive letters only, in the dictionary, not already found.
    fn rejection_reason(&self, word: &[u8]) -> u8 {
        let word: Vec<u8> = word.iter().map(|b| b.to_ascii_lowercase()).collect();
        if word.len() < MIN_WORD_LEN {
            return INVALID_TOO_SHORT;
        }
        if !word.contains(&self.center_letter()) {
            return INVALID_NO_CENTER;
        }
        if letter_mask(&word) & !self.hive_mask() != 0
            || !word.iter().all(|b| b.is_ascii_lowercase())
        {
            return INVALID_OUTSIDE_LETTER;
        }
        let text = std::str::from_utf8(&word).unwrap_or("");
        if dictionary_words().binary_search_by(|w| w.as_str().cmp(text)).is_err() {
            return INVALID_NOT_WORD;
        }
        if self.found.iter().any(|found| found.as_str() == text) {
            return INVALID_ALREADY_FOUND;
        }
        INVALID_NONE
    }

    /// Whether `word` may be submitted right now: at least
    /// [`MIN_WORD_LEN`] letters, centre letter included, hive
    /// letters only, in the dictionary, and not already found.
    /// (Game-over is not checked here; [`Rules::is_legal`] adds it.)
    pub fn is_valid_submission(&self, word: &[u8]) -> bool {
        self.rejection_reason(word) == INVALID_NONE
    }

    /// Reorder the outer letters by Fisher–Yates over the in-state
    /// SplitMix64 stream, retrying (≤100 attempts, then rotating by
    /// one) while the order is unchanged — distinct letters make a
    /// rotation always differ.
    fn shuffle_outers(&mut self) {
        let before = self.letters;
        for _attempt in 0..100 {
            for i in (2..7usize).rev() {
                let j = 1 + (next_u64(&mut self.rng_state) % i as u64) as usize;
                self.letters.swap(i, j);
            }
            if self.letters != before {
                return;
            }
        }
        self.letters[1..].rotate_left(1);
    }
}

impl Rules for SpellingBee {
    type Move = SpellingBeeMove;

    fn seats(&self) -> u8 {
        1
    }

    fn to_move(&self) -> Seat {
        0
    }

    fn legal_moves(&self, out: &mut Vec<SpellingBeeMove>) {
        if self.outcome().is_over() {
            return;
        }
        if self.current.len() < MAX_WORD_LEN {
            out.extend((0..7u8).map(SpellingBeeMove::Tap));
        }
        if !self.current.is_empty() {
            out.push(SpellingBeeMove::Delete);
            out.push(SpellingBeeMove::Submit);
        }
        out.push(SpellingBeeMove::Shuffle);
        out.push(SpellingBeeMove::Hint);
        out.push(SpellingBeeMove::Finish);
    }

    fn apply(&mut self, mv: SpellingBeeMove) {
        // An over or illegal move is a no-op (house style): the caller
        // checks `is_legal`; this guards the raw-entry paths too.
        if !self.is_legal(mv) {
            return;
        }
        match mv {
            SpellingBeeMove::Tap(position) => {
                let letter = self.letters[position as usize];
                self.current.push(letter);
                self.last_invalid = INVALID_NONE;
            }
            SpellingBeeMove::Delete => {
                self.current.pop();
                self.last_invalid = INVALID_NONE;
            }
            SpellingBeeMove::Submit => {
                let word = std::mem::take(&mut self.current);
                let reason = self.rejection_reason(&word);
                if reason == INVALID_NONE {
                    let pangram = is_pangram(&word, &self.letters);
                    self.score = self.score.saturating_add(score_for_word(&word, &self.letters));
                    self.pangram_found |= pangram;
                    self.found.push(word.iter().map(|&b| b as char).collect());
                    self.hint_length = 0;
                    self.hint_first_letter = 0;
                    self.last_invalid = INVALID_NONE;
                } else {
                    self.invalid = self.invalid.saturating_add(1);
                    self.last_invalid = reason;
                }
            }
            SpellingBeeMove::Shuffle => self.shuffle_outers(),
            SpellingBeeMove::Hint => {
                let center = self.center_letter();
                let missing: Vec<&str> = answers_for(center, self.hive_mask())
                    .into_iter()
                    .filter(|word| !self.found.iter().any(|found| found.as_str() == *word))
                    .collect();
                // Prefer a non-pangram target; the pangram is hinted
                // only when it is the sole missing answer.
                let mut pool: Vec<&str> = missing
                    .iter()
                    .copied()
                    .filter(|word| !is_pangram(word.as_bytes(), &self.letters))
                    .collect();
                if pool.is_empty() {
                    pool = missing;
                }
                if !pool.is_empty() {
                    let idx = (next_u64(&mut self.rng_state) % pool.len() as u64) as usize;
                    let word = pool[idx];
                    self.hint_length = word.len() as u8;
                    self.hint_first_letter = word.as_bytes()[0];
                    self.hints_used = self.hints_used.saturating_add(1);
                }
            }
            SpellingBeeMove::Finish => self.finished = true,
        }
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // Each restart deals a new hive (never the current game's
        // centre + letter set), deriving the pick from the restart
        // count as Hangman does.
        let current = (self.center_letter(), self.sorted_letters());
        for attempt in 0..1000u64 {
            let candidate = SpellingBee::new(derive_seed(
                seed,
                games_started.wrapping_mul(1000).wrapping_add(attempt),
            ));
            if (candidate.center_letter(), candidate.sorted_letters()) != current {
                return candidate;
            }
        }
        SpellingBee::new(derive_seed(seed, games_started))
    }

    fn outcome(&self) -> Outcome {
        // Finding every answer wins immediately; Finish wins at any
        // score (solo scoring game). Never lost.
        if self.finished || (self.answer_count > 0 && self.found.len() as u16 >= self.answer_count)
        {
            Outcome::Won(0)
        } else {
            Outcome::Ongoing
        }
    }

    fn is_legal(&self, mv: SpellingBeeMove) -> bool {
        if self.outcome().is_over() {
            return false;
        }
        match mv {
            SpellingBeeMove::Tap(position) => position < 7 && self.current.len() < MAX_WORD_LEN,
            SpellingBeeMove::Delete | SpellingBeeMove::Submit => !self.current.is_empty(),
            SpellingBeeMove::Shuffle | SpellingBeeMove::Hint | SpellingBeeMove::Finish => true,
        }
    }

    fn encode_move(&self, mv: SpellingBeeMove) -> u32 {
        match mv {
            SpellingBeeMove::Tap(position) => u32::from(position),
            SpellingBeeMove::Delete => 7,
            SpellingBeeMove::Submit => 8,
            SpellingBeeMove::Shuffle => 9,
            SpellingBeeMove::Hint => 10,
            SpellingBeeMove::Finish => 11,
        }
    }

    fn decode_move(&self, code: u32) -> Option<SpellingBeeMove> {
        Some(match code {
            0..=6 => SpellingBeeMove::Tap(code as u8),
            7 => SpellingBeeMove::Delete,
            8 => SpellingBeeMove::Submit,
            9 => SpellingBeeMove::Shuffle,
            10 => SpellingBeeMove::Hint,
            11 => SpellingBeeMove::Finish,
            _ => return None,
        })
    }

    fn move_squares(&self, mv: SpellingBeeMove) -> Vec<u8> {
        match mv {
            SpellingBeeMove::Tap(position) => vec![position],
            _ => Vec::new(),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::HashSet;

    /// A staged game on the "largest" hive: centre `e`, outers
    /// `a g l r s t` in that display order (59 dictionary answers,
    /// pangram `largest`), no entry, nothing found.
    fn crafted() -> SpellingBee {
        let letters = [b'e', b'a', b'g', b'l', b'r', b's', b't'];
        let answer_count = answers_for(b'e', letter_mask(&letters)).len() as u16;
        SpellingBee {
            letters,
            current: Vec::new(),
            found: Vec::new(),
            score: 0,
            invalid: 0,
            last_invalid: INVALID_NONE,
            pangram_found: false,
            hint_length: 0,
            hint_first_letter: 0,
            hints_used: 0,
            finished: false,
            answer_count,
            rng_state: 0,
        }
    }

    /// A staged game on the reported owner hive: centre `t`, outers
    /// `s m n i r e`. Lowercase here; the UI displays uppercase.
    fn owner_hive() -> SpellingBee {
        let letters = [b't', b's', b'm', b'n', b'i', b'r', b'e'];
        let answer_count = answers_for(b't', letter_mask(&letters)).len() as u16;
        SpellingBee {
            letters,
            current: Vec::new(),
            found: Vec::new(),
            score: 0,
            invalid: 0,
            last_invalid: INVALID_NONE,
            pangram_found: false,
            hint_length: 0,
            hint_first_letter: 0,
            hints_used: 0,
            finished: false,
            answer_count,
            rng_state: 0,
        }
    }

    fn legal_moves(g: &SpellingBee) -> Vec<SpellingBeeMove> {
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        moves
    }

    /// Tap out `word` by hive position, then submit it.
    fn tap_and_submit(g: &mut SpellingBee, word: &str) {
        for &b in word.as_bytes() {
            let position = g
                .letters()
                .iter()
                .position(|&letter| letter == b)
                .unwrap_or_else(|| panic!("{word} uses a letter outside the hive"));
            g.apply(SpellingBeeMove::Tap(position as u8));
        }
        assert_eq!(g.current_word(), word);
        g.apply(SpellingBeeMove::Submit);
    }

    #[test]
    fn dictionary_loads_sorted_unique_4_to_10() {
        let words = dictionary_words();
        assert!(words.len() >= 2000, "merged dictionary, got {}", words.len());
        for (i, word) in words.iter().enumerate() {
            assert!((MIN_WORD_LEN..=MAX_WORD_LEN).contains(&word.len()), "{word} length 4..=10");
            assert!(word.bytes().all(|b| b.is_ascii_lowercase()), "{word} lowercase ASCII");
            if i > 0 {
                assert!(words[i - 1] < *word, "sorted and deduplicated at {word}");
            }
        }
    }

    #[test]
    fn hive_candidates_clear_thresholds_with_a_pangram_answer() {
        let candidates = hive_candidates();
        assert!(candidates.len() >= 100, "candidate hives, got {}", candidates.len());
        for candidate in candidates {
            assert!(candidate.answer_count >= MIN_ANSWERS, "answer guarantee for {candidate:?}");
            let mask = letter_mask(&candidate.letters);
            let answers = answers_for(candidate.center, mask);
            assert_eq!(answers.len(), candidate.answer_count as usize);
            let total: u32 = answers
                .iter()
                .map(|word| score_for_word(word.as_bytes(), &candidate.letters))
                .sum();
            assert!(total >= MIN_TOTAL_SCORE, "score threshold for {candidate:?}: {total}");
            assert!(
                answers.iter().any(|word| is_pangram(word.as_bytes(), &candidate.letters)),
                "a pangram answer exists for {candidate:?}"
            );
            assert!(candidate.letters.windows(2).all(|pair| pair[0] < pair[1]), "letters sorted");
        }
    }

    #[test]
    fn generation_guarantees_answers_pangram_and_distinct_letters() {
        for seed in 0..50u64 {
            let g = SpellingBee::new(seed);
            let letters = g.letters();
            let mut sorted = letters;
            sorted.sort_unstable();
            assert!(sorted.windows(2).all(|pair| pair[0] < pair[1]), "seed {seed}: 7 distinct");
            assert!(letters[1..].iter().all(|&b| b != letters[0]), "seed {seed}: centre unique");
            let answers = answers_for(g.center_letter(), letter_mask(&letters));
            assert!(
                answers.len() >= MIN_ANSWERS as usize,
                "seed {seed}: {} answers for {letters:?}",
                answers.len()
            );
            let total: u32 =
                answers.iter().map(|word| score_for_word(word.as_bytes(), &letters)).sum();
            assert!(total >= MIN_TOTAL_SCORE, "seed {seed}: total {total}");
            assert!(
                answers.iter().any(|word| is_pangram(word.as_bytes(), &letters)),
                "seed {seed}: a pangram answer exists"
            );
        }
    }

    #[test]
    fn construction_is_deterministic_and_varies_with_seed() {
        let first = SpellingBee::new(42);
        let second = SpellingBee::new(42);
        assert_eq!(first, second, "same seed, same hive and state");
        assert_eq!(first.rng_state(), second.rng_state());
        let hives: HashSet<([u8; 7], u8)> = (0..50u64)
            .map(|seed| {
                let g = SpellingBee::new(seed);
                (g.sorted_letters(), g.center_letter())
            })
            .collect();
        assert!(hives.len() > 1, "seeds must deal varied hives");
        assert_eq!(SpellingBee::default(), SpellingBee::new(DEFAULT_SEED));
        assert_eq!(first.seats(), 1);
        assert_eq!(first.to_move(), 0);
    }

    #[test]
    fn score_table_nyt() {
        assert_eq!(score_for_len(0), 0);
        assert_eq!(score_for_len(3), 0);
        assert_eq!(score_for_len(4), 1, "4-letter words score 1");
        assert_eq!(score_for_len(5), 5);
        assert_eq!(score_for_len(7), 7);
        assert_eq!(score_for_len(10), 10);
        let hive = [b'e', b'a', b'g', b'l', b'r', b's', b't'];
        assert_eq!(score_for_word(b"area", &hive), 1);
        assert_eq!(score_for_word(b"alert", &hive), 5);
        assert!(is_pangram(b"largest", &hive));
        assert!(!is_pangram(b"alert", &hive));
        assert_eq!(score_for_word(b"largest", &hive), 7 + PANGRAM_BONUS, "pangram = len + 7");
    }

    #[test]
    fn taps_append_with_repeats_and_delete_pops() {
        let mut g = crafted();
        // Empty entry: Delete/Submit illegal, taps/shuffle/hint/finish offered.
        let moves = legal_moves(&g);
        assert!(moves.contains(&SpellingBeeMove::Tap(0)));
        assert!(moves.contains(&SpellingBeeMove::Shuffle));
        assert!(moves.contains(&SpellingBeeMove::Hint));
        assert!(moves.contains(&SpellingBeeMove::Finish));
        assert!(!moves.contains(&SpellingBeeMove::Delete));
        assert!(!moves.contains(&SpellingBeeMove::Submit));
        assert!(!g.is_legal(SpellingBeeMove::Delete));
        assert!(!g.is_legal(SpellingBeeMove::Submit));
        assert!(!g.is_legal(SpellingBeeMove::Tap(7)));

        // Repeats allowed: centre tapped three times.
        for _ in 0..3 {
            g.apply(SpellingBeeMove::Tap(0));
        }
        assert_eq!(g.current(), b"eee");
        assert_eq!(g.current_word(), "eee");
        assert!(g.is_legal(SpellingBeeMove::Delete));
        assert!(g.is_legal(SpellingBeeMove::Submit));
        g.apply(SpellingBeeMove::Delete);
        assert_eq!(g.current_word(), "ee");

        // Entry cap: taps stop being legal at MAX_WORD_LEN.
        while g.current().len() < MAX_WORD_LEN {
            g.apply(SpellingBeeMove::Tap(0));
        }
        assert_eq!(g.current().len(), MAX_WORD_LEN);
        assert!(!g.is_legal(SpellingBeeMove::Tap(0)));
        let before = g.clone();
        g.apply(SpellingBeeMove::Tap(1));
        assert_eq!(g, before, "an over-cap tap is a no-op");
    }

    #[test]
    fn valid_submits_bank_score_and_clear_the_entry() {
        let mut g = crafted();
        assert!(g.is_valid_submission(b"area"));
        assert!(g.is_valid_submission(b"ALERT"), "case-insensitive");
        assert!(!g.is_valid_submission(b"arts"), "no centre letter");
        assert!(!g.is_valid_submission(b"eels"), "not a word");

        tap_and_submit(&mut g, "area");
        assert_eq!(g.found_words(), ["area"]);
        assert_eq!(g.score(), 1, "4-letter word");
        assert!(g.current().is_empty(), "submit clears the entry");
        assert_eq!(g.invalid(), 0);
        assert_eq!(g.last_invalid(), INVALID_NONE);
        assert!(!g.pangram_found());

        tap_and_submit(&mut g, "alert");
        assert_eq!(g.found_words(), ["area", "alert"]);
        assert_eq!(g.score(), 1 + 5, "5-letter word scores its length");
        assert_eq!(g.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn pangram_submit_banks_length_plus_bonus() {
        let mut g = crafted();
        tap_and_submit(&mut g, "largest");
        assert_eq!(g.found_words(), ["largest"]);
        assert_eq!(g.score(), 7 + PANGRAM_BONUS);
        assert!(g.pangram_found());
        assert_eq!(g.outcome(), Outcome::Ongoing, "a pangram alone does not end the game");
    }

    #[test]
    fn invalid_submits_count_with_a_reason_and_bank_nothing() {
        // Too short (< 4 letters).
        let mut g = crafted();
        tap_and_submit(&mut g, "are");
        assert_eq!(g.invalid(), 1);
        assert_eq!(g.last_invalid(), INVALID_TOO_SHORT);
        assert!(g.found_words().is_empty());
        assert_eq!(g.score(), 0);
        assert!(g.current().is_empty(), "a failed submit still clears the entry");
        assert_eq!(g.outcome(), Outcome::Ongoing, "invalid submits never lose");

        // Missing the centre letter (a real dictionary word otherwise).
        let mut g = crafted();
        tap_and_submit(&mut g, "arts");
        assert_eq!(g.invalid(), 1);
        assert_eq!(g.last_invalid(), INVALID_NO_CENTER);
        assert!(g.found_words().is_empty());

        // Hive letters + centre, but not a dictionary word.
        let mut g = crafted();
        tap_and_submit(&mut g, "eels");
        assert_eq!(g.invalid(), 1);
        assert_eq!(g.last_invalid(), INVALID_NOT_WORD);
        assert!(g.found_words().is_empty());

        // Already found: first submit banks, second is rejected.
        let mut g = crafted();
        tap_and_submit(&mut g, "alert");
        assert_eq!(g.score(), 5);
        tap_and_submit(&mut g, "alert");
        assert_eq!(g.found_words(), ["alert"], "no duplicate is recorded");
        assert_eq!(g.score(), 5);
        assert_eq!(g.invalid(), 1);
        assert_eq!(g.last_invalid(), INVALID_ALREADY_FOUND);

        // Typing again clears the rejection message state.
        g.apply(SpellingBeeMove::Tap(0));
        assert_eq!(g.last_invalid(), INVALID_NONE);
    }

    #[test]
    fn stir_on_owner_hive_is_accepted() {
        // Owner repro (Fold screenshot): centre T, outers S M N I R E,
        // entered "STIR" — length 4, hive letters only, centre present —
        // and it was rejected with no score. "stir" is an ordinary
        // dictionary word and must be in this hive's answers.
        let mut g = owner_hive();
        assert!(
            answers_for(g.center_letter(), g.hive_mask()).contains(&"stir"),
            "stir must be a generated answer for the owner hive"
        );
        assert!(g.is_valid_submission(b"stir"), "stir must be submittable");
        assert!(g.is_valid_submission(b"STIR"), "case-insensitive");
        tap_and_submit(&mut g, "stir");
        assert_eq!(g.found_words(), ["stir"]);
        assert_eq!(g.score(), 1, "4-letter word scores 1");
        assert_eq!(g.last_invalid(), INVALID_NONE);
        assert_eq!(g.invalid(), 0);
    }

    #[test]
    fn reject_reasons_on_owner_hive() {
        // Too short, even with the centre letter and hive letters only.
        let mut g = owner_hive();
        tap_and_submit(&mut g, "sti");
        assert_eq!(g.last_invalid(), INVALID_TOO_SHORT);
        assert_eq!(g.invalid(), 1);
        assert!(g.found_words().is_empty());

        // Missing the centre letter (checked before the dictionary).
        let mut g = owner_hive();
        tap_and_submit(&mut g, "mine");
        assert_eq!(g.last_invalid(), INVALID_NO_CENTER);
        assert!(g.found_words().is_empty());

        // Hive letters + centre, but not a word in the dictionary.
        let mut g = owner_hive();
        tap_and_submit(&mut g, "stine");
        assert_eq!(g.last_invalid(), INVALID_NOT_WORD);
        assert!(g.found_words().is_empty());
        assert_eq!(g.score(), 0);
    }

    #[test]
    fn shuffle_keeps_centre_and_letter_set_but_reorders_outers() {
        let mut g = crafted();
        let before_outers: Vec<u8> = g.outer_letters().to_vec();
        assert!(g.is_legal(SpellingBeeMove::Shuffle));
        g.apply(SpellingBeeMove::Shuffle);
        assert_eq!(g.center_letter(), b'e', "the centre never moves");
        let mut after_sorted = g.outer_letters().to_vec();
        let mut before_sorted = before_outers.clone();
        after_sorted.sort_unstable();
        before_sorted.sort_unstable();
        assert_eq!(after_sorted, before_sorted, "same six outer letters");
        assert_ne!(g.outer_letters(), before_outers.as_slice(), "order changes");
        assert_eq!(g.score(), 0);
        assert!(g.found_words().is_empty());
    }

    #[test]
    fn hint_reveals_first_letter_and_length_of_a_random_missing_word() {
        let mut g = crafted();
        let answers = answers_for(g.center_letter(), g.hive_mask());
        let missing_non_pangram: Vec<&str> = answers
            .iter()
            .copied()
            .filter(|word| !is_pangram(word.as_bytes(), &g.letters()))
            .collect();
        assert!(missing_non_pangram.len() > 1, "pool to draw hints from");
        assert!(g.is_legal(SpellingBeeMove::Hint));
        let mut seen = HashSet::new();
        for _ in 0..24 {
            g.apply(SpellingBeeMove::Hint);
            let len = g.hint_word_length();
            let first = g.hint_first_letter();
            assert!((MIN_WORD_LEN..=MAX_WORD_LEN).contains(&(len as usize)), "hint length {len}");
            assert!(first.is_ascii_lowercase(), "hint first letter {first}");
            assert!(
                missing_non_pangram
                    .iter()
                    .any(|word| word.len() as u8 == len && word.as_bytes()[0] == first),
                "hint ({len}, {}) must name a missing non-pangram answer",
                first as char
            );
            assert_eq!(
                unpack_hint(g.hint_length()),
                (len, first),
                "the FFI-packed hint_length round-trips"
            );
            seen.insert((len, first));
        }
        assert!(seen.len() > 1, "repeated hints must vary, got {seen:?}");
        assert_eq!(g.hints_used(), 24);
        assert_eq!(g.score(), 0, "hints cost no score");
        assert!(g.found_words().is_empty());
        // Finding a word clears the showing hint (all three views).
        tap_and_submit(&mut g, "area");
        assert_eq!(g.hint_word_length(), 0);
        assert_eq!(g.hint_first_letter(), 0);
        assert_eq!(g.hint_length(), 0, "packed hint cleared too");
        assert_eq!(g.hints_used(), 24);
    }

    #[test]
    fn hint_falls_back_to_the_pangram_when_only_it_is_missing() {
        let mut g = crafted();
        let answers = answers_for(g.center_letter(), g.hive_mask());
        g.found = answers
            .iter()
            .copied()
            .filter(|word| !is_pangram(word.as_bytes(), &g.letters()))
            .map(str::to_owned)
            .collect();
        g.apply(SpellingBeeMove::Hint);
        assert_eq!(g.hint_word_length(), 7);
        assert_eq!(g.hint_first_letter(), b'l', "the pangram is \"largest\"");
    }

    #[test]
    fn hint_pack_round_trips_and_zero_means_none() {
        assert_eq!(unpack_hint(0), (0, 0));
        assert_eq!(pack_hint(0, 0), 0);
        for len in MIN_WORD_LEN as u8..=MAX_WORD_LEN as u8 {
            for first in [b'a', b'e', b'r', b't', b'z'] {
                assert_eq!(unpack_hint(pack_hint(len, first)), (len, first));
                assert_ne!(pack_hint(len, first), 0);
            }
        }
    }

    #[test]
    fn finish_wins_at_any_score_and_ends_the_game() {
        let mut g = SpellingBee::new(3);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert!(g.is_legal(SpellingBeeMove::Finish));
        g.apply(SpellingBeeMove::Finish);
        assert!(g.is_finished());
        assert_eq!(g.score(), 0);
        assert_eq!(g.outcome(), Outcome::Won(0), "finishing at 0 still wins (solo)");

        let mut g = crafted();
        tap_and_submit(&mut g, "alert");
        g.apply(SpellingBeeMove::Finish);
        assert_eq!(g.score(), 5);
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert!(legal_moves(&g).is_empty(), "no moves after finishing");
        assert!(!g.is_legal(SpellingBeeMove::Tap(0)));
        assert!(!g.is_legal(SpellingBeeMove::Shuffle));
        let before = g.clone();
        g.apply(SpellingBeeMove::Tap(0));
        g.apply(SpellingBeeMove::Finish);
        assert_eq!(g, before, "moves after the end are harmless no-ops");
    }

    #[test]
    fn finding_every_answer_wins_without_finish() {
        let mut g = crafted();
        let answers = answers_for(g.center_letter(), g.hive_mask());
        assert!(!answers.is_empty());
        let last = answers[answers.len() - 1];
        g.found = answers[..answers.len() - 1].iter().map(|word| (*word).to_owned()).collect();
        g.score = g.found.iter().map(|word| score_for_word(word.as_bytes(), &g.letters())).sum();
        assert_eq!(g.outcome(), Outcome::Ongoing);
        tap_and_submit(&mut g, last);
        assert_eq!(g.found.len(), answers.len());
        assert_eq!(g.outcome(), Outcome::Won(0), "completion wins without Finish");
        assert!(!g.is_finished());
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = SpellingBee::new(1);
        let moves = [
            SpellingBeeMove::Tap(0),
            SpellingBeeMove::Tap(6),
            SpellingBeeMove::Delete,
            SpellingBeeMove::Submit,
            SpellingBeeMove::Shuffle,
            SpellingBeeMove::Hint,
            SpellingBeeMove::Finish,
        ];
        for mv in moves {
            assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv), "{mv:?}");
        }
        assert_eq!(g.encode_move(SpellingBeeMove::Tap(6)), 6);
        assert_eq!(g.encode_move(SpellingBeeMove::Submit), 8);
        assert_eq!(g.decode_move(12), None);
        assert_eq!(g.decode_move(u32::MAX), None);
        assert_eq!(g.move_squares(SpellingBeeMove::Tap(3)), vec![3]);
        assert!(g.move_squares(SpellingBeeMove::Submit).is_empty());
    }

    #[test]
    fn fresh_state_deals_a_new_hive() {
        let g = SpellingBee::new(11);
        let first = g.fresh_state(123, 3);
        let second = g.fresh_state(123, 3);
        assert_eq!(first, second, "same parameters, same fresh game");
        assert!(
            (first.center_letter(), first.sorted_letters())
                != (g.center_letter(), g.sorted_letters()),
            "the restart dealing a different hive"
        );
        assert!(first.current().is_empty());
        assert!(first.found_words().is_empty());
        assert_eq!(first.score(), 0);
        assert_eq!(first.invalid(), 0);
        assert_eq!(first.hints_used(), 0);
        assert!(!first.is_finished());
        assert_eq!(first.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn replay_determinism_same_seed_same_moves() {
        // Includes a Shuffle, which advances the in-state RNG: the
        // replay must still rebuild byte-for-byte.
        let moves = [
            SpellingBeeMove::Tap(0),
            SpellingBeeMove::Tap(1),
            SpellingBeeMove::Delete,
            SpellingBeeMove::Shuffle,
            SpellingBeeMove::Hint,
            SpellingBeeMove::Tap(2),
            SpellingBeeMove::Finish,
        ];
        let mut first = SpellingBee::new(9);
        let mut second = SpellingBee::new(9);
        for &mv in &moves {
            assert!(first.is_legal(mv), "move {mv:?} is legal in the replay");
            first.apply(mv);
            second.apply(mv);
        }
        assert_eq!(first, second);
        assert_eq!(first.letters(), second.letters());
        assert_eq!(first.outcome(), Outcome::Won(0));
    }
}
