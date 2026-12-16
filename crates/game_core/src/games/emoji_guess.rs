//! Emoji Guess: read the emojis, name the thing.
//!
//! # Rules
//! - One seat (solo, untimed, endless). Each round deals one puzzle
//!   from the bank in `data/emoji_guess/emoji_guess_data.txt`: a sequence of 2–6
//!   emojis, its category (one of [`CATEGORIES`], shown as the hint),
//!   and exactly four written options — the answer plus three
//!   distinct distractors drawn from puzzles in the *same* category.
//! - A correct pick scores [`BASE_POINTS`] plus a streak bonus of
//!   [`STREAK_BONUS_STEP`] × the streak *before* the pick, capped at
//!   [`MAX_STREAK_BONUS`] (see [`correct_points`]), and grows the
//!   streak by one. A wrong pick scores nothing, resets the streak
//!   to 0 and costs one life. A run starts with [`START_LIVES`]
//!   lives.
//! - The game is never won. It ends in `Outcome::Lost(0)` only when
//!   a round is advanced with no lives left: spending the last life
//!   still shows that round's reveal (`picked` / `picked_correct`),
//!   and the advance that follows ends the run.
//!
//! # Moves and the advance
//! [`EmojiGuessMove::Pick`] (`0..=3`) is the only move. While
//! `picked == -1` it records the pick for the current round. Once a
//! pick is recorded (`picked >= 0`), applying any `Pick` advances:
//! round + 1, a fresh puzzle, `picked` back to -1, and no scoring —
//! or, with no lives left, the loss above. A pick outside `0..=3` is
//! illegal in both phases and applying it is a no-op (house style).
//!
//! # Deck and replay
//! Puzzles are dealt from a seeded shuffled deck
//! ([`EmojiGuess::deck`]): every puzzle appears exactly once per
//! cycle, and a reshuffled deck never opens with the previous
//! cycle's last puzzle. All randomness comes from a SplitMix64
//! generator whose state is carried in the game state (the
//! Pig/SpellingBee precedent), so a seed plus its move log rebuilds
//! a run byte-for-byte.

use crate::rng::derive_seed;
use crate::rules::{Outcome, Rules, Seat};

/// Fixed seed for `Default`: games constructed without an explicit
/// seed (tests, defaults) still get a deterministic, playable deck.
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

/// Lives a run starts with.
pub const START_LIVES: u32 = 3;
/// Base points for a correct pick, before the streak bonus.
pub const BASE_POINTS: u32 = 10;
/// Streak bonus per streak point held before the pick.
pub const STREAK_BONUS_STEP: u32 = 2;
/// Cap on the streak bonus.
pub const MAX_STREAK_BONUS: u32 = 20;
/// Written options dealt each round: the answer plus three
/// distractors from the same category.
pub const OPTION_COUNT: usize = 4;

/// The eight puzzle categories, in bank order. Shown to the player
/// as the hint for the current round.
pub const CATEGORIES: [&str; 8] = [
    "Movies",
    "Places",
    "People & Characters",
    "Books & Stories",
    "Songs & Music",
    "Food & Drink",
    "Animals & Nature",
    "Sports & Games",
];

/// The puzzle bank: one puzzle per line as
/// `Category|Answer|emoji sequence` (see the module docs).
pub const DATA: &str = include_str!("../../data/emoji_guess/emoji_guess_data.txt");

/// Points for a correct pick made at `streak_before` consecutive
/// correct picks: [`BASE_POINTS`] + [`STREAK_BONUS_STEP`] ×
/// `streak_before`, bonus capped at [`MAX_STREAK_BONUS`].
pub fn correct_points(streak_before: u32) -> u32 {
    BASE_POINTS
        .saturating_add(streak_before.saturating_mul(STREAK_BONUS_STEP).min(MAX_STREAK_BONUS))
}

/// Next SplitMix64 output, advancing `rng_state` (the same step and
/// finaliser as Pig's dice and Spelling Bee's hive pick).
fn splitmix_next(rng_state: &mut u64) -> u64 {
    *rng_state = rng_state.wrapping_add(0x9E37_79B9_7F4A_7C15);
    let mut z = *rng_state;
    z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    z ^ (z >> 31)
}

/// In-place Fisher–Yates shuffle (descending) over `rng_state`.
fn shuffle<T>(items: &mut [T], rng_state: &mut u64) {
    for i in (1..items.len()).rev() {
        let j = (splitmix_next(rng_state) % (i as u64 + 1)) as usize;
        items.swap(i, j);
    }
}

/// One line of the puzzle bank.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct PuzzleEntry {
    category: &'static str,
    answer: &'static str,
    emojis: &'static str,
}

/// The whole bank, parsed once and cached: lines of [`DATA`] with
/// exactly three non-empty fields and a known category, in file
/// order. (The shipped bank is pinned by tests to be fully valid,
/// so the filter never drops a line in practice.)
fn puzzles() -> &'static [PuzzleEntry] {
    static PUZZLES: std::sync::OnceLock<Vec<PuzzleEntry>> = std::sync::OnceLock::new();
    PUZZLES
        .get_or_init(|| {
            DATA.lines()
                .filter_map(|line| {
                    let mut fields = line.split('|');
                    let entry = PuzzleEntry {
                        category: fields.next()?.trim(),
                        answer: fields.next()?.trim(),
                        emojis: fields.next()?.trim(),
                    };
                    if fields.next().is_some()
                        || entry.category.is_empty()
                        || entry.answer.is_empty()
                        || entry.emojis.is_empty()
                        || !CATEGORIES.contains(&entry.category)
                    {
                        return None;
                    }
                    Some(entry)
                })
                .collect()
        })
        .as_slice()
}

/// A move in Emoji Guess: pick option `i` (`0..=3`). While a pick is
/// awaiting, this records the pick; once a pick is recorded, any
/// `Pick` advances to the next round (or ends the run with no lives
/// left) — see the module docs.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub enum EmojiGuessMove {
    /// Pick the option at index `i` (0–3), or advance once a pick is
    /// already recorded.
    Pick(u8),
}

#[derive(Clone, Debug, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
pub struct EmojiGuess {
    /// Puzzle indices in deal order for the current cycle.
    deck: Vec<usize>,
    /// Position of `current` within `deck`.
    deck_pos: usize,
    /// Index into [`puzzles`] of the puzzle being shown.
    current: usize,
    /// The four written options for the current round.
    options: Vec<String>,
    /// Index of the correct option within `options` (0–3).
    answer_index: u8,
    /// 1-based current round.
    round: u32,
    /// Running score.
    score: u32,
    /// Consecutive correct picks.
    streak: u32,
    /// Lives remaining (0–[`START_LIVES`]).
    lives_left: u32,
    /// -1 while awaiting a pick; otherwise the picked option (0–3).
    picked: i8,
    /// Whether the recorded pick was correct.
    picked_correct: bool,
    /// Set by advancing with no lives left; the only loss.
    game_over: bool,
    /// SplitMix64 state, advanced by every shuffle (deck and
    /// options), so replays rebuild exactly.
    rng_state: u64,
}

impl Default for EmojiGuess {
    fn default() -> Self {
        Self::new(DEFAULT_SEED)
    }
}

impl EmojiGuess {
    /// New run from `seed`: shuffle a full deck of the bank and deal
    /// its first puzzle as round 1.
    pub fn new(seed: u64) -> Self {
        let mut rng_state = seed;
        let mut deck: Vec<usize> = (0..puzzles().len()).collect();
        shuffle(&mut deck, &mut rng_state);
        let current = deck.first().copied().unwrap_or(0);
        let mut game = Self {
            deck,
            deck_pos: 0,
            current,
            options: Vec::new(),
            answer_index: 0,
            round: 1,
            score: 0,
            streak: 0,
            lives_left: START_LIVES,
            picked: -1,
            picked_correct: false,
            game_over: false,
            rng_state,
        };
        game.deal_options();
        game
    }

    /// The emoji sequence to read (e.g. `"🦁👑"`).
    pub fn emojis(&self) -> &str {
        puzzles().get(self.current).map_or("", |entry| entry.emojis)
    }

    /// The current puzzle's category, shown as the hint.
    pub fn category(&self) -> &str {
        puzzles().get(self.current).map_or("", |entry| entry.category)
    }

    /// The correct written answer for the current round.
    pub fn answer(&self) -> &str {
        puzzles().get(self.current).map_or("", |entry| entry.answer)
    }

    /// The four options for the current round.
    pub fn options(&self) -> &[String] {
        &self.options
    }

    /// Index of the correct option within [`EmojiGuess::options`].
    pub fn answer_index(&self) -> u8 {
        self.answer_index
    }

    /// 1-based current round.
    pub fn round(&self) -> u32 {
        self.round
    }

    /// Running score.
    pub fn score(&self) -> u32 {
        self.score
    }

    /// Consecutive correct picks.
    pub fn streak(&self) -> u32 {
        self.streak
    }

    /// Lives remaining.
    pub fn lives_left(&self) -> u32 {
        self.lives_left
    }

    /// -1 while awaiting a pick; otherwise the picked option (0–3).
    pub fn picked(&self) -> i8 {
        self.picked
    }

    /// Whether the recorded pick was correct.
    pub fn picked_correct(&self) -> bool {
        self.picked_correct
    }

    /// Current SplitMix64 state (advanced by every shuffle).
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }

    /// Deal the options for `current`: the answer plus three
    /// distinct distractors from the same category, shuffled.
    fn deal_options(&mut self) {
        let bank = puzzles();
        let Some(entry) = bank.get(self.current) else {
            self.options = Vec::new();
            self.answer_index = 0;
            return;
        };
        let answer = entry.answer;
        let category = entry.category;
        // Same-category distractors first; the shipped bank has at
        // least 40 puzzles per category, so the fallback below (any
        // other distinct answer) never triggers in practice — it only
        // keeps a future trimmed bank from dealing fewer than four.
        let mut pool: Vec<usize> = bank
            .iter()
            .enumerate()
            .filter(|&(i, other)| i != self.current && other.category == category)
            .map(|(i, _)| i)
            .collect();
        shuffle(&mut pool, &mut self.rng_state);
        let mut options: Vec<String> =
            pool.iter().take(OPTION_COUNT - 1).map(|&i| bank[i].answer.to_owned()).collect();
        if options.len() < OPTION_COUNT - 1 {
            let mut rest: Vec<usize> = (0..bank.len()).filter(|&i| i != self.current).collect();
            shuffle(&mut rest, &mut self.rng_state);
            for i in rest {
                if options.len() >= OPTION_COUNT - 1 {
                    break;
                }
                let candidate = bank[i].answer;
                if candidate != answer && !options.iter().any(|o| o == candidate) {
                    options.push(candidate.to_owned());
                }
            }
        }
        let mut options = {
            let mut all = vec![answer.to_owned()];
            all.append(&mut options);
            all
        };
        shuffle(&mut options, &mut self.rng_state);
        self.answer_index =
            options.iter().position(|option| option == answer).map_or(0, |index| index as u8);
        self.options = options;
    }

    /// Move to the next puzzle in the deck, reshuffling a fresh
    /// cycle when the deck is exhausted (never opening the new
    /// cycle with the previous cycle's last puzzle).
    fn advance_deck(&mut self) {
        if self.deck.is_empty() {
            return;
        }
        self.deck_pos += 1;
        if self.deck_pos >= self.deck.len() {
            let last = self.current;
            let mut deck: Vec<usize> = (0..puzzles().len()).collect();
            shuffle(&mut deck, &mut self.rng_state);
            if deck.len() > 1 && deck[0] == last {
                let other =
                    1 + (splitmix_next(&mut self.rng_state) % (deck.len() as u64 - 1)) as usize;
                deck.swap(0, other);
            }
            self.deck = deck;
            self.deck_pos = 0;
        }
        if let Some(&next) = self.deck.get(self.deck_pos) {
            self.current = next;
        }
        self.deal_options();
    }
}

impl Rules for EmojiGuess {
    type Move = EmojiGuessMove;

    fn seats(&self) -> u8 {
        1
    }

    fn to_move(&self) -> Seat {
        0
    }

    fn legal_moves(&self, out: &mut Vec<EmojiGuessMove>) {
        if self.outcome().is_over() {
            return;
        }
        // The same four picks are legal in both phases: record the
        // pick while awaiting, advance once a pick is recorded.
        out.extend((0..OPTION_COUNT as u8).map(EmojiGuessMove::Pick));
    }

    fn apply(&mut self, mv: EmojiGuessMove) {
        // An over or illegal move is a no-op (house style).
        if !self.is_legal(mv) {
            return;
        }
        let EmojiGuessMove::Pick(option) = mv;
        if self.picked >= 0 {
            // Advance: show the next round without scoring, or end
            // the run if the last life was spent on the pick just
            // revealed.
            if self.lives_left == 0 {
                self.game_over = true;
                return;
            }
            self.round = self.round.saturating_add(1);
            self.picked = -1;
            self.picked_correct = false;
            self.advance_deck();
        } else {
            self.picked = option as i8;
            self.picked_correct = option == self.answer_index;
            if self.picked_correct {
                self.score = self.score.saturating_add(correct_points(self.streak));
                self.streak = self.streak.saturating_add(1);
            } else {
                self.lives_left = self.lives_left.saturating_sub(1);
                self.streak = 0;
            }
        }
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // `games_started == 0` is a plain reseed. Restarts deal a
        // new deck whose opening puzzle differs from the current
        // game's, trying successive derived seeds.
        if games_started == 0 {
            return Self::new(seed);
        }
        for attempt in 0..1000u64 {
            let candidate = Self::new(derive_seed(
                seed,
                games_started.wrapping_mul(1000).wrapping_add(attempt),
            ));
            if candidate.current != self.current {
                return candidate;
            }
        }
        Self::new(derive_seed(seed, games_started))
    }

    fn outcome(&self) -> Outcome {
        // Never won: the loss is set only by advancing with no lives
        // left, so the final reveal stays on screen first.
        if self.game_over { Outcome::Lost(0) } else { Outcome::Ongoing }
    }

    fn is_legal(&self, mv: EmojiGuessMove) -> bool {
        if self.outcome().is_over() {
            return false;
        }
        let EmojiGuessMove::Pick(option) = mv;
        option < OPTION_COUNT as u8
    }

    fn encode_move(&self, mv: EmojiGuessMove) -> u32 {
        let EmojiGuessMove::Pick(option) = mv;
        u32::from(option)
    }

    fn decode_move(&self, code: u32) -> Option<EmojiGuessMove> {
        match code {
            0..=3 => Some(EmojiGuessMove::Pick(code as u8)),
            _ => None,
        }
    }

    fn move_squares(&self, mv: EmojiGuessMove) -> Vec<u8> {
        let EmojiGuessMove::Pick(option) = mv;
        vec![option]
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::{HashMap, HashSet};

    fn legal_moves(g: &EmojiGuess) -> Vec<EmojiGuessMove> {
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        moves
    }

    fn pick_correct(g: &mut EmojiGuess) {
        let index = g.answer_index();
        g.apply(EmojiGuessMove::Pick(index));
        assert!(g.picked_correct(), "the correct option must score");
        assert_eq!(g.picked(), index as i8);
    }

    fn pick_wrong(g: &mut EmojiGuess) -> u8 {
        let wrong = (g.answer_index() + 1) % OPTION_COUNT as u8;
        g.apply(EmojiGuessMove::Pick(wrong));
        assert!(!g.picked_correct());
        assert_eq!(g.picked(), wrong as i8);
        wrong
    }

    /// Advance with the recorded pick's own code (what a client that
    /// replays the pick to move on would send).
    fn advance(g: &mut EmojiGuess) {
        let code = g.picked();
        assert!(code >= 0, "advance needs a recorded pick");
        g.apply(EmojiGuessMove::Pick(code as u8));
    }

    /// Grapheme-ish emoji count: a ZWJ sequence, a variation
    /// selector, a skin tone, a keycap enclosing mark or the second
    /// regional indicator of a flag does not start a new emoji.
    fn emoji_count(sequence: &str) -> usize {
        let mut count = 0;
        let mut joined = false;
        let mut regional_open = false;
        for ch in sequence.chars() {
            let cp = ch as u32;
            if cp == 0xFE0F || cp == 0x20E3 || (0x1F3FB..=0x1F3FF).contains(&cp) {
                continue;
            }
            if cp == 0x200D {
                joined = true;
                continue;
            }
            if (0x1F1E6..=0x1F1FF).contains(&cp) {
                if regional_open {
                    regional_open = false;
                    joined = false;
                    continue;
                }
                regional_open = true;
                count += 1;
                joined = false;
                continue;
            }
            regional_open = false;
            if joined {
                joined = false;
                continue;
            }
            count += 1;
        }
        count
    }

    #[test]
    fn data_bank_parses_with_eight_categories_and_no_duplicates() {
        let lines: Vec<&str> = DATA.lines().filter(|line| !line.trim().is_empty()).collect();
        assert!(lines.len() >= 420, "the bank holds {} puzzles", lines.len());
        let mut per_category: HashMap<&str, usize> = HashMap::new();
        let mut answers: HashSet<String> = HashSet::new();
        let mut sequences: HashSet<&str> = HashSet::new();
        for line in &lines {
            let fields: Vec<&str> = line.split('|').map(str::trim).collect();
            assert_eq!(fields.len(), 3, "three fields in {line:?}");
            let [category, answer, sequence] = fields[..] else { panic!("three fields") };
            assert!(!category.is_empty(), "category in {line:?}");
            assert!(!answer.is_empty(), "answer in {line:?}");
            assert!(!sequence.is_empty(), "sequence in {line:?}");
            assert!(CATEGORIES.contains(&category), "known category in {line:?}");
            *per_category.entry(category).or_default() += 1;
            assert!(answers.insert(answer.to_lowercase()), "duplicate answer {answer:?}");
            assert!(sequences.insert(sequence), "duplicate sequence {sequence:?}");
            let count = emoji_count(sequence);
            assert!((2..=6).contains(&count), "{count} emojis in {line:?}");
            assert!(
                !sequence.chars().all(|c| (0x1F1E6..=0x1F1FF).contains(&(c as u32))),
                "no flag-only puzzle: {line:?}"
            );
        }
        assert_eq!(per_category.len(), CATEGORIES.len(), "exactly the eight categories");
        for category in CATEGORIES {
            let count = per_category[category];
            assert!(count >= 40, "{category} holds {count} puzzles");
        }
        assert_eq!(puzzles().len(), lines.len(), "every line parses into the bank");
    }

    #[test]
    fn options_are_four_distinct_same_category_answers_containing_the_answer() {
        let category_of: HashMap<&str, &str> =
            puzzles().iter().map(|e| (e.answer, e.category)).collect();
        for seed in [0u64, 1, 42, 999] {
            let mut g = EmojiGuess::new(seed);
            for _round in 0..25 {
                assert_eq!(g.options().len(), OPTION_COUNT, "seed {seed}");
                let distinct: HashSet<&String> = g.options().iter().collect();
                assert_eq!(distinct.len(), OPTION_COUNT, "seed {seed}: distinct options");
                assert_eq!(
                    g.options()[g.answer_index() as usize],
                    g.answer(),
                    "seed {seed}: answer_index points at the answer"
                );
                assert!(g.options().iter().any(|o| o == g.answer()), "seed {seed}");
                for option in g.options() {
                    assert_eq!(
                        category_of[option.as_str()],
                        g.category(),
                        "seed {seed}: {option} is a same-category distractor"
                    );
                }
                pick_correct(&mut g);
                advance(&mut g);
            }
        }
    }

    #[test]
    fn construction_is_deterministic_with_the_frozen_opening_state() {
        let first = EmojiGuess::new(42);
        let second = EmojiGuess::new(42);
        assert_eq!(first, second, "same seed, same deck and options");
        assert_eq!(first.rng_state(), second.rng_state());
        assert_eq!(EmojiGuess::default(), EmojiGuess::new(DEFAULT_SEED));
        assert_eq!(first.seats(), 1);
        assert_eq!(first.to_move(), 0);
        assert_eq!(first.round(), 1);
        assert_eq!(first.score(), 0);
        assert_eq!(first.streak(), 0);
        assert_eq!(first.lives_left(), START_LIVES);
        assert_eq!(START_LIVES, 3);
        assert_eq!(first.picked(), -1);
        assert!(!first.picked_correct());
        assert_eq!(first.outcome(), Outcome::Ongoing);
        assert_eq!(legal_moves(&first).len(), OPTION_COUNT);

        let openings: HashSet<String> =
            (0..20u64).map(|seed| EmojiGuess::new(seed).answer().to_owned()).collect();
        assert!(openings.len() > 1, "seeds must deal varied openings");
    }

    #[test]
    fn correct_picks_score_base_plus_capped_streak_bonus() {
        assert_eq!(correct_points(0), 10);
        assert_eq!(correct_points(1), 12);
        assert_eq!(correct_points(9), 28);
        assert_eq!(correct_points(10), 30, "the bonus caps at 20");
        assert_eq!(correct_points(25), 30);

        let mut g = EmojiGuess::new(7);
        pick_correct(&mut g);
        assert_eq!((g.score(), g.streak()), (10, 1));
        advance(&mut g);
        pick_correct(&mut g);
        assert_eq!((g.score(), g.streak()), (22, 2), "10 + (10 + 2)");
        advance(&mut g);
        pick_correct(&mut g);
        assert_eq!((g.score(), g.streak()), (36, 3), "adds 10 + 4");

        // Past the cap a correct pick always adds exactly 30.
        let mut capped = EmojiGuess::new(7);
        capped.streak = 12;
        pick_correct(&mut capped);
        assert_eq!(capped.score(), 30);
        assert_eq!(capped.streak(), 13);
    }

    #[test]
    fn wrong_pick_costs_a_life_resets_the_streak_and_records_the_pick() {
        let mut g = EmojiGuess::new(7);
        pick_correct(&mut g);
        advance(&mut g);
        assert_eq!((g.score(), g.streak(), g.lives_left(), g.round()), (10, 1, 3, 2));

        let wrong = pick_wrong(&mut g);
        assert_eq!(g.picked(), wrong as i8);
        assert!(!g.picked_correct());
        assert_eq!(g.score(), 10, "a wrong pick scores nothing");
        assert_eq!(g.streak(), 0);
        assert_eq!(g.lives_left(), 2);
        assert_eq!(g.round(), 2, "the round does not move until the advance");
        assert_eq!(g.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn any_pick_after_a_pick_advances_without_scoring() {
        let mut g = EmojiGuess::new(11);
        pick_correct(&mut g);
        let (score, round) = (g.score(), g.round());
        // A different option index than the recorded pick advances too.
        let other = (g.picked() as u8 + 1) % OPTION_COUNT as u8;
        g.apply(EmojiGuessMove::Pick(other));
        assert_eq!(g.round(), round + 1);
        assert_eq!(g.picked(), -1);
        assert!(!g.picked_correct());
        assert_eq!(g.score(), score, "advancing never scores");
        assert_eq!(g.streak(), 1, "the streak survives the advance");
        assert_eq!(g.lives_left(), START_LIVES);
        assert_eq!(g.outcome(), Outcome::Ongoing);

        // Replaying the recorded pick's own code advances as well
        // (the client's auto-advance path).
        pick_wrong(&mut g);
        let score = g.score();
        advance(&mut g);
        assert_eq!(g.round(), round + 2);
        assert_eq!(g.picked(), -1);
        assert_eq!(g.score(), score);
    }

    #[test]
    fn invalid_picks_are_noops_in_both_phases() {
        let mut g = EmojiGuess::new(3);
        let before = g.clone();
        assert!(!g.is_legal(EmojiGuessMove::Pick(4)));
        assert!(!g.is_legal(EmojiGuessMove::Pick(u8::MAX)));
        g.apply(EmojiGuessMove::Pick(4));
        assert_eq!(g, before, "an out-of-range pick while awaiting does nothing");

        pick_correct(&mut g);
        let before = g.clone();
        g.apply(EmojiGuessMove::Pick(4));
        assert_eq!(g, before, "an out-of-range pick after a pick does not advance");
        assert_eq!(g.decode_move(4), None);
        assert_eq!(g.decode_move(u32::MAX), None);
    }

    #[test]
    fn game_over_comes_only_from_advancing_with_no_lives_left() {
        let mut g = EmojiGuess::new(5);
        for expected_lives in [2, 1] {
            pick_wrong(&mut g);
            assert_eq!(g.lives_left(), expected_lives);
            assert_eq!(g.outcome(), Outcome::Ongoing);
            advance(&mut g);
            assert_eq!(g.outcome(), Outcome::Ongoing);
        }

        // Spending the last life shows the reveal but is not over yet:
        // the four picks stay legal so the advance can end the run.
        pick_wrong(&mut g);
        assert_eq!(g.lives_left(), 0);
        assert_eq!(g.picked(), ((g.answer_index() + 1) % OPTION_COUNT as u8) as i8);
        assert!(!g.picked_correct());
        assert_eq!(g.outcome(), Outcome::Ongoing, "not over until the advance");
        assert_eq!(legal_moves(&g).len(), OPTION_COUNT);

        let final_round = g.round();
        advance(&mut g);
        assert_eq!(g.outcome(), Outcome::Lost(0));
        assert_ne!(g.outcome(), Outcome::Won(0), "Emoji Guess is never won");
        assert_eq!(g.round(), final_round, "the losing advance deals no new round");
        assert!(legal_moves(&g).is_empty());
        assert!(!g.is_legal(EmojiGuessMove::Pick(0)));

        let settled = g.clone();
        g.apply(EmojiGuessMove::Pick(0));
        g.apply(EmojiGuessMove::Pick(3));
        assert_eq!(g, settled, "moves after the loss are harmless no-ops");
    }

    #[test]
    fn endless_correct_play_never_wins_or_ends() {
        let mut g = EmojiGuess::new(99);
        for round in 1..=30u32 {
            assert_eq!(g.round(), round);
            assert_eq!(g.outcome(), Outcome::Ongoing, "round {round}");
            pick_correct(&mut g);
            assert_eq!(g.outcome(), Outcome::Ongoing, "a correct pick never ends it");
            advance(&mut g);
            assert_eq!(g.lives_left(), START_LIVES);
        }
        assert_eq!(g.round(), 31);
        assert_eq!(g.streak(), 30);
        assert!(g.score() > 0);
    }

    #[test]
    fn deck_deals_without_repeat_until_exhausted_then_reshuffles_safely() {
        let total = puzzles().len();
        let mut g = EmojiGuess::new(21);
        let mut dealt: Vec<usize> = Vec::new();
        for _ in 0..total + 5 {
            dealt.push(g.current);
            pick_correct(&mut g);
            advance(&mut g);
            assert_eq!(g.outcome(), Outcome::Ongoing);
        }
        let first_cycle: HashSet<usize> = dealt[..total].iter().copied().collect();
        assert_eq!(first_cycle.len(), total, "no repeat within a cycle");
        assert_eq!(first_cycle, (0..total).collect::<HashSet<_>>(), "the whole bank");
        assert_ne!(
            dealt[total],
            dealt[total - 1],
            "a reshuffle never opens with the previous cycle's last puzzle"
        );
        let second_cycle: HashSet<usize> = dealt[total..].iter().copied().collect();
        assert_eq!(second_cycle.len(), 5, "the new cycle also deals without repeats");
    }

    #[test]
    fn moves_round_trip_through_codes_in_both_phases() {
        let mut g = EmojiGuess::new(1);
        let picks: Vec<EmojiGuessMove> =
            (0..OPTION_COUNT as u8).map(EmojiGuessMove::Pick).collect();
        assert_eq!(legal_moves(&g), picks);
        for mv in &picks {
            assert_eq!(g.decode_move(g.encode_move(*mv)), Some(*mv), "{mv:?}");
        }
        let mut codes = Vec::new();
        g.legal_move_codes(&mut codes);
        assert_eq!(codes, vec![0, 1, 2, 3]);
        assert_eq!(g.move_squares(EmojiGuessMove::Pick(2)), vec![2]);

        pick_correct(&mut g);
        assert_eq!(legal_moves(&g), picks, "any pick advances in the second phase");
        for mv in &picks {
            assert_eq!(g.decode_move(g.encode_move(*mv)), Some(*mv), "{mv:?}");
        }
        let mut codes = Vec::new();
        g.legal_move_codes(&mut codes);
        assert_eq!(codes, vec![0, 1, 2, 3]);
    }

    #[test]
    fn fresh_state_replay_and_session_restart() {
        // Replay: a scripted log rebuilds the same run from the seed.
        let script = |g: &mut EmojiGuess| {
            for i in 0..20u32 {
                // Two wrong picks in twenty rounds: a third would
                // spend the last life and end the scripted run.
                if i == 5 || i == 13 {
                    pick_wrong(g);
                } else {
                    pick_correct(g);
                }
                advance(g);
            }
        };
        let mut first = EmojiGuess::new(0xC0FFEE);
        let mut second = EmojiGuess::new(0xC0FFEE);
        script(&mut first);
        script(&mut second);
        assert_eq!(first, second, "same seed + same log rebuild the same run");

        // fresh_state: deterministic per parameters, fresh counters,
        // and a different opening puzzle than the game's own.
        let g = EmojiGuess::new(11);
        let fresh = g.fresh_state(123, 3);
        assert_eq!(fresh, g.fresh_state(123, 3));
        assert_ne!(fresh.current, g.current);
        assert_eq!(
            (fresh.round(), fresh.score(), fresh.streak(), fresh.lives_left()),
            (1, 0, 0, START_LIVES)
        );
        assert_eq!(fresh.picked(), -1);
        assert_eq!(fresh.outcome(), Outcome::Ongoing);
        assert_eq!(g.fresh_state(5, 0), EmojiGuess::new(5), "games_started 0 is a plain reseed");

        // Through a Session: pick, advance, then restart to a fresh run.
        use crate::session::{SeatKind, Session};
        let mut session = Session::new(EmojiGuess::new(8), vec![SeatKind::Human], 8);
        let opening = session.state().current;
        let answer = session.state().answer_index();
        session.play_human(EmojiGuessMove::Pick(answer)).unwrap();
        assert_eq!(session.state().score(), BASE_POINTS);
        session.play_human(EmojiGuessMove::Pick(0)).unwrap();
        assert_eq!(session.state().round(), 2);
        assert_eq!(session.state().picked(), -1);
        session.restart();
        assert_eq!(session.state().round(), 1);
        assert_eq!(session.state().lives_left(), START_LIVES);
        assert_ne!(session.state().current, opening, "restart opens on a new puzzle");
        assert!(session.history().is_empty());
    }
}
