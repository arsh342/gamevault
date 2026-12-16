//! Liar's Dice: two seats, hidden dice, escalating bids, challenged claims.
//!
//! # Rules
//! - Two seats; seat 0 moves first. Each seat starts a game (and a round)
//!   with five dice — after losing a challenge a seat keeps its remaining
//!   dice, so later rounds are played with fewer dice per seat.
//! - On your turn you either **raise the bid** or **challenge** the standing
//!   bid. A bid `(count, face)` claims that at least `count` of *all* dice in
//!   play (both hands) show `face`.
//! - Bids must strictly increase: a higher count (any face), or the same
//!   count with a higher face. The opening bid of a round may be anything
//!   from `(1, 1)` up. A bid's count can never exceed the total dice still
//!   in play (`total_dice`), so the ceiling drops as dice are lost.
//! - **Challenge** (call liar) is legal only against a standing bid. All
//!   dice are revealed: if the actual total of the bid face is at least the
//!   bid count, the bidder was telling the truth and the *challenger* loses
//!   a die; otherwise the bidder was bluffing and the *bidder* loses a die.
//! - The loser of a challenge starts the next round's bidding. All remaining
//!   dice of both seats are re-rolled at the start of the new round. A seat
//!   that loses its last die loses the game; the other seat wins.
//!
//! # Moves and replay
//! [`LiarsMove::Bid`] `(count, face)` encodes as `count * 8 + face`
//! (`count` 1–10, `face` 1–6, so bid codes run 9–86);
//! [`LiarsMove::Challenge`] encodes as 255. Dice are rolled from a `u64`
//! SplitMix64 state carried in the game state (the Pig pattern), so a
//! position plus its move log always rebuilds byte-for-byte, including the
//! re-rolls that happen inside `apply` when a challenge resolves a round.
//!
//! # Hidden information
//! The core state holds both hands; what a UI masks is a presentation choice
//! (the `BoardView` carries both hands, the UI masks the non-human seat's
//! dice in VsAi and shows both hands face-up in local pass-and-play, as with
//! Go Fish).

use crate::rng::{GameRng, derive_seed};
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};
use rand::RngExt;

/// Fixed seed for [`LiarsDice::default`]: games constructed without an
/// explicit seed still get a deterministic, non-degenerate dice stream.
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

/// Dice each seat starts a game with.
pub const STARTING_DICE: u8 = 5;

/// Opening bid-count ceiling (two full hands of five). Once dice are
/// lost the effective ceiling is the dice still in play (see
/// `bid_is_legal`); this constant only bounds the move encoding.
pub const MAX_BID_COUNT: u8 = 10;

/// Move code for [`LiarsMove::Challenge`].
pub const MOVE_CHALLENGE: u32 = 255;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub enum LiarsMove {
    /// Claim at least `count` dice (both hands together) show `face`.
    /// `count` is 1–10 and `face` 1–6; must strictly raise the standing bid.
    Bid { count: u8, face: u8 },
    /// Challenge the standing bid ("liar!"). Legal only after a bid.
    Challenge,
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

/// A game of Liar's Dice between two seats.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct LiarsDice {
    /// Die faces per seat, 1–6; `hands[seat].len() == dice_counts[seat]`
    /// (the loser of a finished game has an empty hand).
    hands: [Vec<u8>; 2],
    /// Dice remaining per seat.
    dice_counts: [u8; 2],
    /// The standing bid `(count, face)` of the current round, if any.
    current_bid: Option<(u8, u8)>,
    /// Seat that made the standing bid.
    last_bidder: Option<Seat>,
    /// Seat that challenged to resolve the previous round, if a challenge
    /// has happened yet (kept across the round break so the UI can narrate
    /// the last challenge result).
    last_challenger: Option<Seat>,
    /// SplitMix64 state for the dice; advanced on every (re-)roll.
    rng_state: u64,
    /// Seat to move. At the start of a round this is the round's starter
    /// (seat 0 for the first round, the previous challenge's loser after).
    to_move: Seat,
}

impl Default for LiarsDice {
    fn default() -> Self {
        Self::new(DEFAULT_SEED)
    }
}

impl LiarsDice {
    /// New game from `seed`: both seats roll [`STARTING_DICE`] dice, no bid
    /// is standing, and seat 0 opens the bidding.
    pub fn new(seed: u64) -> Self {
        let mut game = Self {
            hands: [Vec::new(), Vec::new()],
            dice_counts: [STARTING_DICE, STARTING_DICE],
            current_bid: None,
            last_bidder: None,
            last_challenger: None,
            rng_state: seed,
            to_move: 0,
        };
        game.roll_round();
        game
    }

    /// Alias for [`LiarsDice::new`] (the Pig/Farkle constructor naming).
    pub fn with_seed(seed: u64) -> Self {
        Self::new(seed)
    }

    /// New game for `n_seats` players. Liar's Dice here is a two-player game
    /// (player vs AI, or two local players), so this asserts `n_seats == 2`
    /// and otherwise behaves like [`LiarsDice::new`] with the default seed.
    pub fn new_with_seats(n_seats: u8) -> Self {
        assert_eq!(n_seats, 2, "liar's dice needs exactly 2 players");
        Self::new(DEFAULT_SEED)
    }

    /// Both hands (die faces per seat). For the FFI snapshot; UIs mask the
    /// non-human seat in VsAi (see the module docs).
    pub fn hands(&self) -> &[Vec<u8>; 2] {
        &self.hands
    }

    /// Dice held by `seat`. Empty for a bad seat.
    pub fn hand(&self, seat: Seat) -> &[u8] {
        match seat {
            0 => &self.hands[0],
            1 => &self.hands[1],
            _ => &[],
        }
    }

    /// Dice remaining per seat: `[seat0, seat1]`.
    pub fn dice_counts(&self) -> [u8; 2] {
        self.dice_counts
    }

    /// Dice remaining for `seat` (must be 0 or 1 internally).
    pub fn dice_count(&self, seat: Seat) -> u8 {
        match seat {
            0 | 1 => self.dice_counts[seat as usize],
            _ => 0,
        }
    }

    /// Total dice in play (both seats).
    pub fn total_dice(&self) -> u8 {
        self.dice_counts[0].saturating_add(self.dice_counts[1])
    }

    /// The standing bid `(count, face)` of the current round, if any.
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

    /// SplitMix64 state the next roll advances from.
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }

    /// Copies of `face` in `seat`'s hand (0 for a bad seat or face).
    pub fn face_count(&self, seat: Seat, face: u8) -> u8 {
        if seat > 1 || !(1..=6).contains(&face) {
            return 0;
        }
        self.hands[seat as usize].iter().filter(|&&die| die == face).count() as u8
    }

    /// Copies of `face` across both hands — the actual total a challenge
    /// against a bid on `face` is settled with (0 for a bad face).
    pub fn total_face_count(&self, face: u8) -> u8 {
        if !(1..=6).contains(&face) {
            return 0;
        }
        self.face_count(0, face).saturating_add(self.face_count(1, face))
    }

    fn next_die(&mut self) -> u8 {
        1 + (splitmix_next(&mut self.rng_state) % 6) as u8
    }

    /// (Re-)rolls every remaining die of both seats (seat 0 first, so the
    /// stream order is fixed). Called at construction and whenever a
    /// challenge resolves a round the game continues from.
    fn roll_round(&mut self) {
        for seat in 0..2 {
            let dice = self.dice_counts[seat];
            self.hands[seat].clear();
            for _ in 0..dice {
                let face = self.next_die();
                self.hands[seat].push(face);
            }
        }
    }

    fn pass_turn(&mut self) {
        self.to_move = 1 - self.to_move;
    }

    /// Whether `(count, face)` is a well-formed bid that strictly raises the
    /// standing bid (or opens the round). Position-independent range check
    /// plus the standing-bid comparison; the caller checks the game is live.
    fn bid_is_legal(&self, count: u8, face: u8) -> bool {
        // The count may not exceed the dice in play: at most `total_dice`
        // dice can show any one face, however far the bid raises.
        if !(1..=self.total_dice()).contains(&count) || !(1..=6).contains(&face) {
            return false;
        }
        match self.current_bid {
            None => true,
            Some(standing) => (count, face) > standing,
        }
    }

    /// The seat's most frequent face and how many of its dice show it
    /// (ties resolved to the lowest face). `seat` must be 0 or 1 internally.
    fn best_face(&self, seat: usize) -> (u8, u8) {
        let mut best = (1u8, 0u8);
        for face in 1..=6u8 {
            let own = self.face_count(seat as Seat, face);
            if own > best.1 {
                best = (face, own);
            }
        }
        best
    }
}

impl Rules for LiarsDice {
    type Move = LiarsMove;

    fn seats(&self) -> u8 {
        2
    }

    fn to_move(&self) -> Seat {
        self.to_move
    }

    fn legal_moves(&self, out: &mut Vec<LiarsMove>) {
        if self.outcome().is_over() {
            return;
        }
        for count in 1..=MAX_BID_COUNT {
            for face in 1..=6u8 {
                if self.bid_is_legal(count, face) {
                    out.push(LiarsMove::Bid { count, face });
                }
            }
        }
        if self.current_bid.is_some() {
            out.push(LiarsMove::Challenge);
        }
    }

    fn apply(&mut self, mv: LiarsMove) {
        if self.outcome().is_over() || !self.is_legal(mv) {
            return;
        }
        let seat = self.to_move;
        match mv {
            LiarsMove::Bid { count, face } => {
                self.current_bid = Some((count, face));
                self.last_bidder = Some(seat);
                self.pass_turn();
            }
            LiarsMove::Challenge => {
                let ((count, face), bidder_seat) = match (self.current_bid, self.last_bidder) {
                    (Some(bid), Some(bidder)) => (bid, bidder),
                    // `is_legal` already requires a standing bid; this is
                    // only a defensive exit for staged states.
                    _ => return,
                };
                let challenger = seat;
                // Reveal: did the bid hold up against every die in play?
                let actual = self.total_face_count(face);
                let loser = if actual >= count { challenger } else { bidder_seat };
                self.last_challenger = Some(challenger);
                let loser_index = loser as usize;
                self.dice_counts[loser_index] = self.dice_counts[loser_index].saturating_sub(1);
                self.current_bid = None;
                self.last_bidder = None;
                if self.dice_counts[loser_index] == 0 {
                    // Game over: the loser's dice are gone, the winner keeps
                    // the hand that was just revealed, and `to_move` stays
                    // on the winner (Pig pattern). No re-roll.
                    self.hands[loser_index].clear();
                    self.to_move = 1 - loser;
                } else {
                    // New round: the loser opens the bidding and every
                    // remaining die of both seats is re-rolled.
                    self.to_move = loser;
                    self.roll_round();
                }
            }
        }
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // `games_started == 0` is a plain reseed from `seed`. Restarts mix
        // the restart count in (Pig pattern) so a restarted game never deals
        // the identical dice.
        if games_started == 0 {
            Self::new(seed)
        } else {
            Self::new(derive_seed(seed, games_started))
        }
    }

    fn outcome(&self) -> Outcome {
        match (self.dice_counts[0], self.dice_counts[1]) {
            (0, 0) => Outcome::Draw,
            (0, _) => Outcome::Won(1),
            (_, 0) => Outcome::Won(0),
            _ => Outcome::Ongoing,
        }
    }

    fn is_legal(&self, mv: LiarsMove) -> bool {
        if self.outcome().is_over() {
            return false;
        }
        match mv {
            LiarsMove::Bid { count, face } => self.bid_is_legal(count, face),
            LiarsMove::Challenge => self.current_bid.is_some(),
        }
    }

    fn encode_move(&self, mv: LiarsMove) -> u32 {
        match mv {
            LiarsMove::Bid { count, face } => u32::from(count) * 8 + u32::from(face),
            LiarsMove::Challenge => MOVE_CHALLENGE,
        }
    }

    fn decode_move(&self, code: u32) -> Option<LiarsMove> {
        if code == MOVE_CHALLENGE {
            return Some(LiarsMove::Challenge);
        }
        // Bid codes run 9..=86 (count 10, face 6); anything above the range
        // (other than Challenge, handled above) cannot be a bid.
        if code > u32::from(MAX_BID_COUNT) * 8 + 6 {
            return None;
        }
        let count = (code / 8) as u8;
        let face = (code % 8) as u8;
        if (1..=MAX_BID_COUNT).contains(&count) && (1..=6).contains(&face) {
            Some(LiarsMove::Bid { count, face })
        } else {
            None
        }
    }
}

/// P(actual: at least `need` of `hidden` unseen dice show one given face),
/// each unseen die matching with probability 1/6 — a binomial tail sum.
fn prob_hidden_at_least(hidden: u8, need: u8) -> f64 {
    if need == 0 {
        return 1.0;
    }
    if need > hidden {
        return 0.0;
    }
    let n = f64::from(hidden);
    let mut total = 0.0f64;
    for k in need..=hidden {
        // Binomial coefficient C(hidden, k), built up multiplicatively.
        let mut comb = 1.0f64;
        for i in 1..=k {
            comb *= (f64::from(hidden - k + i)) / f64::from(i);
        }
        total += comb * (1.0f64 / 6.0).powf(f64::from(k)) * (5.0f64 / 6.0).powf(n - f64::from(k));
    }
    total
}

/// The smallest legal bid at or above `(count, face)` in (count, face)
/// order — i.e. the minimal raise that reaches the target bid. `None` when
/// no bid can (the standing bid is already the maximum, (10, 6)).
fn minimal_bid_at_least(game: &LiarsDice, count: u8, face: u8) -> Option<LiarsMove> {
    for c in 1..=MAX_BID_COUNT {
        for f in 1..=6u8 {
            if (c, f) >= (count, face) && game.bid_is_legal(c, f) {
                return Some(LiarsMove::Bid { count: c, face: f });
            }
        }
    }
    None
}

/// Picks a Liar's Dice move for the seat to move. Every difficulty only ever
/// returns a legal move; a finished game returns `None`.
///
/// - Easy: a random legal bid, and challenges a standing bid about one time
///   in ten regardless of the odds.
/// - Medium: estimates its best face from its own hand — own count of the
///   most frequent face plus the expected share of the hidden dice
///   (`hidden / 6`, rounded) — and raises minimally toward that estimate.
///   Challenges only bids that are impossible on the visible evidence: the
///   bid count exceeds its own copies of the face plus every hidden die.
/// - Hard: computes the exact binomial probability that the standing bid
///   holds given its own hand (`P(at least (bid − own) of the hidden dice
///   show the face)`) and challenges when that probability is below ~15%.
///   Otherwise it raises minimally toward the expected total of its best
///   face (own count plus `hidden / 6`, floored).
pub fn choose_move(
    game: &LiarsDice,
    difficulty: Difficulty,
    rng: &mut GameRng,
) -> Option<LiarsMove> {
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
    let fallback = |game: &LiarsDice, legal: &[LiarsMove]| -> LiarsMove {
        if game.current_bid.is_some() && legal.contains(&LiarsMove::Challenge) {
            LiarsMove::Challenge
        } else {
            legal[0]
        }
    };

    let seat = game.to_move as usize;
    let hidden = game.dice_counts[1 - seat];
    let bids: Vec<LiarsMove> =
        legal.iter().copied().filter(|mv| matches!(mv, LiarsMove::Bid { .. })).collect();

    let mv = match difficulty {
        Difficulty::Easy => {
            if game.current_bid.is_some()
                && legal.contains(&LiarsMove::Challenge)
                && rng.random_range(0u32..10u32) == 0
            {
                LiarsMove::Challenge
            } else if bids.is_empty() {
                LiarsMove::Challenge
            } else {
                bids[rng.random_range(0..bids.len())]
            }
        }
        Difficulty::Medium => {
            if let Some((count, face)) = game.current_bid {
                let own = u32::from(game.face_count(game.to_move, face));
                if u32::from(count) > own + u32::from(hidden) {
                    // Impossible even if every hidden die matched the face.
                    LiarsMove::Challenge
                } else {
                    let (face, own_best) = game.best_face(seat);
                    let expected_others = (f32::from(hidden) / 6.0).round() as u8;
                    let desired = (own_best + expected_others).clamp(1, MAX_BID_COUNT);
                    match minimal_bid_at_least(game, desired, face) {
                        Some(bid) => bid,
                        None => fallback(game, &legal),
                    }
                }
            } else {
                let (face, own_best) = game.best_face(seat);
                let expected_others = (f32::from(hidden) / 6.0).round() as u8;
                let desired = (own_best + expected_others).clamp(1, MAX_BID_COUNT);
                match minimal_bid_at_least(game, desired, face) {
                    Some(bid) => bid,
                    None => fallback(game, &legal),
                }
            }
        }
        Difficulty::Hard => {
            if let Some((count, face)) = game.current_bid {
                let own = game.face_count(game.to_move, face);
                let need = count.saturating_sub(own);
                if prob_hidden_at_least(hidden, need) < 0.15 {
                    LiarsMove::Challenge
                } else {
                    let (face, own_best) = game.best_face(seat);
                    let desired = (f64::from(own_best) + f64::from(hidden) / 6.0).floor() as u8;
                    let desired = desired.clamp(1, MAX_BID_COUNT);
                    match minimal_bid_at_least(game, desired, face) {
                        Some(bid) => bid,
                        None => fallback(game, &legal),
                    }
                }
            } else {
                let (face, own_best) = game.best_face(seat);
                let desired = (f64::from(own_best) + f64::from(hidden) / 6.0).floor() as u8;
                let desired = desired.clamp(1, MAX_BID_COUNT);
                match minimal_bid_at_least(game, desired, face) {
                    Some(bid) => bid,
                    None => fallback(game, &legal),
                }
            }
        }
    };

    // A strategy bug must never surface as an illegal move.
    Some(if legal.contains(&mv) { mv } else { fallback(game, &legal) })
}

impl AiPlayer for LiarsDice {
    fn choose_move(&self, difficulty: Difficulty, rng: &mut GameRng) -> LiarsMove {
        // A finished game has no move to choose; `Bid(1, 1)` is a harmless
        // dummy there (Session never asks once the outcome is over, and
        // would reject the move if it did).
        crate::games::liars_dice::choose_move(self, difficulty, rng)
            .unwrap_or(LiarsMove::Bid { count: 1, face: 1 })
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::rng::seeded;
    use crate::session::{SeatKind, Session};

    /// A game staged with explicit hands, standing bid and seat to move.
    /// Dice counts follow the hand sizes.
    fn staged(
        hand0: &[u8],
        hand1: &[u8],
        current_bid: Option<(u8, u8)>,
        last_bidder: Option<Seat>,
        to_move: Seat,
    ) -> LiarsDice {
        let mut g = LiarsDice::new(7);
        g.hands = [hand0.to_vec(), hand1.to_vec()];
        g.dice_counts = [hand0.len() as u8, hand1.len() as u8];
        g.current_bid = current_bid;
        g.last_bidder = last_bidder;
        g.last_challenger = None;
        g.to_move = to_move;
        g
    }

    fn bid(count: u8, face: u8) -> LiarsMove {
        LiarsMove::Bid { count, face }
    }

    #[test]
    fn new_game_five_dice_each_seat_zero_opens() {
        let g = LiarsDice::new(42);
        assert_eq!(g.seats(), 2);
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.dice_counts(), [5, 5]);
        assert_eq!(g.total_dice(), 10);
        assert_eq!(g.hand(0).len(), 5);
        assert_eq!(g.hand(1).len(), 5);
        assert!(g.hands().iter().flatten().all(|&die| (1..=6).contains(&die)));
        assert_eq!(g.current_bid(), None);
        assert_eq!(g.last_bidder(), None);
        assert_eq!(g.last_challenger(), None);
        assert_eq!(g.outcome(), Outcome::Ongoing);

        // Deterministic per seed; a different seed deals different dice.
        assert_eq!(g, LiarsDice::new(42));
        assert_eq!(g, LiarsDice::with_seed(42));
        assert_ne!(g.rng_state(), LiarsDice::new(43).rng_state());
    }

    #[test]
    fn opening_bid_minimum_and_no_challenge() {
        let g = LiarsDice::new(1);
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        // Every well-formed bid is legal as the opener; no challenge yet.
        assert_eq!(moves.len(), 60);
        assert!(moves.contains(&bid(1, 1)), "the minimum opening bid");
        assert!(moves.contains(&bid(10, 6)));
        assert!(!moves.contains(&LiarsMove::Challenge));
        assert!(g.is_legal(bid(1, 1)));
        assert!(!g.is_legal(LiarsMove::Challenge));
        // Out-of-range bids are never legal.
        assert!(!g.is_legal(bid(0, 1)));
        assert!(!g.is_legal(bid(1, 0)));
        assert!(!g.is_legal(bid(1, 7)));
        assert!(!g.is_legal(bid(11, 1)));
    }

    #[test]
    fn bids_must_strictly_increase() {
        // Seat 0 bid three 4s; seat 1 to move.
        let g = staged(&[4, 4, 2], &[4, 1, 5], Some((3, 4)), Some(0), 1);
        assert!(g.is_legal(bid(3, 5)), "same count, higher face");
        assert!(g.is_legal(bid(4, 1)), "higher count, any face");
        assert!(g.is_legal(bid(6, 6)), "the ceiling is the six dice in play");
        assert!(!g.is_legal(bid(7, 1)), "more of a face than dice in play is illegal");
        assert!(!g.is_legal(bid(10, 6)));
        assert!(!g.is_legal(bid(3, 4)), "an equal bid does not raise");
        assert!(!g.is_legal(bid(3, 3)), "same count, lower face");
        assert!(!g.is_legal(bid(2, 6)), "lower count, higher face");
        assert!(!g.is_legal(bid(1, 6)));
        assert!(g.is_legal(LiarsMove::Challenge), "a standing bid can be challenged");

        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.contains(&LiarsMove::Challenge));
        assert!(!moves.contains(&bid(3, 4)));
        assert!(moves.contains(&bid(3, 5)));
        assert!(moves.contains(&bid(4, 1)));

        // Applying a raise records the bidder and passes the turn.
        let mut g = g;
        g.apply(bid(3, 5));
        assert_eq!(g.current_bid(), Some((3, 5)));
        assert_eq!(g.last_bidder(), Some(1));
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.dice_counts(), [3, 3], "bidding never costs dice");
    }

    #[test]
    fn bid_count_cannot_exceed_dice_in_play() {
        // 3 vs 2 dice: five dice total, so no bid may claim more than five
        // of a face, however much it raises the standing (2, 4).
        let g = staged(&[4, 4, 2], &[4, 1], Some((2, 4)), Some(0), 1);
        assert_eq!(g.total_dice(), 5);
        assert!(g.is_legal(bid(5, 6)), "the maximum in-play count is legal");
        assert!(!g.is_legal(bid(6, 1)), "six of a face cannot exist among five dice");
        assert!(!g.is_legal(bid(10, 6)), "the two-full-hands ceiling no longer applies");
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(
            moves.iter().all(|mv| !matches!(mv, LiarsMove::Bid { count, .. } if *count > 5)),
            "legal moves never bid more than the dice in play"
        );

        // One die each: even the opening bid is capped at two.
        let g = staged(&[1], &[2], None, None, 0);
        assert!(g.is_legal(bid(2, 6)));
        assert!(!g.is_legal(bid(3, 1)), "three of a face among two dice is illegal");
    }

    #[test]
    fn challenge_bid_holds_challenger_loses_die_and_opens_next_round() {
        // Total 4s in play: two in seat 0's hand, one in seat 1's — the
        // standing bid of three 4s is exactly true.
        let mut g = staged(&[4, 4, 2], &[4, 1, 5], Some((3, 4)), Some(0), 1);
        let rng_before = g.rng_state();
        g.apply(LiarsMove::Challenge);

        assert_eq!(g.dice_counts(), [3, 2], "the challenger (seat 1) loses a die");
        assert_eq!(g.last_challenger(), Some(1));
        assert_eq!(g.current_bid(), None, "the resolved bid is cleared");
        assert_eq!(g.last_bidder(), None);
        assert_eq!(g.to_move(), 1, "the loser opens the next round");
        assert_eq!(g.outcome(), Outcome::Ongoing);
        // Both hands were re-rolled at the reduced counts.
        assert_eq!(g.hand(0).len(), 3);
        assert_eq!(g.hand(1).len(), 2);
        assert!(g.hands().iter().flatten().all(|&die| (1..=6).contains(&die)));
        assert_ne!(g.rng_state(), rng_before, "the re-roll advanced the dice RNG");
        // The new round opens fresh: any bid, no challenge against nothing.
        assert!(g.is_legal(bid(1, 1)));
        assert!(!g.is_legal(LiarsMove::Challenge));
    }

    #[test]
    fn challenge_bid_falls_bidder_loses_die_and_opens_next_round() {
        // Only one 4 in play, but the standing bid claims three 4s.
        let mut g = staged(&[4, 2, 2], &[1, 5, 6], Some((3, 4)), Some(0), 1);
        g.apply(LiarsMove::Challenge);

        assert_eq!(g.dice_counts(), [2, 3], "the bidder (seat 0) loses a die");
        assert_eq!(g.last_challenger(), Some(1));
        assert_eq!(g.current_bid(), None);
        assert_eq!(g.last_bidder(), None);
        assert_eq!(g.to_move(), 0, "the loser opens the next round");
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert_eq!(g.hand(0).len(), 2);
        assert_eq!(g.hand(1).len(), 3);
    }

    #[test]
    fn losing_last_die_wins_game_for_other_seat() {
        // Bid holds (two 4s in play); challenger seat 1 has one die and loses it.
        let mut g = staged(&[4, 4], &[1], Some((2, 4)), Some(0), 1);
        g.apply(LiarsMove::Challenge);
        assert_eq!(g.dice_counts(), [2, 0]);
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

        // Bid falls (no 4s in play); bidder seat 0 has one die and loses it.
        let mut g = staged(&[1], &[2, 3], Some((2, 4)), Some(0), 1);
        g.apply(LiarsMove::Challenge);
        assert_eq!(g.dice_counts(), [0, 2]);
        assert_eq!(g.outcome(), Outcome::Won(1));
        assert!(g.hand(0).is_empty());
    }

    #[test]
    fn illegal_apply_is_noop() {
        let mut g = LiarsDice::new(3);
        let before = g.clone();
        g.apply(LiarsMove::Challenge);
        assert_eq!(g, before, "challenging with no bid standing changes nothing");
        g.apply(bid(0, 1));
        assert_eq!(g, before, "an out-of-range bid changes nothing");

        let mut g = staged(&[4, 4, 2], &[4, 1, 5], Some((3, 4)), Some(0), 1);
        let before = g.clone();
        g.apply(bid(3, 4));
        assert_eq!(g, before, "a non-raising bid changes nothing");
        g.apply(bid(2, 6));
        assert_eq!(g, before);
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = LiarsDice::new(1);
        assert_eq!(g.encode_move(bid(1, 1)), 9);
        assert_eq!(g.encode_move(bid(3, 4)), 28);
        assert_eq!(g.encode_move(bid(10, 6)), 86);
        assert_eq!(g.encode_move(LiarsMove::Challenge), 255);
        assert_eq!(MOVE_CHALLENGE, 255);
        for count in 1..=10u8 {
            for face in 1..=6u8 {
                let mv = bid(count, face);
                assert_eq!(g.encode_move(mv), u32::from(count) * 8 + u32::from(face));
                assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv), "({count}, {face})");
            }
        }
        assert_eq!(g.decode_move(255), Some(LiarsMove::Challenge));
        // Face 0/7, count 0/11+, and everything at/above the bid range.
        for code in [0u32, 1, 8, 15, 16, 23, 87, 88, 254, 256, 2048, u32::MAX] {
            assert_eq!(g.decode_move(code), None, "code {code}");
        }
    }

    #[test]
    fn deterministic_replay_same_seed_same_log() {
        // Pure strategy from the position alone: raise minimally until the
        // standing count reaches 4, then challenge. Rounds end (dice drop),
        // so the game must finish well inside the guard.
        fn strategy(g: &LiarsDice) -> LiarsMove {
            match g.current_bid() {
                Some((count, _)) if count >= 4 => LiarsMove::Challenge,
                _ => {
                    let mut moves = Vec::new();
                    g.legal_moves(&mut moves);
                    // Once the rounds shrink, the maximum bid (total dice,
                    // face 6) can arrive below count 4; then the only legal
                    // move left is the challenge.
                    moves
                        .iter()
                        .copied()
                        .find(|mv| matches!(mv, LiarsMove::Bid { .. }))
                        .unwrap_or(LiarsMove::Challenge)
                }
            }
        }

        let mut first = LiarsDice::new(0xC0FFEE);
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
        assert!(log.contains(&LiarsMove::Challenge), "rounds resolved by challenges");

        // Replaying the move log on a fresh game with the same seed rebuilds
        // the identical state, including every mid-game re-roll.
        let mut replay = LiarsDice::new(0xC0FFEE);
        for &mv in &log {
            assert!(replay.is_legal(mv));
            replay.apply(mv);
        }
        assert_eq!(first, replay);
    }

    #[test]
    fn face_totals_count_both_hands() {
        let g = staged(&[4, 4, 2], &[4, 1, 5], None, None, 0);
        assert_eq!(g.face_count(0, 4), 2);
        assert_eq!(g.face_count(1, 4), 1);
        assert_eq!(g.total_face_count(4), 3);
        assert_eq!(g.total_face_count(6), 0);
        assert_eq!(g.face_count(2, 4), 0, "bad seat");
        assert_eq!(g.total_face_count(0), 0, "bad face");
    }

    #[test]
    fn ai_always_legal_all_difficulties() {
        for seed in 0..50u64 {
            let g = LiarsDice::new(seed);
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
        let g = staged(&[4, 4, 2, 1, 3], &[4, 1, 5, 6, 2], Some((4, 4)), Some(0), 1);
        for difficulty in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
            for seed in 0..10u64 {
                let mv = g.choose_move(difficulty, &mut seeded(seed));
                assert!(g.is_legal(mv), "{difficulty:?} seed {seed} chose {mv:?}");
            }
        }

        // Against the maximum bid (10, 6) the only legal move is Challenge.
        let g = staged(&[1, 2, 3, 4, 5], &[6, 1, 2, 3, 4], Some((10, 6)), Some(0), 1);
        for difficulty in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
            assert_eq!(g.choose_move(difficulty, &mut seeded(3)), LiarsMove::Challenge);
        }

        // Finished game: the free function has no move; the trait version
        // returns its dummy without panicking.
        let mut done = staged(&[4, 4], &[1], Some((2, 4)), Some(0), 1);
        done.apply(LiarsMove::Challenge);
        assert!(done.outcome().is_over());
        assert_eq!(choose_move(&done, Difficulty::Hard, &mut seeded(3)), None);
        assert_eq!(done.choose_move(Difficulty::Easy, &mut seeded(3)), bid(1, 1));
    }

    #[test]
    fn medium_challenges_impossible_bid_hard_challenges_unlikely_bid() {
        // Seat 1 (to move) holds no 4s. A bid of six 4s is impossible: even
        // if all five hidden dice were 4s the total would be five — Medium
        // challenges, and so does Hard (probability 0).
        let g = staged(&[2, 2, 3, 5, 6], &[1, 2, 3, 5, 6], Some((6, 4)), Some(0), 1);
        for seed in 0..10u64 {
            assert_eq!(
                g.choose_move(Difficulty::Medium, &mut seeded(seed)),
                LiarsMove::Challenge,
                "seed {seed}"
            );
        }
        assert_eq!(g.choose_move(Difficulty::Hard, &mut seeded(1)), LiarsMove::Challenge);

        // Three 4s from five hidden dice with none of its own: possible but
        // only ~3.5% likely. Hard (< 15%) challenges; Medium (not proven
        // impossible) raises instead.
        let g = staged(&[2, 2, 3, 5, 6], &[1, 2, 3, 5, 6], Some((3, 4)), Some(0), 1);
        for seed in 0..10u64 {
            assert_eq!(
                g.choose_move(Difficulty::Hard, &mut seeded(seed)),
                LiarsMove::Challenge,
                "seed {seed}"
            );
            let medium = g.choose_move(Difficulty::Medium, &mut seeded(seed));
            assert!(g.is_legal(medium), "seed {seed}");
            assert_ne!(medium, LiarsMove::Challenge, "seed {seed}");
        }

        // Own dice already cover the bid: probability 1, Hard never challenges.
        let g = staged(&[2, 2, 3, 5, 6], &[4, 4, 4, 1, 2], Some((3, 4)), Some(0), 1);
        for seed in 0..10u64 {
            let hard = g.choose_move(Difficulty::Hard, &mut seeded(seed));
            assert!(g.is_legal(hard), "seed {seed}");
            assert_ne!(hard, LiarsMove::Challenge, "seed {seed}");
        }
    }

    #[test]
    fn medium_and_hard_raise_toward_estimate() {
        // Seat 1 (to move) holds three 4s against a standing two 4s. Medium
        // estimates 3 own + round(5/6) = 4 fours and bids four 4s; Hard
        // floors the same expectation to 3 and raises minimally to three 4s.
        let g = staged(&[2, 2, 3, 5, 6], &[4, 4, 4, 1, 2], Some((2, 4)), Some(0), 1);
        for seed in 0..10u64 {
            assert_eq!(
                g.choose_move(Difficulty::Medium, &mut seeded(seed)),
                bid(4, 4),
                "seed {seed}"
            );
            assert_eq!(
                g.choose_move(Difficulty::Hard, &mut seeded(seed)),
                bid(3, 4),
                "seed {seed}"
            );
        }

        // Binomial tail sanity: need 3+ of 5 hidden dice at p = 1/6 ≈ 3.5%.
        let p = prob_hidden_at_least(5, 3);
        assert!(p > 0.03 && p < 0.04, "P(X>=3 of 5) = {p}");
        assert_eq!(prob_hidden_at_least(5, 0), 1.0);
        assert_eq!(prob_hidden_at_least(5, 6), 0.0);
    }

    #[test]
    fn fresh_state_reseeds_and_mixes_restarts() {
        let g = LiarsDice::new(9);
        let fresh0 = g.fresh_state(42, 0);
        assert_eq!(fresh0, LiarsDice::new(42), "games_started 0 is a plain reseed");
        let fresh1 = g.fresh_state(42, 1);
        let fresh2 = g.fresh_state(42, 2);
        assert_ne!(fresh1.rng_state(), fresh2.rng_state(), "each restart deals fresh dice");
        assert_ne!(fresh1.hands(), g.hands());
        assert_eq!(fresh1.dice_counts(), [5, 5]);
        assert_eq!(fresh1.current_bid(), None);
        assert_eq!(fresh1.to_move(), 0);
    }

    #[test]
    fn new_with_seats_only_takes_two() {
        assert_eq!(LiarsDice::new_with_seats(2).seats(), 2);
        assert_eq!(LiarsDice::new_with_seats(2), LiarsDice::new(DEFAULT_SEED));
        assert_eq!(LiarsDice::default(), LiarsDice::new(DEFAULT_SEED));
    }

    #[test]
    #[should_panic(expected = "liar's dice needs exactly 2 players")]
    fn new_with_seats_rejects_other_counts() {
        let _ = LiarsDice::new_with_seats(3);
    }

    #[test]
    fn session_ai_takes_its_turn_and_restart_resets() {
        let mut s = Session::new(
            LiarsDice::new(11),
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
        assert_eq!(s.state().dice_counts(), [5, 5]);
        assert_eq!(s.state().current_bid(), None);
        assert_eq!(s.to_move(), 0);
        assert_ne!(s.state().rng_state(), 11, "restart mixes a fresh dice stream");
    }
}
