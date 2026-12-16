//! Video Poker: Jacks or Better — solo draw poker against a paytable.
//!
//! # Rules
//! - One seat (solo). The player starts with [`START_CREDITS`] (100) credits,
//!   which persist across hands until they run out.
//! - Each hand is a small phase machine:
//!   1. **Betting** ([`PHASE_BETTING`], and [`PHASE_DREW`] between hands):
//!      [`VideoPokerMove::Bet`] picks the stake for the next hand
//!      (1–[`MAX_BET`] credits; the bet carries over between hands until
//!      changed) and [`VideoPokerMove::Deal`] pays it and deals five cards.
//!   2. **Holding** ([`PHASE_HOLDING`]): [`VideoPokerMove::ToggleHold`]
//!      flips the held flag on one of the five cards and
//!      [`VideoPokerMove::Draw`] replaces every unheld card from the deck,
//!      then evaluates the final hand.
//!   3. **Drew** ([`PHASE_DREW`]): the result is showing
//!      ([`VideoPoker::last_category`] / [`VideoPoker::last_payout`], already
//!      credited). The held mask is kept so the UI can show what was held.
//!      `Bet`/`Deal` start the next hand.
//! - The payout table is the classic 9/6 Jacks or Better table, per coin
//!   staked: Jacks or better pays 1, two pair 2, three of a kind 3, straight
//!   4, flush 6, full house 9, four of a kind 25, straight flush 50 and a
//!   royal flush 250 — except that a royal flush at the maximum bet pays
//!   800 per coin (4000 total), the standard full-pay jackpot. A pair below
//!   Jacks (10s or lower) pays nothing. See [`payout_multiplier`].
//! - The game ends only when the player is broke: a resolved hand that
//!   leaves 0 credits is `Outcome::Lost(0)`. There is no win terminal and
//!   no hand limit — restart refills the stack. (A balance of 0 *mid-hand*
//!   is not broke: the stake was already paid and the draw may still win.)
//!
//! # Cards and the deck
//! A card is one byte: `rank * 4 + suit`, rank 1–13 (1 = ace, 11 = jack,
//! 12 = queen, 13 = king), suit 0–3 — the encoding owned by
//! [`crate::games::blackjack`], reused here. Each hand plays from a freshly
//! shuffled 52-card deck: [`VideoPokerMove::Deal`] shuffles (Blackjack's
//! Fisher–Yates over a carried SplitMix64 state) and deals the first five
//! cards; `Draw` then consumes the deck in order with no further randomness.
//!
//! # Moves and replay
//! Codes (base-offset ranges): `ToggleHold(i)` = `i` (0–4), `Draw` = 10,
//! `Deal` = 20, `Bet(n)` = `100 + n` (101–105). The deck shuffle draws from
//! the `u64` SplitMix64 state carried inside the game state (the
//! Pig/Blackjack pattern), so replaying the move log on the same seed
//! rebuilds the position byte-for-byte.
//!
//! # Hidden information
//! The undealt deck order is never exposed beyond [`VideoPoker::drawn`]
//! (count) — the board view carries only the five hand cards.

use crate::games::blackjack::{SHOE_SIZE, card_rank, card_suit, encode_card};
use crate::rng::derive_seed;
use crate::rules::{Outcome, Rules, Seat};

/// Fixed seed for [`VideoPoker::default`]: games constructed without an
/// explicit seed (tests, defaults) still get a deterministic shuffle stream.
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

/// Credits a session starts with.
pub const START_CREDITS: u32 = 100;
/// Smallest stake.
pub const MIN_BET: u8 = 1;
/// Largest stake (the royal-flush jackpot bet on real machines).
pub const MAX_BET: u8 = 5;
/// Stake a new session starts on.
pub const DEFAULT_BET: u8 = MIN_BET;

/// Cards in a hand.
pub const HAND_SIZE: usize = 5;

/// Phase 0: no live hand yet (session start); bet and deal.
pub const PHASE_BETTING: u8 = 0;
/// Phase 1: a hand is dealt; toggle holds, then draw.
pub const PHASE_HOLDING: u8 = 1;
/// Phase 2: the hand is resolved and paid; bet/deal the next hand.
pub const PHASE_DREW: u8 = 2;

/// Hand categories, weakest to strongest. `CAT_NO_WIN` covers high card and
/// pairs below Jacks — everything that pays 0.
pub const CAT_NO_WIN: u8 = 0;
/// A pair of Jacks, Queens, Kings or Aces.
pub const CAT_JACKS_OR_BETTER: u8 = 1;
/// Two pair.
pub const CAT_TWO_PAIR: u8 = 2;
/// Three of a kind.
pub const CAT_THREE_OF_A_KIND: u8 = 3;
/// Five ranks in a row (ace low or high).
pub const CAT_STRAIGHT: u8 = 4;
/// Five cards of one suit.
pub const CAT_FLUSH: u8 = 5;
/// Three of one rank plus a pair of another.
pub const CAT_FULL_HOUSE: u8 = 6;
/// Four cards of one rank.
pub const CAT_FOUR_OF_A_KIND: u8 = 7;
/// A straight in one suit.
pub const CAT_STRAIGHT_FLUSH: u8 = 8;
/// Ten-to-ace straight in one suit.
pub const CAT_ROYAL_FLUSH: u8 = 9;
/// `last_category` before any hand has been drawn.
pub const CAT_NONE: u8 = 255;

/// Category display names, in category order (hosts/FFI consumers copy
/// these; [`CAT_NONE`] has no name — it is not an index into this table).
pub const CATEGORY_NAMES: [&str; 10] = [
    "No win",
    "Jacks or better",
    "Two pair",
    "Three of a kind",
    "Straight",
    "Flush",
    "Full house",
    "Four of a kind",
    "Straight flush",
    "Royal flush",
];

/// Per-coin payouts (the 9/6 table) for the paying categories.
pub const PAYOUT_JACKS_OR_BETTER: u32 = 1;
pub const PAYOUT_TWO_PAIR: u32 = 2;
pub const PAYOUT_THREE_OF_A_KIND: u32 = 3;
pub const PAYOUT_STRAIGHT: u32 = 4;
pub const PAYOUT_FLUSH: u32 = 6;
pub const PAYOUT_FULL_HOUSE: u32 = 9;
pub const PAYOUT_FOUR_OF_A_KIND: u32 = 25;
pub const PAYOUT_STRAIGHT_FLUSH: u32 = 50;
pub const PAYOUT_ROYAL_FLUSH: u32 = 250;
/// Per-coin royal-flush payout at the maximum bet (800 × 5 = 4000 total).
pub const PAYOUT_ROYAL_FLUSH_MAX_BET: u32 = 800;

/// Move code for [`VideoPokerMove::Draw`].
pub const MOVE_DRAW: u32 = 10;
/// Move code for [`VideoPokerMove::Deal`].
pub const MOVE_DEAL: u32 = 20;
/// Base of the toggle-hold codes: `MOVE_TOGGLE_HOLD_BASE + i` holds card `i`.
pub const MOVE_TOGGLE_HOLD_BASE: u32 = 0;
/// Base of the bet codes: `MOVE_BET_BASE + n` stakes `n` credits.
pub const MOVE_BET_BASE: u32 = 100;

/// Move code toggling whether card `index` (0–4) is held.
pub const fn toggle_hold_move(index: u8) -> u32 {
    MOVE_TOGGLE_HOLD_BASE + index as u32
}

/// Move code staking `bet` credits on the next hand (1–5).
pub const fn bet_move(bet: u8) -> u32 {
    MOVE_BET_BASE + bet as u32
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub enum VideoPokerMove {
    /// Flip the held flag on card `i` (0–4). Legal only while holding.
    ToggleHold(u8),
    /// Replace every unheld card from the deck and settle the hand.
    /// Legal only while holding.
    Draw,
    /// Stake `n` credits (1–5) on the next hand. Legal only in the
    /// betting/drew phases, and only when it changes the current bet.
    Bet(u8),
    /// Pay the current bet and deal five cards from a fresh shuffle.
    /// Legal only in the betting/drew phases when the bet is affordable.
    Deal,
}

impl VideoPokerMove {
    /// The wire/FFI code for this move (see the module docs for the ranges).
    pub const fn code(self) -> u32 {
        match self {
            VideoPokerMove::ToggleHold(i) => toggle_hold_move(i),
            VideoPokerMove::Draw => MOVE_DRAW,
            VideoPokerMove::Deal => MOVE_DEAL,
            VideoPokerMove::Bet(n) => bet_move(n),
        }
    }
}

/// The Jacks-or-Better category of a finished five-card hand (card bytes,
/// `rank * 4 + suit`). Hands that are not exactly five valid cards are
/// [`CAT_NO_WIN`] (defensive; dealt hands are always five valid cards).
pub fn evaluate_hand(hand: &[u8]) -> u8 {
    if hand.len() != HAND_SIZE {
        return CAT_NO_WIN;
    }
    let mut ranks = [0u8; HAND_SIZE];
    let mut suits = [0u8; HAND_SIZE];
    let mut counts = [0u8; 14]; // index by rank 1..=13
    for (i, &card) in hand.iter().enumerate() {
        let rank = card_rank(card);
        if !(1..=13).contains(&rank) {
            return CAT_NO_WIN;
        }
        ranks[i] = rank;
        suits[i] = card_suit(card);
        counts[rank as usize] += 1;
    }
    let flush = suits.iter().all(|&suit| suit == suits[0]);

    let mut sorted = ranks;
    sorted.sort_unstable();
    let distinct = (0..HAND_SIZE).all(|i| i == 0 || sorted[i] != sorted[i - 1]);
    let broadway = sorted == [1, 10, 11, 12, 13];
    let straight = distinct && (broadway || sorted[HAND_SIZE - 1] - sorted[0] == 4);
    if straight && flush {
        return if broadway { CAT_ROYAL_FLUSH } else { CAT_STRAIGHT_FLUSH };
    }

    // Groups as (count, rank), strongest group first.
    let mut groups: Vec<(u8, u8)> = (1..=13u8)
        .filter(|&rank| counts[rank as usize] > 0)
        .map(|rank| (counts[rank as usize], rank))
        .collect();
    groups.sort_by(|a, b| b.cmp(a));
    let pattern: Vec<u8> = groups.iter().map(|group| group.0).collect();
    match pattern.as_slice() {
        [4, 1] => return CAT_FOUR_OF_A_KIND,
        [3, 2] => return CAT_FULL_HOUSE,
        _ => {}
    }
    if flush {
        return CAT_FLUSH;
    }
    if straight {
        return CAT_STRAIGHT;
    }
    match pattern.as_slice() {
        [3, 1, 1] => CAT_THREE_OF_A_KIND,
        [2, 2, 1] => CAT_TWO_PAIR,
        [2, 1, 1, 1] => {
            // The pair group is the only count-2 entry; it leads the sort.
            let pair_rank = groups[0].1;
            if pair_rank >= 11 || pair_rank == 1 { CAT_JACKS_OR_BETTER } else { CAT_NO_WIN }
        }
        _ => CAT_NO_WIN,
    }
}

/// Per-coin payout multiplier for `category` at stake `bet` (the 9/6
/// table in the module docs; a royal flush at [`MAX_BET`] pays
/// [`PAYOUT_ROYAL_FLUSH_MAX_BET`]). Non-paying and unknown categories
/// pay 0; a bet of 0 still reports the table multiplier.
pub fn payout_multiplier(category: u8, bet: u8) -> u32 {
    match category {
        CAT_JACKS_OR_BETTER => PAYOUT_JACKS_OR_BETTER,
        CAT_TWO_PAIR => PAYOUT_TWO_PAIR,
        CAT_THREE_OF_A_KIND => PAYOUT_THREE_OF_A_KIND,
        CAT_STRAIGHT => PAYOUT_STRAIGHT,
        CAT_FLUSH => PAYOUT_FLUSH,
        CAT_FULL_HOUSE => PAYOUT_FULL_HOUSE,
        CAT_FOUR_OF_A_KIND => PAYOUT_FOUR_OF_A_KIND,
        CAT_STRAIGHT_FLUSH => PAYOUT_STRAIGHT_FLUSH,
        CAT_ROYAL_FLUSH => {
            if bet >= MAX_BET {
                PAYOUT_ROYAL_FLUSH_MAX_BET
            } else {
                PAYOUT_ROYAL_FLUSH
            }
        }
        _ => 0,
    }
}

/// Total credits `hand` pays at stake `bet`:
/// [`payout_multiplier`]`(evaluate_hand(hand), bet) × bet`.
pub fn payout_for_hand(hand: &[u8], bet: u8) -> u32 {
    payout_multiplier(evaluate_hand(hand), bet) * u32::from(bet)
}

/// One SplitMix64 step (the generator [`crate::games::blackjack`] carries):
/// bump by the golden-gamma constant, then the two xor-shift/multiply rounds.
fn splitmix_next(state: &mut u64) -> u64 {
    *state = state.wrapping_add(0x9E37_79B9_7F4A_7C15);
    let mut z = *state;
    z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    z ^ (z >> 31)
}

/// A fresh 52-card deck shuffled by Fisher–Yates over `state`, which the
/// shuffle advances (and leaves advanced, like Blackjack's shoe state).
fn shuffled_deck(state: &mut u64) -> [u8; SHOE_SIZE] {
    let mut deck = [0u8; SHOE_SIZE];
    let mut i = 0;
    for rank in 1..=13u8 {
        for suit in 0..4u8 {
            deck[i] = encode_card(rank, suit);
            i += 1;
        }
    }
    for i in (1..SHOE_SIZE).rev() {
        let j = (splitmix_next(state) % (i as u64 + 1)) as usize;
        deck.swap(i, j);
    }
    deck
}

/// A Video Poker session: seat 0 against the paytable, credits persisting
/// across hands until the player is broke.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct VideoPoker {
    /// SplitMix64 state for the per-hand shuffle; advanced once per `Deal`.
    rng_state: u64,
    /// The current hand's shuffled deck; `drawn` is the next card to deal
    /// from its front (the five dealt cards sit at indices 0–4).
    deck: [u8; SHOE_SIZE],
    drawn: usize,
    /// The live (or, in the drew phase, just-resolved) hand. Empty before
    /// the first deal.
    hand: Vec<u8>,
    /// Held flags: bit *i* holds card *i*. Meaningful in the holding phase;
    /// retained through the drew phase so the UI can show what was held.
    held_mask: u8,
    credits: u32,
    /// Stake for the next/current hand, 1–[`MAX_BET`].
    bet: u8,
    /// [`PHASE_BETTING`] / [`PHASE_HOLDING`] / [`PHASE_DREW`].
    phase: u8,
    /// Category of the last drawn hand ([`CAT_NONE`] until the first draw).
    last_category: u8,
    /// Credits paid by the last drawn hand (0 before the first draw).
    last_payout: u32,
}

impl Default for VideoPoker {
    fn default() -> Self {
        Self::new(DEFAULT_SEED)
    }
}

impl VideoPoker {
    /// New session from `seed`: [`START_CREDITS`] credits, the default bet,
    /// no hand dealt yet (phase [`PHASE_BETTING`]). The first `Deal`
    /// shuffles from the seed stream.
    pub fn new(seed: u64) -> Self {
        Self {
            rng_state: seed,
            deck: [0; SHOE_SIZE],
            drawn: 0,
            hand: Vec::new(),
            held_mask: 0,
            credits: START_CREDITS,
            bet: DEFAULT_BET,
            phase: PHASE_BETTING,
            last_category: CAT_NONE,
            last_payout: 0,
        }
    }

    /// The current hand's cards (0 before the first deal, else 5).
    pub fn hand(&self) -> &[u8] {
        &self.hand
    }

    /// Held flags as a mask: bit *i* holds card *i*.
    pub fn held_mask(&self) -> u8 {
        self.held_mask
    }

    /// Whether card `index` (0–4) is held; false out of range.
    pub fn is_held(&self, index: u8) -> bool {
        (index as usize) < HAND_SIZE && self.held_mask & (1 << index) != 0
    }

    /// Current credit balance (the next stake is not yet deducted in the
    /// betting phase; it is deducted by `Deal`, payouts added by `Draw`).
    pub fn credits(&self) -> u32 {
        self.credits
    }

    /// Stake for the next (or current) hand, 1–[`MAX_BET`].
    pub fn bet(&self) -> u8 {
        self.bet
    }

    /// Current phase: [`PHASE_BETTING`], [`PHASE_HOLDING`] or [`PHASE_DREW`].
    pub fn phase(&self) -> u8 {
        self.phase
    }

    /// Category of the last drawn hand, or [`CAT_NONE`] before the first.
    pub fn last_category(&self) -> u8 {
        self.last_category
    }

    /// Credits paid by the last drawn hand (0 before the first draw).
    pub fn last_payout(&self) -> u32 {
        self.last_payout
    }

    /// Cards already taken from the current deck (5 after `Deal`, plus one
    /// per replaced card). The deck itself is never exposed.
    pub fn drawn(&self) -> usize {
        self.drawn
    }

    /// Undealt cards in the current deck (`52 - drawn`, 52 before any deal).
    pub fn cards_left(&self) -> usize {
        SHOE_SIZE - self.drawn.min(SHOE_SIZE)
    }

    /// SplitMix64 state the next shuffle advances from.
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }

    fn can_deal(&self) -> bool {
        (self.phase == PHASE_BETTING || self.phase == PHASE_DREW)
            && (MIN_BET..=MAX_BET).contains(&self.bet)
            && self.credits >= u32::from(self.bet)
    }

    fn can_bet(&self, bet: u8) -> bool {
        (self.phase == PHASE_BETTING || self.phase == PHASE_DREW)
            && (MIN_BET..=MAX_BET).contains(&bet)
            && bet != self.bet
    }
}

impl Rules for VideoPoker {
    type Move = VideoPokerMove;

    fn seats(&self) -> u8 {
        1
    }

    fn to_move(&self) -> Seat {
        0
    }

    fn legal_moves(&self, out: &mut Vec<VideoPokerMove>) {
        if self.outcome().is_over() {
            return;
        }
        match self.phase {
            PHASE_BETTING | PHASE_DREW => {
                for bet in MIN_BET..=MAX_BET {
                    if self.can_bet(bet) {
                        out.push(VideoPokerMove::Bet(bet));
                    }
                }
                if self.can_deal() {
                    out.push(VideoPokerMove::Deal);
                }
            }
            PHASE_HOLDING => {
                for i in 0..HAND_SIZE as u8 {
                    out.push(VideoPokerMove::ToggleHold(i));
                }
                out.push(VideoPokerMove::Draw);
            }
            _ => {}
        }
    }

    fn apply(&mut self, mv: VideoPokerMove) {
        // Illegal moves (and any move once broke) are no-ops.
        if self.outcome().is_over() || !self.is_legal(mv) {
            return;
        }
        debug_assert!(self.is_legal(mv), "illegal video poker move {mv:?} in {self:?}");
        match mv {
            VideoPokerMove::Bet(bet) => {
                self.bet = bet;
            }
            VideoPokerMove::Deal => {
                self.credits -= u32::from(self.bet);
                self.deck = shuffled_deck(&mut self.rng_state);
                self.drawn = HAND_SIZE;
                self.hand = self.deck[..HAND_SIZE].to_vec();
                self.held_mask = 0;
                self.last_category = CAT_NONE;
                self.last_payout = 0;
                self.phase = PHASE_HOLDING;
            }
            VideoPokerMove::ToggleHold(i) => {
                self.held_mask ^= 1 << i;
            }
            VideoPokerMove::Draw => {
                for i in 0..HAND_SIZE {
                    if self.held_mask & (1 << i) == 0 {
                        if let Some(&card) = self.deck.get(self.drawn) {
                            self.hand[i] = card;
                            self.drawn += 1;
                        }
                    }
                }
                self.last_category = evaluate_hand(&self.hand);
                self.last_payout =
                    payout_multiplier(self.last_category, self.bet) * u32::from(self.bet);
                self.credits = self.credits.saturating_add(self.last_payout);
                self.phase = PHASE_DREW;
            }
        }
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // Plain reseed at 0, restart count mixed in afterwards so a
        // restarted session does not replay the identical shuffle stream.
        if games_started == 0 {
            Self::new(seed)
        } else {
            Self::new(derive_seed(seed, games_started))
        }
    }

    fn outcome(&self) -> Outcome {
        // Broke between hands loses; a zero balance mid-hand does not (the
        // stake is paid, the draw may still win it back — see module docs).
        if self.phase != PHASE_HOLDING && self.credits == 0 {
            Outcome::Lost(0)
        } else {
            Outcome::Ongoing
        }
    }

    fn is_legal(&self, mv: VideoPokerMove) -> bool {
        if self.outcome().is_over() {
            return false;
        }
        match mv {
            VideoPokerMove::ToggleHold(i) => {
                self.phase == PHASE_HOLDING && (i as usize) < HAND_SIZE
            }
            VideoPokerMove::Draw => self.phase == PHASE_HOLDING,
            VideoPokerMove::Bet(bet) => self.can_bet(bet),
            VideoPokerMove::Deal => self.can_deal(),
        }
    }

    fn encode_move(&self, mv: VideoPokerMove) -> u32 {
        mv.code()
    }

    fn decode_move(&self, code: u32) -> Option<VideoPokerMove> {
        match code {
            0..=4 => Some(VideoPokerMove::ToggleHold(code as u8)),
            10 => Some(VideoPokerMove::Draw),
            20 => Some(VideoPokerMove::Deal),
            101..=105 => Some(VideoPokerMove::Bet((code - MOVE_BET_BASE) as u8)),
            _ => None,
        }
    }
}

// No `AiPlayer` impl: Video Poker is solo (the paytable is the house), so
// there is no AI seat. The FFI layer rejects AI seats for this game.

#[cfg(test)]
mod tests {
    use super::*;

    fn card(rank: u8, suit: u8) -> u8 {
        encode_card(rank, suit)
    }

    fn legal_moves(g: &VideoPoker) -> Vec<VideoPokerMove> {
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        moves
    }

    /// A game staged mid-hand: `hand` dealt, `upcoming` next off the deck
    /// (front first), `drawn = 5`, with the given economy/phase fields.
    /// The rest of the deck keeps the remaining cards in rank/suit order,
    /// so the deck stays a full 52-card permutation.
    fn staged(
        hand: &[u8],
        upcoming: &[u8],
        held_mask: u8,
        credits: u32,
        bet: u8,
        phase: u8,
    ) -> VideoPoker {
        assert_eq!(hand.len(), HAND_SIZE);
        let mut g = VideoPoker::new(7);
        let mut deck = Vec::with_capacity(SHOE_SIZE);
        deck.extend_from_slice(hand);
        deck.extend_from_slice(upcoming);
        for rank in 1..=13u8 {
            for suit in 0..4u8 {
                let c = card(rank, suit);
                if !deck.contains(&c) {
                    deck.push(c);
                }
            }
        }
        assert_eq!(deck.len(), SHOE_SIZE, "staged deck must be a full deck");
        g.deck.copy_from_slice(&deck);
        g.drawn = HAND_SIZE;
        g.hand = hand.to_vec();
        g.held_mask = held_mask;
        g.credits = credits;
        g.bet = bet;
        g.phase = phase;
        g
    }

    #[test]
    fn evaluator_category_matrix() {
        // Royal flush: ten-to-ace, one suit.
        assert_eq!(
            evaluate_hand(&[card(10, 0), card(11, 0), card(12, 0), card(13, 0), card(1, 0)]),
            CAT_ROYAL_FLUSH
        );
        // Straight flush, king high; and the ace-low (wheel) straight flush.
        assert_eq!(
            evaluate_hand(&[card(9, 1), card(10, 1), card(11, 1), card(12, 1), card(13, 1)]),
            CAT_STRAIGHT_FLUSH
        );
        assert_eq!(
            evaluate_hand(&[card(1, 2), card(2, 2), card(3, 2), card(4, 2), card(5, 2)]),
            CAT_STRAIGHT_FLUSH
        );
        // Four of a kind and full house.
        assert_eq!(
            evaluate_hand(&[card(8, 0), card(8, 1), card(8, 2), card(8, 3), card(2, 0)]),
            CAT_FOUR_OF_A_KIND
        );
        assert_eq!(
            evaluate_hand(&[card(6, 0), card(6, 1), card(6, 2), card(11, 0), card(11, 1)]),
            CAT_FULL_HOUSE
        );
        // Flush (not a straight) and straights (wheel and broadway, unsuited).
        assert_eq!(
            evaluate_hand(&[card(2, 3), card(5, 3), card(7, 3), card(9, 3), card(13, 3)]),
            CAT_FLUSH
        );
        assert_eq!(
            evaluate_hand(&[card(1, 0), card(2, 1), card(3, 2), card(4, 3), card(5, 0)]),
            CAT_STRAIGHT
        );
        assert_eq!(
            evaluate_hand(&[card(10, 0), card(11, 1), card(12, 2), card(13, 3), card(1, 1)]),
            CAT_STRAIGHT
        );
        // Three of a kind, two pair.
        assert_eq!(
            evaluate_hand(&[card(4, 0), card(4, 1), card(4, 2), card(9, 0), card(13, 1)]),
            CAT_THREE_OF_A_KIND
        );
        assert_eq!(
            evaluate_hand(&[card(12, 0), card(12, 1), card(3, 2), card(3, 3), card(8, 0)]),
            CAT_TWO_PAIR
        );
        // Jacks or better: J/Q/K/A pairs pay; 10s and below do not, and
        // neither does a busted straight draw or plain high card.
        for rank in [11u8, 12, 13, 1] {
            assert_eq!(
                evaluate_hand(&[card(rank, 0), card(rank, 1), card(2, 2), card(5, 3), card(9, 0)]),
                CAT_JACKS_OR_BETTER,
                "pair of rank {rank} pays"
            );
        }
        for rank in [2u8, 10] {
            assert_eq!(
                evaluate_hand(&[card(rank, 0), card(rank, 1), card(3, 2), card(6, 3), card(9, 0)]),
                CAT_NO_WIN,
                "pair of rank {rank} does not pay"
            );
        }
        assert_eq!(
            evaluate_hand(&[card(1, 0), card(2, 1), card(3, 2), card(4, 3), card(6, 0)]),
            CAT_NO_WIN,
            "ace-low near-miss is no straight"
        );
        assert_eq!(
            evaluate_hand(&[card(2, 0), card(5, 1), card(7, 2), card(9, 3), card(13, 0)]),
            CAT_NO_WIN
        );
        // Defensive: wrong sizes and invalid bytes pay nothing.
        assert_eq!(evaluate_hand(&[]), CAT_NO_WIN);
        assert_eq!(evaluate_hand(&[card(1, 0), card(1, 1)]), CAT_NO_WIN);
        assert_eq!(evaluate_hand(&[0, 0, 0, 0, 0]), CAT_NO_WIN);
    }

    #[test]
    fn payout_table_is_the_9_6_table_scaled_by_bet() {
        let cases: &[(u8, u32)] = &[
            (CAT_NO_WIN, 0),
            (CAT_JACKS_OR_BETTER, PAYOUT_JACKS_OR_BETTER),
            (CAT_TWO_PAIR, PAYOUT_TWO_PAIR),
            (CAT_THREE_OF_A_KIND, PAYOUT_THREE_OF_A_KIND),
            (CAT_STRAIGHT, PAYOUT_STRAIGHT),
            (CAT_FLUSH, PAYOUT_FLUSH),
            (CAT_FULL_HOUSE, PAYOUT_FULL_HOUSE),
            (CAT_FOUR_OF_A_KIND, PAYOUT_FOUR_OF_A_KIND),
            (CAT_STRAIGHT_FLUSH, PAYOUT_STRAIGHT_FLUSH),
            (CAT_ROYAL_FLUSH, PAYOUT_ROYAL_FLUSH),
            (CAT_NONE, 0),
            (200, 0),
        ];
        for &(category, per_coin) in cases {
            assert_eq!(payout_multiplier(category, 1), per_coin, "category {category} bet 1");
            // Per-coin multiplier: bet scaling happens in payout_for_hand.
            assert_eq!(payout_multiplier(category, 3), per_coin, "category {category} bet 3");
        }
        // The 9/6 signature: full house 9, flush 6 per coin.
        assert_eq!(PAYOUT_FULL_HOUSE, 9);
        assert_eq!(PAYOUT_FLUSH, 6);
        // Royal flush: 250 per coin, 800 per coin at the maximum bet.
        assert_eq!(payout_multiplier(CAT_ROYAL_FLUSH, 4), 250);
        assert_eq!(payout_multiplier(CAT_ROYAL_FLUSH, MAX_BET), PAYOUT_ROYAL_FLUSH_MAX_BET);
        let royal = [card(10, 2), card(11, 2), card(12, 2), card(13, 2), card(1, 2)];
        assert_eq!(payout_for_hand(&royal, 1), 250);
        assert_eq!(payout_for_hand(&royal, 4), 1000);
        assert_eq!(payout_for_hand(&royal, MAX_BET), 4000);
        // Name table stays aligned with the category constants.
        assert_eq!(CATEGORY_NAMES.len(), CAT_ROYAL_FLUSH as usize + 1);
        assert_eq!(CATEGORY_NAMES[CAT_NO_WIN as usize], "No win");
        assert_eq!(CATEGORY_NAMES[CAT_ROYAL_FLUSH as usize], "Royal flush");
    }

    #[test]
    fn initial_position_is_betting_with_full_credits() {
        let g = VideoPoker::new(42);
        assert_eq!(g.seats(), 1);
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.credits(), START_CREDITS);
        assert_eq!(g.bet(), DEFAULT_BET);
        assert_eq!(g.phase(), PHASE_BETTING);
        assert!(g.hand().is_empty());
        assert_eq!(g.held_mask(), 0);
        assert_eq!(g.last_category(), CAT_NONE);
        assert_eq!(g.last_payout(), 0);
        assert_eq!(g.drawn(), 0);
        assert_eq!(g.cards_left(), SHOE_SIZE);
        assert_eq!(g.rng_state(), 42, "construction consumes no draws");
        assert_eq!(g.outcome(), Outcome::Ongoing);

        // Every other bet, then Deal. The current bet (1) is not offered.
        assert_eq!(
            legal_moves(&g),
            vec![
                VideoPokerMove::Bet(2),
                VideoPokerMove::Bet(3),
                VideoPokerMove::Bet(4),
                VideoPokerMove::Bet(5),
                VideoPokerMove::Deal,
            ]
        );
        assert!(!g.is_legal(VideoPokerMove::Bet(1)), "re-betting the same stake is illegal");
        assert!(!g.is_legal(VideoPokerMove::Draw));
        assert!(!g.is_legal(VideoPokerMove::ToggleHold(0)));
        assert_eq!(VideoPoker::default(), VideoPoker::new(DEFAULT_SEED));
    }

    #[test]
    fn bet_changes_only_between_hands_and_within_range() {
        let mut g = VideoPoker::new(3);
        g.apply(VideoPokerMove::Bet(5));
        assert_eq!(g.bet(), 5);
        assert!(g.is_legal(VideoPokerMove::Deal));
        assert!(!g.is_legal(VideoPokerMove::Bet(5)), "same stake again is illegal");
        assert!(!g.is_legal(VideoPokerMove::Bet(0)));
        assert!(!g.is_legal(VideoPokerMove::Bet(MAX_BET + 1)));
        let before = g.clone();
        g.apply(VideoPokerMove::Bet(5));
        assert_eq!(g, before, "an illegal bet is a no-op");

        // During holding, bets are illegal and absent.
        g.apply(VideoPokerMove::Deal);
        assert_eq!(g.phase(), PHASE_HOLDING);
        assert!(!g.is_legal(VideoPokerMove::Bet(1)));
        assert!(!legal_moves(&g).contains(&VideoPokerMove::Bet(1)));

        // After the draw the bet can change again for the next hand.
        g.apply(VideoPokerMove::Draw);
        assert_eq!(g.phase(), PHASE_DREW);
        assert!(g.is_legal(VideoPokerMove::Bet(2)));
        g.apply(VideoPokerMove::Bet(2));
        assert_eq!(g.bet(), 2);
    }

    #[test]
    fn deal_pays_the_bet_and_deals_five_from_a_full_shuffle() {
        let mut g = VideoPoker::new(42);
        g.apply(VideoPokerMove::Bet(3));
        let rng_before = g.rng_state();
        g.apply(VideoPokerMove::Deal);
        assert_eq!(g.credits(), START_CREDITS - 3);
        assert_eq!(g.phase(), PHASE_HOLDING);
        assert_eq!(g.hand().len(), HAND_SIZE);
        assert_eq!(g.held_mask(), 0);
        assert_eq!(g.last_category(), CAT_NONE);
        assert_eq!(g.last_payout(), 0);
        assert_eq!(g.drawn(), HAND_SIZE);
        assert_eq!(g.cards_left(), SHOE_SIZE - HAND_SIZE);
        assert_ne!(g.rng_state(), rng_before, "the shuffle advances the stream");

        // The deck is a full permutation and the hand is its first five.
        let mut sorted = g.deck.to_vec();
        sorted.sort_unstable();
        let mut full: Vec<u8> =
            (1..=13u8).flat_map(|r| (0..4u8).map(move |s| card(r, s))).collect();
        full.sort_unstable();
        assert_eq!(sorted, full);
        assert_eq!(&g.deck[..HAND_SIZE], g.hand.as_slice());
        let mut hand = g.hand.clone();
        hand.sort_unstable();
        hand.dedup();
        assert_eq!(hand.len(), HAND_SIZE, "five distinct dealt cards");
        assert!(g.hand().iter().all(|&c| (1..=13).contains(&card_rank(c))));

        // Deterministic per seed; a different seed shuffles differently.
        let mut same = VideoPoker::new(42);
        same.apply(VideoPokerMove::Bet(3));
        same.apply(VideoPokerMove::Deal);
        assert_eq!(g, same);
        let mut other = VideoPoker::new(43);
        other.apply(VideoPokerMove::Bet(3));
        other.apply(VideoPokerMove::Deal);
        assert_ne!(g.deck, other.deck);

        // Deal is not legal mid-hand.
        assert!(!g.is_legal(VideoPokerMove::Deal));
        assert!(!legal_moves(&g).contains(&VideoPokerMove::Deal));
    }

    #[test]
    fn toggle_hold_flips_only_while_holding() {
        let mut g = VideoPoker::new(9);
        g.apply(VideoPokerMove::Deal);
        let dealt = g.hand().to_vec();
        assert_eq!(
            legal_moves(&g),
            vec![
                VideoPokerMove::ToggleHold(0),
                VideoPokerMove::ToggleHold(1),
                VideoPokerMove::ToggleHold(2),
                VideoPokerMove::ToggleHold(3),
                VideoPokerMove::ToggleHold(4),
                VideoPokerMove::Draw,
            ]
        );
        g.apply(VideoPokerMove::ToggleHold(1));
        g.apply(VideoPokerMove::ToggleHold(3));
        assert_eq!(g.held_mask(), 0b01010);
        assert!(g.is_held(1) && g.is_held(3));
        assert!(!g.is_held(0) && !g.is_held(5), "out-of-range reads as not held");
        assert_eq!(g.hand(), dealt.as_slice(), "toggling never touches the cards");

        // Toggling again unholds; index 5 does not exist.
        g.apply(VideoPokerMove::ToggleHold(1));
        assert_eq!(g.held_mask(), 0b01000);
        assert!(!g.is_legal(VideoPokerMove::ToggleHold(5)));
        let before = g.clone();
        g.apply(VideoPokerMove::ToggleHold(5));
        assert_eq!(g, before);

        // After the draw, toggles are illegal (the mask is kept for display).
        g.apply(VideoPokerMove::Draw);
        assert!(!g.is_legal(VideoPokerMove::ToggleHold(0)));
        assert_eq!(g.held_mask(), 0b01000, "the held mask survives the draw");
    }

    #[test]
    fn draw_replaces_only_unheld_cards_in_index_order() {
        // Hold cards 0 and 2; replacements must land at 1, 3, 4 in deck order.
        let hand = [card(11, 0), card(2, 1), card(11, 1), card(4, 2), card(7, 3)];
        let upcoming = [card(1, 2), card(13, 3), card(3, 0)];
        let mut g = staged(&hand, &upcoming, 0b00101, 97, 3, PHASE_HOLDING);
        g.apply(VideoPokerMove::Draw);
        assert_eq!(g.hand()[0], hand[0], "held card 0 unchanged");
        assert_eq!(g.hand()[2], hand[2], "held card 2 unchanged");
        assert_eq!(g.hand()[1], upcoming[0]);
        assert_eq!(g.hand()[3], upcoming[1]);
        assert_eq!(g.hand()[4], upcoming[2]);
        assert_eq!(g.drawn(), HAND_SIZE + 3, "exactly the replaced cards were drawn");
        assert_eq!(g.phase(), PHASE_DREW);
    }

    #[test]
    fn draw_with_all_held_replaces_nothing_and_scores_the_hand() {
        // A dealt pair of Jacks, held entirely: no cards drawn, pays 1×bet.
        let hand = [card(11, 0), card(11, 1), card(2, 2), card(5, 3), card(9, 0)];
        let mut g = staged(&hand, &[card(1, 0)], 31, 98, 2, PHASE_HOLDING);
        g.apply(VideoPokerMove::Draw);
        assert_eq!(g.hand(), hand.as_slice());
        assert_eq!(g.drawn(), HAND_SIZE, "keeping all five draws nothing");
        assert_eq!(g.last_category(), CAT_JACKS_OR_BETTER);
        assert_eq!(g.last_payout(), 2);
        assert_eq!(g.credits(), 100, "98 + the 2-credit payout");
    }

    #[test]
    fn draw_completing_a_royal_at_max_bet_pays_4000() {
        // Four to a royal, held; the ace of spades is next off the deck.
        let hand = [card(10, 0), card(11, 0), card(12, 0), card(13, 0), card(9, 1)];
        let mut g = staged(&hand, &[card(1, 0)], 0b01111, 95, MAX_BET, PHASE_HOLDING);
        g.apply(VideoPokerMove::Draw);
        assert_eq!(g.last_category(), CAT_ROYAL_FLUSH);
        assert_eq!(g.last_payout(), 4000);
        assert_eq!(g.credits(), 95 + 4000);
        assert_eq!(g.phase(), PHASE_DREW);
        assert_eq!(g.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn losing_draw_pays_nothing_and_a_low_pair_is_no_win() {
        // Hold a pair of 10s, draw three blanks: still no win, no payout.
        let hand = [card(10, 0), card(10, 1), card(2, 2), card(5, 3), card(9, 1)];
        let upcoming = [card(3, 0), card(6, 1), card(8, 2)];
        let mut g = staged(&hand, &upcoming, 0b00011, 99, 1, PHASE_HOLDING);
        g.apply(VideoPokerMove::Draw);
        assert_eq!(g.last_category(), CAT_NO_WIN);
        assert_eq!(g.last_payout(), 0);
        assert_eq!(g.credits(), 99, "a losing draw leaves the balance untouched");
    }

    #[test]
    fn credits_persist_across_hands_and_next_deal_clears_the_result() {
        let mut g = VideoPoker::new(21);
        for _ in 0..3 {
            assert!(g.is_legal(VideoPokerMove::Deal));
            let before = g.credits();
            g.apply(VideoPokerMove::Deal);
            assert_eq!(g.credits(), before - u32::from(g.bet()));
            assert_eq!(g.last_category(), CAT_NONE, "each deal clears the old result");
            assert_eq!(g.last_payout(), 0);
            g.apply(VideoPokerMove::Draw);
            assert_eq!(g.phase(), PHASE_DREW);
            assert_eq!(g.credits(), before - u32::from(g.bet()) + g.last_payout());
            assert_eq!(g.last_payout(), payout_for_hand(g.hand(), g.bet()));
            // The resolved hand is five distinct real cards.
            let mut distinct = g.hand().to_vec();
            distinct.sort_unstable();
            distinct.dedup();
            assert_eq!(distinct.len(), HAND_SIZE);
            assert!(g.hand().iter().all(|&c| (1..=13).contains(&card_rank(c))));
        }
    }

    #[test]
    fn unaffordable_bet_blocks_deal_until_lowered() {
        let mut g = VideoPoker::new(5);
        g.credits = 3;
        g.apply(VideoPokerMove::Bet(5));
        assert!(!g.is_legal(VideoPokerMove::Deal), "5 credits staked on a 3 balance");
        assert!(!legal_moves(&g).contains(&VideoPokerMove::Deal));
        let before = g.clone();
        g.apply(VideoPokerMove::Deal);
        assert_eq!(g, before, "an unaffordable deal is a no-op");

        g.apply(VideoPokerMove::Bet(3));
        assert!(g.is_legal(VideoPokerMove::Deal));
        g.apply(VideoPokerMove::Deal);
        assert_eq!(g.credits(), 0);
        assert_eq!(g.phase(), PHASE_HOLDING);
        assert_eq!(g.outcome(), Outcome::Ongoing, "zero mid-hand is not broke yet");
        assert!(g.is_legal(VideoPokerMove::Draw));
    }

    #[test]
    fn going_broke_on_a_losing_draw_loses_and_ends_the_game() {
        let hand = [card(2, 0), card(4, 1), card(6, 2), card(8, 3), card(10, 0)];
        let upcoming = [card(3, 0), card(5, 1), card(7, 2), card(9, 3), card(12, 0)];
        let mut g = staged(&hand, &upcoming, 0, 0, 1, PHASE_HOLDING);
        assert_eq!(g.outcome(), Outcome::Ongoing, "the draw can still win it back");
        g.apply(VideoPokerMove::Draw);
        assert_eq!(g.credits(), 0);
        assert_eq!(g.last_category(), CAT_NO_WIN);
        assert_eq!(g.outcome(), Outcome::Lost(0));

        assert!(legal_moves(&g).is_empty());
        assert!(!g.is_legal(VideoPokerMove::Deal));
        assert!(!g.is_legal(VideoPokerMove::Bet(2)));
        assert!(!g.is_legal(VideoPokerMove::Draw));
        assert!(!g.is_legal(VideoPokerMove::ToggleHold(0)));
        let done = g.clone();
        g.apply(VideoPokerMove::Deal);
        assert_eq!(g, done, "no moves apply once broke");
    }

    #[test]
    fn illegal_moves_are_noops_in_every_phase() {
        let mut g = VideoPoker::new(11);
        let before = g.clone();
        for mv in [
            VideoPokerMove::Draw,
            VideoPokerMove::ToggleHold(0),
            VideoPokerMove::ToggleHold(5),
            VideoPokerMove::Bet(0),
            VideoPokerMove::Bet(6),
            VideoPokerMove::Bet(DEFAULT_BET),
        ] {
            assert!(!g.is_legal(mv), "{mv:?} in betting");
            g.apply(mv);
            assert_eq!(g, before, "{mv:?} must change nothing");
        }

        g.apply(VideoPokerMove::Deal);
        let before = g.clone();
        for mv in [
            VideoPokerMove::Deal,
            VideoPokerMove::Bet(2),
            VideoPokerMove::ToggleHold(5),
            VideoPokerMove::ToggleHold(255),
        ] {
            assert!(!g.is_legal(mv), "{mv:?} while holding");
            g.apply(mv);
            assert_eq!(g, before, "{mv:?} must change nothing");
        }
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = VideoPoker::new(1);
        assert_eq!(toggle_hold_move(4), 4);
        assert_eq!(bet_move(5), 105);
        assert_eq!(VideoPokerMove::ToggleHold(3).code(), 3);
        assert_eq!(VideoPokerMove::Draw.code(), MOVE_DRAW);
        assert_eq!(VideoPokerMove::Deal.code(), MOVE_DEAL);
        assert_eq!(VideoPokerMove::Bet(2).code(), 102);
        for mv in [
            VideoPokerMove::ToggleHold(0),
            VideoPokerMove::ToggleHold(4),
            VideoPokerMove::Draw,
            VideoPokerMove::Deal,
            VideoPokerMove::Bet(1),
            VideoPokerMove::Bet(5),
        ] {
            assert_eq!(g.encode_move(mv), mv.code());
            assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv));
        }
        // Gaps between the code blocks (and beyond) do not decode — never clamp.
        for code in [5u32, 9, 11, 19, 21, 99, 100, 106, 1000, u32::MAX] {
            assert_eq!(g.decode_move(code), None, "code {code}");
        }
    }

    #[test]
    fn replay_determinism_same_seed_same_moves() {
        // Scripted session: bet 2 once, then per hand hold cards 0 and 2,
        // draw. 25 hands at bet 2 cannot bust a 100 stack on losses alone.
        fn play_out(seed: u64) -> (VideoPoker, Vec<VideoPokerMove>) {
            let mut g = VideoPoker::new(seed);
            let mut moves = Vec::new();
            let mut hands = 0u32;
            for _ in 0..10_000 {
                if g.outcome().is_over() || hands >= 25 {
                    break;
                }
                let mv = match g.phase() {
                    PHASE_HOLDING => {
                        if g.held_mask() & 0b00101 != 0b00101 {
                            let i = [0u8, 2].into_iter().find(|&i| !g.is_held(i)).unwrap();
                            VideoPokerMove::ToggleHold(i)
                        } else {
                            hands += 1;
                            VideoPokerMove::Draw
                        }
                    }
                    _ if g.bet() != 2 => VideoPokerMove::Bet(2),
                    _ => VideoPokerMove::Deal,
                };
                assert!(g.is_legal(mv), "scripted move {mv:?} illegal in {g:?}");
                moves.push(mv);
                g.apply(mv);
            }
            (g, moves)
        }

        let (first, moves) = play_out(0xC0FFEE);
        assert_eq!(first.phase(), PHASE_DREW, "scripted session resolves its hands");
        assert!(moves.contains(&VideoPokerMove::Bet(2)));
        assert!(moves.contains(&VideoPokerMove::Deal));
        assert!(moves.contains(&VideoPokerMove::Draw));

        let mut replay = VideoPoker::new(0xC0FFEE);
        for &mv in &moves {
            assert!(replay.is_legal(mv), "replay move {mv:?} illegal in {replay:?}");
            replay.apply(mv);
        }
        assert_eq!(first, replay);

        // Same seed, same first deal — and the stream is not degenerate.
        let mut a = VideoPoker::new(99);
        let mut b = VideoPoker::new(99);
        a.apply(VideoPokerMove::Deal);
        b.apply(VideoPokerMove::Deal);
        assert_eq!(a, b);
        let mut c = VideoPoker::new(100);
        c.apply(VideoPokerMove::Deal);
        assert_ne!(a.deck, c.deck, "a different seed shuffles a different deck");
    }

    #[test]
    fn fresh_state_reseeds_and_mixes_restarts() {
        let mut g = VideoPoker::new(9);
        g.apply(VideoPokerMove::Bet(4));
        g.apply(VideoPokerMove::Deal);
        assert_eq!(g.fresh_state(42, 0), VideoPoker::new(42), "games_started 0 is a plain reseed");
        let fresh1 = g.fresh_state(42, 1);
        assert_eq!(fresh1.credits(), START_CREDITS);
        assert_eq!(fresh1.phase(), PHASE_BETTING);
        assert!(fresh1.hand().is_empty());
        assert_ne!(fresh1.rng_state(), VideoPoker::new(42).rng_state());
        assert_ne!(
            g.fresh_state(42, 1).rng_state(),
            g.fresh_state(42, 2).rng_state(),
            "each restart shuffles from a different stream"
        );
        assert_eq!(g.fresh_state(42, 1), fresh1, "restarts are deterministic");
    }
}
