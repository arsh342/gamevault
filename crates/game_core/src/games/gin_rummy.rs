//! Gin Rummy (simplified two-player): draw and discard to build melds,
//! then knock — or go Gin — before your opponent does.
//!
//! # Rules
//! - Two seats; seat 0 draws first in the opening hand. Each seat is dealt
//!   ten cards; one card is flipped to start the discard pile and the rest
//!   is the stock. Hands are kept sorted by (rank, suit) at all times.
//! - A turn is a **draw** then a **discard**. In the draw phase pick up
//!   either the top card of the discard pile ([`GinMove::DrawDiscard`]) or
//!   the top stock card ([`GinMove::DrawStock`]); you then hold eleven
//!   cards and must discard one ([`GinMove::Discard`]), which passes the
//!   turn. If the stock runs out it is rebuilt by shuffling the discard
//!   pile (minus its top card) with the in-state SplitMix64 RNG
//!   (CrazyEights precedent), so a seed plus the move log still rebuilds
//!   the position byte-for-byte.
//! - **Melds** are sets (3–4 cards of one rank) and runs (3+ consecutive
//!   ranks of one suit; Ace is low only, so A-2-3 counts and Q-K-A does
//!   not). **Deadwood** is the point total of the cards in no meld,
//!   minimised over every possible grouping: Ace = 1, 2–10 = face value,
//!   Jack/Queen/King = 10. With at most eleven cards the minimum is found
//!   by exhaustive search over meld subsets (see [`min_deadwood`]).
//! - In the discard phase you may **knock** instead of discarding plain:
//!   [`GinMove::Knock`] is legal only when some discard leaves a hand
//!   whose minimum deadwood is at most [`KNOCK_MAX`] (10). Knocking
//!   auto-discards the best card (the discard minimising deadwood, ties
//!   broken toward the highest-value card) and ends the hand:
//!   - **Gin** (knocker deadwood 0): the knocker scores the defender's
//!     deadwood + [`GIN_BONUS`] (25).
//!   - **Undercut** (defender deadwood ≤ knocker deadwood): the defender
//!     scores the difference + [`UNDERCUT_BONUS`] (25).
//!   - Otherwise the knocker scores defender − knocker deadwood.
//!   Laying off cards against the knocker's melds is not modelled
//!   (simplified scoring). Points bank into the match score; the first
//!   seat to [`MATCH_TARGET`] (100) wins the match.
//! - When a hand ends the game sits in the hand-over phase with both
//!   deadwoods revealed; [`GinMove::NextHand`] (played by the hand's
//!   knocker seat) deals the next hand from a fresh shuffle driven by the
//!   same carried RNG and swaps who draws first.
//!
//! # Moves and replay
//! [`GinMove::DrawStock`] encodes as code 0, [`GinMove::DrawDiscard`] as
//! 1, [`GinMove::Knock`] as 2 and [`GinMove::NextHand`] as 3;
//! [`GinMove::Discard`]`(card)` encodes as `100 + card` (card bytes are
//! 4–55, so discard codes are 104–155). Play consumes no RNG except the
//! stock rebuild and the next-hand deal, both driven by the carried
//! SplitMix64 state (Blackjack/Pig stepping).
//!
//! # Hidden information
//! The core state holds both hands; what a UI masks is a presentation
//! choice (wave-3 spec §C8: the `BoardView` carries both hands, the UI
//! masks the non-human seat in VsAi and shows both hands face-up in
//! local pass-and-play). Deadwood values stay hidden
//! ([`GinRummy::deadwood`] returns −1) until the hand ends.

use crate::games::blackjack::{card_rank, card_suit, encode_card};
use crate::rng::{GameRng, derive_seed};
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};
use rand::RngExt;
use std::cell::RefCell;
use std::cmp::Reverse;
use std::collections::HashMap;

/// Fixed seed for `Default`: games constructed without an explicit seed
/// (tests, defaults) still get a deterministic, non-degenerate shuffle.
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

/// Cards in the single deck.
pub const DECK_SIZE: usize = 52;
/// Cards dealt to each seat.
pub const HAND_SIZE: usize = 10;
/// Maximum deadwood a knock may leave.
pub const KNOCK_MAX: u8 = 10;
/// Bonus points for going Gin (deadwood 0 on a knock).
pub const GIN_BONUS: u16 = 25;
/// Bonus points for undercutting a knock.
pub const UNDERCUT_BONUS: u16 = 25;
/// Match points needed to win the match.
pub const MATCH_TARGET: u16 = 100;

/// Phase: the seat to move must draw (stock or discard top).
pub const PHASE_DRAW: u8 = 0;
/// Phase: the seat to move holds eleven cards and must discard (or knock).
pub const PHASE_DISCARD: u8 = 1;
/// Phase: the hand is over, deadwoods are revealed, next hand is dealt
/// with [`GinMove::NextHand`].
pub const PHASE_HAND_OVER: u8 = 2;

/// Move code: draw the top stock card (reshuffling discards in first when
/// the stock is empty and the discard pile can be recycled).
pub const MOVE_DRAW_STOCK: u32 = 0;
/// Move code: draw the discard pile's top card.
pub const MOVE_DRAW_DISCARD: u32 = 1;
/// Move code: knock (auto-discards the best card, then scores the hand).
/// Legal only when the best post-discard deadwood is at most
/// [`KNOCK_MAX`].
pub const MOVE_KNOCK: u32 = 2;
/// Move code: deal the next hand (only in the hand-over phase).
pub const MOVE_NEXT_HAND: u32 = 3;
/// Discard codes are `DISCARD_CODE_BASE + card` (cards 4–55 → 104–155).
pub const DISCARD_CODE_BASE: u32 = 100;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub enum GinMove {
    /// Draw the top stock card (code 0). If the stock is empty the
    /// discard pile (minus its top) is shuffled back into the stock
    /// first; legal only when a card can actually be drawn that way.
    DrawStock,
    /// Draw the discard pile's top card (code 1).
    DrawDiscard,
    /// Discard `card` (a card byte held by the mover) and pass the turn
    /// (code `100 + card`).
    Discard(u8),
    /// Knock: discard the deadwood-minimising card and score the hand
    /// (code 2). Legal only in the discard phase when that best discard
    /// leaves deadwood ≤ [`KNOCK_MAX`].
    Knock,
    /// Deal the next hand (code 3). Legal only in the hand-over phase
    /// while the match is undecided.
    NextHand,
}

/// One SplitMix64 step (the generator `crate::games::pig` carries): bump by
/// the golden-gamma constant, then the two xor-shift/multiply rounds.
fn splitmix_next(state: &mut u64) -> u64 {
    *state = state.wrapping_add(0x9E37_79B9_7F4A_7C15);
    let mut z = *state;
    z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    z ^ (z >> 31)
}

/// Fisher–Yates shuffle of `cards` driven by `state`, which the shuffle
/// advances (Blackjack/CrazyEights pattern, over a slice).
fn fisher_yates(state: &mut u64, cards: &mut [u8]) {
    for i in (1..cards.len()).rev() {
        let j = (splitmix_next(state) % (i as u64 + 1)) as usize;
        cards.swap(i, j);
    }
}

/// A fresh 52-card deck shuffled by Fisher–Yates over `state`, which the
/// shuffle advances (and leaves advanced, like Pig's dice state).
fn shuffled_deck(state: &mut u64) -> Vec<u8> {
    let mut deck = Vec::with_capacity(DECK_SIZE);
    for rank in 1..=13u8 {
        for suit in 0..4u8 {
            deck.push(encode_card(rank, suit));
        }
    }
    fisher_yates(state, &mut deck);
    deck
}

/// Hands are kept sorted by (rank, suit) so melds read in order and
/// positions compare stably (GoFish precedent). Card bytes already order
/// that way numerically; sort on the decoded pair so the invariant reads
/// at the call site.
fn sort_hand(hand: &mut Vec<u8>) {
    hand.sort_by_key(|&card| (card_rank(card), card_suit(card)));
}

/// Deadwood points of one card: Ace = 1, 2–10 = face value, face cards = 10.
pub fn card_value(card: u8) -> u8 {
    match card_rank(card) {
        1 => 1,
        11..=13 => 10,
        rank => rank,
    }
}

/// Whether the subset of `cards` selected by `mask` is a meld: a set
/// (3+ cards of one rank) or a run (3+ consecutive ranks of one suit,
/// Ace low only).
fn mask_is_meld(cards: &[u8], mask: u16) -> bool {
    let mut picked = 0u32;
    let mut first_rank = 0u8;
    let mut first_suit = 0u8;
    let mut same_rank = true;
    let mut same_suit = true;
    let mut rank_bits = 0u64;
    for (i, &card) in cards.iter().enumerate() {
        if (mask >> i) & 1 == 0 {
            continue;
        }
        let rank = card_rank(card);
        let suit = card_suit(card);
        if picked == 0 {
            first_rank = rank;
            first_suit = suit;
        } else if rank != first_rank {
            same_rank = false;
        }
        if suit != first_suit {
            same_suit = false;
        }
        rank_bits |= 1u64 << rank;
        picked += 1;
    }
    if picked < 3 {
        return false;
    }
    if same_rank {
        return true;
    }
    if !same_suit || rank_bits.count_ones() != picked {
        return false;
    }
    let lowest = rank_bits.trailing_zeros();
    let highest = 63 - rank_bits.leading_zeros();
    highest - lowest + 1 == picked
}

/// Minimum deadwood of `mask`'s cards via memoised search: the lowest
/// set bit either stays deadwood or is covered by a meld subset. Melds
/// are grouped by their lowest bit so only melds that can cover `first`
/// (and stay inside `mask`) are visited.
fn deadwood_solve(mask: u16, cards: &[u8], melds_by_first: &[Vec<u16>], memo: &mut [i16]) -> u8 {
    if mask == 0 {
        return 0;
    }
    let known = memo[mask as usize];
    if known >= 0 {
        return known as u8;
    }
    let first = mask.trailing_zeros() as usize;
    let bit = 1u16 << first;
    let mut best =
        card_value(cards[first]) + deadwood_solve(mask & !bit, cards, melds_by_first, memo);
    if let Some(melds) = melds_by_first.get(first) {
        for &meld in melds {
            if meld & !mask == 0 {
                best = best.min(deadwood_solve(mask & !meld, cards, melds_by_first, memo));
            }
        }
    }
    memo[mask as usize] = best as i16;
    best
}

/// Bounded per-thread memo of `min_deadwood` results keyed by the sorted
/// hand multiset (cards are 8-bit, at most 15 cards, prefixed by length).
const DEADWOOD_CACHE_CAP: usize = 32_768;

std::thread_local! {
    static DEADWOOD_CACHE: RefCell<HashMap<u128, u8>> = RefCell::new(HashMap::new());
}

fn deadwood_key(cards: &[u8]) -> u128 {
    let mut sorted = [0u8; 15];
    sorted[..cards.len()].copy_from_slice(cards);
    sorted[..cards.len()].sort_unstable();
    let mut key = cards.len() as u128;
    for &card in &sorted[..cards.len()] {
        key = (key << 8) | u128::from(card);
    }
    key
}

/// Minimum deadwood of `cards`: the smallest point total of cards left
/// unmelded (Ace = 1, 2–10 face, Jack/Queen/King = 10) over every way of
/// grouping subsets into sets and runs. Hands hold at most eleven cards
/// in play; exhaustive mask search is trivially cheap there, and results
/// are memoised across calls by sorted hand multiset. For sixteen or
/// more cards (never reached in play) every card counts as deadwood
/// instead of searching.
pub fn min_deadwood(cards: &[u8]) -> u8 {
    let n = cards.len();
    if n == 0 {
        return 0;
    }
    if n >= 16 {
        return cards.iter().map(|&c| card_value(c)).fold(0u8, u8::saturating_add);
    }
    let key = deadwood_key(cards);
    if let Some(deadwood) = DEADWOOD_CACHE.with(|cache| cache.borrow().get(&key).copied()) {
        return deadwood;
    }
    let mut melds_by_first: Vec<Vec<u16>> = vec![Vec::new(); n];
    for mask in 1..(1u16 << n) {
        if mask_is_meld(cards, mask) {
            let first = mask.trailing_zeros() as usize;
            melds_by_first[first].push(mask);
        }
    }
    let mut memo = vec![-1i16; 1usize << n];
    let deadwood = deadwood_solve((1u16 << n) - 1, cards, &melds_by_first, &mut memo);
    DEADWOOD_CACHE.with(|cache| {
        let mut cache = cache.borrow_mut();
        if cache.len() >= DEADWOOD_CACHE_CAP {
            cache.clear();
        }
        cache.insert(key, deadwood);
    });
    deadwood
}

/// The discard that minimises deadwood: returns `(card, deadwood left)`
/// for the best card to throw away from `hand` (eleven cards in play).
/// Ties break toward the highest-value card, then the highest card byte,
/// so the choice is deterministic. `None` for an empty hand.
pub fn best_discard(hand: &[u8]) -> Option<(u8, u8)> {
    let mut best: Option<(u8, u8)> = None;
    for (i, &card) in hand.iter().enumerate() {
        let mut rest: Vec<u8> = Vec::with_capacity(hand.len().saturating_sub(1));
        for (j, &other) in hand.iter().enumerate() {
            if i != j {
                rest.push(other);
            }
        }
        let deadwood = min_deadwood(&rest);
        let better = match best {
            None => true,
            Some((best_card, best_deadwood)) => {
                deadwood < best_deadwood
                    || (deadwood == best_deadwood
                        && (card_value(card), card) > (card_value(best_card), best_card))
            }
        };
        if better {
            best = Some((card, deadwood));
        }
    }
    best
}

/// Whether `hand` (eleven cards in the discard phase) can knock: some
/// discard leaves a hand whose minimum deadwood is at most
/// [`KNOCK_MAX`].
pub fn can_knock(hand: &[u8]) -> bool {
    matches!(best_discard(hand), Some((_, deadwood)) if deadwood <= KNOCK_MAX)
}

/// A two-player Gin Rummy match (first to [`MATCH_TARGET`]), one hand at
/// a time.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct GinRummy {
    /// Both hands, each sorted by (rank, suit).
    hands: [Vec<u8>; 2],
    /// Undrawn stock; drawn with `pop()` (the end is the top).
    stock: Vec<u8>,
    /// Discarded cards in play order; the last element is the top card.
    discard_pile: Vec<u8>,
    /// Current phase: [`PHASE_DRAW`], [`PHASE_DISCARD`] or
    /// [`PHASE_HAND_OVER`].
    phase: u8,
    /// SplitMix64 state after the opening shuffle; advanced only by the
    /// stock rebuild and the next-hand deal.
    rng_state: u64,
    /// Seat that draws first in the current hand; swaps every hand.
    first_player: Seat,
    /// Cumulative match points per seat.
    match_scores: [u16; 2],
    /// Points won in the last completed hand per seat (both 0 while a
    /// hand is being played).
    hand_scores: [u16; 2],
    /// Revealed deadwood per seat at hand end; −1 while hidden (during
    /// play) and revealed in the hand-over phase.
    revealed_deadwood: [i8; 2],
    /// Seat that knocked to end the last hand: −1 = none (no hand ended
    /// yet, or the hand was walled).
    last_knocker: i8,
    /// Last card each seat discarded (public history for the AI):
    /// −1 = none this hand.
    last_discard_by: [i8; 2],
    to_move: Seat,
}

impl Default for GinRummy {
    fn default() -> Self {
        Self::new(DEFAULT_SEED)
    }
}

impl GinRummy {
    /// New match from `seed`: shuffle a fresh deck, deal ten cards to
    /// each seat alternately off the shoe (end of the deck vec), flip one
    /// card to start the discard pile, and put seat 0 on draw.
    pub fn new(seed: u64) -> Self {
        let mut game = Self {
            hands: [Vec::new(), Vec::new()],
            stock: Vec::new(),
            discard_pile: Vec::new(),
            phase: PHASE_DRAW,
            rng_state: seed,
            first_player: 0,
            match_scores: [0, 0],
            hand_scores: [0, 0],
            revealed_deadwood: [-1, -1],
            last_knocker: -1,
            last_discard_by: [-1, -1],
            to_move: 0,
        };
        game.deal_hand();
        game
    }

    /// Deals a fresh hand from a newly shuffled deck: ten cards per seat,
    /// one flipped to the discard pile, per-hand fields reset, and the
    /// seat to move set to `first_player`. Match scores survive.
    fn deal_hand(&mut self) {
        let mut deck = shuffled_deck(&mut self.rng_state);
        self.hands = [Vec::new(), Vec::new()];
        for _ in 0..HAND_SIZE {
            if let Some(card) = deck.pop() {
                self.hands[0].push(card);
            }
            if let Some(card) = deck.pop() {
                self.hands[1].push(card);
            }
        }
        sort_hand(&mut self.hands[0]);
        sort_hand(&mut self.hands[1]);
        self.discard_pile = deck.pop().into_iter().collect();
        self.stock = deck;
        self.phase = PHASE_DRAW;
        self.hand_scores = [0, 0];
        self.revealed_deadwood = [-1, -1];
        self.last_knocker = -1;
        self.last_discard_by = [-1, -1];
        self.to_move = self.first_player;
    }

    /// Cards held by `seat`, sorted by (rank, suit). Empty for a bad seat.
    pub fn hand(&self, seat: Seat) -> &[u8] {
        match seat {
            0 => &self.hands[0],
            1 => &self.hands[1],
            _ => &[],
        }
    }

    /// Hand sizes by seat: `[seat0, seat1]`.
    pub fn hand_counts(&self) -> [u8; 2] {
        [
            self.hands[0].len().min(u8::MAX as usize) as u8,
            self.hands[1].len().min(u8::MAX as usize) as u8,
        ]
    }

    /// Cards left in the stock.
    pub fn stock_count(&self) -> u8 {
        self.stock.len().min(u8::MAX as usize) as u8
    }

    /// Cards in the discard pile.
    pub fn discard_count(&self) -> u8 {
        self.discard_pile.len().min(u8::MAX as usize) as u8
    }

    /// Top card of the discard pile, if any (the pile is empty only
    /// transiently after drawing its last card, until the discard).
    pub fn discard_top(&self) -> Option<u8> {
        self.discard_pile.last().copied()
    }

    /// Current phase: [`PHASE_DRAW`] (0), [`PHASE_DISCARD`] (1) or
    /// [`PHASE_HAND_OVER`] (2).
    pub fn phase(&self) -> u8 {
        self.phase
    }

    /// Deadwood of `seat`: −1 while the hand is live (hidden), the
    /// revealed minimum deadwood once the hand has ended. Empty-seat
    /// indexes also read −1.
    pub fn deadwood(&self, seat: Seat) -> i8 {
        match seat {
            0 | 1 => self.revealed_deadwood[seat as usize],
            _ => -1,
        }
    }

    /// Revealed deadwoods by seat: `[seat0, seat1]`, −1 while hidden.
    pub fn deadwood_pair(&self) -> [i8; 2] {
        self.revealed_deadwood
    }

    /// Points won in the last completed hand, by seat. Both 0 while a
    /// hand is being played and after a walled hand.
    pub fn hand_scores(&self) -> [u16; 2] {
        self.hand_scores
    }

    /// Cumulative match points by seat.
    pub fn match_scores(&self) -> [u16; 2] {
        self.match_scores
    }

    /// Seat that knocked to end the last hand, if it ended by a knock.
    pub fn last_knocker(&self) -> Option<Seat> {
        match self.last_knocker {
            0 => Some(0),
            1 => Some(1),
            _ => None,
        }
    }

    /// SplitMix64 state after the opening shuffle (advanced only by
    /// stock rebuilds and next-hand deals).
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }

    fn pass_turn(&mut self) {
        self.to_move = 1 - self.to_move;
    }

    /// Shuffles the discard pile minus its top card into a fresh stock.
    /// Returns `false` (changing nothing) when the discard pile has at
    /// most the top card (CrazyEights reshuffle precedent).
    fn reshuffle_discards_into_stock(&mut self) -> bool {
        if self.discard_pile.len() < 2 {
            return false;
        }
        let top = *self.discard_pile.last().expect("discard pile has a top card");
        let mut rest = self.discard_pile[..self.discard_pile.len() - 1].to_vec();
        fisher_yates(&mut self.rng_state, &mut rest);
        self.stock = rest;
        self.discard_pile = vec![top];
        true
    }

    /// Draws the top stock card, rebuilding the stock from the discard
    /// pile first when it has run out.
    fn draw_from_stock(&mut self) -> Option<u8> {
        if self.stock.is_empty() {
            self.reshuffle_discards_into_stock();
        }
        self.stock.pop()
    }

    /// Whether a stock draw can succeed right now (stock non-empty, or a
    /// discard reshuffle would refill it).
    fn can_draw_stock(&self) -> bool {
        !self.stock.is_empty() || self.discard_pile.len() >= 2
    }

    /// Removes `card` from `seat`'s hand and puts it on the discard pile,
    /// recording it as that seat's last discard. Caller guarantees the
    /// card is held.
    fn discard_card(&mut self, seat: usize, card: u8) {
        if let Some(pos) = self.hands[seat].iter().position(|&c| c == card) {
            self.hands[seat].remove(pos);
        }
        self.discard_pile.push(card);
        self.last_discard_by[seat] = card as i8;
    }

    /// Ends the hand after a knock by `knocker` (whose best discard has
    /// already been thrown): reveals both deadwoods, banks the points
    /// (Gin bonus at deadwood 0, undercut bonus when the defender's
    /// deadwood is not higher), and parks the game in the hand-over
    /// phase with the knocker still to move (they play
    /// [`GinMove::NextHand`]).
    fn finish_knock_hand(&mut self, knocker: Seat) {
        let defender = 1 - knocker;
        let knocker_dw = min_deadwood(&self.hands[knocker as usize]) as i16;
        let defender_dw = min_deadwood(&self.hands[defender as usize]) as i16;
        self.revealed_deadwood[knocker as usize] = knocker_dw as i8;
        self.revealed_deadwood[defender as usize] = defender_dw as i8;
        let (winner, points) = if knocker_dw == 0 {
            (knocker, defender_dw as u16 + GIN_BONUS)
        } else if defender_dw > knocker_dw {
            (knocker, (defender_dw - knocker_dw) as u16)
        } else {
            (defender, (knocker_dw - defender_dw) as u16 + UNDERCUT_BONUS)
        };
        self.hand_scores = [0, 0];
        self.hand_scores[winner as usize] = points;
        self.match_scores[winner as usize] =
            self.match_scores[winner as usize].saturating_add(points);
        self.last_knocker = knocker as i8;
        self.phase = PHASE_HAND_OVER;
    }

    /// Ends the hand as a wall (no card could be drawn even after a
    /// reshuffle attempt): deadwoods are revealed, nobody scores.
    /// Defensive only — unreachable through legal moves, since the
    /// discard top is always drawable in the draw phase.
    fn finish_wall_hand(&mut self) {
        for seat in 0..2usize {
            self.revealed_deadwood[seat] = min_deadwood(&self.hands[seat]) as i8;
        }
        self.hand_scores = [0, 0];
        self.last_knocker = -1;
        self.phase = PHASE_HAND_OVER;
    }
}

impl Rules for GinRummy {
    type Move = GinMove;

    fn seats(&self) -> u8 {
        2
    }

    fn to_move(&self) -> Seat {
        self.to_move
    }

    fn legal_moves(&self, out: &mut Vec<GinMove>) {
        if self.outcome().is_over() {
            return;
        }
        let seat = self.to_move as usize;
        match self.phase {
            PHASE_DRAW => {
                if self.can_draw_stock() {
                    out.push(GinMove::DrawStock);
                }
                if self.discard_top().is_some() {
                    out.push(GinMove::DrawDiscard);
                }
            }
            PHASE_DISCARD => {
                for &card in &self.hands[seat] {
                    out.push(GinMove::Discard(card));
                }
                if can_knock(&self.hands[seat]) {
                    out.push(GinMove::Knock);
                }
            }
            PHASE_HAND_OVER => out.push(GinMove::NextHand),
            _ => {}
        }
    }

    fn apply(&mut self, mv: GinMove) {
        if self.outcome().is_over() || !self.is_legal(mv) {
            return;
        }
        debug_assert!(self.is_legal(mv), "illegal gin rummy move {mv:?} in {self:?}");
        let seat = self.to_move as usize;
        match mv {
            GinMove::DrawStock => match self.draw_from_stock() {
                Some(card) => {
                    self.hands[seat].push(card);
                    sort_hand(&mut self.hands[seat]);
                    self.phase = PHASE_DISCARD;
                }
                None => self.finish_wall_hand(),
            },
            GinMove::DrawDiscard => {
                if let Some(card) = self.discard_pile.pop() {
                    self.hands[seat].push(card);
                    sort_hand(&mut self.hands[seat]);
                    self.phase = PHASE_DISCARD;
                }
            }
            GinMove::Discard(card) => {
                self.discard_card(seat, card);
                self.phase = PHASE_DRAW;
                self.pass_turn();
            }
            GinMove::Knock => {
                if let Some((card, _)) = best_discard(&self.hands[seat]) {
                    self.discard_card(seat, card);
                }
                self.finish_knock_hand(self.to_move);
            }
            GinMove::NextHand => {
                self.first_player = 1 - self.first_player;
                self.deal_hand();
            }
        }
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // A restart is a fresh match (scores reset). `games_started == 0`
        // is a plain reseed from `seed`. Restarts mix the restart count
        // in (GoFish pattern) so a restart never re-deals the same match.
        if games_started == 0 {
            Self::new(seed)
        } else {
            Self::new(derive_seed(seed, games_started))
        }
    }

    fn outcome(&self) -> Outcome {
        if self.match_scores[0] >= MATCH_TARGET {
            Outcome::Won(0)
        } else if self.match_scores[1] >= MATCH_TARGET {
            Outcome::Won(1)
        } else {
            Outcome::Ongoing
        }
    }

    fn is_legal(&self, mv: GinMove) -> bool {
        if self.outcome().is_over() {
            return false;
        }
        let seat = self.to_move as usize;
        match mv {
            GinMove::DrawStock => self.phase == PHASE_DRAW && self.can_draw_stock(),
            GinMove::DrawDiscard => self.phase == PHASE_DRAW && self.discard_top().is_some(),
            GinMove::Discard(card) => {
                self.phase == PHASE_DISCARD && self.hands[seat].contains(&card)
            }
            GinMove::Knock => self.phase == PHASE_DISCARD && can_knock(&self.hands[seat]),
            GinMove::NextHand => self.phase == PHASE_HAND_OVER,
        }
    }

    fn encode_move(&self, mv: GinMove) -> u32 {
        match mv {
            GinMove::DrawStock => MOVE_DRAW_STOCK,
            GinMove::DrawDiscard => MOVE_DRAW_DISCARD,
            GinMove::Discard(card) => DISCARD_CODE_BASE + u32::from(card),
            GinMove::Knock => MOVE_KNOCK,
            GinMove::NextHand => MOVE_NEXT_HAND,
        }
    }

    fn decode_move(&self, code: u32) -> Option<GinMove> {
        match code {
            MOVE_DRAW_STOCK => Some(GinMove::DrawStock),
            MOVE_DRAW_DISCARD => Some(GinMove::DrawDiscard),
            MOVE_KNOCK => Some(GinMove::Knock),
            MOVE_NEXT_HAND => Some(GinMove::NextHand),
            // card byte 4..=55 (rank 1..=13) + 100 → 104..=155.
            104..=155 => Some(GinMove::Discard((code - DISCARD_CODE_BASE) as u8)),
            _ => None,
        }
    }
}

/// Public-history danger of discarding `card` from `seat`: the opponent's
/// last discard rank (they may be chasing it) and same-suit neighbours
/// already in the discard pile (public information). Hard AI only.
fn feed_risk(game: &GinRummy, seat: usize, card: u8) -> u8 {
    let opponent = 1 - seat;
    let mut risk: u8 = 0;
    let opp_last = game.last_discard_by[opponent];
    if opp_last >= 0 && card_rank(opp_last as u8) == card_rank(card) {
        risk += 2;
    }
    for &discarded in &game.discard_pile {
        if card_suit(discarded) == card_suit(card)
            && (card_rank(discarded) as i16 - card_rank(card) as i16).abs() == 1
        {
            risk += 1;
        }
    }
    risk
}

/// Whether `drawn` pairs with or extends a card already in `hand`
/// (Hard AI's tie-break for taking the discard top without a deadwood
/// drop).
fn forms_potential(hand: &[u8], drawn: u8) -> bool {
    hand.iter().any(|&held| {
        card_rank(held) == card_rank(drawn)
            || (card_suit(held) == card_suit(drawn)
                && (card_rank(held) as i16 - card_rank(drawn) as i16).abs() == 1)
    })
}

/// Picks the discard for the discard phase at Medium/Hard: minimise the
/// deadwood left behind (Hard then minimises [`feed_risk`]), then throw
/// the highest-value card; `rng` breaks remaining ties.
fn pick_discard(
    game: &GinRummy,
    seat: usize,
    difficulty: Difficulty,
    rng: &mut GameRng,
) -> GinMove {
    let hand = game.hands[seat].clone();
    let mut best_key: Option<(u8, u8, Reverse<u8>)> = None;
    let mut tied: Vec<u8> = Vec::new();
    for (i, &card) in hand.iter().enumerate() {
        let rest: Vec<u8> =
            hand.iter().enumerate().filter(|&(j, _)| j != i).map(|(_, &c)| c).collect();
        let deadwood = min_deadwood(&rest);
        let risk = if difficulty == Difficulty::Hard { feed_risk(game, seat, card) } else { 0 };
        let key = (deadwood, risk, Reverse(card_value(card)));
        match best_key {
            None => {
                best_key = Some(key);
                tied = vec![card];
            }
            Some(best) if key < best => {
                best_key = Some(key);
                tied = vec![card];
            }
            Some(best) if key == best => tied.push(card),
            Some(_) => {}
        }
    }
    let card = tied[rng.random_range(0..tied.len())];
    GinMove::Discard(card)
}

impl AiPlayer for GinRummy {
    /// Meld-keeping heuristic (candidate spec):
    ///
    /// - **Easy**: a random legal move (any draw, any discard, a knock
    ///   when one happens to be offered).
    /// - **Medium**: take the discard top when doing so reduces the
    ///   deadwood reachable after the discard (or enables a knock),
    ///   else draw from the stock; knock whenever legal; otherwise
    ///   discard the card that minimises the deadwood left behind.
    /// - **Hard**: Medium, plus it takes a discard top that merely
    ///   pairs/extends a held card even without an immediate deadwood
    ///   drop, and among equal-deadwood discards avoids feeding cards
    ///   the opponent may want (their last discard's rank, same-suit
    ///   neighbours already showing in the discard pile).
    ///
    /// In the hand-over phase every difficulty plays
    /// [`GinMove::NextHand`]; a finished match returns the dummy
    /// [`GinMove::DrawStock`] (Session never asks there).
    fn choose_move(&self, difficulty: Difficulty, rng: &mut GameRng) -> GinMove {
        if self.outcome().is_over() {
            return GinMove::DrawStock;
        }
        let seat = self.to_move as usize;
        let mut legal = Vec::new();
        self.legal_moves(&mut legal);
        if legal.is_empty() {
            return GinMove::DrawStock;
        }
        match self.phase {
            PHASE_HAND_OVER => GinMove::NextHand,
            PHASE_DISCARD => {
                if difficulty == Difficulty::Easy {
                    return legal[rng.random_range(0..legal.len())];
                }
                if can_knock(&self.hands[seat]) {
                    GinMove::Knock
                } else {
                    pick_discard(self, seat, difficulty, rng)
                }
            }
            PHASE_DRAW => {
                if difficulty == Difficulty::Easy {
                    return legal[rng.random_range(0..legal.len())];
                }
                let want_discard = match self.discard_top() {
                    Some(top) => {
                        let mut after_draw = self.hands[seat].clone();
                        after_draw.push(top);
                        let reachable = best_discard(&after_draw).map_or(0, |(_, dw)| dw);
                        let current = min_deadwood(&self.hands[seat]);
                        reachable <= KNOCK_MAX
                            || reachable < current
                            || (difficulty == Difficulty::Hard
                                && reachable == current
                                && forms_potential(&self.hands[seat], top))
                    }
                    None => false,
                };
                if want_discard && legal.contains(&GinMove::DrawDiscard) {
                    GinMove::DrawDiscard
                } else if legal.contains(&GinMove::DrawStock) {
                    GinMove::DrawStock
                } else {
                    legal[0]
                }
            }
            _ => legal[rng.random_range(0..legal.len())],
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::rng::seeded;

    fn card(rank: u8, suit: u8) -> u8 {
        encode_card(rank, suit)
    }

    /// A game staged white-box: hands, stock (drawn from its end), discard
    /// pile (last element is the top), phase and seat to move as given.
    /// Hands are sorted like real play keeps them.
    fn staged(
        hands: [&[u8]; 2],
        stock: &[u8],
        discard_pile: &[u8],
        phase: u8,
        to_move: Seat,
    ) -> GinRummy {
        let mut g = GinRummy::new(7);
        g.hands = [hands[0].to_vec(), hands[1].to_vec()];
        sort_hand(&mut g.hands[0]);
        sort_hand(&mut g.hands[1]);
        g.stock = stock.to_vec();
        g.discard_pile = discard_pile.to_vec();
        g.phase = phase;
        g.to_move = to_move;
        g.first_player = 0;
        g.match_scores = [0, 0];
        g.hand_scores = [0, 0];
        g.revealed_deadwood = [-1, -1];
        g.last_knocker = -1;
        g.last_discard_by = [-1, -1];
        g
    }

    fn legal(g: &GinRummy) -> Vec<GinMove> {
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        moves
    }

    /// Ten cards with no meld at all: distinct ranks, no three consecutive
    /// in one suit. Deadwood = 1+2+3+4+5+7+9+10+10+10 = 61.
    fn dead_hand() -> [u8; 10] {
        [
            card(1, 0),
            card(2, 2),
            card(3, 1),
            card(4, 3),
            card(5, 2),
            card(7, 3),
            card(9, 1),
            card(10, 3),
            card(12, 2),
            card(13, 1),
        ]
    }

    #[test]
    fn card_values_and_deal_structure() {
        assert_eq!(card_value(card(1, 0)), 1);
        assert_eq!(card_value(card(2, 0)), 2);
        assert_eq!(card_value(card(10, 0)), 10);
        assert_eq!(card_value(card(11, 0)), 10);
        assert_eq!(card_value(card(13, 0)), 10);

        let g = GinRummy::new(42);
        assert_eq!(g.seats(), 2);
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.phase(), PHASE_DRAW);
        assert_eq!(g.hand_counts(), [10, 10]);
        assert_eq!(g.stock_count(), 31);
        assert_eq!(g.discard_count(), 1);
        assert_eq!(g.deadwood_pair(), [-1, -1], "deadwood hidden during play");
        assert_eq!(g.match_scores(), [0, 0]);
        assert_eq!(g.hand_scores(), [0, 0]);
        assert_eq!(g.last_knocker(), None);
        for seat in 0..2 {
            let hand = g.hand(seat as Seat);
            assert!(
                hand.windows(2)
                    .all(|w| (card_rank(w[0]), card_suit(w[0]))
                        <= (card_rank(w[1]), card_suit(w[1]))),
                "hand sorted by (rank, suit), seat {seat}"
            );
        }
        // Every card appears exactly once across hands, stock and pile.
        let mut all: Vec<u8> = Vec::new();
        all.extend_from_slice(g.hand(0));
        all.extend_from_slice(g.hand(1));
        all.extend_from_slice(&g.stock);
        all.extend_from_slice(&g.discard_pile);
        all.sort_unstable();
        let mut deck: Vec<u8> =
            (1..=13u8).flat_map(|r| (0..4u8).map(move |s| encode_card(r, s))).collect();
        deck.sort_unstable();
        assert_eq!(all, deck);
        assert_eq!(g, GinRummy::new(42), "same seed, same deal");
        assert_ne!(g.stock, GinRummy::new(43).stock);
    }

    /// Pre-optimisation deadwood implementation kept as the equivalence oracle.
    fn reference_mask_is_meld(cards: &[u8], mask: u16) -> bool {
        let mut picked: Vec<u8> = Vec::new();
        for (i, &card) in cards.iter().enumerate() {
            if (mask >> i) & 1 == 1 {
                picked.push(card);
            }
        }
        if picked.len() < 3 {
            return false;
        }
        let first_rank = card_rank(picked[0]);
        if picked.iter().all(|&c| card_rank(c) == first_rank) {
            return true;
        }
        let first_suit = card_suit(picked[0]);
        if !picked.iter().all(|&c| card_suit(c) == first_suit) {
            return false;
        }
        let mut ranks: Vec<u8> = picked.iter().map(|&c| card_rank(c)).collect();
        ranks.sort_unstable();
        ranks.windows(2).all(|w| w[1] == w[0] + 1)
    }

    fn reference_deadwood_solve(mask: u16, cards: &[u8], melds: &[u16], memo: &mut [i16]) -> u8 {
        if mask == 0 {
            return 0;
        }
        let known = memo[mask as usize];
        if known >= 0 {
            return known as u8;
        }
        let first = mask.trailing_zeros() as usize;
        let bit = 1u16 << first;
        let mut best =
            card_value(cards[first]) + reference_deadwood_solve(mask & !bit, cards, melds, memo);
        for &meld in melds {
            if meld & bit != 0 && meld & !mask == 0 {
                best = best.min(reference_deadwood_solve(mask & !meld, cards, melds, memo));
            }
        }
        memo[mask as usize] = best as i16;
        best
    }

    fn reference_min_deadwood(cards: &[u8]) -> u8 {
        let n = cards.len();
        if n == 0 {
            return 0;
        }
        if n >= 16 {
            return cards.iter().map(|&c| card_value(c)).fold(0u8, u8::saturating_add);
        }
        let melds: Vec<u16> =
            (1..(1u16 << n)).filter(|&m| reference_mask_is_meld(cards, m)).collect();
        let mut memo = vec![-1i16; 1usize << n];
        reference_deadwood_solve((1u16 << n) - 1, cards, &melds, &mut memo)
    }

    #[test]
    fn optimized_min_deadwood_matches_reference_on_random_hands() {
        let deck: Vec<u8> =
            (1..=13u8).flat_map(|rank| (0..4u8).map(move |suit| card(rank, suit))).collect();
        let mut state = 0x9E37_79B9_7F4A_7C15u64;
        let mut next = || {
            state = state.wrapping_mul(6364136223846793005).wrapping_add(1442695040888963407);
            (state >> 33) as u64
        };
        // Realistic dealt hands of every size, in shuffled order.
        for trial in 0..120 {
            let mut shuffled = deck.clone();
            for i in (1..shuffled.len()).rev() {
                let j = (next() as usize) % (i + 1);
                shuffled.swap(i, j);
            }
            let n = trial % 12; // 0..=11
            let hand = &shuffled[..n];
            assert_eq!(
                min_deadwood(hand),
                reference_min_deadwood(hand),
                "trial {trial} hand {hand:?}"
            );
            if n > 1 {
                let mut rotated = hand.to_vec();
                rotated.rotate_left(1);
                assert_eq!(
                    min_deadwood(&rotated),
                    reference_min_deadwood(&rotated),
                    "rotated trial {trial}"
                );
            }
        }
        // Arbitrary multisets (including duplicate cards and odd bytes).
        for trial in 0..120 {
            let n = trial % 10;
            let hand: Vec<u8> = (0..n).map(|_| (next() % 60) as u8).collect();
            assert_eq!(
                min_deadwood(&hand),
                reference_min_deadwood(&hand),
                "arbitrary trial {trial} hand {hand:?}"
            );
        }
        assert_eq!(min_deadwood(&[]), reference_min_deadwood(&[]));
        let kings = vec![card(13, 0); 30];
        assert_eq!(min_deadwood(&kings), reference_min_deadwood(&kings));
    }

    #[test]
    fn min_deadwood_melds_and_overlap_choice() {
        assert_eq!(min_deadwood(&[]), 0);
        assert_eq!(min_deadwood(&[card(13, 0)]), 10);
        // A set and a run both meld fully.
        assert_eq!(min_deadwood(&[card(7, 0), card(7, 1), card(7, 2)]), 0);
        assert_eq!(min_deadwood(&[card(3, 1), card(4, 1), card(5, 1)]), 0);
        assert_eq!(min_deadwood(&[card(1, 1), card(2, 1), card(3, 1)]), 0, "ace-low run");
        // Q-K-A suited is NOT a run (ace is low only): 10+10+1 stays dead.
        assert_eq!(min_deadwood(&[card(12, 1), card(13, 1), card(1, 1)]), 21);
        // Four of a kind melds as one set, leaving only the 9.
        assert_eq!(min_deadwood(&[card(7, 0), card(7, 1), card(7, 2), card(7, 3), card(9, 0)]), 9);
        // Overlap: the spade run (3♠4♠5♠) leaves 5♥+5♦ = 10 dead, but the
        // set of 5s (5♠5♥5♦) leaves 3♠+4♠ = 7 — the minimum picks the set.
        assert_eq!(min_deadwood(&[card(3, 0), card(4, 0), card(5, 0), card(5, 1), card(5, 2)]), 7);
        // Two melds plus a lone deadwood card.
        assert_eq!(
            min_deadwood(&[
                card(5, 0),
                card(5, 1),
                card(5, 2),
                card(9, 3),
                card(10, 3),
                card(11, 3),
                card(13, 0),
            ]),
            10
        );
        // The staged no-meld hand is worth its full face total.
        assert_eq!(min_deadwood(&dead_hand()), 61);
    }

    #[test]
    fn min_deadwood_saturates_for_oversized_hands() {
        // Thirty kings as deadwood would total 300; the `u8` result must
        // saturate instead of overflowing (the >= 16-card fallback).
        let kings = vec![card(13, 0); 30];
        assert_eq!(min_deadwood(&kings), u8::MAX);
    }

    #[test]
    fn best_discard_and_can_knock() {
        // Eleven cards: the gin hand plus a king to throw.
        let hand = [
            card(5, 0),
            card(5, 1),
            card(5, 2),
            card(9, 3),
            card(10, 3),
            card(11, 3),
            card(2, 1),
            card(3, 1),
            card(4, 1),
            card(13, 0),
            card(8, 2),
        ];
        // Throwing the king leaves deadwood 8 (the lone 8♦); throwing the
        // 8♦ leaves 10 (the king). So the king is the best discard.
        assert_eq!(best_discard(&hand), Some((card(13, 0), 8)));
        assert!(can_knock(&hand));

        // The no-meld hand plus a king can never get near 10.
        let mut heavy = dead_hand().to_vec();
        heavy.push(card(13, 0));
        assert!(!can_knock(&heavy));
        assert_eq!(best_discard(&[]), None);
    }

    #[test]
    fn draw_stock_and_draw_discard_flow() {
        // Stock is drawn from its end: 6♣ is on top.
        let mut g = staged(
            [&dead_hand()[..5], &dead_hand()[5..]],
            &[card(2, 0), card(6, 3)],
            &[card(9, 0)],
            PHASE_DRAW,
            0,
        );
        assert!(g.is_legal(GinMove::DrawStock));
        assert!(g.is_legal(GinMove::DrawDiscard));
        assert!(!g.is_legal(GinMove::Discard(card(1, 0))), "no discards in draw phase");
        g.apply(GinMove::DrawStock);
        assert_eq!(g.hand(0).len(), 6, "staged five-card hand plus the drawn card");
        assert!(g.hand(0).contains(&card(6, 3)), "stock top joins the hand");
        assert_eq!(g.phase(), PHASE_DISCARD);
        assert_eq!(g.stock_count(), 1);
        assert!(!g.is_legal(GinMove::DrawStock), "one draw per turn");
        assert!(!g.is_legal(GinMove::DrawDiscard));

        // Discarding passes the turn back to the draw phase.
        let thrown = card(6, 3);
        g.apply(GinMove::Discard(thrown));
        assert_eq!(g.hand(0).len(), 5);
        assert_eq!(g.discard_top(), Some(thrown));
        assert_eq!(g.to_move(), 1);
        assert_eq!(g.phase(), PHASE_DRAW);

        // Seat 1 takes the discard top instead of the stock.
        g.apply(GinMove::DrawDiscard);
        assert_eq!(g.hand(1).len(), 6, "staged five-card hand plus the taken discard");
        assert!(g.hand(1).contains(&thrown));
        assert_eq!(g.phase(), PHASE_DISCARD);
        assert_eq!(g.discard_count(), 1, "only the starter remains beneath");
    }

    #[test]
    fn stock_rebuild_shuffles_discards_keeping_top() {
        // Empty stock, three discards: a stock draw is legal via the
        // reshuffle, the top card survives it, and the carried RNG moves.
        let top = card(9, 1);
        let mut g = staged(
            [&dead_hand()[..5], &dead_hand()[5..]],
            &[],
            &[card(6, 0), card(7, 2), top],
            PHASE_DRAW,
            0,
        );
        let rng_before = g.rng_state();
        assert!(g.is_legal(GinMove::DrawStock));
        let total_before = g.hand(0).len()
            + g.hand(1).len()
            + g.stock_count() as usize
            + g.discard_count() as usize;
        g.apply(GinMove::DrawStock);
        assert_eq!(g.discard_pile, vec![top], "top card survives the rebuild");
        assert_eq!(g.hand(0).len(), 6, "one rebuilt card drawn");
        assert_eq!(g.stock_count(), 1, "two recycled cards, one drawn");
        assert_ne!(g.rng_state(), rng_before, "the rebuild consumed the carried RNG");
        let total_after = g.hand(0).len()
            + g.hand(1).len()
            + g.stock_count() as usize
            + g.discard_count() as usize;
        assert_eq!(total_before, total_after, "cards are conserved");

        // Same rebuild from the same carried state is deterministic.
        let mut again = staged(
            [&dead_hand()[..5], &dead_hand()[5..]],
            &[],
            &[card(6, 0), card(7, 2), top],
            PHASE_DRAW,
            0,
        );
        again.rng_state = rng_before;
        again.apply(GinMove::DrawStock);
        assert_eq!(g, again);
    }

    #[test]
    fn gin_knock_scores_defender_deadwood_plus_bonus() {
        // Seat 0 holds eleven cards that discard the king♠ into Gin:
        // set of 5s, four-card run 8-9-10-J♣, run 2-3-4♥ — ten melded
        // cards plus the king to throw.
        let gin11 = [
            card(5, 0),
            card(5, 1),
            card(5, 2),
            card(9, 3),
            card(10, 3),
            card(11, 3),
            card(2, 1),
            card(3, 1),
            card(4, 1),
            card(8, 3),
            card(13, 0), // the discard: what remains is all melds (deadwood 0)
        ];
        assert_eq!(best_discard(&gin11), Some((card(13, 0), 0)));
        let mut g = staged([&gin11, &dead_hand()], &[card(2, 0)], &[card(3, 3)], PHASE_DISCARD, 0);
        assert!(g.is_legal(GinMove::Knock));
        g.apply(GinMove::Knock);
        assert_eq!(g.discard_top(), Some(card(13, 0)), "the best discard was thrown");
        assert_eq!(g.deadwood_pair(), [0, 61], "gin knocker 0, defender revealed");
        assert_eq!(g.hand_scores(), [86, 0], "61 + 25 gin bonus");
        assert_eq!(g.match_scores(), [86, 0]);
        assert_eq!(g.last_knocker(), Some(0));
        assert_eq!(g.phase(), PHASE_HAND_OVER);
        assert_eq!(g.outcome(), Outcome::Ongoing, "86 < 100, match continues");
        assert_eq!(legal(&g), vec![GinMove::NextHand]);
    }

    #[test]
    fn plain_knock_scores_the_difference() {
        // Knocker eleven: set of 5s, run 9-10-J♣, run 2-3-4♥, lone 8♦,
        // plus the king♠ to throw — best discard leaves deadwood 8.
        let hand11 = [
            card(5, 0),
            card(5, 1),
            card(5, 2),
            card(9, 3),
            card(10, 3),
            card(11, 3),
            card(2, 1),
            card(3, 1),
            card(4, 1),
            card(8, 2),
            card(13, 0),
        ];
        assert_eq!(best_discard(&hand11), Some((card(13, 0), 8)));
        let mut g = staged([&hand11, &dead_hand()], &[card(2, 0)], &[card(3, 3)], PHASE_DISCARD, 0);
        g.apply(GinMove::Knock);
        assert_eq!(g.deadwood_pair(), [8, 61]);
        assert_eq!(g.hand_scores(), [53, 0], "61 − 8, no bonus");
        assert_eq!(g.match_scores(), [53, 0]);
    }

    #[test]
    fn undercut_gives_defender_the_difference_plus_bonus() {
        // Same knocker eleven (deadwood 8 after the throw), but the
        // defender holds nine melded cards plus a lone 3♣: deadwood 3.
        let hand11 = [
            card(5, 0),
            card(5, 1),
            card(5, 2),
            card(9, 3),
            card(10, 3),
            card(11, 3),
            card(2, 1),
            card(3, 1),
            card(4, 1),
            card(8, 2),
            card(13, 0),
        ];
        let defender = [
            card(6, 0),
            card(6, 1),
            card(6, 3),
            card(9, 0),
            card(10, 0),
            card(11, 0),
            card(2, 2),
            card(3, 2),
            card(4, 2),
            card(3, 3),
        ];
        assert_eq!(min_deadwood(&defender), 3);
        let mut g = staged([&hand11, &defender], &[card(2, 0)], &[card(3, 3)], PHASE_DISCARD, 0);
        // NOTE: (3,3) is in the defender hand too — staged piles may
        // repeat a card; only the knock arithmetic is under test here.
        g.apply(GinMove::Knock);
        assert_eq!(g.deadwood_pair(), [8, 3]);
        assert_eq!(g.hand_scores(), [0, 30], "(8 − 3) + 25 undercut bonus");
        assert_eq!(g.match_scores(), [0, 30]);
        assert_eq!(g.last_knocker(), Some(0), "the undercut still counts as seat 0's knock");
    }

    #[test]
    fn knock_illegal_above_ten_and_illegal_apply_is_noop() {
        let mut heavy = dead_hand().to_vec();
        heavy.push(card(13, 0));
        let mut g =
            staged([&heavy, &dead_hand()[..10]], &[card(2, 0)], &[card(6, 1)], PHASE_DISCARD, 0);
        assert!(!g.is_legal(GinMove::Knock), "best discard still leaves 61");
        assert!(!legal(&g).contains(&GinMove::Knock));
        let before = g.clone();
        g.apply(GinMove::Knock);
        assert_eq!(g, before, "an illegal knock changes nothing");
        g.apply(GinMove::DrawStock);
        assert_eq!(g, before, "no drawing in the discard phase");
        g.apply(GinMove::Discard(card(1, 2)));
        assert_eq!(g, before, "cannot discard a card not held");
        g.apply(GinMove::NextHand);
        assert_eq!(g, before, "no next hand mid-hand");
    }

    #[test]
    fn next_hand_swaps_first_player_and_preserves_match_scores() {
        let hand11 = [
            card(5, 0),
            card(5, 1),
            card(5, 2),
            card(9, 3),
            card(10, 3),
            card(11, 3),
            card(2, 1),
            card(3, 1),
            card(4, 1),
            card(8, 2),
            card(13, 0),
        ];
        let mut g = staged([&hand11, &dead_hand()], &[card(2, 0)], &[card(3, 3)], PHASE_DISCARD, 0);
        g.match_scores = [40, 30];
        g.apply(GinMove::Knock);
        assert_eq!(g.match_scores(), [93, 30]);
        assert_eq!(g.phase(), PHASE_HAND_OVER);
        assert_eq!(g.deadwood(1), 61);

        g.apply(GinMove::NextHand);
        assert_eq!(g.phase(), PHASE_DRAW);
        assert_eq!(g.to_move(), 1, "first draw swaps seats each hand");
        assert_eq!(g.hand_counts(), [10, 10]);
        assert_eq!(g.stock_count(), 31);
        assert_eq!(g.discard_count(), 1);
        assert_eq!(g.deadwood_pair(), [-1, -1], "the new hand hides deadwood again");
        assert_eq!(g.hand_scores(), [0, 0]);
        assert_eq!(g.match_scores(), [93, 30], "match scores survive the deal");
        assert_eq!(g.last_knocker(), None);

        // And the next hand-over swaps straight back.
        g.phase = PHASE_HAND_OVER;
        g.to_move = 1;
        g.apply(GinMove::NextHand);
        assert_eq!(g.to_move(), 0);
    }

    #[test]
    fn match_win_at_100_ends_the_game() {
        let hand11 = [
            card(5, 0),
            card(5, 1),
            card(5, 2),
            card(9, 3),
            card(10, 3),
            card(11, 3),
            card(2, 1),
            card(3, 1),
            card(4, 1),
            card(8, 2),
            card(13, 0),
        ];
        let mut g = staged([&hand11, &dead_hand()], &[card(2, 0)], &[card(3, 3)], PHASE_DISCARD, 0);
        g.match_scores = [90, 0];
        g.apply(GinMove::Knock); // +53 → 143 ≥ 100
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert!(legal(&g).is_empty());
        assert!(!g.is_legal(GinMove::NextHand));
        let settled = g.clone();
        g.apply(GinMove::NextHand);
        assert_eq!(g, settled, "no moves apply after the match ends");
    }

    #[test]
    fn move_codes_round_trip() {
        let g = GinRummy::new(1);
        assert_eq!(g.encode_move(GinMove::DrawStock), 0);
        assert_eq!(g.encode_move(GinMove::DrawDiscard), 1);
        assert_eq!(g.encode_move(GinMove::Knock), 2);
        assert_eq!(g.encode_move(GinMove::NextHand), 3);
        for rank in 1..=13u8 {
            for suit in 0..4u8 {
                let mv = GinMove::Discard(card(rank, suit));
                let code = g.encode_move(mv);
                assert_eq!(code, 100 + u32::from(card(rank, suit)));
                assert_eq!(g.decode_move(code), Some(mv));
            }
        }
        assert_eq!(g.encode_move(GinMove::Discard(card(1, 0))), 104);
        assert_eq!(g.encode_move(GinMove::Discard(card(13, 3))), 155);
        assert_eq!(g.decode_move(0), Some(GinMove::DrawStock));
        assert_eq!(g.decode_move(1), Some(GinMove::DrawDiscard));
        assert_eq!(g.decode_move(2), Some(GinMove::Knock));
        assert_eq!(g.decode_move(3), Some(GinMove::NextHand));
        for code in [4u32, 50, 99, 100, 101, 102, 103, 156, 1000, u32::MAX] {
            assert_eq!(g.decode_move(code), None, "code {code}");
        }
    }

    #[test]
    fn ai_always_legal_and_hard_knocks_when_able() {
        // Staged knock position: Medium/Hard take the knock, every
        // difficulty only ever returns legal moves.
        let hand11 = [
            card(5, 0),
            card(5, 1),
            card(5, 2),
            card(9, 3),
            card(10, 3),
            card(11, 3),
            card(2, 1),
            card(3, 1),
            card(4, 1),
            card(8, 2),
            card(13, 0),
        ];
        let g = staged([&hand11, &dead_hand()], &[card(2, 0)], &[card(3, 3)], PHASE_DISCARD, 0);
        for seed in 0..10u64 {
            for difficulty in [Difficulty::Medium, Difficulty::Hard] {
                assert_eq!(
                    g.choose_move(difficulty, &mut seeded(seed)),
                    GinMove::Knock,
                    "seed {seed} {difficulty:?} must knock at deadwood 8"
                );
            }
            let easy = g.choose_move(Difficulty::Easy, &mut seeded(seed));
            assert!(g.is_legal(easy), "easy seed {seed} chose {easy:?}");
        }

        // Finished match: the dummy move, never a panic.
        let mut done =
            staged([&hand11, &dead_hand()], &[card(2, 0)], &[card(3, 3)], PHASE_DISCARD, 0);
        done.match_scores = [100, 0];
        assert!(done.outcome().is_over());
        assert_eq!(done.choose_move(Difficulty::Hard, &mut seeded(1)), GinMove::DrawStock);
    }

    #[test]
    fn ai_vs_ai_match_terminates_and_replays() {
        fn finishes(seed: u64) -> bool {
            let mut g = GinRummy::new(seed);
            let mut rng = seeded(seed.wrapping_add(1));
            for _ in 0..20_000 {
                if g.outcome().is_over() {
                    return true;
                }
                let mv = g.choose_move(Difficulty::Hard, &mut rng);
                if !g.is_legal(mv) {
                    return false;
                }
                g.apply(mv);
            }
            false
        }
        let seed = (0..20u64).find(|&s| finishes(s));
        assert!(seed.is_some(), "some seed's Hard-vs-Hard match should terminate");

        // Full replay: same seed + same AI stream ⇒ identical match,
        // RNG state included (stock rebuilds and deals consume it).
        let seed = seed.unwrap();
        let mut first = GinRummy::new(seed);
        let mut rng = seeded(seed.wrapping_add(1));
        let mut log = Vec::new();
        for _ in 0..20_000 {
            if first.outcome().is_over() {
                break;
            }
            let mv = first.choose_move(Difficulty::Hard, &mut rng);
            assert!(first.is_legal(mv), "AI move {mv:?} must be legal");
            log.push(mv);
            first.apply(mv);
        }
        assert!(first.outcome().is_over());
        assert!(!log.is_empty());

        let mut replay = GinRummy::new(seed);
        for &mv in &log {
            assert!(replay.is_legal(mv), "replayed move {mv:?} must be legal");
            replay.apply(mv);
        }
        assert_eq!(first, replay, "seed + move log rebuilds the match");
    }

    #[test]
    fn scripted_replay_determinism() {
        fn scripted(g: &GinRummy) -> GinMove {
            match g.phase() {
                PHASE_HAND_OVER => GinMove::NextHand,
                PHASE_DISCARD => {
                    if can_knock(g.hand(g.to_move())) {
                        GinMove::Knock
                    } else {
                        GinMove::Discard(best_discard(g.hand(g.to_move())).unwrap().0)
                    }
                }
                _ => {
                    if g.is_legal(GinMove::DrawStock) {
                        GinMove::DrawStock
                    } else {
                        GinMove::DrawDiscard
                    }
                }
            }
        }

        let mut first = GinRummy::new(0xC0FFEE);
        let mut moves = Vec::new();
        let mut hands_completed = 0u32;
        for _ in 0..5_000 {
            if first.outcome().is_over() {
                break;
            }
            let mv = scripted(&first);
            assert!(first.is_legal(mv), "scripted move {mv:?}");
            moves.push(mv);
            first.apply(mv);
            if first.phase() == PHASE_HAND_OVER {
                hands_completed += 1;
            }
        }
        assert!(hands_completed >= 1, "the script should complete hands");

        let mut replay = GinRummy::new(0xC0FFEE);
        for &mv in &moves {
            assert!(replay.is_legal(mv));
            replay.apply(mv);
        }
        assert_eq!(first, replay);
    }

    #[test]
    fn fresh_state_starts_a_new_match() {
        let mut g = GinRummy::new(9);
        g.match_scores = [77, 12];
        assert_eq!(g.fresh_state(42, 0), GinRummy::new(42), "games_started 0 is a plain reseed");
        let fresh1 = g.fresh_state(42, 1);
        let fresh2 = g.fresh_state(42, 2);
        assert_eq!(fresh1.match_scores(), [0, 0], "a restart resets the match");
        assert_ne!(fresh1.stock, fresh2.stock, "each restart deals differently");
        assert_ne!(fresh1, g);
        assert_eq!(fresh1.hand_counts(), [10, 10]);
        assert_eq!(fresh1.to_move(), 0);
    }
}
