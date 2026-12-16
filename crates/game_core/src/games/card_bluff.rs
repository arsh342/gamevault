//! Card Bluff: Liar's Dice played with hidden playing cards.
//!
//! # Rules
//! - Two seats; seat 0 opens the first round. Each seat starts a game with
//!   five cards — after losing a challenge a seat keeps its remaining cards,
//!   so later rounds are played with fewer cards per seat.
//! - Each round a full 52-card deck is shuffled (SplitMix64 state carried in
//!   the game state) and each seat is dealt as many cards as it has left;
//!   the rest of the deck is unused that round. Hands are kept sorted by
//!   rank, then suit.
//! - On your turn you either **raise the bid** or **challenge** the standing
//!   bid. A bid `(count, rank)` claims that at least `count` of *all* cards
//!   in play (both hands together) are of `rank` (1 = Ace … 13 = King).
//! - Bids must strictly increase: a higher count (any rank), or the same
//!   count with a higher rank. The opening bid of a round may be anything
//!   from `(1, 1)` up. A bid's count can never exceed the total cards still
//!   in play (`total_cards`), so the ceiling drops as cards are lost. There
//!   are no wild cards.
//! - **Challenge** (call bluff) is legal only against a standing bid. Both
//!   hands are revealed: if the actual total of the bid rank is at least the
//!   bid count, the bidder was telling the truth and the *challenger* loses
//!   a card; otherwise the bidder was bluffing and the *bidder* loses a card.
//! - The loser of a challenge starts the next round's bidding. The deck is
//!   reshuffled and both seats are re-dealt their remaining card counts. A
//!   seat that loses its last card loses the game; the other seat wins.
//!   There is no draw.
//!
//! # Cards and moves
//! A card is encoded as `rank_index * 4 + suit` with `rank_index` 0–12
//! (0 = Ace … 12 = King) and `suit` 0–3, i.e. a byte 0–51 whose numeric
//! order is rank then suit (so sorting the codes sorts the hand).
//!
//! [`CardBluffMove::Bid`] `(count, rank)` encodes as `count * 16 + rank`
//! (`count` 1–10, `rank` 1–13, so bid codes run 17–173 — the multiplier is
//! 16 rather than Liar's Dice's 8 because a rank no longer fits in 0–7);
//! [`CardBluffMove::Challenge`] encodes as 255, as in Liar's Dice. The deck
//! is shuffled from a `u64` SplitMix64 state carried in the game state (the
//! Liar's Dice/Pig pattern), so a position plus its move log always rebuilds
//! byte-for-byte, including the re-deals inside `apply`, and undo is a pure
//! Session rebuild.
//!
//! # Hidden information
//! The core state holds both hands; what a UI masks is a presentation choice
//! (the `BoardView` carries both hands, the UI masks the non-human seat's
//! cards in VsAi and shows both hands face-up in local pass-and-play, as
//! with Liar's Dice and Go Fish).

use crate::rng::{GameRng, derive_seed};
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};
use rand::RngExt;

/// Fixed seed for [`CardBluff::default`]: games constructed without an
/// explicit seed still get a deterministic, non-degenerate shuffle stream.
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

/// Cards each seat starts a game with.
pub const STARTING_CARDS: u8 = 5;

/// Opening bid-count ceiling (two full hands of five). Once cards are lost
/// the effective ceiling is the cards still in play (see `bid_is_legal`);
/// this constant only bounds the move encoding.
pub const MAX_BID_COUNT: u8 = 10;

/// Move code for [`CardBluffMove::Challenge`].
pub const MOVE_CHALLENGE: u32 = 255;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub enum CardBluffMove {
    /// Claim at least `count` cards (both hands together) are of `rank`.
    /// `count` is 1–10 and `rank` 1–13 (1 = Ace); must strictly raise the
    /// standing bid.
    Bid { count: u8, rank: u8 },
    /// Challenge the standing bid ("bluff!"). Legal only after a bid.
    Challenge,
}

/// One SplitMix64 step (the generator `crate::games::liars_dice` carries):
/// bump by the golden-gamma constant, then the two xor-shift/multiply rounds.
fn splitmix_next(state: &mut u64) -> u64 {
    *state = state.wrapping_add(0x9E37_79B9_7F4A_7C15);
    let mut z = *state;
    z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    z ^ (z >> 31)
}

/// A game of Card Bluff between two seats.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct CardBluff {
    /// Card codes per seat (`rank_index * 4 + suit`, 0–51), sorted;
    /// `hands[seat].len() == card_counts[seat]` (the loser of a finished
    /// game has an empty hand).
    hands: [Vec<u8>; 2],
    /// Cards remaining per seat.
    card_counts: [u8; 2],
    /// The standing bid `(count, rank)` of the current round, if any.
    current_bid: Option<(u8, u8)>,
    /// Seat that made the standing bid.
    last_bidder: Option<Seat>,
    /// Seat that challenged to resolve the previous round, if a challenge
    /// has happened yet (kept across the round break so the UI can narrate
    /// the last challenge result).
    last_challenger: Option<Seat>,
    /// SplitMix64 state for the shuffle; advanced on every (re-)deal.
    rng_state: u64,
    /// Seat to move. At the start of a round this is the round's starter
    /// (seat 0 for the first round, the previous challenge's loser after).
    to_move: Seat,
}

impl Default for CardBluff {
    fn default() -> Self {
        Self::new(DEFAULT_SEED)
    }
}

impl CardBluff {
    /// New game from `seed`: the full deck is shuffled, both seats are dealt
    /// [`STARTING_CARDS`] cards, no bid is standing, and seat 0 opens.
    pub fn new(seed: u64) -> Self {
        let mut game = Self {
            hands: [Vec::new(), Vec::new()],
            card_counts: [STARTING_CARDS, STARTING_CARDS],
            current_bid: None,
            last_bidder: None,
            last_challenger: None,
            rng_state: seed,
            to_move: 0,
        };
        game.deal_round();
        game
    }

    /// Alias for [`CardBluff::new`] (the Pig/Farkle constructor naming).
    pub fn with_seed(seed: u64) -> Self {
        Self::new(seed)
    }

    /// New game for `n_seats` players. Card Bluff here is a two-player game
    /// (player vs AI, or two local players), so this asserts `n_seats == 2`
    /// and otherwise behaves like [`CardBluff::new`] with the default seed.
    pub fn new_with_seats(n_seats: u8) -> Self {
        assert_eq!(n_seats, 2, "card bluff needs exactly 2 players");
        Self::new(DEFAULT_SEED)
    }

    /// Both hands (card codes per seat). For the FFI snapshot; UIs mask the
    /// non-human seat in VsAi (see the module docs).
    pub fn hands(&self) -> &[Vec<u8>; 2] {
        &self.hands
    }

    /// Cards held by `seat`. Empty for a bad seat.
    pub fn hand(&self, seat: Seat) -> &[u8] {
        match seat {
            0 => &self.hands[0],
            1 => &self.hands[1],
            _ => &[],
        }
    }

    /// Cards remaining per seat: `[seat0, seat1]`.
    pub fn card_counts(&self) -> [u8; 2] {
        self.card_counts
    }

    /// Cards remaining for `seat` (must be 0 or 1 internally).
    pub fn card_count(&self, seat: Seat) -> u8 {
        match seat {
            0 | 1 => self.card_counts[seat as usize],
            _ => 0,
        }
    }

    /// Total cards in play (both seats).
    pub fn total_cards(&self) -> u8 {
        self.card_counts[0].saturating_add(self.card_counts[1])
    }

    /// The standing bid `(count, rank)` of the current round, if any.
    pub fn current_bid(&self) -> Option<(u8, u8)> {
        self.current_bid
    }

    /// Seat that made the standing bid, if any.
    pub fn last_bidder(&self) -> Option<Seat> {
        self.last_bidder
    }

    /// Seat that challenged to resolve the previous round, if one has.
    pub fn last_challenger(&self) -> Option<Seat> {
        self.last_challenger
    }

    /// SplitMix64 state the next deal advances from.
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }

    /// Copies of `rank` (1 = Ace … 13 = King) in `seat`'s hand (0 for a bad
    /// seat or rank).
    pub fn rank_count(&self, seat: Seat, rank: u8) -> u8 {
        if seat > 1 || !(1..=13).contains(&rank) {
            return 0;
        }
        let rank_index = rank - 1;
        self.hands[seat as usize].iter().filter(|&&card| card / 4 == rank_index).count() as u8
    }

    /// Copies of `rank` across both hands — the actual total a challenge
    /// against a bid on `rank` is settled with (0 for a bad rank).
    pub fn total_rank_count(&self, rank: u8) -> u8 {
        if !(1..=13).contains(&rank) {
            return 0;
        }
        self.rank_count(0, rank).saturating_add(self.rank_count(1, rank))
    }

    /// Shuffles a full 52-card deck (Fisher–Yates over the SplitMix64
    /// stream) and deals each seat its remaining card count, seat 0 first;
    /// the rest of the deck is unused this round. Called at construction
    /// and whenever a challenge resolves a round the game continues from.
    fn deal_round(&mut self) {
        let mut deck: Vec<u8> = (0..52).collect();
        for i in (1..deck.len()).rev() {
            let j = (splitmix_next(&mut self.rng_state) % (i as u64 + 1)) as usize;
            deck.swap(i, j);
        }
        let mut taken = 0usize;
        for seat in 0..2 {
            let n = self.card_counts[seat] as usize;
            let mut hand: Vec<u8> = deck[taken..taken + n].to_vec();
            taken += n;
            // Card codes order by rank, then suit, so a numeric sort is the
            // sorted-hand order the rules promise.
            hand.sort_unstable();
            self.hands[seat] = hand;
        }
    }

    fn pass_turn(&mut self) {
        self.to_move = 1 - self.to_move;
    }

    /// Whether `(count, rank)` is a well-formed bid that strictly raises the
    /// standing bid (or opens the round). Position-independent range check
    /// plus the standing-bid comparison; the caller checks the game is live.
    fn bid_is_legal(&self, count: u8, rank: u8) -> bool {
        // The count may not exceed the cards in play: at most `total_cards`
        // cards can be of any one rank, however far the bid raises.
        if !(1..=self.total_cards()).contains(&count) || !(1..=13).contains(&rank) {
            return false;
        }
        match self.current_bid {
            None => true,
            Some(standing) => (count, rank) > standing,
        }
    }

    /// The seat's most frequent rank and how many of its cards are that rank
    /// (ties resolved to the lowest rank). `seat` must be 0 or 1 internally.
    fn best_rank(&self, seat: usize) -> (u8, u8) {
        let mut best = (1u8, 0u8);
        for rank in 1..=13u8 {
            let own = self.rank_count(seat as Seat, rank);
            if own > best.1 {
                best = (rank, own);
            }
        }
        best
    }
}

impl Rules for CardBluff {
    type Move = CardBluffMove;

    fn seats(&self) -> u8 {
        2
    }

    fn to_move(&self) -> Seat {
        self.to_move
    }

    fn legal_moves(&self, out: &mut Vec<CardBluffMove>) {
        if self.outcome().is_over() {
            return;
        }
        for count in 1..=MAX_BID_COUNT {
            for rank in 1..=13u8 {
                if self.bid_is_legal(count, rank) {
                    out.push(CardBluffMove::Bid { count, rank });
                }
            }
        }
        if self.current_bid.is_some() {
            out.push(CardBluffMove::Challenge);
        }
    }

    fn apply(&mut self, mv: CardBluffMove) {
        if self.outcome().is_over() || !self.is_legal(mv) {
            return;
        }
        let seat = self.to_move;
        match mv {
            CardBluffMove::Bid { count, rank } => {
                self.current_bid = Some((count, rank));
                self.last_bidder = Some(seat);
                self.pass_turn();
            }
            CardBluffMove::Challenge => {
                let ((count, rank), bidder_seat) = match (self.current_bid, self.last_bidder) {
                    (Some(bid), Some(bidder)) => (bid, bidder),
                    // `is_legal` already requires a standing bid; this is
                    // only a defensive exit for staged states.
                    _ => return,
                };
                let challenger = seat;
                // Reveal: did the bid hold up against every card in play?
                let actual = self.total_rank_count(rank);
                let loser = if actual >= count { challenger } else { bidder_seat };
                self.last_challenger = Some(challenger);
                let loser_index = loser as usize;
                self.card_counts[loser_index] = self.card_counts[loser_index].saturating_sub(1);
                self.current_bid = None;
                self.last_bidder = None;
                if self.card_counts[loser_index] == 0 {
                    // Game over: the loser's cards are gone, the winner keeps
                    // the hand that was just revealed, and `to_move` stays
                    // on the winner (Liar's Dice pattern). No re-deal.
                    self.hands[loser_index].clear();
                    self.to_move = 1 - loser;
                } else {
                    // New round: the loser opens the bidding and the deck is
                    // reshuffled and re-dealt at the reduced counts.
                    self.to_move = loser;
                    self.deal_round();
                }
            }
        }
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // `games_started == 0` is a plain reseed from `seed`. Restarts mix
        // the restart count in (Liar's Dice pattern) so a restarted game
        // never deals the identical cards.
        if games_started == 0 {
            Self::new(seed)
        } else {
            Self::new(derive_seed(seed, games_started))
        }
    }

    fn outcome(&self) -> Outcome {
        // Never Draw: a challenge always eliminates exactly one seat's next
        // card, so a both-zero position is unreachable in real play; the
        // first arm also settles such a staged state deterministically.
        match (self.card_counts[0], self.card_counts[1]) {
            (0, _) => Outcome::Won(1),
            (_, 0) => Outcome::Won(0),
            _ => Outcome::Ongoing,
        }
    }

    fn is_legal(&self, mv: CardBluffMove) -> bool {
        if self.outcome().is_over() {
            return false;
        }
        match mv {
            CardBluffMove::Bid { count, rank } => self.bid_is_legal(count, rank),
            CardBluffMove::Challenge => self.current_bid.is_some(),
        }
    }

    fn encode_move(&self, mv: CardBluffMove) -> u32 {
        match mv {
            CardBluffMove::Bid { count, rank } => u32::from(count) * 16 + u32::from(rank),
            CardBluffMove::Challenge => MOVE_CHALLENGE,
        }
    }

    fn decode_move(&self, code: u32) -> Option<CardBluffMove> {
        if code == MOVE_CHALLENGE {
            return Some(CardBluffMove::Challenge);
        }
        // Bid codes run 17..=173 (count 10, rank 13); anything above the
        // range (other than Challenge, handled above) cannot be a bid.
        if code > u32::from(MAX_BID_COUNT) * 16 + 13 {
            return None;
        }
        let count = (code / 16) as u8;
        let rank = (code % 16) as u8;
        if (1..=MAX_BID_COUNT).contains(&count) && (1..=13).contains(&rank) {
            Some(CardBluffMove::Bid { count, rank })
        } else {
            None
        }
    }
}

/// Binomial coefficient `C(n, k)` as `f64`, built up multiplicatively
/// (0 when `k > n`).
fn comb(n: u32, k: u32) -> f64 {
    if k > n {
        return 0.0;
    }
    let k = k.min(n - k);
    let mut result = 1.0f64;
    for i in 1..=k {
        result *= f64::from(n - k + i) / f64::from(i);
    }
    result
}

/// P(at least `need` of the `hidden` opponent cards are of one rank), given
/// the cards of that rank still unseen (`successes` of the `unseen` unseen
/// pool). Drawing a hand without replacement from the unseen pool is
/// hypergeometric — unlike Liar's Dice there is no per-card independent
/// probability and at most four copies of any rank exist.
fn prob_hidden_at_least(unseen: u32, successes: u32, hidden: u8, need: u8) -> f64 {
    if need == 0 {
        return 1.0;
    }
    let draws = u32::from(hidden);
    let max_k = successes.min(draws);
    if u32::from(need) > max_k {
        return 0.0;
    }
    let denom = comb(unseen, draws);
    if denom == 0.0 {
        return 0.0;
    }
    let mut total = 0.0f64;
    for k in u32::from(need)..=max_k {
        total += comb(successes, k) * comb(unseen - successes, draws - k) / denom;
    }
    total
}

/// The smallest legal bid at or above `(count, rank)` in (count, rank)
/// order — i.e. the minimal raise that reaches the target bid. `None` when
/// no bid can (the standing bid is already the maximum, (10, 13) capped by
/// the cards in play).
fn minimal_bid_at_least(game: &CardBluff, count: u8, rank: u8) -> Option<CardBluffMove> {
    for c in 1..=MAX_BID_COUNT {
        for r in 1..=13u8 {
            if (c, r) >= (count, rank) && game.bid_is_legal(c, r) {
                return Some(CardBluffMove::Bid { count: c, rank: r });
            }
        }
    }
    None
}

/// Picks a Card Bluff move for the seat to move. Every difficulty only ever
/// returns a legal move; a finished game returns `None`.
///
/// - Easy: a random legal bid, and challenges a standing bid about one time
///   in ten regardless of the odds.
/// - Medium: estimates its best rank from its own hand — own count of the
///   most frequent rank plus the expected share of the hidden cards
///   (`hidden * remaining copies of the rank / unseen pool`, rounded) — and
///   raises minimally toward that estimate. Challenges only bids that are
///   impossible on the visible evidence: the bid count exceeds its own
///   copies of the rank plus every hidden card.
/// - Hard: computes the exact hypergeometric probability that the standing
///   bid holds given its own hand (P(at least `bid − own` of the hidden
///   cards are of the rank), drawing without replacement from the unseen
///   pool) and challenges when that probability is below ~15%. Otherwise it
///   raises minimally toward the expected total of its best rank (own count
///   plus `hidden * remaining / unseen`, floored).
pub fn choose_move(
    game: &CardBluff,
    difficulty: Difficulty,
    rng: &mut GameRng,
) -> Option<CardBluffMove> {
    if game.outcome().is_over() {
        return None;
    }
    let mut legal = Vec::new();
    game.legal_moves(&mut legal);
    if legal.is_empty() {
        return None;
    }
    // Fallback whenever a strategy's target cannot be legally played (e.g.
    // the standing bid is already the maximum): challenge if that is legal,
    // else the first legal move (the smallest legal bid).
    let fallback = |game: &CardBluff, legal: &[CardBluffMove]| -> CardBluffMove {
        if game.current_bid.is_some() && legal.contains(&CardBluffMove::Challenge) {
            CardBluffMove::Challenge
        } else {
            legal[0]
        }
    };

    let seat = game.to_move as usize;
    let hidden = game.card_counts[1 - seat];
    // The unseen pool is the deck minus this seat's own hand; the opponent's
    // hand is drawn from it without replacement.
    let unseen = 52u32 - u32::from(game.card_counts[seat]);
    let bids: Vec<CardBluffMove> =
        legal.iter().copied().filter(|mv| matches!(mv, CardBluffMove::Bid { .. })).collect();

    // Expected number of copies of `rank` in the hidden hand, given what
    // this seat already holds of it.
    let expected_in_hidden = |game: &CardBluff, rank: u8| -> f64 {
        let own = game.rank_count(game.to_move, rank);
        let remaining = 4u32.saturating_sub(u32::from(own));
        if unseen == 0 { 0.0 } else { f64::from(hidden) * f64::from(remaining) / f64::from(unseen) }
    };

    let mv = match difficulty {
        Difficulty::Easy => {
            if game.current_bid.is_some()
                && legal.contains(&CardBluffMove::Challenge)
                && rng.random_range(0u32..10u32) == 0
            {
                CardBluffMove::Challenge
            } else if bids.is_empty() {
                CardBluffMove::Challenge
            } else {
                bids[rng.random_range(0..bids.len())]
            }
        }
        Difficulty::Medium => {
            if let Some((count, rank)) = game.current_bid {
                let own = u32::from(game.rank_count(game.to_move, rank));
                if u32::from(count) > own + u32::from(hidden) {
                    // Impossible even if every hidden card matched the rank.
                    CardBluffMove::Challenge
                } else {
                    let (rank, own_best) = game.best_rank(seat);
                    let expected_others = expected_in_hidden(game, rank).round() as u8;
                    let desired = (own_best + expected_others).clamp(1, MAX_BID_COUNT);
                    match minimal_bid_at_least(game, desired, rank) {
                        Some(bid) => bid,
                        None => fallback(game, &legal),
                    }
                }
            } else {
                let (rank, own_best) = game.best_rank(seat);
                let expected_others = expected_in_hidden(game, rank).round() as u8;
                let desired = (own_best + expected_others).clamp(1, MAX_BID_COUNT);
                match minimal_bid_at_least(game, desired, rank) {
                    Some(bid) => bid,
                    None => fallback(game, &legal),
                }
            }
        }
        Difficulty::Hard => {
            if let Some((count, rank)) = game.current_bid {
                let own = game.rank_count(game.to_move, rank);
                let need = count.saturating_sub(own);
                let successes = 4u32.saturating_sub(u32::from(own));
                if prob_hidden_at_least(unseen, successes, hidden, need) < 0.15 {
                    CardBluffMove::Challenge
                } else {
                    let (rank, own_best) = game.best_rank(seat);
                    let desired =
                        (f64::from(own_best) + expected_in_hidden(game, rank)).floor() as u8;
                    let desired = desired.clamp(1, MAX_BID_COUNT);
                    match minimal_bid_at_least(game, desired, rank) {
                        Some(bid) => bid,
                        None => fallback(game, &legal),
                    }
                }
            } else {
                let (rank, own_best) = game.best_rank(seat);
                let desired = (f64::from(own_best) + expected_in_hidden(game, rank)).floor() as u8;
                let desired = desired.clamp(1, MAX_BID_COUNT);
                match minimal_bid_at_least(game, desired, rank) {
                    Some(bid) => bid,
                    None => fallback(game, &legal),
                }
            }
        }
    };

    // A strategy bug must never surface as an illegal move.
    Some(if legal.contains(&mv) { mv } else { fallback(game, &legal) })
}

impl AiPlayer for CardBluff {
    fn choose_move(&self, difficulty: Difficulty, rng: &mut GameRng) -> CardBluffMove {
        // A finished game has no move to choose; `Bid(1, 1)` is a harmless
        // dummy there (Session never asks once the outcome is over, and
        // would reject the move if it did).
        crate::games::card_bluff::choose_move(self, difficulty, rng)
            .unwrap_or(CardBluffMove::Bid { count: 1, rank: 1 })
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::rng::seeded;
    use crate::session::{SeatKind, Session};

    /// Card code for a bid rank (1–13) and suit (0–3).
    fn card(rank: u8, suit: u8) -> u8 {
        (rank - 1) * 4 + suit
    }

    /// A game staged with explicit hands, standing bid and seat to move.
    /// Card counts follow the hand sizes.
    fn staged(
        hand0: &[u8],
        hand1: &[u8],
        current_bid: Option<(u8, u8)>,
        last_bidder: Option<Seat>,
        to_move: Seat,
    ) -> CardBluff {
        let mut g = CardBluff::new(7);
        g.hands = [hand0.to_vec(), hand1.to_vec()];
        g.card_counts = [hand0.len() as u8, hand1.len() as u8];
        g.current_bid = current_bid;
        g.last_bidder = last_bidder;
        g.last_challenger = None;
        g.to_move = to_move;
        g
    }

    fn bid(count: u8, rank: u8) -> CardBluffMove {
        CardBluffMove::Bid { count, rank }
    }

    #[test]
    fn new_game_five_cards_each_seat_zero_opens() {
        let g = CardBluff::new(42);
        assert_eq!(g.seats(), 2);
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.card_counts(), [5, 5]);
        assert_eq!(g.total_cards(), 10);
        assert_eq!(g.hand(0).len(), 5);
        assert_eq!(g.hand(1).len(), 5);
        // Valid, distinct cards from one 52-card deck (no duplicates dealt).
        let mut all: Vec<u8> = g.hands().iter().flatten().copied().collect();
        assert!(all.iter().all(|&c| c < 52));
        all.sort_unstable();
        all.dedup();
        assert_eq!(all.len(), 10);
        // Hands are sorted by rank, then suit (numeric card-code order).
        for hand in g.hands() {
            assert!(hand.windows(2).all(|w| w[0] < w[1]), "hand sorted: {hand:?}");
        }
        assert_eq!(g.current_bid(), None);
        assert_eq!(g.last_bidder(), None);
        assert_eq!(g.last_challenger(), None);
        assert_eq!(g.outcome(), Outcome::Ongoing);

        // Deterministic per seed; a different seed deals different cards.
        assert_eq!(g, CardBluff::new(42));
        assert_eq!(g, CardBluff::with_seed(42));
        assert_ne!(g.rng_state(), CardBluff::new(43).rng_state());
    }

    #[test]
    fn opening_bid_minimum_and_no_challenge() {
        let g = CardBluff::new(1);
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        // Every well-formed bid is legal as the opener (10 counts × 13
        // ranks); no challenge yet.
        assert_eq!(moves.len(), 130);
        assert!(moves.contains(&bid(1, 1)), "the minimum opening bid");
        assert!(moves.contains(&bid(10, 13)));
        assert!(!moves.contains(&CardBluffMove::Challenge));
        assert!(g.is_legal(bid(1, 1)));
        assert!(!g.is_legal(CardBluffMove::Challenge));
        // Out-of-range bids are never legal.
        assert!(!g.is_legal(bid(0, 1)));
        assert!(!g.is_legal(bid(1, 0)));
        assert!(!g.is_legal(bid(1, 14)));
        assert!(!g.is_legal(bid(11, 1)));
    }

    #[test]
    fn bids_must_strictly_increase() {
        // Seat 0 bid three 4s; seat 1 to move. Hands: three 4s in play.
        let hand0 = [card(4, 0), card(4, 1), card(2, 0)];
        let hand1 = [card(4, 2), card(1, 0), card(5, 0)];
        let mut hand0s = hand0;
        hand0s.sort_unstable();
        let mut hand1s = hand1;
        hand1s.sort_unstable();
        let g = staged(&hand0s, &hand1s, Some((3, 4)), Some(0), 1);
        assert!(g.is_legal(bid(3, 5)), "same count, higher rank");
        assert!(g.is_legal(bid(4, 1)), "higher count, any rank");
        assert!(g.is_legal(bid(6, 13)), "the ceiling is the six cards in play");
        assert!(!g.is_legal(bid(7, 1)), "more of a rank than cards in play is illegal");
        assert!(!g.is_legal(bid(10, 13)));
        assert!(!g.is_legal(bid(3, 4)), "an equal bid does not raise");
        assert!(!g.is_legal(bid(3, 3)), "same count, lower rank");
        assert!(!g.is_legal(bid(2, 13)), "lower count, higher rank");
        assert!(!g.is_legal(bid(1, 13)));
        assert!(g.is_legal(CardBluffMove::Challenge), "a standing bid can be challenged");

        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.contains(&CardBluffMove::Challenge));
        assert!(!moves.contains(&bid(3, 4)));
        assert!(moves.contains(&bid(3, 5)));
        assert!(moves.contains(&bid(4, 1)));

        // Applying a raise records the bidder and passes the turn.
        let mut g = g;
        g.apply(bid(3, 5));
        assert_eq!(g.current_bid(), Some((3, 5)));
        assert_eq!(g.last_bidder(), Some(1));
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.card_counts(), [3, 3], "bidding never costs cards");
    }

    #[test]
    fn bid_count_cannot_exceed_cards_in_play() {
        // 3 vs 2 cards: five cards total, so no bid may claim more than five
        // of a rank, however much it raises the standing (2, 4).
        let g = staged(
            &[card(2, 0), card(4, 0), card(4, 1)],
            &[card(1, 0), card(4, 2)],
            Some((2, 4)),
            Some(0),
            1,
        );
        assert_eq!(g.total_cards(), 5);
        assert!(g.is_legal(bid(5, 13)), "the maximum in-play count is legal");
        assert!(!g.is_legal(bid(6, 1)), "six of a rank cannot exist among five cards");
        assert!(!g.is_legal(bid(10, 13)), "the two-full-hands ceiling no longer applies");
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(
            moves.iter().all(|mv| !matches!(mv, CardBluffMove::Bid { count, .. } if *count > 5)),
            "legal moves never bid more than the cards in play"
        );

        // One card each: even the opening bid is capped at two.
        let g = staged(&[card(1, 0)], &[card(2, 0)], None, None, 0);
        assert!(g.is_legal(bid(2, 13)));
        assert!(!g.is_legal(bid(3, 1)), "three of a rank among two cards is illegal");
    }

    #[test]
    fn challenge_bid_holds_challenger_loses_card_and_opens_next_round() {
        // Total 4s in play: two in seat 0's hand, one in seat 1's — the
        // standing bid of three 4s is exactly true.
        let mut g = staged(
            &[card(2, 0), card(4, 0), card(4, 1)],
            &[card(1, 0), card(4, 2), card(5, 0)],
            Some((3, 4)),
            Some(0),
            1,
        );
        let rng_before = g.rng_state();
        g.apply(CardBluffMove::Challenge);

        assert_eq!(g.card_counts(), [3, 2], "the challenger (seat 1) loses a card");
        assert_eq!(g.last_challenger(), Some(1));
        assert_eq!(g.current_bid(), None, "the resolved bid is cleared");
        assert_eq!(g.last_bidder(), None);
        assert_eq!(g.to_move(), 1, "the loser opens the next round");
        assert_eq!(g.outcome(), Outcome::Ongoing);
        // Both hands were re-dealt at the reduced counts, still sorted and
        // still drawn from a single deck.
        assert_eq!(g.hand(0).len(), 3);
        assert_eq!(g.hand(1).len(), 2);
        let mut all: Vec<u8> = g.hands().iter().flatten().copied().collect();
        assert!(all.iter().all(|&c| c < 52));
        for hand in g.hands() {
            assert!(hand.windows(2).all(|w| w[0] < w[1]), "hand sorted: {hand:?}");
        }
        all.sort_unstable();
        all.dedup();
        assert_eq!(all.len(), 5);
        assert_ne!(g.rng_state(), rng_before, "the re-deal advanced the shuffle RNG");
        // The new round opens fresh: any bid, no challenge against nothing.
        assert!(g.is_legal(bid(1, 1)));
        assert!(!g.is_legal(CardBluffMove::Challenge));
    }

    #[test]
    fn challenge_bid_falls_bidder_loses_card_and_opens_next_round() {
        // Only one 4 in play, but the standing bid claims three 4s.
        let mut g = staged(
            &[card(2, 0), card(2, 1), card(4, 0)],
            &[card(1, 0), card(5, 0), card(6, 0)],
            Some((3, 4)),
            Some(0),
            1,
        );
        g.apply(CardBluffMove::Challenge);

        assert_eq!(g.card_counts(), [2, 3], "the bidder (seat 0) loses a card");
        assert_eq!(g.last_challenger(), Some(1));
        assert_eq!(g.current_bid(), None);
        assert_eq!(g.last_bidder(), None);
        assert_eq!(g.to_move(), 0, "the loser opens the next round");
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert_eq!(g.hand(0).len(), 2);
        assert_eq!(g.hand(1).len(), 3);
    }

    #[test]
    fn losing_last_card_wins_game_for_other_seat_never_draw() {
        // Bid holds (two 4s in play); challenger seat 1 has one card and
        // loses it.
        let mut g = staged(&[card(4, 0), card(4, 1)], &[card(1, 0)], Some((2, 4)), Some(0), 1);
        g.apply(CardBluffMove::Challenge);
        assert_eq!(g.card_counts(), [2, 0]);
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert!(g.hand(1).is_empty());
        assert_eq!(g.hand(0).len(), 2, "the winner keeps the revealed hand");
        assert_eq!(g.last_challenger(), Some(1));
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.is_empty());
        assert!(!g.is_legal(bid(1, 1)));
        let finished = g.clone();
        g.apply(bid(1, 1));
        assert_eq!(g, finished, "no moves apply after the game ends");

        // Bid falls (no 4s in play); bidder seat 0 has one card and loses it.
        let mut g = staged(&[card(1, 0)], &[card(2, 0), card(3, 0)], Some((2, 4)), Some(0), 1);
        g.apply(CardBluffMove::Challenge);
        assert_eq!(g.card_counts(), [0, 2]);
        assert_eq!(g.outcome(), Outcome::Won(1));
        assert!(g.hand(0).is_empty());

        // Even a staged both-empty position is a Won, never a Draw (real
        // play can never reach it: one challenge drops exactly one card).
        let g = staged(&[], &[], None, None, 0);
        assert_eq!(g.outcome(), Outcome::Won(1));
    }

    #[test]
    fn illegal_apply_is_noop() {
        let mut g = CardBluff::new(3);
        let before = g.clone();
        g.apply(CardBluffMove::Challenge);
        assert_eq!(g, before, "challenging with no bid standing changes nothing");
        g.apply(bid(0, 1));
        assert_eq!(g, before, "an out-of-range bid changes nothing");

        let mut g = staged(
            &[card(2, 0), card(4, 0), card(4, 1)],
            &[card(1, 0), card(4, 2), card(5, 0)],
            Some((3, 4)),
            Some(0),
            1,
        );
        let before = g.clone();
        g.apply(bid(3, 4));
        assert_eq!(g, before, "a non-raising bid changes nothing");
        g.apply(bid(2, 13));
        assert_eq!(g, before);
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = CardBluff::new(1);
        assert_eq!(g.encode_move(bid(1, 1)), 17);
        assert_eq!(g.encode_move(bid(3, 4)), 52);
        assert_eq!(g.encode_move(bid(10, 13)), 173);
        assert_eq!(g.encode_move(CardBluffMove::Challenge), 255);
        assert_eq!(MOVE_CHALLENGE, 255);
        for count in 1..=10u8 {
            for rank in 1..=13u8 {
                let mv = bid(count, rank);
                assert_eq!(g.encode_move(mv), u32::from(count) * 16 + u32::from(rank));
                assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv), "({count}, {rank})");
            }
        }
        assert_eq!(g.decode_move(255), Some(CardBluffMove::Challenge));
        // Rank 0/14+, count 0/11+, and everything at/above the bid range
        // other than Challenge never decodes.
        for code in [0u32, 1, 16, 31, 174, 175, 254, 256, 2048, u32::MAX] {
            assert_eq!(g.decode_move(code), None, "code {code}");
        }
    }

    #[test]
    fn deterministic_replay_same_seed_same_log_restores_redeals() {
        // Pure strategy from the position alone: raise minimally until the
        // standing count reaches 4, then challenge. Rounds end (cards drop),
        // so the game must finish well inside the guard.
        fn strategy(g: &CardBluff) -> CardBluffMove {
            match g.current_bid() {
                Some((count, _)) if count >= 4 => CardBluffMove::Challenge,
                _ => {
                    let mut moves = Vec::new();
                    g.legal_moves(&mut moves);
                    // Once the rounds shrink, the maximum bid (total cards,
                    // rank 13) can arrive below count 4; then the only legal
                    // move left is the challenge.
                    moves
                        .iter()
                        .copied()
                        .find(|mv| matches!(mv, CardBluffMove::Bid { .. }))
                        .unwrap_or(CardBluffMove::Challenge)
                }
            }
        }

        let mut first = CardBluff::new(0xC0FFEE);
        let mut log = Vec::new();
        for _ in 0..10_000 {
            if first.outcome().is_over() {
                break;
            }
            let mv = strategy(&first);
            assert!(first.is_legal(mv), "{mv:?} in {first:?}");
            log.push(mv);
            first.apply(mv);
        }
        assert!(first.outcome().is_over(), "scripted game should finish");
        assert!(!log.is_empty());
        assert!(log.contains(&CardBluffMove::Challenge), "rounds resolved by challenges");

        // Replaying the move log on a fresh game with the same seed rebuilds
        // the identical state, including every mid-game re-deal.
        let mut replay = CardBluff::new(0xC0FFEE);
        for &mv in &log {
            assert!(replay.is_legal(mv));
            replay.apply(mv);
        }
        assert_eq!(first, replay);
    }

    #[test]
    fn rank_totals_count_both_hands() {
        let g = staged(
            &[card(2, 0), card(4, 0), card(4, 1)],
            &[card(1, 0), card(4, 2), card(5, 0)],
            None,
            None,
            0,
        );
        assert_eq!(g.rank_count(0, 4), 2);
        assert_eq!(g.rank_count(1, 4), 1);
        assert_eq!(g.total_rank_count(4), 3);
        assert_eq!(g.total_rank_count(6), 0);
        assert_eq!(g.rank_count(2, 4), 0, "bad seat");
        assert_eq!(g.total_rank_count(0), 0, "bad rank");
        assert_eq!(g.total_rank_count(14), 0, "bad rank");
    }

    #[test]
    fn ai_always_legal_all_difficulties() {
        for seed in 0..50u64 {
            let g = CardBluff::new(seed);
            assert!(!g.outcome().is_over(), "fresh game {seed}");
            for difficulty in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
                let mv = g.choose_move(difficulty, &mut seeded(seed.wrapping_add(1)));
                assert!(g.is_legal(mv), "seed {seed} {difficulty:?} chose {mv:?}");
                // The free function agrees it is a legal move too.
                let mv = choose_move(&g, difficulty, &mut seeded(seed.wrapping_add(2)))
                    .expect("live game has a move");
                assert!(g.is_legal(mv), "seed {seed} {difficulty:?} chose {mv:?}");
            }
        }

        // Mid-round, every difficulty stays legal.
        let g = staged(
            &[card(1, 0), card(2, 0), card(3, 0), card(4, 0), card(4, 1)],
            &[card(1, 1), card(2, 1), card(4, 2), card(5, 0), card(6, 0)],
            Some((4, 4)),
            Some(0),
            1,
        );
        for difficulty in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
            for seed in 0..10u64 {
                let mv = g.choose_move(difficulty, &mut seeded(seed));
                assert!(g.is_legal(mv), "{difficulty:?} seed {seed} chose {mv:?}");
            }
        }

        // Seeded AI-vs-AI playouts terminate with a winner at every
        // difficulty pairing.
        for (d0, d1) in [
            (Difficulty::Easy, Difficulty::Easy),
            (Difficulty::Medium, Difficulty::Hard),
            (Difficulty::Hard, Difficulty::Medium),
        ] {
            for seed in 0..10u64 {
                let mut s = Session::new(
                    CardBluff::new(100 + seed),
                    vec![SeatKind::Ai(d0), SeatKind::Ai(d1)],
                    200 + seed,
                );
                let mut guard = 0;
                while !s.outcome().is_over() && guard < 10_000 {
                    assert!(s.play_ai().is_some(), "seed {seed} stalled");
                    guard += 1;
                }
                assert!(s.outcome().is_over(), "seed {seed} playout should finish");
                assert_ne!(s.outcome(), Outcome::Draw);
            }
        }

        // Against the maximum bid (10, 13) the only legal move is Challenge.
        let g = staged(
            &[card(1, 0), card(2, 0), card(3, 0), card(4, 0), card(5, 0)],
            &[card(6, 0), card(1, 1), card(2, 1), card(3, 1), card(4, 1)],
            Some((10, 13)),
            Some(0),
            1,
        );
        for difficulty in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
            assert_eq!(g.choose_move(difficulty, &mut seeded(3)), CardBluffMove::Challenge);
        }

        // Finished game: the free function has no move; the trait version
        // returns its dummy without panicking.
        let mut done = staged(&[card(4, 0), card(4, 1)], &[card(1, 0)], Some((2, 4)), Some(0), 1);
        done.apply(CardBluffMove::Challenge);
        assert!(done.outcome().is_over());
        assert_eq!(choose_move(&done, Difficulty::Hard, &mut seeded(3)), None);
        assert_eq!(done.choose_move(Difficulty::Easy, &mut seeded(3)), bid(1, 1));
    }

    #[test]
    fn medium_challenges_impossible_bid_hard_challenges_unlikely_bid() {
        // Seat 1 (to move) holds no 4s. A bid of six 4s is impossible: even
        // if all five hidden cards were 4s the total would be five — Medium
        // challenges, and so does Hard (probability 0: only four 4s exist).
        let no_fours1 = [card(1, 0), card(2, 0), card(3, 0), card(5, 0), card(6, 0)];
        let no_fours0 = [card(2, 1), card(2, 2), card(3, 1), card(5, 1), card(6, 1)];
        let g = staged(&no_fours0, &no_fours1, Some((6, 4)), Some(0), 1);
        for seed in 0..10u64 {
            assert_eq!(
                g.choose_move(Difficulty::Medium, &mut seeded(seed)),
                CardBluffMove::Challenge,
                "seed {seed}"
            );
        }
        assert_eq!(g.choose_move(Difficulty::Hard, &mut seeded(1)), CardBluffMove::Challenge);

        // Three 4s from five hidden cards with none of its own: the
        // hypergeometric probability is C(4,3)*C(43,2)/C(47,5) ≈ 0.24% —
        // Hard (< 15%) challenges; Medium (not proven impossible) raises.
        let g = staged(&no_fours0, &no_fours1, Some((3, 4)), Some(0), 1);
        for seed in 0..10u64 {
            assert_eq!(
                g.choose_move(Difficulty::Hard, &mut seeded(seed)),
                CardBluffMove::Challenge,
                "seed {seed}"
            );
            let medium = g.choose_move(Difficulty::Medium, &mut seeded(seed));
            assert!(g.is_legal(medium), "seed {seed}");
            assert_ne!(medium, CardBluffMove::Challenge, "seed {seed}");
        }

        // Own cards already cover the bid: probability 1, Hard never
        // challenges.
        let three_fours = [card(1, 0), card(2, 0), card(4, 1), card(4, 2), card(4, 3)];
        let g = staged(&no_fours0, &three_fours, Some((3, 4)), Some(0), 1);
        for seed in 0..10u64 {
            let hard = g.choose_move(Difficulty::Hard, &mut seeded(seed));
            assert!(g.is_legal(hard), "seed {seed}");
            assert_ne!(hard, CardBluffMove::Challenge, "seed {seed}");
        }
    }

    #[test]
    fn medium_and_hard_raise_toward_estimate() {
        // Seat 1 (to move) holds three 4s against a standing two 4s. Only
        // one 4 remains unseen, so the expected hidden 4s are
        // 5 * 1 / 47 ≈ 0.11 — both Medium (rounded) and Hard (floored)
        // estimate three 4s and raise minimally to three 4s.
        let hand1 = [card(1, 0), card(2, 0), card(4, 1), card(4, 2), card(4, 3)];
        let hand0 = [card(2, 1), card(2, 2), card(3, 0), card(5, 0), card(6, 0)];
        let g = staged(&hand0, &hand1, Some((2, 4)), Some(0), 1);
        for seed in 0..10u64 {
            assert_eq!(
                g.choose_move(Difficulty::Medium, &mut seeded(seed)),
                bid(3, 4),
                "seed {seed}"
            );
            assert_eq!(
                g.choose_move(Difficulty::Hard, &mut seeded(seed)),
                bid(3, 4),
                "seed {seed}"
            );
        }

        // Hypergeometric tail sanity: P(at least 3 of 5 drawn cards are
        // 4s from an unseen pool of 47 holding all four 4s) ≈ 0.24%.
        let p = prob_hidden_at_least(47, 4, 5, 3);
        assert!(p > 0.002 && p < 0.003, "P(X>=3) = {p}");
        assert_eq!(prob_hidden_at_least(47, 4, 5, 0), 1.0);
        assert_eq!(prob_hidden_at_least(47, 4, 5, 5), 0.0);
        // Needing just one of the four copies is a few percent likely.
        let p1 = prob_hidden_at_least(47, 4, 5, 1);
        assert!(p1 > 0.36 && p1 < 0.38, "P(X>=1) = {p1}");
    }

    #[test]
    fn fresh_state_reseeds_and_mixes_restarts() {
        let g = CardBluff::new(9);
        let fresh0 = g.fresh_state(42, 0);
        assert_eq!(fresh0, CardBluff::new(42), "games_started 0 is a plain reseed");
        let fresh1 = g.fresh_state(42, 1);
        let fresh2 = g.fresh_state(42, 2);
        assert_ne!(fresh1.rng_state(), fresh2.rng_state(), "each restart deals fresh cards");
        assert_eq!(fresh1.card_counts(), [5, 5]);
        assert_eq!(fresh1.current_bid(), None);
        assert_eq!(fresh1.to_move(), 0);
    }

    #[test]
    fn undo_rebuild_restores_previous_round() {
        // Session undo rebuilds from the initial state + move log; the
        // re-deal inside the challenge must unwind exactly.
        let mut s = Session::new(CardBluff::new(11), vec![SeatKind::Human, SeatKind::Human], 7);
        let initial = s.state().clone();
        s.play_human(bid(1, 1)).unwrap();
        let after_bid = s.state().clone();
        // Challenge the opening bid (whatever the hands hold, a round
        // resolves: someone loses a card or the game ends — with 5s that
        // cannot end it).
        s.play_human(CardBluffMove::Challenge).unwrap();
        assert_eq!(s.state().card_counts().iter().sum::<u8>(), 9, "a card was lost");
        s.undo().unwrap();
        assert_eq!(*s.state(), after_bid, "undo across the re-deal rebuilds the bid");
        s.undo().unwrap();
        assert_eq!(*s.state(), initial, "undo to the initial deal");
    }

    #[test]
    fn new_with_seats_only_takes_two() {
        assert_eq!(CardBluff::new_with_seats(2).seats(), 2);
        assert_eq!(CardBluff::new_with_seats(2), CardBluff::new(DEFAULT_SEED));
        assert_eq!(CardBluff::default(), CardBluff::new(DEFAULT_SEED));
    }

    #[test]
    #[should_panic(expected = "card bluff needs exactly 2 players")]
    fn new_with_seats_rejects_other_counts() {
        let _ = CardBluff::new_with_seats(3);
    }

    #[test]
    fn session_ai_takes_its_turn_and_restart_resets() {
        let mut s = Session::new(
            CardBluff::new(11),
            vec![SeatKind::Human, SeatKind::Ai(Difficulty::Hard)],
            7,
        );
        assert_eq!(s.to_move(), 0);
        assert!(!s.ai_to_move());

        s.play_human(bid(1, 1)).unwrap();
        assert!(s.ai_to_move());
        let mut guard = 0;
        while s.ai_to_move() && guard < 1_000 {
            assert!(s.play_ai().is_some());
            guard += 1;
        }
        assert!(!s.ai_to_move() || s.outcome().is_over(), "AI turn should end");

        s.restart();
        assert_eq!(s.state().card_counts(), [5, 5]);
        assert_eq!(s.state().current_bid(), None);
        assert_eq!(s.to_move(), 0);
        assert_ne!(s.state().rng_state(), 11, "restart mixes a fresh shuffle stream");
    }
}
