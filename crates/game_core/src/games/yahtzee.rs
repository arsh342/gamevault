//! Yahtzee: solo scorecard chase with five dice.
//!
//! # Rules
//! - One seat (solo). The player completes one scorecard: 13 turns, one per
//!   category. Each turn they may roll up to [`ROLLS_PER_TURN`] times,
//!   toggling which dice to keep between rolls, then score the dice in one
//!   still-open category. Scoring is allowed after any roll (≥ 1), not only
//!   after the third.
//! - Categories (indices): 0–5 upper section (Ones…Sixes), 6 three of a
//!   kind, 7 four of a kind, 8 full house, 9 small straight, 10 large
//!   straight, 11 Yahtzee, 12 Chance. See [`score_category`].
//! - Upper bonus: +[`UPPER_BONUS_SCORE`] when the upper subtotal reaches
//!   [`UPPER_BONUS_THRESHOLD`] (63); [`Yahtzee::total`] includes it.
//! - The game is won (`Outcome::Won(0)`) when the card is complete — all 13
//!   categories scored — regardless of the total. The total is the chase
//!   score, shown to the player as the result line.
//!
//! # Deliberate omissions (documented simplifications)
//! - No Yahtzee bonus (+100 for a second Yahtzee) and no "joker" rules: a
//!   Yahtzee rolled into the full-house slot scores 0 there (plain rules
//!   only), and a Yahtzee does not upgrade other categories beyond what it
//!   literally satisfies (five of a kind does satisfy three/four of a kind
//!   and the matching upper category, as usual).
//!
//! # Moves
//! The move type is the raw `u16` code: [`MOVE_ROLL`] (0) rerolls every
//! unkept die (illegal with no rolls left, or when all five dice are kept —
//! the player must score or unkeep a die), `10 + i` toggles keeping die `i`
//! (legal only after the turn's first roll), and `100 + cat` scores the
//! current dice in category `cat` (legal only for an open category after at
//! least one roll). Use [`toggle_keep_move`] / [`score_move`] to build codes.
//!
//! # Dice and replay
//! As in Pig/Farkle, a roll's outcome cannot be recorded in the move code,
//! so the dice draw from a `u64` SplitMix64 state carried inside the game
//! state (same finaliser as [`crate::rng::derive_seed`]). Replaying the move
//! log on the same seed rebuilds the position byte-for-byte.

use crate::rng::{GameRng, derive_seed};
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};

/// Number of dice rolled each turn.
pub const DICE_COUNT: usize = 5;
/// Rolls per turn.
pub const ROLLS_PER_TURN: u8 = 3;
/// Number of scorecard categories.
pub const NUM_CATEGORIES: usize = 13;

/// Category indices, in scorecard order.
pub const CAT_ONES: u8 = 0;
pub const CAT_TWOS: u8 = 1;
pub const CAT_THREES: u8 = 2;
pub const CAT_FOURS: u8 = 3;
pub const CAT_FIVES: u8 = 4;
pub const CAT_SIXES: u8 = 5;
pub const CAT_THREE_OF_A_KIND: u8 = 6;
pub const CAT_FOUR_OF_A_KIND: u8 = 7;
pub const CAT_FULL_HOUSE: u8 = 8;
pub const CAT_SMALL_STRAIGHT: u8 = 9;
pub const CAT_LARGE_STRAIGHT: u8 = 10;
pub const CAT_YAHTZEE: u8 = 11;
pub const CAT_CHANCE: u8 = 12;

/// Category display names, in scorecard order (for hosts/FFI consumers).
pub const CATEGORY_NAMES: [&str; NUM_CATEGORIES] = [
    "Ones",
    "Twos",
    "Threes",
    "Fours",
    "Fives",
    "Sixes",
    "Three of a kind",
    "Four of a kind",
    "Full house",
    "Small straight",
    "Large straight",
    "Yahtzee",
    "Chance",
];

/// Fixed score for a full house.
pub const FULL_HOUSE_SCORE: i16 = 25;
/// Fixed score for a small straight.
pub const SMALL_STRAIGHT_SCORE: i16 = 30;
/// Fixed score for a large straight.
pub const LARGE_STRAIGHT_SCORE: i16 = 40;
/// Fixed score for a Yahtzee (five of a kind).
pub const YAHTZEE_SCORE: i16 = 50;
/// Upper-section subtotal that earns the upper bonus.
pub const UPPER_BONUS_THRESHOLD: i16 = 63;
/// Points awarded when the upper subtotal reaches [`UPPER_BONUS_THRESHOLD`].
pub const UPPER_BONUS_SCORE: i16 = 35;

/// Fixed seed for [`Yahtzee::default`]: games constructed without an explicit
/// seed (tests, defaults) still get a deterministic, non-degenerate stream.
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

/// Move code: roll every unkept die.
pub const MOVE_ROLL: u16 = 0;
/// Base of the toggle-keep codes: `MOVE_TOGGLE_KEEP_BASE + i` toggles die `i`.
pub const MOVE_TOGGLE_KEEP_BASE: u16 = 10;
/// Base of the score codes: `MOVE_SCORE_BASE + cat` scores in category `cat`.
pub const MOVE_SCORE_BASE: u16 = 100;

/// Move code toggling whether die `index` (0–4) is kept for the next roll.
pub const fn toggle_keep_move(index: u8) -> u16 {
    MOVE_TOGGLE_KEEP_BASE + index as u16
}

/// Move code scoring the current dice in `category` (0–12).
pub const fn score_move(category: u8) -> u16 {
    MOVE_SCORE_BASE + category as u16
}

/// The plain-rules score of `dice` (five faces) in `category`.
///
/// - Upper (0–5): matching face × count of that face.
/// - Three/four of a kind: sum of all dice when at least 3/4 dice match,
///   else 0.
/// - Full house: [`FULL_HOUSE_SCORE`] for exactly a triple plus a pair
///   (five of a kind does *not* count — no joker rules), else 0.
/// - Small straight: [`SMALL_STRAIGHT_SCORE`] for any four-run, large
///   straight: [`LARGE_STRAIGHT_SCORE`] for 1–5 or 2–6, else 0.
/// - Yahtzee: [`YAHTZEE_SCORE`] for five of a kind, else 0.
/// - Chance: sum of all dice.
///
/// Faces outside 1–6 contribute nothing, and an unknown category scores 0.
pub fn score_category(dice: &[u8; DICE_COUNT], category: u8) -> i16 {
    let mut counts = [0i16; 7];
    let mut sum: i16 = 0;
    for &face in dice.iter() {
        if (1..=6).contains(&face) {
            counts[face as usize] += 1;
            sum += face as i16;
        }
    }
    // Category indices: 0..=5 upper, 6 three of a kind, 7 four of a kind,
    // 8 full house, 9 small straight, 10 large straight, 11 Yahtzee,
    // 12 Chance (see the CAT_* constants).
    match category {
        0..=5 => {
            let face = category + 1;
            counts[face as usize] * face as i16
        }
        6 => {
            if counts.iter().any(|&c| c >= 3) {
                sum
            } else {
                0
            }
        }
        7 => {
            if counts.iter().any(|&c| c >= 4) {
                sum
            } else {
                0
            }
        }
        8 => {
            let triples = counts.iter().filter(|&&c| c == 3).count();
            let pairs = counts.iter().filter(|&&c| c == 2).count();
            if triples == 1 && pairs == 1 { FULL_HOUSE_SCORE } else { 0 }
        }
        9 => {
            let has = |face: u8| counts[face as usize] > 0;
            let runs: [[u8; 4]; 3] = [[1, 2, 3, 4], [2, 3, 4, 5], [3, 4, 5, 6]];
            if runs.iter().any(|run| run.iter().all(|&f| has(f))) {
                SMALL_STRAIGHT_SCORE
            } else {
                0
            }
        }
        10 => {
            let has = |face: u8| counts[face as usize] > 0;
            let low = (1..=5u8).all(|f| has(f));
            let high = (2..=6u8).all(|f| has(f));
            if low || high { LARGE_STRAIGHT_SCORE } else { 0 }
        }
        11 => {
            if counts.iter().any(|&c| c == 5) {
                YAHTZEE_SCORE
            } else {
                0
            }
        }
        12 => sum,
        _ => 0,
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub struct Yahtzee {
    /// Die faces by position; 0 = not yet rolled this turn.
    dice: [u8; DICE_COUNT],
    /// Per-die "keep for the next roll" flags.
    kept: [bool; DICE_COUNT],
    /// Rolls remaining this turn (starts at [`ROLLS_PER_TURN`]).
    rolls_left: u8,
    /// Scorecard: -1 = category still open, else the points scored there.
    scores: [i16; NUM_CATEGORIES],
    /// SplitMix64 state for the dice; advanced on every roll.
    rng_state: u64,
}

impl Default for Yahtzee {
    fn default() -> Self {
        Self::new(DEFAULT_SEED)
    }
}

impl Yahtzee {
    /// New solo game whose dice stream starts from `seed`.
    pub fn new(seed: u64) -> Self {
        Self {
            dice: [0; DICE_COUNT],
            kept: [false; DICE_COUNT],
            rolls_left: ROLLS_PER_TURN,
            scores: [-1; NUM_CATEGORIES],
            rng_state: seed,
        }
    }

    /// Alias of [`Yahtzee::new`] (the Pig/Farkle constructor name).
    pub fn with_seed(seed: u64) -> Self {
        Self::new(seed)
    }

    /// Die faces by position; 0 = not yet rolled this turn.
    pub fn dice(&self) -> [u8; DICE_COUNT] {
        self.dice
    }

    /// Per-die keep flags for the current turn.
    pub fn kept(&self) -> [bool; DICE_COUNT] {
        self.kept
    }

    /// Rolls remaining this turn (3 at turn start, 0 once spent).
    pub fn rolls_left(&self) -> u8 {
        self.rolls_left
    }

    /// Rolls used this turn.
    pub fn rolls_used(&self) -> u8 {
        ROLLS_PER_TURN.saturating_sub(self.rolls_left)
    }

    /// Whether any die has been rolled this turn (scoring/toggling gate).
    pub fn has_rolled(&self) -> bool {
        self.dice.iter().any(|&d| d != 0)
    }

    /// The scorecard: -1 = category open, else the points scored there.
    pub fn scores(&self) -> [i16; NUM_CATEGORIES] {
        self.scores
    }

    /// Stored score of one category (-1 while open or out of range).
    pub fn score(&self, category: u8) -> i16 {
        self.scores.get(category as usize).copied().unwrap_or(-1)
    }

    /// Whether `category` is still open (and in range).
    pub fn is_open(&self, category: u8) -> bool {
        self.score(category) < 0
    }

    /// What the current dice would score in `category` (0 before the
    /// turn's first roll, when every die is 0).
    pub fn available_score(&self, category: u8) -> i16 {
        score_category(&self.dice, category)
    }

    /// Sum of the scored upper-section categories (open ones excluded).
    pub fn upper_subtotal(&self) -> i16 {
        self.scores[..=CAT_SIXES as usize].iter().filter(|&&s| s >= 0).sum()
    }

    /// Upper bonus earned so far: [`UPPER_BONUS_SCORE`] once the upper
    /// subtotal reaches [`UPPER_BONUS_THRESHOLD`], else 0.
    pub fn upper_bonus(&self) -> i16 {
        if self.upper_subtotal() >= UPPER_BONUS_THRESHOLD { UPPER_BONUS_SCORE } else { 0 }
    }

    /// Total score: every scored category plus the upper bonus.
    pub fn total(&self) -> u16 {
        let scored: i32 = self.scores.iter().filter(|&&s| s >= 0).map(|&s| s as i32).sum::<i32>()
            + self.upper_bonus() as i32;
        scored.max(0) as u16
    }

    /// Whether all 13 categories have been scored (the card is complete).
    pub fn is_complete(&self) -> bool {
        self.scores.iter().all(|&s| s >= 0)
    }

    /// Current dice RNG state (the state the next roll advances from).
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }

    /// Next SplitMix64 output (Pig's generator, verbatim).
    fn next_u64(&mut self) -> u64 {
        self.rng_state = self.rng_state.wrapping_add(0x9E37_79B9_7F4A_7C15);
        let mut z = self.rng_state;
        z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
        z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
        z ^ (z >> 31)
    }

    fn next_die(&mut self) -> u8 {
        1 + (self.next_u64() % 6) as u8
    }

    /// Reset per-turn state after scoring (scorecard and RNG untouched).
    fn reset_turn(&mut self) {
        self.dice = [0; DICE_COUNT];
        self.kept = [false; DICE_COUNT];
        self.rolls_left = ROLLS_PER_TURN;
    }

    fn can_roll(&self) -> bool {
        self.rolls_left > 0 && !self.kept.iter().all(|&k| k)
    }

    fn can_toggle(&self, index: u8) -> bool {
        (index as usize) < DICE_COUNT && self.has_rolled() && self.dice[index as usize] != 0
    }

    fn can_score(&self, category: u8) -> bool {
        self.has_rolled() && self.is_open(category)
    }
}

impl Rules for Yahtzee {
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
        if self.can_roll() {
            out.push(MOVE_ROLL);
        }
        if self.has_rolled() {
            for i in 0..DICE_COUNT as u8 {
                out.push(toggle_keep_move(i));
            }
            for cat in 0..NUM_CATEGORIES as u8 {
                if self.is_open(cat) {
                    out.push(score_move(cat));
                }
            }
        }
    }

    fn apply(&mut self, mv: u16) {
        // Illegal moves (and any move once the card is complete) are no-ops.
        if self.outcome().is_over() || !self.is_legal(mv) {
            return;
        }
        match mv {
            MOVE_ROLL => {
                for i in 0..DICE_COUNT {
                    if !self.kept[i] {
                        self.dice[i] = self.next_die();
                    }
                }
                self.rolls_left = self.rolls_left.saturating_sub(1);
            }
            10..=14 => {
                // MOVE_TOGGLE_KEEP_BASE + die index.
                let i = (mv - MOVE_TOGGLE_KEEP_BASE) as usize;
                self.kept[i] = !self.kept[i];
            }
            100..=112 => {
                // MOVE_SCORE_BASE + category.
                let cat = (mv - MOVE_SCORE_BASE) as usize;
                self.scores[cat] = score_category(&self.dice, cat as u8);
                self.reset_turn();
            }
            _ => {}
        }
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // Mirror Pig: plain reseed at 0, restart count mixed in afterwards
        // so a restarted game does not replay the identical dice stream.
        if games_started == 0 {
            Self::new(seed)
        } else {
            Self::new(derive_seed(seed, games_started))
        }
    }

    fn outcome(&self) -> Outcome {
        // Completing the card wins, whatever the total (see module docs).
        if self.is_complete() { Outcome::Won(0) } else { Outcome::Ongoing }
    }

    fn is_legal(&self, mv: u16) -> bool {
        if self.outcome().is_over() {
            return false;
        }
        match mv {
            MOVE_ROLL => self.can_roll(),
            10..=14 => self.can_toggle((mv - MOVE_TOGGLE_KEEP_BASE) as u8),
            100..=112 => self.can_score((mv - MOVE_SCORE_BASE) as u8),
            _ => false,
        }
    }

    fn encode_move(&self, mv: u16) -> u32 {
        mv as u32
    }

    fn decode_move(&self, code: u32) -> Option<u16> {
        match code {
            0 => Some(MOVE_ROLL),
            10..=14 => Some(code as u16),
            100..=112 => Some(code as u16),
            _ => None,
        }
    }
}

impl AiPlayer for Yahtzee {
    // Yahtzee is solo; there is no AI seat. Mirror Hangman: return a legal
    // move instead of a dummy illegal one, so an AI seat can never panic
    // Session::play_ai. Prefer scoring the first open category once the
    // turn has rolled (Roll when nothing is showing yet).
    fn choose_move(&self, _difficulty: Difficulty, _rng: &mut GameRng) -> u16 {
        if self.has_rolled() {
            for cat in 0..NUM_CATEGORIES as u8 {
                if self.is_open(cat) {
                    return score_move(cat);
                }
            }
        }
        if self.can_roll() {
            return MOVE_ROLL;
        }
        // Card complete (or a defensive unreachable state): no legal move.
        let mut legal = Vec::new();
        self.legal_moves(&mut legal);
        legal.first().copied().unwrap_or(MOVE_ROLL)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn legal_moves(g: &Yahtzee) -> Vec<u16> {
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        moves
    }

    /// A game mid-turn showing `dice`, with all rolls still available.
    fn game_with_dice(dice: [u8; 5]) -> Yahtzee {
        let mut g = Yahtzee::new(7);
        g.dice = dice;
        g.rolls_left = 2;
        g
    }

    fn first_open(g: &Yahtzee) -> u8 {
        (0..NUM_CATEGORIES as u8).find(|&c| g.is_open(c)).expect("an open category")
    }

    #[test]
    fn category_scoring_matrix() {
        // Upper section: face x count of that face.
        let dice = [1, 1, 2, 3, 6];
        assert_eq!(score_category(&dice, CAT_ONES), 2);
        assert_eq!(score_category(&dice, CAT_TWOS), 2);
        assert_eq!(score_category(&dice, CAT_THREES), 3);
        assert_eq!(score_category(&dice, CAT_FOURS), 0);
        assert_eq!(score_category(&dice, CAT_FIVES), 0);
        assert_eq!(score_category(&dice, CAT_SIXES), 6);
        assert_eq!(score_category(&[6, 6, 6, 5, 5], CAT_SIXES), 18);
        assert_eq!(score_category(&[6, 6, 6, 5, 5], CAT_FIVES), 10);
        assert_eq!(score_category(&[5, 5, 5, 5, 5], CAT_FIVES), 25);
        assert_eq!(score_category(&[2, 2, 3, 4, 6], CAT_ONES), 0);

        // Three / four of a kind: sum of all dice, or 0 without the match.
        assert_eq!(score_category(&[4, 4, 4, 2, 6], CAT_THREE_OF_A_KIND), 20);
        assert_eq!(score_category(&[4, 4, 2, 2, 6], CAT_THREE_OF_A_KIND), 0);
        assert_eq!(score_category(&[3, 3, 3, 3, 3], CAT_THREE_OF_A_KIND), 15);
        assert_eq!(score_category(&[4, 4, 4, 4, 2], CAT_FOUR_OF_A_KIND), 18);
        assert_eq!(score_category(&[4, 4, 4, 2, 2], CAT_FOUR_OF_A_KIND), 0);

        // Full house: plain triple + pair only. Five of a kind scores 0
        // here (no joker rules — documented omission).
        assert_eq!(score_category(&[2, 2, 3, 3, 3], CAT_FULL_HOUSE), 25);
        assert_eq!(score_category(&[2, 2, 2, 2, 3], CAT_FULL_HOUSE), 0);
        assert_eq!(score_category(&[5, 5, 5, 5, 5], CAT_FULL_HOUSE), 0);
        assert_eq!(score_category(&[1, 2, 3, 4, 5], CAT_FULL_HOUSE), 0);

        // Small straight: any four-run, duplicates allowed.
        assert_eq!(score_category(&[1, 2, 3, 4, 6], CAT_SMALL_STRAIGHT), 30);
        assert_eq!(score_category(&[3, 4, 5, 6, 6], CAT_SMALL_STRAIGHT), 30);
        assert_eq!(score_category(&[1, 2, 3, 4, 4], CAT_SMALL_STRAIGHT), 30);
        assert_eq!(score_category(&[1, 3, 4, 5, 6], CAT_SMALL_STRAIGHT), 30);
        assert_eq!(score_category(&[1, 2, 4, 5, 6], CAT_SMALL_STRAIGHT), 0);
        assert_eq!(score_category(&[1, 2, 3, 5, 6], CAT_SMALL_STRAIGHT), 0);

        // Large straight: exactly 1-5 or 2-6.
        assert_eq!(score_category(&[1, 2, 3, 4, 5], CAT_LARGE_STRAIGHT), 40);
        assert_eq!(score_category(&[5, 4, 3, 2, 6], CAT_LARGE_STRAIGHT), 40);
        assert_eq!(score_category(&[1, 2, 3, 4, 4], CAT_LARGE_STRAIGHT), 0);
        assert_eq!(score_category(&[1, 2, 3, 4, 6], CAT_LARGE_STRAIGHT), 0);

        // Yahtzee and Chance.
        assert_eq!(score_category(&[6, 6, 6, 6, 6], CAT_YAHTZEE), 50);
        assert_eq!(score_category(&[6, 6, 6, 6, 5], CAT_YAHTZEE), 0);
        assert_eq!(score_category(&[1, 2, 3, 4, 5], CAT_CHANCE), 15);
        assert_eq!(score_category(&[6, 6, 6, 6, 6], CAT_CHANCE), 30);
        assert_eq!(score_category(&[1, 1, 1, 1, 1], CAT_CHANCE), 5);

        // Unknown categories score 0 rather than panicking.
        assert_eq!(score_category(&[1, 2, 3, 4, 5], 13), 0);
    }

    #[test]
    fn upper_bonus_threshold_at_63() {
        fn with_upper(upper: [i16; 6]) -> Yahtzee {
            let mut g = Yahtzee::new(7);
            g.scores[..6].copy_from_slice(&upper);
            g
        }

        // 62: just short — no bonus.
        let g = with_upper([3, 6, 9, 12, 15, 17]);
        assert_eq!(g.upper_subtotal(), 62);
        assert_eq!(g.upper_bonus(), 0);
        assert_eq!(g.total(), 62);

        // 63: threshold met — +35 lands in the total.
        let g = with_upper([3, 6, 9, 12, 15, 18]);
        assert_eq!(g.upper_subtotal(), 63);
        assert_eq!(g.upper_bonus(), UPPER_BONUS_SCORE);
        assert_eq!(g.total(), 63u16 + UPPER_BONUS_SCORE as u16);

        // A fresh card: open categories contribute nothing.
        let g = Yahtzee::new(7);
        assert_eq!(g.upper_subtotal(), 0);
        assert_eq!(g.upper_bonus(), 0);
        assert_eq!(g.total(), 0);

        // Full card: upper 105 (+35 bonus) + lower 198 = 338.
        let mut g = with_upper([5, 10, 15, 20, 25, 30]);
        g.scores[6..].copy_from_slice(&[20, 18, 25, 30, 40, 50, 15]);
        assert_eq!(g.upper_subtotal(), 105);
        assert_eq!(g.total(), 338);
    }

    #[test]
    fn initial_position_only_roll_is_legal() {
        let g = Yahtzee::new(42);
        assert_eq!(g.seats(), 1);
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.dice(), [0; 5]);
        assert_eq!(g.kept(), [false; 5]);
        assert_eq!(g.rolls_left(), 3);
        assert_eq!(g.rolls_used(), 0);
        assert!(!g.has_rolled());
        assert_eq!(g.scores(), [-1; 13]);
        assert_eq!(g.total(), 0);
        assert!(!g.is_complete());
        assert_eq!(g.outcome(), Outcome::Ongoing);

        assert_eq!(legal_moves(&g), vec![MOVE_ROLL]);
        assert!(!g.is_legal(score_move(CAT_CHANCE)), "cannot score before rolling");
        assert!(!g.is_legal(toggle_keep_move(0)), "cannot keep before rolling");
    }

    #[test]
    fn score_and_toggle_before_first_roll_are_noops() {
        let mut g = Yahtzee::new(42);
        let before = g;
        g.apply(score_move(CAT_ONES));
        assert_eq!(g, before, "scoring before rolling changes nothing");
        g.apply(toggle_keep_move(2));
        assert_eq!(g, before, "toggling before rolling changes nothing");
    }

    #[test]
    fn first_roll_shows_five_dice_and_unlocks_keep_and_score() {
        let mut g = Yahtzee::new(42);
        g.apply(MOVE_ROLL);
        assert!(g.has_rolled());
        assert_eq!(g.rolls_left(), 2);
        assert_eq!(g.rolls_used(), 1);
        assert!(g.dice().iter().all(|&d| (1..=6).contains(&d)));

        // Roll, every toggle, and every open category are now legal.
        assert!(g.is_legal(MOVE_ROLL));
        for i in 0..5u8 {
            assert!(g.is_legal(toggle_keep_move(i)), "toggle die {i}");
        }
        for cat in 0..NUM_CATEGORIES as u8 {
            assert!(g.is_legal(score_move(cat)), "score category {cat}");
        }
    }

    #[test]
    fn kept_dice_survive_rerolls_unkept_dice_change() {
        let mut g = Yahtzee::new(1234);
        g.apply(MOVE_ROLL);
        let kept_face = g.dice()[1];
        g.apply(toggle_keep_move(1));
        assert_eq!(g.kept(), [false, true, false, false, false]);

        g.apply(MOVE_ROLL);
        assert_eq!(g.dice()[1], kept_face, "a kept die is not rerolled");
        assert!(g.dice().iter().all(|&d| (1..=6).contains(&d)));
        assert_eq!(g.rolls_left(), 1);

        // Toggling again unkeeps the die.
        g.apply(toggle_keep_move(1));
        assert_eq!(g.kept(), [false; 5]);
    }

    #[test]
    fn roll_is_illegal_when_all_dice_kept() {
        let mut g = game_with_dice([2, 3, 4, 5, 6]);
        g.kept = [true; 5];
        assert!(!g.is_legal(MOVE_ROLL), "nothing left to reroll");
        assert!(!legal_moves(&g).contains(&MOVE_ROLL));
        assert!(g.is_legal(toggle_keep_move(0)), "unkeeping is the way out");

        g.apply(toggle_keep_move(0));
        assert!(g.is_legal(MOVE_ROLL));
    }

    #[test]
    fn fourth_roll_is_illegal_and_scoring_resets_the_turn() {
        let mut g = Yahtzee::new(99);
        for expected_left in [2u8, 1, 0] {
            assert!(g.is_legal(MOVE_ROLL));
            g.apply(MOVE_ROLL);
            assert_eq!(g.rolls_left(), expected_left);
        }
        assert!(!g.is_legal(MOVE_ROLL), "the 4th roll does not exist");
        assert!(!legal_moves(&g).contains(&MOVE_ROLL));
        // ...but scoring (and keeping) remain available after the 3rd roll.
        assert!(g.is_legal(score_move(CAT_CHANCE)));

        let before = g;
        g.apply(MOVE_ROLL);
        assert_eq!(g, before, "an illegal roll is a no-op");

        g.apply(score_move(CAT_CHANCE));
        assert!(g.score(CAT_CHANCE) >= 0);
        assert_eq!(g.dice(), [0; 5], "a new turn starts unrolled");
        assert_eq!(g.kept(), [false; 5]);
        assert_eq!(g.rolls_left(), ROLLS_PER_TURN);
        assert!(!g.has_rolled());
    }

    #[test]
    fn scoring_stores_the_category_value_and_closes_it() {
        // Sixes with three 6s scores 18, and the category closes for good.
        let mut g = game_with_dice([6, 6, 6, 5, 5]);
        assert_eq!(g.available_score(CAT_SIXES), 18);
        g.apply(score_move(CAT_SIXES));
        assert_eq!(g.score(CAT_SIXES), 18);
        assert!(!g.is_open(CAT_SIXES));

        // Next turn: the closed category is illegal and absent from the
        // legal moves, while other open categories stay available.
        g.apply(MOVE_ROLL);
        assert!(!g.is_legal(score_move(CAT_SIXES)), "double-scoring is illegal");
        assert!(!legal_moves(&g).contains(&score_move(CAT_SIXES)));
        assert!(g.is_legal(score_move(CAT_CHANCE)));

        let before = g;
        g.apply(score_move(CAT_SIXES));
        assert_eq!(g, before, "re-scoring a closed category is a no-op");
    }

    #[test]
    fn completion_after_thirteen_scores_wins() {
        let mut g = Yahtzee::new(2024);
        for cat in 0..NUM_CATEGORIES as u8 {
            assert!(g.is_legal(MOVE_ROLL), "turn for category {cat}");
            g.apply(MOVE_ROLL);
            assert!(g.is_legal(score_move(cat)), "score category {cat}");
            g.apply(score_move(cat));
            assert!(g.score(cat) >= 0, "category {cat} now closed");
            assert_eq!(g.dice(), [0; 5]);
            assert_eq!(g.rolls_left(), ROLLS_PER_TURN);
        }
        assert!(g.is_complete());
        assert_eq!(g.outcome(), Outcome::Won(0), "a completed card wins");

        // No moves remain, and applying one changes nothing.
        assert!(legal_moves(&g).is_empty());
        assert!(!g.is_legal(MOVE_ROLL));
        assert!(!g.is_legal(score_move(CAT_CHANCE)));
        let done = g;
        g.apply(MOVE_ROLL);
        assert_eq!(g, done);
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = Yahtzee::new(1);
        assert_eq!(g.encode_move(MOVE_ROLL), 0);
        assert_eq!(toggle_keep_move(3), 13);
        assert_eq!(score_move(CAT_CHANCE), 112);
        for mv in
            [MOVE_ROLL, toggle_keep_move(0), toggle_keep_move(4), score_move(0), score_move(12)]
        {
            assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv));
        }
        // Gaps between the code blocks (and beyond) do not decode.
        for code in [1u32, 9, 15, 99, 113, 1000, u32::MAX] {
            assert_eq!(g.decode_move(code), None, "code {code}");
        }
    }

    #[test]
    fn deterministic_replay_same_seed_same_state() {
        // Scripted game: roll three times each turn, then score the first
        // open category.
        fn play_out(seed: u64) -> (Yahtzee, Vec<u16>) {
            let mut g = Yahtzee::new(seed);
            let mut moves = Vec::new();
            for _ in 0..10_000 {
                if g.outcome().is_over() {
                    break;
                }
                let mv = if g.has_rolled() && g.rolls_left() == 0 {
                    score_move(first_open(&g))
                } else {
                    MOVE_ROLL
                };
                assert!(g.is_legal(mv), "scripted move {mv} illegal in {g:?}");
                moves.push(mv);
                g.apply(mv);
            }
            (g, moves)
        }

        let (first, moves) = play_out(0xC0FFEE);
        assert!(first.is_complete(), "scripted game should finish the card");
        assert_eq!(moves.len(), 52, "13 turns of roll/roll/roll/score");

        // Replaying the move log on a fresh game with the same seed
        // rebuilds the identical state (dice, card and RNG state).
        let mut replay = Yahtzee::new(0xC0FFEE);
        for &mv in &moves {
            assert!(replay.is_legal(mv));
            replay.apply(mv);
        }
        assert_eq!(first, replay);

        // Same seed, same first roll — and the stream is not degenerate.
        let mut a = Yahtzee::new(99);
        let mut b = Yahtzee::new(99);
        a.apply(MOVE_ROLL);
        b.apply(MOVE_ROLL);
        assert_eq!(a.dice(), b.dice());
        assert!(a.dice().iter().all(|&d| (1..=6).contains(&d)));
    }

    #[test]
    fn fresh_state_reseeds_and_mixes_restarts() {
        let g = Yahtzee::new(9);
        let fresh = g.fresh_state(42, 0);
        assert_eq!(fresh.rng_state(), 42);
        assert_eq!(fresh.scores(), [-1; 13]);
        assert_eq!(fresh.dice(), [0; 5]);
        assert_eq!(fresh.kept(), [false; 5]);
        assert_eq!(fresh.rolls_left(), ROLLS_PER_TURN);
        assert_ne!(
            g.fresh_state(42, 1).rng_state(),
            g.fresh_state(42, 2).rng_state(),
            "each restart deals a different dice stream"
        );
        assert_eq!(g.fresh_state(42, 1), g.fresh_state(42, 1), "restarts are deterministic");
    }

    #[test]
    fn ai_dummy_returns_a_legal_move() {
        // Solo games have no AI seat, but the trait must never hand back an
        // illegal move (Hangman's contract).
        let mut g = Yahtzee::new(5);
        let mv =
            <Yahtzee as AiPlayer>::choose_move(&g, Difficulty::Medium, &mut crate::rng::seeded(1));
        assert!(g.is_legal(mv));

        g.apply(MOVE_ROLL);
        let mv =
            <Yahtzee as AiPlayer>::choose_move(&g, Difficulty::Medium, &mut crate::rng::seeded(1));
        assert!(g.is_legal(mv));
        assert_eq!(mv, score_move(CAT_ONES), "first open category once rolled");
    }
}
