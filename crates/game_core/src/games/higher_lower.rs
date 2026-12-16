//! Higher or Lower: call whether the next card's rank is higher or lower.
//!
//! # Rules
//! - One seat (solo). The starting card is face up; each move calls
//!   **Higher** (move code 0) or **Lower** (move code 1) for the next card's
//!   rank (Ace low = rank 1 … King = 13; there is no ace-high call).
//! - Correct ⇒ the streak grows and scores `10 + 5 * min(streak_before, 10)`
//!   points. Tie (same rank, any suit) ⇒ the streak resets, no life is lost,
//!   and the tied card becomes current. Wrong ⇒ one life is lost and the
//!   streak resets.
//! - The run starts with [`START_LIVES`] (3) lives. A streak of
//!   [`WIN_STREAK`] (10) correct calls wins; losing every life loses; and
//!   exhausting the 52-card shoe below the target streak also loses (51
//!   calls resolve the shoe).
//!
//! # Cards and the shoe
//! A card is one byte: `rank * 4 + suit`, rank 1–13 and suit 0–3 — the
//! encoding owned by [`crate::games::blackjack`]. The shoe is a single
//! shuffled 52-card deck built once at construction; `current` is its first
//! card and `drawn` indexes the next card from the front. The future shoe
//! order is never exposed through an accessor.
//!
//! # Replay and the RNG
//! A run is fully determined by the seed plus the call log, so the shuffle
//! draws from a `u64` SplitMix64 state carried in the game state (the same
//! stepping and finaliser as Blackjack's shoe): the state is advanced by the
//! initial Fisher–Yates shuffle and then left untouched — play consumes no
//! randomness. `fresh_state` deals a new shoe from a derived seed, so
//! restarts never replay the same deal.

use crate::games::blackjack::{SHOE_SIZE, card_rank, encode_card};
use crate::rng::derive_seed;
use crate::rules::{Outcome, Rules, Seat};

/// Move code: call the next card higher.
pub const MOVE_HIGHER: u8 = 0;
/// Move code: call the next card lower.
pub const MOVE_LOWER: u8 = 1;

/// Fixed seed for `Default`: games constructed without an explicit seed
/// (tests, defaults) still get a deterministic, non-degenerate shuffle.
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

/// Consecutive correct calls that win the run.
pub const WIN_STREAK: u8 = 10;
/// Lives a run starts with.
pub const START_LIVES: u8 = 3;

/// `last_result` value before the first call.
pub const RESULT_NONE: u8 = 0;
/// `last_result` value for a correct call.
pub const RESULT_CORRECT: u8 = 1;
/// `last_result` value for a wrong call.
pub const RESULT_WRONG: u8 = 2;
/// `last_result` value for a tied rank.
pub const RESULT_TIE: u8 = 3;

/// One call: whether the next card's rank is higher or lower than the
/// current card's.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub enum HigherLowerMove {
    /// Code [`MOVE_HIGHER`] (0).
    Higher,
    /// Code [`MOVE_LOWER`] (1).
    Lower,
}

impl HigherLowerMove {
    /// The move code (`Higher` = 0, `Lower` = 1) — also the `last_call`
    /// numbering.
    pub const fn code(self) -> u8 {
        match self {
            HigherLowerMove::Higher => MOVE_HIGHER,
            HigherLowerMove::Lower => MOVE_LOWER,
        }
    }
}

/// Points for a correct call made at `streak_before` consecutive correct
/// calls: `10 + 5 * min(streak_before, 10)`, so the bonus caps at streak 10.
fn correct_points(streak_before: u8) -> u16 {
    10 + 5 * u16::from(streak_before.min(WIN_STREAK))
}

/// One SplitMix64 step (the generator [`crate::games::blackjack`] carries):
/// bump by the golden-gamma constant, then the two xor-shift/multiply
/// rounds.
fn splitmix_next(state: &mut u64) -> u64 {
    *state = state.wrapping_add(0x9E37_79B9_7F4A_7C15);
    let mut z = *state;
    z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    z ^ (z >> 31)
}

/// A fresh 52-card deck shuffled by Fisher–Yates over `state`, which the
/// shuffle advances (and leaves advanced, like Blackjack's shoe state).
fn shuffled_shoe(state: &mut u64) -> [u8; SHOE_SIZE] {
    let mut shoe = [0u8; SHOE_SIZE];
    let mut i = 0;
    for rank in 1..=13u8 {
        for suit in 0..4u8 {
            shoe[i] = encode_card(rank, suit);
            i += 1;
        }
    }
    for i in (1..SHOE_SIZE).rev() {
        let j = (splitmix_next(state) % (i as u64 + 1)) as usize;
        shoe.swap(i, j);
    }
    shoe
}

/// A Higher or Lower run: seat 0 calls against a construction-shuffled shoe.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct HigherOrLower {
    /// SplitMix64 state after the initial shuffle; carried so the position
    /// (seed + call log) rebuilds byte-for-byte, mirroring Blackjack. Play
    /// reads the shoe, never this state.
    rng_state: u64,
    /// The shuffled deck; `drawn` is the next card to deal from its front
    /// and `current` is the card most recently dealt.
    shoe: [u8; SHOE_SIZE],
    drawn: usize,
    current: u8,
    prev_card: Option<u8>,
    streak: u8,
    best_streak: u8,
    lives: u8,
    score: u16,
    /// The most recent call: -1 none, 0 Higher, 1 Lower (the move-code
    /// numbering).
    last_call: i8,
    /// The most recent call's outcome: 0 none, 1 correct, 2 wrong, 3 tie.
    last_result: u8,
}

impl Default for HigherOrLower {
    fn default() -> Self {
        Self::new(DEFAULT_SEED)
    }
}

impl HigherOrLower {
    /// New run from `seed`: shuffle a fresh shoe, then turn its first card
    /// face up as the current card (`drawn = 1`).
    pub fn new(seed: u64) -> Self {
        let mut rng_state = seed;
        let shoe = shuffled_shoe(&mut rng_state);
        Self {
            rng_state,
            shoe,
            drawn: 1,
            current: shoe[0],
            prev_card: None,
            streak: 0,
            best_streak: 0,
            lives: START_LIVES,
            score: 0,
            last_call: -1,
            last_result: RESULT_NONE,
        }
    }

    /// The face-up card the next call is judged against (a card byte).
    pub fn current_card(&self) -> u8 {
        self.current
    }

    /// The card before [`HigherOrLower::current_card`], or `None` before
    /// the first call.
    pub fn prev_card(&self) -> Option<u8> {
        self.prev_card
    }

    /// Consecutive correct calls.
    pub fn streak(&self) -> u8 {
        self.streak
    }

    /// Best streak reached this run.
    pub fn best_streak(&self) -> u8 {
        self.best_streak
    }

    /// Lives remaining (0–[`START_LIVES`]).
    pub fn lives(&self) -> u8 {
        self.lives
    }

    /// Points scored this run.
    pub fn score(&self) -> u16 {
        self.score
    }

    /// Undealt cards in the shoe (`52 - drawn`).
    pub fn cards_left(&self) -> u8 {
        (SHOE_SIZE - self.drawn.min(SHOE_SIZE)) as u8
    }

    /// The most recent call: -1 none, 0 Higher, 1 Lower.
    pub fn last_call(&self) -> i8 {
        self.last_call
    }

    /// The most recent call's result: 0 none, 1 correct, 2 wrong, 3 tie.
    pub fn last_result(&self) -> u8 {
        self.last_result
    }

    /// SplitMix64 state left behind by the initial shuffle.
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }
}

impl Rules for HigherOrLower {
    /// [`HigherLowerMove::Higher`] (code 0) / [`HigherLowerMove::Lower`]
    /// (code 1).
    type Move = HigherLowerMove;

    fn seats(&self) -> u8 {
        1
    }

    fn to_move(&self) -> Seat {
        0
    }

    fn legal_moves(&self, out: &mut Vec<HigherLowerMove>) {
        if self.outcome().is_over() {
            return;
        }
        out.push(HigherLowerMove::Higher);
        out.push(HigherLowerMove::Lower);
    }

    fn apply(&mut self, mv: HigherLowerMove) {
        if self.outcome().is_over() {
            return;
        }
        debug_assert!(self.is_legal(mv), "illegal higher-or-lower call {mv:?} in {self:?}");
        // Ongoing implies `drawn < SHOE_SIZE` (exhaustion is a loss), but
        // guard the index anyway so a staged state can never panic.
        let Some(&next) = self.shoe.get(self.drawn) else {
            return;
        };
        let old = self.current;
        self.drawn += 1;
        self.prev_card = Some(old);
        self.current = next;
        self.last_call = mv.code() as i8;

        let old_rank = card_rank(old);
        let new_rank = card_rank(next);
        if new_rank == old_rank {
            // Tie: the streak resets, no life is lost, and the tied card
            // (already set current above) becomes the new current.
            self.last_result = RESULT_TIE;
            self.streak = 0;
        } else if (mv == HigherLowerMove::Higher && new_rank > old_rank)
            || (mv == HigherLowerMove::Lower && new_rank < old_rank)
        {
            self.last_result = RESULT_CORRECT;
            self.score = self.score.saturating_add(correct_points(self.streak));
            self.streak = self.streak.saturating_add(1);
            self.best_streak = self.best_streak.max(self.streak);
        } else {
            self.last_result = RESULT_WRONG;
            self.lives = self.lives.saturating_sub(1);
            self.streak = 0;
        }
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // `games_started == 0` is a plain reseed from `seed`. Restarts mix
        // the restart count in (Blackjack-style, trying successive streams
        // until the deal differs in its first five cards) so a restart
        // never replays the same opening.
        if games_started == 0 {
            return Self::new(seed);
        }
        for attempt in 0..1000u64 {
            let candidate = Self::new(derive_seed(
                seed,
                games_started.wrapping_mul(1000).wrapping_add(attempt),
            ));
            if candidate.shoe[..5] != self.shoe[..5] {
                return candidate;
            }
        }
        Self::new(derive_seed(seed, games_started))
    }

    fn outcome(&self) -> Outcome {
        // Derived, checked in this order: a 10-streak wins even on the
        // last card of the shoe; running out of lives loses; and resolving
        // the whole shoe below the target streak loses.
        if self.streak >= WIN_STREAK {
            Outcome::Won(0)
        } else if self.lives == 0 {
            Outcome::Lost(0)
        } else if self.drawn >= SHOE_SIZE {
            Outcome::Lost(0)
        } else {
            Outcome::Ongoing
        }
    }

    fn is_legal(&self, _mv: HigherLowerMove) -> bool {
        !self.outcome().is_over()
    }

    fn encode_move(&self, mv: HigherLowerMove) -> u32 {
        u32::from(mv.code())
    }

    fn decode_move(&self, code: u32) -> Option<HigherLowerMove> {
        match code {
            0 => Some(HigherLowerMove::Higher),
            1 => Some(HigherLowerMove::Lower),
            _ => None,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn card(rank: u8, suit: u8) -> u8 {
        encode_card(rank, suit)
    }

    /// A run staged on `current` with `upcoming` as the next cards off the
    /// shoe (front first). The rest of the shoe keeps the remaining deck
    /// cards in rank/suit order.
    fn staged(current: u8, upcoming: &[u8]) -> HigherOrLower {
        let mut g = HigherOrLower::new(7);
        let mut shoe = Vec::with_capacity(SHOE_SIZE);
        shoe.push(current);
        shoe.extend_from_slice(upcoming);
        for rank in 1..=13u8 {
            for suit in 0..4u8 {
                let c = card(rank, suit);
                if c != current && !upcoming.contains(&c) {
                    shoe.push(c);
                }
            }
        }
        assert_eq!(shoe.len(), SHOE_SIZE);
        g.shoe.copy_from_slice(&shoe);
        g.drawn = 1;
        g.current = current;
        g.prev_card = None;
        g.streak = 0;
        g.best_streak = 0;
        g.lives = START_LIVES;
        g.score = 0;
        g.last_call = -1;
        g.last_result = RESULT_NONE;
        g
    }

    #[test]
    fn deal_is_full_deck_first_card_current() {
        let a = HigherOrLower::new(42);
        let b = HigherOrLower::new(42);
        assert_eq!(a, b, "same seed must deal the same shoe");
        assert_eq!(a.seats(), 1);
        assert_eq!(a.to_move(), 0);

        let mut shoe = a.shoe.to_vec();
        shoe.sort_unstable();
        let mut deck: Vec<u8> =
            (1..=13u8).flat_map(|r| (0..4u8).map(move |s| encode_card(r, s))).collect();
        deck.sort_unstable();
        assert_eq!(shoe, deck, "shoe is exactly one 52-card deck");

        assert_eq!(a.current_card(), a.shoe[0], "the first card is face up");
        assert_eq!(a.drawn, 1);
        assert_eq!(a.cards_left(), 51);
        assert_eq!(a.prev_card(), None);
        assert_eq!(a.lives(), START_LIVES);
        assert_eq!(a.streak(), 0);
        assert_eq!(a.best_streak(), 0);
        assert_eq!(a.score(), 0);
        assert_eq!(a.last_call(), -1);
        assert_eq!(a.last_result(), RESULT_NONE);
        assert_eq!(a.outcome(), Outcome::Ongoing);

        let mut moves = Vec::new();
        a.legal_moves(&mut moves);
        assert_eq!(moves, vec![HigherLowerMove::Higher, HigherLowerMove::Lower]);

        // A different seed (almost certainly) deals a different shoe.
        assert_ne!(HigherOrLower::new(43).shoe, a.shoe);
    }

    #[test]
    fn correct_higher_and_lower_extend_streak_and_score() {
        // 5♠ → Higher → 9♥ → Lower → 2♦ → Higher → 7♣.
        let mut g = staged(card(5, 0), &[card(9, 1), card(2, 2), card(7, 3)]);

        g.apply(HigherLowerMove::Higher);
        assert_eq!(g.current_card(), card(9, 1));
        assert_eq!(g.last_result(), RESULT_CORRECT);
        assert_eq!(g.score(), 10, "first correct: 10 + 5*0");
        assert_eq!(g.streak(), 1);
        assert_eq!(g.best_streak(), 1);
        assert_eq!(g.lives(), START_LIVES);

        g.apply(HigherLowerMove::Lower);
        assert_eq!(g.current_card(), card(2, 2));
        assert_eq!(g.last_result(), RESULT_CORRECT);
        assert_eq!(g.score(), 25, "second correct adds 10 + 5*1 = 15");
        assert_eq!(g.streak(), 2);
        assert_eq!(g.best_streak(), 2);

        g.apply(HigherLowerMove::Higher);
        assert_eq!(g.current_card(), card(7, 3));
        assert_eq!(g.last_result(), RESULT_CORRECT);
        assert_eq!(g.score(), 45, "third correct adds 10 + 5*2 = 20");
        assert_eq!(g.streak(), 3);
        assert_eq!(g.best_streak(), 3);
        assert_eq!(g.lives(), START_LIVES);
        assert_eq!(g.cards_left(), 48);
        assert_eq!(g.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn score_bonus_caps_at_streak_10() {
        // The cap lives in the formula: past a streak-before of 10 the
        // bonus stays at 10 + 5*10 = 60 (a streak-before of 10 is itself
        // unreachable in legal play — the run is already won — so the
        // capped range is pinned on the helper directly).
        assert_eq!(correct_points(0), 10);
        assert_eq!(correct_points(1), 15);
        assert_eq!(correct_points(8), 50);
        assert_eq!(correct_points(9), 55);
        assert_eq!(correct_points(10), 60);
        assert_eq!(correct_points(11), 60);
        assert_eq!(correct_points(u8::MAX), 60);

        // In play: the 9th and 10th correct calls pay 50 and 55.
        let mut ninth = staged(card(5, 0), &[card(9, 1)]);
        ninth.streak = 8;
        ninth.best_streak = 8;
        ninth.apply(HigherLowerMove::Higher);
        assert_eq!(ninth.score(), 50);
        assert_eq!(ninth.streak(), 9);

        let mut tenth = staged(card(5, 0), &[card(9, 1)]);
        tenth.streak = 9;
        tenth.best_streak = 9;
        tenth.apply(HigherLowerMove::Higher);
        assert_eq!(tenth.score(), 55);
        assert_eq!(tenth.streak(), 10);
        assert_eq!(tenth.outcome(), Outcome::Won(0));
    }

    #[test]
    fn tie_resets_streak_costs_no_life_and_becomes_current() {
        // 7♠ → (any call) → 7♦: same rank, different suit.
        let mut g = staged(card(7, 0), &[card(7, 2)]);
        g.streak = 4;
        g.best_streak = 4;
        g.score = 30;
        g.apply(HigherLowerMove::Higher);
        assert_eq!(g.last_result(), RESULT_TIE);
        assert_eq!(g.current_card(), card(7, 2), "the tied card becomes current");
        assert_eq!(g.prev_card(), Some(card(7, 0)));
        assert_eq!(g.streak(), 0);
        assert_eq!(g.best_streak(), 4, "best streak survives a tie");
        assert_eq!(g.lives(), START_LIVES, "a tie is free");
        assert_eq!(g.score(), 30, "a tie scores nothing");
        assert_eq!(g.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn wrong_call_costs_one_life_and_resets_streak() {
        // 9♠ → Higher → 3♥: called higher, came lower.
        let mut g = staged(card(9, 0), &[card(3, 1)]);
        g.streak = 3;
        g.best_streak = 3;
        g.score = 20;
        g.apply(HigherLowerMove::Higher);
        assert_eq!(g.last_result(), RESULT_WRONG);
        assert_eq!(g.current_card(), card(3, 1));
        assert_eq!(g.prev_card(), Some(card(9, 0)));
        assert_eq!(g.lives(), START_LIVES - 1);
        assert_eq!(g.streak(), 0);
        assert_eq!(g.best_streak(), 3);
        assert_eq!(g.score(), 20, "a wrong call scores nothing");
        assert_eq!(g.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn win_at_streak_10() {
        let mut g = staged(card(5, 0), &[card(6, 1)]);
        g.streak = 9;
        g.best_streak = 9;
        g.apply(HigherLowerMove::Higher);
        assert_eq!(g.streak(), 10);
        assert_eq!(g.outcome(), Outcome::Won(0));

        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.is_empty(), "no calls once the run is won");
        assert!(!g.is_legal(HigherLowerMove::Higher));
        assert!(!g.is_legal(HigherLowerMove::Lower));
        let settled = g.clone();
        g.apply(HigherLowerMove::Lower);
        assert_eq!(g, settled, "applying after the win is a no-op");
    }

    #[test]
    fn loss_at_zero_lives() {
        // 9♠ → Higher → 3♥ with one life left: the wrong call spends it.
        let mut g = staged(card(9, 0), &[card(3, 1)]);
        g.lives = 1;
        g.streak = 2;
        g.apply(HigherLowerMove::Higher);
        assert_eq!(g.last_result(), RESULT_WRONG);
        assert_eq!(g.lives(), 0);
        assert_eq!(g.outcome(), Outcome::Lost(0));

        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.is_empty());
        assert!(!g.is_legal(HigherLowerMove::Lower));
        let settled = g.clone();
        g.apply(HigherLowerMove::Lower);
        assert_eq!(g, settled, "applying after the loss is a no-op");
    }

    #[test]
    fn deck_exhaustion_loses_below_target_streak() {
        // One card left in the shoe; the final call resolves it the wrong
        // way with lives to spare, so the loss is the exhaustion, not a
        // life-out.
        let mut g = staged(card(9, 0), &[card(3, 1)]);
        g.shoe.swap(1, SHOE_SIZE - 1);
        assert_eq!(g.shoe[SHOE_SIZE - 1], card(3, 1));
        g.drawn = SHOE_SIZE - 1;
        g.lives = 3;
        g.streak = 0;
        assert_eq!(g.cards_left(), 1);
        assert_eq!(g.outcome(), Outcome::Ongoing);

        g.apply(HigherLowerMove::Higher);
        assert_eq!(g.last_result(), RESULT_WRONG);
        assert_eq!(g.lives(), 2, "lives remain — this loss is exhaustion");
        assert_eq!(g.drawn, SHOE_SIZE);
        assert_eq!(g.cards_left(), 0);
        assert_eq!(g.outcome(), Outcome::Lost(0), "resolved shoe below streak 10 loses");
    }

    #[test]
    fn prev_and_last_fields_track_the_call() {
        // 5♠ → Higher → 9♥ → Lower → 4♦.
        let mut g = staged(card(5, 0), &[card(9, 1), card(4, 2)]);
        assert_eq!(g.prev_card(), None);
        assert_eq!(g.last_call(), -1);
        assert_eq!(g.last_result(), RESULT_NONE);

        g.apply(HigherLowerMove::Higher);
        assert_eq!(g.prev_card(), Some(card(5, 0)));
        assert_eq!(g.current_card(), card(9, 1));
        assert_eq!(g.last_call(), 0, "Higher is call 0");
        assert_eq!(g.last_result(), RESULT_CORRECT);

        g.apply(HigherLowerMove::Lower);
        assert_eq!(g.prev_card(), Some(card(9, 1)));
        assert_eq!(g.current_card(), card(4, 2));
        assert_eq!(g.last_call(), 1, "Lower is call 1");
        assert_eq!(g.last_result(), RESULT_CORRECT);
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = HigherOrLower::new(1);
        assert_eq!(g.encode_move(HigherLowerMove::Higher), u32::from(MOVE_HIGHER));
        assert_eq!(g.encode_move(HigherLowerMove::Lower), u32::from(MOVE_LOWER));
        assert_eq!(MOVE_HIGHER, 0);
        assert_eq!(MOVE_LOWER, 1);
        for mv in [HigherLowerMove::Higher, HigherLowerMove::Lower] {
            assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv));
        }
        assert_eq!(g.decode_move(2), None);
        assert_eq!(g.decode_move(u32::MAX), None);

        let mut codes = Vec::new();
        g.legal_move_codes(&mut codes);
        assert_eq!(codes, vec![0, 1]);
    }

    #[test]
    fn replay_determinism_same_seed_same_calls() {
        fn strategy(g: &HigherOrLower) -> HigherLowerMove {
            if card_rank(g.current_card()) <= 7 {
                HigherLowerMove::Higher
            } else {
                HigherLowerMove::Lower
            }
        }

        let mut first = HigherOrLower::new(0xC0FFEE);
        let mut calls = Vec::new();
        for _ in 0..SHOE_SIZE {
            if first.outcome().is_over() {
                break;
            }
            let mv = strategy(&first);
            assert!(first.is_legal(mv));
            calls.push(mv);
            first.apply(mv);
        }
        assert!(
            first.outcome().is_over(),
            "51 calls at most resolve the shoe, a win, or a life-out"
        );
        assert_eq!(first.drawn - 1, calls.len());

        let mut replay = HigherOrLower::new(0xC0FFEE);
        for &mv in &calls {
            assert!(replay.is_legal(mv));
            replay.apply(mv);
        }
        assert_eq!(first, replay, "same seed + same calls rebuild the same run");
    }

    #[test]
    fn fresh_state_new_shoe() {
        let g = HigherOrLower::new(9);
        let fresh0 = g.fresh_state(42, 0);
        assert_eq!(fresh0, HigherOrLower::new(42), "games_started 0 is a plain reseed");

        let fresh1 = g.fresh_state(42, 1);
        assert_eq!(fresh1, g.fresh_state(42, 1), "fresh_state is deterministic per parameters");
        assert_ne!(
            fresh1.shoe[..5],
            g.shoe[..5],
            "a restart never replays the same opening five cards"
        );
        assert_eq!(fresh1.current_card(), fresh1.shoe[0]);
        assert_eq!(fresh1.lives(), START_LIVES);
        assert_eq!(fresh1.streak(), 0);
        assert_eq!(fresh1.score(), 0);
        assert_eq!(fresh1.prev_card(), None);

        let fresh2 = g.fresh_state(42, 2);
        assert_ne!(fresh1.shoe, fresh2.shoe, "each restart shuffles a new shoe");
    }
}
