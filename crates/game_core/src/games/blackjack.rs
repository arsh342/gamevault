//! Blackjack: one solo hand against an automated dealer.
//!
//! # Rules
//! - One seat (seat 0, the player). The dealer is not a seat: it plays
//!   automatically inside [`Rules::apply`] when the player stands, hits to
//!   21, busts, or is dealt a blackjack.
//! - The player is dealt two cards, the dealer two (the dealer's second
//!   card is the hole card, face down until the hand ends). The player then
//!   alternates between **Hit** (move code 0) and **Stand** (move code 1):
//!   - Hit draws one card. Going over 21 busts and loses the hand at once.
//!     Landing on exactly 21 auto-stands (the dealer plays in the same
//!     `apply`).
//!   - Stand ends the player's turn: the hole card is revealed and the
//!     dealer draws while its best total is under 17, standing on all 17s
//!     including soft 17.
//! - Settlement compares the best totals with aces counted 11 then demoted
//!   to 1: the higher non-busting total wins, a dealer bust is a player win,
//!   and equal totals are a **push** (`Outcome::Draw`) rather than a loss to
//!   the house. A dealt blackjack (21 with the first two cards) ends the
//!   hand at once: the dealer does not draw, so the blackjack beats a
//!   dealer 21 made with three or more cards and pushes only against a
//!   dealer blackjack. It is a normal win here, no 3:2 payout in this
//!   solo game.
//! - No splitting, doubling, or insurance, per the simplified rules.
//!
//! # Cards and the shoe
//! A card is one byte: `rank * 4 + suit`, rank 1–13 (1 = ace, 11 = jack,
//! 12 = queen, 13 = king) and suit 0–3 (0 = spades, 1 = hearts, 2 = diamonds,
//! 3 = clubs). The shoe is a single shuffled 52-card deck built once at
//! construction; [`Blackjack::drawn`] indexes the next card from the front.
//!
//! # Replay and the RNG
//! A hand is fully determined by the seed plus the Hit/Stand move log, so
//! the shuffle draws from a `u64` SplitMix64 state carried in the game state
//! (the same stepping and finaliser as [`crate::games::pig`]): the state is
//! advanced by the initial Fisher–Yates shuffle and then left untouched —
//! draws just advance the shoe pointer. `fresh_state` deals a new shoe from
//! a derived seed (WordHunch-style), so restarts never replay the same deal.

use crate::rng::{GameRng, derive_seed};
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};

/// Move code: take another card.
pub const MOVE_HIT: u8 = 0;
/// Move code: end the player's turn and let the dealer play.
pub const MOVE_STAND: u8 = 1;

/// Fixed seed for `Default`: games constructed without an explicit seed
/// (tests, defaults) still get a deterministic, non-degenerate shuffle.
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

/// Cards in the single-deck shoe.
pub const SHOE_SIZE: usize = 52;

/// Encodes a card as `rank * 4 + suit` (rank 1–13, suit 0–3).
pub fn encode_card(rank: u8, suit: u8) -> u8 {
    debug_assert!((1..=13).contains(&rank) && suit < 4, "bad card {rank}/{suit}");
    rank * 4 + suit
}

/// Decodes a card byte into `(rank, suit)`: rank 1–13, suit 0–3.
pub fn decode_card(card: u8) -> (u8, u8) {
    (card / 4, card % 4)
}

/// Rank of a card byte: 1 (ace) to 13 (king).
pub fn card_rank(card: u8) -> u8 {
    card / 4
}

/// Suit of a card byte: 0 (spades) to 3 (clubs).
pub fn card_suit(card: u8) -> u8 {
    card % 4
}

/// Best hand total and whether it is soft (an ace still counts as 11).
///
/// Face cards count 10. Aces start at 11 and demote to 1 (−10) one at a
/// time while the total busts; the hand is soft exactly when an ace remains
/// counted as 11 in the best total.
pub fn hand_value(cards: &[u8]) -> (u8, bool) {
    let mut total: u32 = 0;
    let mut aces_at_11: u32 = 0;
    for &card in cards {
        match card_rank(card) {
            1 => {
                total += 11;
                aces_at_11 += 1;
            }
            11..=13 => total += 10,
            rank => total += rank as u32,
        }
    }
    while total > 21 && aces_at_11 > 0 {
        total -= 10;
        aces_at_11 -= 1;
    }
    (total.min(u8::MAX as u32) as u8, aces_at_11 > 0)
}

/// True for a blackjack: 21 with exactly the first two cards.
pub fn is_blackjack(cards: &[u8]) -> bool {
    cards.len() == 2 && hand_value(cards).0 == 21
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

/// A fresh 52-card deck shuffled by Fisher–Yates over `state`, which the
/// shuffle advances (and leaves advanced, like Pig's dice state).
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

/// A single blackjack hand: seat 0 (the player) versus the automated dealer.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Blackjack {
    /// SplitMix64 state after the initial shuffle; carried so the position
    /// (seed + move log) rebuilds byte-for-byte, mirroring Pig. Draws read
    /// the shoe, never this state.
    rng_state: u64,
    /// The shuffled deck; `drawn` is the next card to deal from its front.
    shoe: [u8; SHOE_SIZE],
    drawn: usize,
    /// Player cards in deal order (first hit appended last).
    player: Vec<u8>,
    /// Dealer cards: `[0]` is the face-up upcard, `[1]` the hole card,
    /// then any cards the dealer drew once play settled.
    dealer: Vec<u8>,
    hole_hidden: bool,
    outcome: Outcome,
}

impl Default for Blackjack {
    fn default() -> Self {
        Self::new(DEFAULT_SEED)
    }
}

impl Blackjack {
    /// New hand from `seed`: shuffle a fresh shoe, then deal player, dealer
    /// (upcard), player, dealer (hole). A dealt player blackjack settles
    /// immediately (the dealer plays), so the returned state may already be
    /// over.
    pub fn new(seed: u64) -> Self {
        let mut rng_state = seed;
        let mut game = Self {
            rng_state,
            shoe: shuffled_shoe(&mut rng_state),
            drawn: 0,
            player: Vec::new(),
            dealer: Vec::new(),
            hole_hidden: true,
            outcome: Outcome::Ongoing,
        };
        game.rng_state = rng_state;
        for _ in 0..2 {
            if let Some(card) = game.draw_card() {
                game.player.push(card);
            }
            if let Some(card) = game.draw_card() {
                game.dealer.push(card);
            }
        }
        // A dealt 21 auto-stands, exactly like hitting to 21.
        if game.player_value() == 21 {
            game.play_dealer_and_settle();
        }
        game
    }

    /// Player cards, in deal order.
    pub fn player(&self) -> &[u8] {
        &self.player
    }

    /// Dealer cards, in deal order: upcard first, hole card second. The hole
    /// card is included even while [`Blackjack::dealer_hole_hidden`] is true;
    /// clients mask it visually from that flag.
    pub fn dealer(&self) -> &[u8] {
        &self.dealer
    }

    /// Whether the dealer's hole card is still face down.
    pub fn dealer_hole_hidden(&self) -> bool {
        self.hole_hidden
    }

    /// Best player total (see [`hand_value`]).
    pub fn player_value(&self) -> u8 {
        hand_value(&self.player).0
    }

    /// Whether the player's best total counts an ace as 11.
    pub fn player_soft(&self) -> bool {
        hand_value(&self.player).1
    }

    /// Dealer total of the visible cards: only the upcard while the hole is
    /// hidden, the full hand once revealed.
    pub fn dealer_value(&self) -> u8 {
        hand_value(self.visible_dealer()).0
    }

    /// Whether the dealer's visible total counts an ace as 11.
    pub fn dealer_soft(&self) -> bool {
        hand_value(self.visible_dealer()).1
    }

    /// The cards the dealer_value/dealer_soft accessors score.
    fn visible_dealer(&self) -> &[u8] {
        if self.hole_hidden && self.dealer.len() > 1 { &self.dealer[..1] } else { &self.dealer }
    }

    /// True once the hand has settled (win, loss, or push).
    pub fn is_over(&self) -> bool {
        self.outcome.is_over()
    }

    /// SplitMix64 state left behind by the initial shuffle.
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }

    /// Cards already dealt from the shoe.
    pub fn drawn(&self) -> usize {
        self.drawn
    }

    fn draw_card(&mut self) -> Option<u8> {
        let card = *self.shoe.get(self.drawn)?;
        self.drawn += 1;
        Some(card)
    }

    /// Reveal the hole card, draw to all 17s, and settle the hand.
    /// A player blackjack skips the draw entirely: the hand is already
    /// decided (win, or push against a dealer blackjack at 21).
    fn play_dealer_and_settle(&mut self) {
        self.hole_hidden = false;
        while !is_blackjack(&self.player) && hand_value(&self.dealer).0 < 17 {
            match self.draw_card() {
                Some(card) => self.dealer.push(card),
                // Shoe exhausted (only reachable with a staged shoe): settle
                // on the totals as they stand rather than panic.
                None => break,
            }
        }
        let player = hand_value(&self.player).0;
        let dealer = hand_value(&self.dealer).0;
        self.outcome = if dealer > 21 || player > dealer {
            Outcome::Won(0)
        } else if player < dealer {
            Outcome::Lost(0)
        } else {
            Outcome::Draw
        };
    }
}

impl Rules for Blackjack {
    /// 0 = Hit, 1 = Stand (see [`MOVE_HIT`] / [`MOVE_STAND`]).
    type Move = u8;

    fn seats(&self) -> u8 {
        1
    }

    fn to_move(&self) -> Seat {
        0
    }

    fn legal_moves(&self, out: &mut Vec<u8>) {
        if self.outcome.is_over() {
            return;
        }
        // Hitting on 21 is never offered; such a hand stands instead (in
        // normal play `apply` auto-stands on 21, so this only guards
        // staged states).
        if self.player_value() < 21 {
            out.push(MOVE_HIT);
        }
        out.push(MOVE_STAND);
    }

    fn apply(&mut self, mv: u8) {
        if self.outcome.is_over() || !self.is_legal(mv) {
            return;
        }
        debug_assert!(self.is_legal(mv), "illegal blackjack move {mv} in {self:?}");
        match mv {
            MOVE_HIT => match self.draw_card() {
                Some(card) => {
                    self.player.push(card);
                    let value = self.player_value();
                    if value > 21 {
                        // Bust ends the hand at once; the hole is revealed.
                        self.hole_hidden = false;
                        self.outcome = Outcome::Lost(0);
                    } else if value == 21 {
                        self.play_dealer_and_settle();
                    }
                }
                // Shoe exhausted: settle as a stand rather than panic.
                None => self.play_dealer_and_settle(),
            },
            MOVE_STAND => self.play_dealer_and_settle(),
            _ => debug_assert!(false, "unknown blackjack move {mv}"),
        }
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // `games_started == 0` is a plain reseed from `seed`. Restarts mix
        // the restart count in (WordHunch-style, trying successive streams
        // until the deal differs) so a restart never replays the same hand.
        if games_started == 0 {
            return Self::new(seed);
        }
        for attempt in 0..1000u64 {
            let candidate = Self::new(derive_seed(
                seed,
                games_started.wrapping_mul(1000).wrapping_add(attempt),
            ));
            if candidate.player != self.player || candidate.dealer != self.dealer {
                return candidate;
            }
        }
        Self::new(derive_seed(seed, games_started))
    }

    fn outcome(&self) -> Outcome {
        self.outcome
    }

    fn is_legal(&self, mv: u8) -> bool {
        if self.outcome.is_over() {
            return false;
        }
        match mv {
            MOVE_HIT => self.player_value() < 21,
            MOVE_STAND => true,
            _ => false,
        }
    }

    fn encode_move(&self, mv: u8) -> u32 {
        mv as u32
    }

    fn decode_move(&self, code: u32) -> Option<u8> {
        match code {
            0 => Some(MOVE_HIT),
            1 => Some(MOVE_STAND),
            _ => None,
        }
    }
}

impl AiPlayer for Blackjack {
    // Blackjack is solo (the dealer plays inside `apply`), so there is no AI
    // seat. Return a legal move rather than panicking if a generic session
    // ever asks; the FFI layer never offers an AI seat for this game.
    fn choose_move(&self, _difficulty: Difficulty, _rng: &mut GameRng) -> u8 {
        let mut moves = Vec::new();
        self.legal_moves(&mut moves);
        moves.first().copied().unwrap_or(MOVE_STAND)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn card(rank: u8, suit: u8) -> u8 {
        encode_card(rank, suit)
    }

    /// A game staged mid-hand: `player`/`dealer` as dealt, and `upcoming`
    /// as the next cards off the shoe (front first). The rest of the shoe
    /// keeps the remaining deck cards in rank/suit order.
    fn staged(player: &[u8], dealer: &[u8], upcoming: &[u8]) -> Blackjack {
        let mut g = Blackjack::new(7);
        g.player = player.to_vec();
        g.dealer = dealer.to_vec();
        g.hole_hidden = true;
        g.outcome = Outcome::Ongoing;
        let mut shoe = Vec::with_capacity(SHOE_SIZE);
        shoe.extend_from_slice(upcoming);
        for rank in 1..=13u8 {
            for suit in 0..4u8 {
                let c = card(rank, suit);
                if !upcoming.contains(&c) {
                    shoe.push(c);
                }
            }
        }
        assert_eq!(shoe.len(), SHOE_SIZE);
        g.shoe.copy_from_slice(&shoe);
        g.drawn = 0;
        g
    }

    #[test]
    fn card_encode_decode_round_trip() {
        assert_eq!(encode_card(1, 0), 4);
        assert_eq!(encode_card(13, 3), 55);
        for rank in 1..=13u8 {
            for suit in 0..4u8 {
                let c = encode_card(rank, suit);
                assert_eq!(decode_card(c), (rank, suit), "card {c}");
                assert_eq!(card_rank(c), rank);
                assert_eq!(card_suit(c), suit);
            }
        }
        // The whole deck is 52 distinct bytes.
        let mut deck: Vec<u8> =
            (1..=13u8).flat_map(|r| (0..4u8).map(move |s| encode_card(r, s))).collect();
        deck.sort_unstable();
        deck.dedup();
        assert_eq!(deck.len(), SHOE_SIZE);
    }

    #[test]
    fn hand_values_soft_and_hard_aces() {
        let cases: &[(&[u8], u8, bool)] = &[
            (&[], 0, false),
            (&[card(1, 0)], 11, true),                          // lone ace
            (&[card(1, 0), card(13, 1)], 21, true),             // blackjack
            (&[card(1, 0), card(6, 1)], 17, true),              // soft 17
            (&[card(1, 0), card(1, 1)], 12, true),              // AA = 11+1
            (&[card(1, 0), card(1, 1), card(9, 2)], 21, true),  // 11+1+9
            (&[card(1, 0), card(6, 1), card(9, 2)], 16, false), // ace demoted
            (&[card(1, 0), card(1, 1), card(1, 2), card(9, 3)], 12, false),
            (&[card(10, 0), card(6, 1), card(8, 2)], 24, false), // bust
            (&[card(13, 0), card(12, 1)], 20, false),            // K+Q
            (&[card(11, 0), card(12, 1), card(13, 2)], 30, false), // faces bust
            (&[card(5, 0), card(5, 1), card(5, 2), card(6, 3)], 21, false),
        ];
        for &(cards, total, soft) in cases {
            assert_eq!(hand_value(cards), (total, soft), "cards {cards:?}");
        }
        assert!(is_blackjack(&[card(1, 0), card(13, 1)]));
        assert!(
            !is_blackjack(&[card(1, 0), card(6, 1), card(4, 2)]),
            "21 in 3 cards is not blackjack"
        );
        assert!(!is_blackjack(&[card(10, 0), card(12, 1)]));
    }

    #[test]
    fn deal_is_deterministic_and_the_shoe_is_a_full_deck() {
        let a = Blackjack::new(42);
        let b = Blackjack::new(42);
        assert_eq!(a, b, "same seed must deal the same hand");
        assert_eq!(a.player().len(), 2);
        assert_eq!(a.dealer().len(), 2);
        assert_eq!(a.drawn(), 4);
        assert_eq!(a.seats(), 1);
        assert_eq!(a.to_move(), 0);

        let mut shoe = a.shoe.to_vec();
        shoe.sort_unstable();
        let mut deck: Vec<u8> =
            (1..=13u8).flat_map(|r| (0..4u8).map(move |s| encode_card(r, s))).collect();
        deck.sort_unstable();
        assert_eq!(shoe, deck, "shoe is exactly one 52-card deck");

        // Dealt cards come off the front of the shoe, player/dealer/upcard first.
        let dealt: Vec<u8> = [a.player()[0], a.dealer()[0], a.player()[1], a.dealer()[1]].to_vec();
        assert_eq!(&a.shoe[..4], dealt.as_slice());

        // A different seed (almost certainly) deals a different shoe.
        assert_ne!(Blackjack::new(43).shoe, a.shoe);
    }

    #[test]
    fn hole_card_hidden_until_settlement_and_visible_value_excludes_it() {
        let mut g = staged(
            &[card(10, 0), card(9, 1)], // player 19
            &[card(10, 2), card(8, 3)], // dealer upcard 10, hole 8
            &[card(2, 0)],
        );
        assert!(g.dealer_hole_hidden());
        assert_eq!(g.player_value(), 19);
        assert_eq!(g.dealer_value(), 10, "only the upcard counts while hidden");

        g.apply(MOVE_STAND);
        assert!(!g.dealer_hole_hidden());
        assert_eq!(g.dealer_value(), 18, "full dealer total once revealed");
        assert_eq!(g.dealer().len(), 2, "dealer stands on 18, draws nothing");
        assert_eq!(g.outcome(), Outcome::Won(0));
    }

    #[test]
    fn legal_moves_hit_and_stand_only_while_ongoing() {
        let mut g = staged(&[card(10, 0), card(6, 1)], &[card(9, 2), card(7, 3)], &[card(3, 0)]);
        assert!(g.is_legal(MOVE_HIT));
        assert!(g.is_legal(MOVE_STAND));
        assert!(!g.is_legal(2));
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert_eq!(moves, vec![MOVE_HIT, MOVE_STAND]);

        g.apply(MOVE_STAND);
        assert!(g.is_over());
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.is_empty());
        assert!(!g.is_legal(MOVE_HIT));
        assert!(!g.is_legal(MOVE_STAND));
        let settled = g.clone();
        g.apply(MOVE_HIT);
        assert_eq!(g, settled, "applying after settlement is a no-op");
    }

    #[test]
    fn hit_busts_and_loses_immediately_revealing_the_hole() {
        let mut g = staged(
            &[card(10, 0), card(6, 1)], // 16
            &[card(10, 2), card(7, 3)],
            &[card(13, 0)], // king busts the player to 26
        );
        g.apply(MOVE_HIT);
        assert_eq!(g.player_value(), 26);
        assert_eq!(g.outcome(), Outcome::Lost(0));
        assert!(!g.dealer_hole_hidden(), "bust reveals the hole card");
        assert_eq!(g.dealer().len(), 2, "dealer never plays after a bust");
        assert_eq!(g.drawn(), 1, "only the busting card was drawn");
    }

    #[test]
    fn hit_to_21_auto_stands_and_dealer_plays() {
        let mut g = staged(
            &[card(10, 0), card(5, 1)], // 15
            &[card(10, 2), card(6, 3)], // dealer 16, must draw
            &[card(6, 0), card(3, 1)],  // hit → 21; dealer draws → 19
        );
        g.apply(MOVE_HIT);
        assert_eq!(g.player_value(), 21);
        assert!(g.is_over(), "21 auto-stands inside the same apply");
        assert!(!g.dealer_hole_hidden());
        assert_eq!(g.dealer().len(), 3, "dealer drew one card to 19");
        assert_eq!(g.dealer_value(), 19);
        assert_eq!(g.outcome(), Outcome::Won(0));
    }

    #[test]
    fn stand_dealer_draws_to_17_and_busts() {
        let mut g = staged(
            &[card(10, 0), card(9, 1)], // player 19
            &[card(10, 2), card(6, 3)], // dealer 16
            &[card(13, 2)],             // dealer draws a king → 26
        );
        g.apply(MOVE_STAND);
        assert_eq!(g.dealer().len(), 3);
        assert_eq!(g.dealer_value(), 26);
        assert_eq!(g.outcome(), Outcome::Won(0), "dealer bust is a player win");
    }

    #[test]
    fn dealer_stands_on_soft_17() {
        let mut g = staged(
            &[card(10, 0), card(8, 1)], // player 18
            &[card(1, 2), card(6, 3)],  // dealer A+6, soft 17
            &[card(2, 0)],
        );
        assert_eq!(hand_value(g.dealer()), (17, true));
        g.apply(MOVE_STAND);
        assert_eq!(g.dealer().len(), 2, "soft 17 stands without drawing");
        assert_eq!(g.outcome(), Outcome::Won(0), "18 beats soft 17");
    }

    #[test]
    fn settlement_win_lose_and_push() {
        // Dealer higher: player loses.
        let mut lose = staged(
            &[card(10, 0), card(7, 1)], // 17
            &[card(10, 2), card(9, 3)], // 19
            &[card(2, 0)],
        );
        lose.apply(MOVE_STAND);
        assert_eq!(lose.outcome(), Outcome::Lost(0));

        // Equal totals push.
        let mut push = staged(
            &[card(10, 0), card(12, 1)], // 20
            &[card(13, 2), card(11, 3)], // 20
            &[card(2, 0)],
        );
        push.apply(MOVE_STAND);
        assert_eq!(push.outcome(), Outcome::Draw, "ties push, friendlier than losing to the house");
        assert!(push.is_over());

        // Player higher without the dealer drawing: player wins.
        let mut win = staged(
            &[card(1, 0), card(9, 1)],  // soft 20
            &[card(10, 2), card(8, 3)], // 18
            &[card(2, 0)],
        );
        win.apply(MOVE_STAND);
        assert_eq!(win.outcome(), Outcome::Won(0));
    }

    #[test]
    fn dealt_blackjack_settles_immediately_as_a_normal_win_or_push() {
        // Find a seed dealing the player 21 with two cards (about 1 in 21).
        let seed = (0..10_000u64)
            .find(|&s| is_blackjack(Blackjack::new(s).player()))
            .expect("some seed deals a player blackjack");
        let g = Blackjack::new(seed);
        assert!(is_blackjack(g.player()));
        assert!(g.is_over(), "dealt blackjack auto-stands at construction");
        assert!(!g.dealer_hole_hidden());
        assert_eq!(g.dealer().len(), 2, "dealer never draws against a player blackjack");
        if is_blackjack(g.dealer()) {
            assert_eq!(g.outcome(), Outcome::Draw, "both blackjack pushes");
        } else {
            assert_eq!(
                g.outcome(),
                Outcome::Won(0),
                "blackjack beats any non-blackjack dealer hand, got {:?}",
                g.outcome()
            );
        }
    }

    #[test]
    fn player_blackjack_dealer_does_not_draw() {
        // Player blackjack against dealer 16: standard rules end the hand
        // as a player win (3:2 in casino play; a normal win here). The
        // dealer must not draw the 5♠ to 21 and turn the win into a push.
        let mut g = staged(
            &[card(1, 0), card(13, 1)], // player blackjack
            &[card(10, 2), card(6, 3)], // dealer 16, would draw to 21
            &[card(5, 0)],
        );
        g.apply(MOVE_STAND);
        assert_eq!(g.dealer().len(), 2, "dealer never draws against a player blackjack");
        assert_eq!(g.outcome(), Outcome::Won(0), "blackjack beats a three-card 21");

        // Both blackjack: the one push case, dealer still draws nothing.
        let mut both =
            staged(&[card(1, 0), card(13, 1)], &[card(1, 2), card(12, 3)], &[card(5, 0)]);
        both.apply(MOVE_STAND);
        assert_eq!(both.dealer().len(), 2);
        assert_eq!(both.outcome(), Outcome::Draw, "blackjack vs blackjack pushes");
    }

    #[test]
    fn hit_on_21_apply_is_a_noop() {
        // A staged 21 (auto-stand normally prevents staging it): Hit is
        // illegal and `apply` must refuse it, not draw into a bust.
        let mut g = staged(
            &[card(10, 0), card(5, 1), card(6, 2)], // 21 in three cards
            &[card(10, 2), card(7, 3)],
            &[card(2, 0)],
        );
        assert!(!g.is_legal(MOVE_HIT));
        let before = g.clone();
        g.apply(MOVE_HIT);
        assert_eq!(g, before);
        g.apply(99);
        assert_eq!(g, before, "unknown move codes are no-ops too");
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = Blackjack::new(1);
        assert_eq!(g.encode_move(MOVE_HIT), 0);
        assert_eq!(g.encode_move(MOVE_STAND), 1);
        for mv in [MOVE_HIT, MOVE_STAND] {
            assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv));
        }
        assert_eq!(g.decode_move(2), None);
        assert_eq!(g.decode_move(u32::MAX), None);
        let mut codes = Vec::new();
        g.legal_move_codes(&mut codes);
        if g.is_over() {
            assert!(codes.is_empty());
        } else {
            assert_eq!(codes, vec![0, 1]);
        }
    }

    #[test]
    fn deterministic_replay_same_seed_same_moves_same_state() {
        fn strategy(g: &Blackjack) -> u8 {
            if g.player_value() < 15 { MOVE_HIT } else { MOVE_STAND }
        }

        let mut first = Blackjack::new(0xC0FFEE);
        let mut moves = Vec::new();
        for _ in 0..10_000 {
            if first.is_over() {
                break;
            }
            let mv = strategy(&first);
            assert!(first.is_legal(mv));
            moves.push(mv);
            first.apply(mv);
        }
        assert!(first.is_over(), "scripted hand should settle");

        let mut replay = Blackjack::new(0xC0FFEE);
        for &mv in &moves {
            assert!(replay.is_legal(mv));
            replay.apply(mv);
        }
        assert_eq!(first, replay);
    }

    #[test]
    fn fresh_state_reseeds_and_restarts_deal_a_new_hand() {
        let g = Blackjack::new(9);
        let fresh0 = g.fresh_state(42, 0);
        assert_eq!(fresh0, Blackjack::new(42), "games_started 0 is a plain reseed");
        let fresh1 = g.fresh_state(42, 1);
        let fresh2 = g.fresh_state(42, 2);
        assert_ne!(fresh1.shoe, fresh2.shoe, "each restart shuffles a new shoe");
        assert_ne!(fresh1.shoe, g.shoe);
        // Not the identical deal as the game it restarts from.
        assert!(fresh1.player != g.player || fresh1.dealer != g.dealer);
    }

    #[test]
    fn exhausted_shoe_settles_instead_of_panicking() {
        let mut g = staged(
            &[card(2, 0), card(3, 1)],  // 5, wants to hit…
            &[card(10, 2), card(6, 3)], // dealer 16 also wants cards
            &[],
        );
        g.drawn = SHOE_SIZE;
        assert!(g.is_over() || g.is_legal(MOVE_HIT));
        g.apply(MOVE_HIT);
        assert!(g.is_over(), "no card to draw settles the hand as a stand");
        assert!(!g.player().is_empty());
    }
}
