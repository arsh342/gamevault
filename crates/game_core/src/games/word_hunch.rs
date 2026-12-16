//! WordHunch (Wordle renamed). See PARITY.md §10 and PLAN.md §4.3.
//!
//! # Rules
//! - Six guesses at a five-letter answer. Move codes use the shared u32 FFI.
//! - Two-pass letter scoring: green = correct position, yellow = correct
//!   letter wrong position, grey = not in word.
//! - Any five letters are accepted as a guess (owner decision, batch D);
//!   the dictionary is the answer pool (`is_valid_word` is UI pre-validation
//!   only), superseding the old dictionary-check rule. Repeating a guess
//!   (in any case) is the one letter-level rejection besides wrong length.
//! - Giving up is a real move: it ends the game lost at once, without
//!   consuming a guess row, and the answer stays readable for the result
//!   sheet. See the move encoding below.
//! - New word each round; coming back to a finished game starts a new word
//!   (fixes the old bug that reopened the same word).
//! - Daily word: the date sets the seed so everyone gets the same word.
//!
//! # State
//! The answer word, the list of guesses, and per-guess results.
//! A guess result is a vector of (letter, colour) pairs.
//!
//! # Move encoding
//! A move is a five-letter guess packed as five bits per letter (25 bits).
//! Code 0 is reserved for the give-up move `[0; 7]` (packed guesses are
//! always >= 1 << 20, so 0 is unreachable by packing; same convention as
//! Backgammon's Roll and GoFish's Draw, which also decode code 0).

use crate::rng::{GameRng, derive_seed};
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Hash)]
pub enum Tile {
    #[default]
    Absent,
    Present,
    Correct,
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Hash)]
pub struct GuessResult {
    pub word: [u8; 7],
    pub len: u8,
    pub tiles: [Tile; 7],
}

impl Default for WordHunch {
    fn default() -> Self {
        Self::new(0)
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub struct WordHunch {
    answer: [u8; 7],
    answer_len: u8,
    guesses: [GuessResult; 6],
    guess_count: u8,
    status: PuzzleStatus,
    /// True only when the loss came from the give-up move (vs running out
    /// of guesses). Lets the core/tests tell the two losses apart; clients
    /// see it as Lost with fewer than six submitted guesses.
    gave_up: bool,
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Hash)]
enum PuzzleStatus {
    #[default]
    Ready,
    Playing,
    Won,
    Lost,
}

// Keep move codes within u32: five letters use 25 bits in the shared FFI contract.
const WORD_LIST: &str = include_str!("../../data/word_hunch/word_hunch_words.txt");

/// Reserved move code for giving up; see the module docs on move encoding.
const GIVE_UP_CODE: u32 = 0;
const GIVE_UP_MOVE: [u8; 7] = [0u8; 7];

fn dictionary() -> impl Iterator<Item = &'static str> {
    WORD_LIST.lines().filter(|word| word.len() == 5)
}

/// The 5-letter dictionary, split once and cached (the source list is static;
/// re-splitting it on every snapshot was pure allocation churn).
fn word_list() -> &'static [&'static str] {
    static WORDS: std::sync::OnceLock<Vec<&'static str>> = std::sync::OnceLock::new();
    WORDS.get_or_init(|| WORD_LIST.lines().filter(|word| word.len() == 5).collect())
}

impl WordHunch {
    pub fn new(seed: u64) -> Self {
        let words: Vec<_> = dictionary().collect();
        let idx = (seed % words.len() as u64) as usize;
        let word = words[idx].as_bytes();
        let mut answer = [0u8; 7];
        for (i, &b) in word.iter().enumerate() {
            answer[i] = b;
        }
        Self {
            answer,
            answer_len: word.len() as u8,
            guesses: [GuessResult { word: [0; 7], len: 0, tiles: [Tile::Absent; 7] }; 6],
            guess_count: 0,
            status: PuzzleStatus::Playing,
            gave_up: false,
        }
    }

    pub fn answer(&self) -> &[u8] {
        &self.answer[..self.answer_len as usize]
    }

    pub fn guess_count(&self) -> u8 {
        self.guess_count
    }

    pub fn word_length(&self) -> u8 {
        self.answer_len
    }

    pub fn status(&self) -> PuzzleStatus {
        self.status
    }

    /// True when the game was lost by giving up rather than by using all
    /// six guesses.
    pub fn gave_up(&self) -> bool {
        self.gave_up
    }

    /// Letter code at grid position `i` (row-major using the answer length as width).
    /// Returns 0 for empty cells, 1–26 for A–Z.
    pub fn letter(&self, i: u8) -> u8 {
        let width = self.answer_len as usize;
        if usize::from(i) >= width * self.guesses.len() {
            return 0;
        }
        let row = (i as usize) / width;
        let col = (i as usize) % width;
        if row < self.guesses.len() {
            let g = &self.guesses[row];
            if col < g.len as usize {
                return (g.word[col] - b'A' + 1) as u8;
            }
        }
        0
    }

    /// Cell state at grid position `i`: 0 = absent, 1 = present, 2 = correct.
    pub fn cell_state(&self, i: u8) -> u8 {
        let width = self.answer_len as usize;
        if usize::from(i) >= width * self.guesses.len() {
            return 0;
        }
        let row = (i as usize) / width;
        let col = (i as usize) % width;
        if row < self.guesses.len() && col < self.guesses[row].len as usize {
            match self.guesses[row].tiles[col] {
                Tile::Absent => 0,
                Tile::Present => 1,
                Tile::Correct => 2,
            }
        } else {
            0
        }
    }

    /// The row currently being filled (0–5).
    pub fn row(&self) -> u8 {
        self.guess_count
    }

    /// The column the cursor is on (0–6).
    pub fn col(&self) -> u8 {
        self.guesses.get(self.guess_count as usize).map_or(0, |guess| guess.len)
    }

    /// Valid guess words remaining, alphabetical.
    pub fn valid_words(&self) -> Vec<String> {
        word_list().iter().map(|w| (*w).to_owned()).collect()
    }

    fn score_guess(&self, guess: &[u8]) -> [Tile; 7] {
        let mut tiles = [Tile::Absent; 7];
        let mut answer_remaining = [0u8; 7];
        let mut ar_len = 0;
        // Pass 1: correct positions.
        for i in 0..guess.len() {
            if guess[i] == self.answer[i] {
                tiles[i] = Tile::Correct;
            } else {
                answer_remaining[ar_len] = self.answer[i];
                ar_len += 1;
            }
        }
        // Pass 2: present but wrong position.
        for i in 0..guess.len() {
            if tiles[i] == Tile::Correct {
                continue;
            }
            for j in 0..ar_len {
                if answer_remaining[j] == guess[i] {
                    tiles[i] = Tile::Present;
                    answer_remaining[j] = 0;
                    break;
                }
            }
        }
        tiles
    }

    /// Whether `normalized` (already upper-cased) was already submitted.
    /// Stored guesses are normalised to uppercase by `apply`.
    fn already_guessed(&self, normalized: &[u8]) -> bool {
        self.guesses[..self.guess_count as usize]
            .iter()
            .any(|g| g.len as usize == normalized.len() && &g.word[..g.len as usize] == normalized)
    }

    pub fn is_valid_word(&self, word: &[u8]) -> bool {
        let len = word.len();
        if len != 5 {
            return false;
        }
        let s = std::str::from_utf8(word).unwrap_or("");
        word_list().iter().any(|word| word.len() == len && word.eq_ignore_ascii_case(s))
    }
}

impl Rules for WordHunch {
    type Move = [u8; 7];

    fn seats(&self) -> u8 {
        1
    }

    fn to_move(&self) -> Seat {
        0
    }

    fn legal_moves(&self, out: &mut Vec<[u8; 7]>) {
        if self.status != PuzzleStatus::Playing {
            return;
        }
        // The dictionary pool enumerates candidate guesses for the AI
        // fallback and move-code snapshots. It does NOT gate human play:
        // `is_legal` accepts any five letters, and enumerating all 26^5
        // combinations into every snapshot would be absurd.
        for word in word_list()
            .iter()
            .copied()
            .filter(|word| word.len() == self.answer_len as usize)
            .filter(|word| !self.already_guessed(word.as_bytes()))
        {
            let mut move_word = [0u8; 7];
            move_word[..word.len()].copy_from_slice(word.as_bytes());
            out.push(move_word);
        }
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // Each restart deals a new word (never the initial game's word).
        for attempt in 0..1000u64 {
            let candidate = WordHunch::new(derive_seed(
                seed,
                games_started.wrapping_mul(1000).wrapping_add(attempt),
            ));
            if candidate.answer != self.answer {
                return candidate;
            }
        }
        WordHunch::new(derive_seed(seed, games_started))
    }

    fn apply(&mut self, mv: [u8; 7]) {
        if self.status != PuzzleStatus::Playing {
            return;
        }
        if mv == GIVE_UP_MOVE {
            self.gave_up = true;
            self.status = PuzzleStatus::Lost;
            return;
        }
        // Callers check `is_legal` first (Session does); guard anyway so a
        // direct illegal apply (repeat, wrong length) is a harmless no-op
        // instead of consuming a row.
        if !self.is_legal(mv) {
            return;
        }
        // Determine actual length: first zero byte. Normalise case so a
        // lowercase guess scores and can win like its uppercase form.
        let len = mv.iter().position(|&b| b == 0).unwrap_or(7) as u8;
        let mut normalized = [0u8; 7];
        for (i, &b) in mv[..len as usize].iter().enumerate() {
            normalized[i] = b.to_ascii_uppercase();
        }
        let word = &normalized[..len as usize];
        let tiles = self.score_guess(word);
        self.guesses[self.guess_count as usize] = GuessResult {
            word: {
                let mut w = [0u8; 7];
                for (i, &b) in word.iter().enumerate() {
                    w[i] = b;
                }
                w
            },
            len,
            tiles,
        };
        self.guess_count += 1;
        if word == self.answer() {
            self.status = PuzzleStatus::Won;
        } else if self.guess_count >= 6 {
            self.status = PuzzleStatus::Lost;
        }
    }

    fn outcome(&self) -> Outcome {
        match self.status {
            PuzzleStatus::Won => Outcome::Won(0),
            PuzzleStatus::Lost => Outcome::Lost(0),
            _ => Outcome::Ongoing,
        }
    }

    fn is_legal(&self, mv: [u8; 7]) -> bool {
        if self.status != PuzzleStatus::Playing {
            return false;
        }
        if mv == GIVE_UP_MOVE {
            return true;
        }
        let len = mv.iter().position(|&b| b == 0).unwrap_or(7) as u8;
        if len != 5 || !mv[..5].iter().all(|b| matches!(b, b'A'..=b'Z' | b'a'..=b'z')) {
            return false;
        }
        let mut normalized = [0u8; 7];
        for (i, &b) in mv[..5].iter().enumerate() {
            normalized[i] = b.to_ascii_uppercase();
        }
        !self.already_guessed(&normalized[..5])
    }

    fn encode_move(&self, mv: [u8; 7]) -> u32 {
        if mv == GIVE_UP_MOVE {
            return GIVE_UP_CODE;
        }
        // Encoding packs 5 bits/letter; lowercase bytes would spill into
        // neighbouring fields, so letters must be uppercase A-Z.
        let len = mv.iter().position(|&b| b == 0).unwrap_or(7);
        debug_assert!(
            (1..=7).contains(&len) && mv[..len].iter().all(|b| (b'A'..=b'Z').contains(b)),
            "WordHunch move letters must be uppercase A-Z"
        );
        let mut code: u32 = 0;
        for &b in &mv {
            if b == 0 {
                break;
            }
            let v = (b as u32).wrapping_sub(b'A' as u32) + 1;
            code = (code << 5) | v;
        }
        code
    }

    fn decode_move(&self, code: u32) -> Option<[u8; 7]> {
        if code == GIVE_UP_CODE {
            return Some(GIVE_UP_MOVE);
        }
        if (code >> 31) != 0 {
            return None;
        }
        let mut mv = [0u8; 7];
        let mut remaining = code;
        let mut values = [0u8; 7];
        let mut count = 0;
        while remaining != 0 && count < 7 {
            values[count] = (remaining & 0x1F) as u8;
            remaining >>= 5;
            count += 1;
        }
        if remaining != 0 {
            return None;
        }
        for (index, value) in values[..count].iter().rev().enumerate() {
            if !(1..=26).contains(value) {
                return None;
            }
            mv[index] = b'A' + value - 1;
        }
        Some(mv)
    }
}

impl AiPlayer for WordHunch {
    // WordHunch is solo; there's no AI. Return a legal guess instead of a
    // dummy illegal move so an AI seat can never panic Session::play_ai
    // (the FFI layer rejects AI seats for WordHunch regardless).
    fn choose_move(&self, _difficulty: Difficulty, _rng: &mut GameRng) -> [u8; 7] {
        let mut legal = Vec::new();
        self.legal_moves(&mut legal);
        legal.first().copied().unwrap_or([0u8; 7])
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn scores_a_guess() {
        let g = WordHunch::new(1);
        let ans = g.answer();
        assert!(ans.len() >= 4 && ans.len() <= 7);
        // Score a guess equal to the answer.
        let mut mv = [0u8; 7];
        for (i, &b) in ans.iter().enumerate() {
            mv[i] = b;
        }
        let tiles = g.score_guess(&mv);
        for &t in &tiles[..ans.len()] {
            assert_eq!(t, Tile::Correct);
        }
    }

    #[test]
    fn win_and_loss() {
        let mut g = WordHunch::new(1);
        let ans = g.answer().to_vec();
        let mut mv = [0u8; 7];
        for (i, &b) in ans.iter().enumerate() {
            mv[i] = b;
        }
        g.apply(mv);
        assert_eq!(g.status, PuzzleStatus::Won);
    }

    #[test]
    fn duplicate_letters_are_scored_with_consumption() {
        // The classic Wordle duplicate bug: a guess letter may be credited
        // at most as many times as the answer holds it (after greens).
        fn staged(answer: &[u8; 5]) -> WordHunch {
            let mut g = WordHunch::new(0);
            g.answer = [0u8; 7];
            g.answer[..5].copy_from_slice(answer);
            g.answer_len = 5;
            g
        }
        use Tile::{Absent as A, Correct as C, Present as P};
        let cases: [([u8; 5], [u8; 5], [Tile; 5]); 6] = [
            // SPEED vs EEEEE: only the two green Es count; no spare yellows.
            (*b"SPEED", *b"EEEEE", [A, A, C, C, A]),
            // SPEED vs ERASE: both Es and the S are present exactly once each.
            (*b"SPEED", *b"ERASE", [P, A, A, P, P]),
            // ABBEY vs BABES: the single non-green B and the A are present.
            (*b"ABBEY", *b"BABES", [P, P, C, C, A]),
            // LLAMA vs ALARM: A and M consumed from the non-green remainder.
            (*b"LLAMA", *b"ALARM", [P, C, C, A, P]),
            // AABBC vs BBAAB: two Bs and two As present; the third B is not.
            (*b"AABBC", *b"BBAAB", [P, P, P, P, A]),
            // EERIE vs ELITE: the non-green E was consumed by the greens.
            (*b"EERIE", *b"ELITE", [C, A, P, A, C]),
        ];
        for (answer, guess, expected) in cases {
            let g = staged(&answer);
            let tiles = g.score_guess(&guess);
            assert_eq!(
                &tiles[..5],
                &expected,
                "answer {} vs guess {}",
                std::str::from_utf8(&answer).unwrap(),
                std::str::from_utf8(&guess).unwrap()
            );
        }
    }

    #[test]
    fn word_pool_has_no_duplicate_answers() {
        // Duplicates would double-weight those answers in the seed pick and
        // repeat them in legal_moves / valid_words.
        let words = word_list();
        let mut unique: Vec<&str> = words.to_vec();
        unique.sort_unstable();
        unique.dedup();
        assert_eq!(unique.len(), words.len(), "duplicate words in the pool");
        assert!(words.iter().all(|w| w.len() == 5 && w.bytes().all(|b| b.is_ascii_uppercase())));
    }

    #[test]
    fn invalid_word_rejected() {
        // Any five letters are a legal guess now (the dictionary is only the
        // answer pool); wrong length is still illegal.
        let g = WordHunch::new(1);
        let mut mv = [0u8; 7];
        mv[..5].copy_from_slice(b"XXXXX");
        assert!(!g.is_valid_word(&mv[..5]));
        assert!(g.is_legal(mv));
        let mut short = [0u8; 7];
        short[..4].copy_from_slice(b"XXXX");
        assert!(!g.is_legal(short));
    }

    #[test]
    fn encode_decode_round_trip() {
        let g = WordHunch::new(1);
        for word in ["TREE", "APPLE", "PUZZLE", "ANOTHER"] {
            let mut mv = [0u8; 7];
            for (i, b) in word.bytes().enumerate() {
                mv[i] = b;
            }
            let code = g.encode_move(mv);
            assert_eq!(g.decode_move(code), Some(mv));
        }
    }

    #[test]
    fn rejects_nonzero_bits_after_seven_letters() {
        let g = WordHunch::new(1);
        let seven_letters = "ANOTHER"
            .bytes()
            .fold(0u32, |packed, letter| (packed << 5) | u32::from(letter - b'A' + 1));
        assert_eq!(g.decode_move((1 << 31) | seven_letters), None);
    }

    #[test]
    fn letter_and_state_indices_are_bounded_for_all_board_lengths() {
        let g = WordHunch::new(0);
        let width = g.word_length();
        let last_index = width * 6 - 1;
        assert_eq!(g.letter(last_index), 0);
        assert_eq!(g.cell_state(last_index), 0);
        assert_eq!(g.letter(41), 0);
        assert_eq!(g.cell_state(41), 0);
    }

    #[test]
    fn cursor_tracks_letters_in_the_active_guess() {
        let mut g = WordHunch::new(1);
        let mut guess = [0u8; 7];
        guess[..5].copy_from_slice(b"APPLE");
        g.apply(guess);
        assert_eq!(g.row(), 1);
        assert_eq!(g.col(), 0);
        assert_eq!(g.letter(0), 1);
        assert_eq!(g.letter(1), 16);
    }

    #[test]
    fn encoded_moves_reject_invalid_letter_codes() {
        let g = WordHunch::new(1);
        assert_eq!(g.decode_move(31), None);
    }

    #[test]
    fn restart_deals_a_new_word() {
        use crate::session::{SeatKind, Session};
        let mut s = Session::new(WordHunch::new(7), vec![SeatKind::Human], 7);
        let first = s.state().answer().to_vec();
        s.restart();
        assert_ne!(s.state().answer(), first.as_slice(), "restart must deal a different word");
    }

    #[test]
    fn apply_after_loss_does_not_panic() {
        let mut g = WordHunch::new(1);
        // Six distinct wrong guesses (repeats are rejected now, so the
        // same word six times would only ever consume one row).
        let wrong: Vec<Vec<u8>> = dictionary()
            .filter(|w| w.as_bytes() != g.answer())
            .take(6)
            .map(|w| w.as_bytes().to_vec())
            .collect();
        assert_eq!(wrong.len(), 6);
        for word in &wrong {
            let mut mv = [0u8; 7];
            mv[..5].copy_from_slice(word);
            g.apply(mv);
        }
        assert_eq!(g.status, PuzzleStatus::Lost);
        assert!(!g.gave_up(), "running out of guesses is not giving up");
        // A seventh apply must be a harmless no-op, not an out-of-bounds panic.
        let mut mv = [0u8; 7];
        mv[..5].copy_from_slice(&wrong[0]);
        g.apply(mv);
        assert_eq!(g.guess_count, 6);
    }

    #[test]
    fn lowercase_guess_can_win() {
        let mut g = WordHunch::new(1);
        let mut mv = [0u8; 7];
        for (i, &b) in g.answer().iter().enumerate() {
            mv[i] = b.to_ascii_lowercase();
        }
        g.apply(mv);
        assert_eq!(g.status, PuzzleStatus::Won);
    }

    fn staged_game(answer: &[u8; 5]) -> WordHunch {
        let mut g = WordHunch::new(0);
        g.answer = [0u8; 7];
        g.answer[..5].copy_from_slice(answer);
        g.answer_len = 5;
        g
    }

    fn move_of(word: &[u8; 5]) -> [u8; 7] {
        let mut mv = [0u8; 7];
        mv[..5].copy_from_slice(word);
        mv
    }

    #[test]
    fn any_five_letters_submit_and_score_against_the_answer() {
        // XQZJK is not a dictionary word: acceptance is letter-range only
        // (the dictionary is just the answer pool), and scoring still runs
        // against the answer with duplicate consumption.
        let mut g = staged_game(b"SPEED");
        assert!(!g.is_valid_word(b"XQZJK"));
        let mv = move_of(b"XQZJK");
        assert!(g.is_legal(mv));
        assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv));
        g.apply(mv);
        assert_eq!(g.guess_count(), 1);
        assert_eq!(&g.guesses[0].word[..5], b"XQZJK");
        assert!(g.guesses[0].tiles[..5].iter().all(|&t| t == Tile::Absent));

        // AAABB vs ABBEY: the A is green once; both Bs are present exactly
        // as many times as the answer holds non-green Bs.
        use Tile::{Absent as A, Correct as C, Present as P};
        let mut g = staged_game(b"ABBEY");
        let mv = move_of(b"AAABB");
        assert!(g.is_legal(mv));
        g.apply(mv);
        assert_eq!(&g.guesses[0].tiles[..5], &[C, A, A, P, P]);
    }

    #[test]
    fn repeated_guess_is_rejected() {
        let mut g = staged_game(b"SPEED");
        let mv = move_of(b"XQZJK");
        assert!(g.is_legal(mv));
        g.apply(mv);
        assert!(!g.is_legal(mv), "the same guess twice");
        let mut lower = [0u8; 7];
        lower[..5].copy_from_slice(b"xqzjk");
        assert!(!g.is_legal(lower), "case variants are the same guess");
        g.apply(mv);
        assert_eq!(g.guess_count(), 1);
        assert_eq!(g.status(), PuzzleStatus::Playing);
    }

    #[test]
    fn give_up_ends_the_game_lost_and_keeps_the_answer() {
        let mut g = staged_game(b"SPEED");
        g.apply(move_of(b"XQZJK"));
        assert!(g.is_legal(GIVE_UP_MOVE));
        assert_eq!(g.encode_move(GIVE_UP_MOVE), GIVE_UP_CODE);
        assert_eq!(g.decode_move(GIVE_UP_CODE), Some(GIVE_UP_MOVE));
        g.apply(GIVE_UP_MOVE);
        assert_eq!(g.status(), PuzzleStatus::Lost);
        assert!(g.gave_up());
        assert_eq!(g.outcome(), Outcome::Lost(0));
        assert_eq!(g.guess_count(), 1, "giving up consumes no guess row");
        assert_eq!(g.answer(), b"SPEED", "the answer is revealable once over");
        assert!(!g.is_legal(GIVE_UP_MOVE), "cannot give up twice");
        assert!(!g.is_legal(move_of(b"APPLE")));
        g.apply(move_of(b"APPLE"));
        assert_eq!(g.guess_count(), 1);

        // Giving up before any guess is also terminal.
        let mut fresh = staged_game(b"ABBEY");
        assert!(fresh.is_legal(GIVE_UP_MOVE));
        fresh.apply(GIVE_UP_MOVE);
        assert_eq!(fresh.status(), PuzzleStatus::Lost);
        assert_eq!(fresh.guess_count(), 0);
    }

    #[test]
    fn give_up_replays_through_a_session_like_any_play() {
        use crate::session::{SeatKind, Session};
        let mut s = Session::new(WordHunch::new(7), vec![SeatKind::Human], 7);
        let answer = s.state().answer().to_vec();
        let guess = s
            .state()
            .decode_move(s.state().encode_move(move_of(b"XQZJK")))
            .expect("a packed guess decodes");
        s.play_human(guess).expect("a nonsense guess is accepted");
        let mv = s.state().decode_move(GIVE_UP_CODE).expect("the give-up code decodes");
        s.play_human(mv).expect("giving up is accepted");
        assert_eq!(s.outcome(), Outcome::Lost(0));
        assert_eq!(s.last_move_code(), Some(GIVE_UP_CODE));

        // Process-death replay: a fresh session re-applying the recorded
        // history (what the Android VM does from SavedStateHandle) lands
        // in the same terminal state with the same answer.
        let mut replay = Session::new(WordHunch::new(7), vec![SeatKind::Human], 7);
        for mv in s.history() {
            replay.play_human(*mv).expect("recorded moves replay");
        }
        assert_eq!(replay.outcome(), Outcome::Lost(0));
        assert_eq!(replay.state().answer(), answer.as_slice());
        assert!(replay.state().gave_up());
    }
}
