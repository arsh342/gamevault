//! Crazy Eights. Match the discard top by suit or rank, or play an 8.
//!
//! # Rules
//! - Two seats; seat 0 moves first. Each seat is dealt 7 cards; the rest of
//!   the deck is the draw pile and one starter card is flipped to the
//!   discard pile (a starter 8 is buried at the far end of the shoe and the
//!   next card flipped, repeatedly — a real deck has at most four 8s, so
//!   this terminates). The suit to match starts as the starter's suit.
//! - On a turn you may **play** any card that matches the discard top by
//!   suit, matches the top card's rank, or is an 8. Eights are wild: playing
//!   one chooses the new suit to match, in the same move. Playing a non-8
//!   must name its own suit as the suit to match next.
//! - You may only **draw** when you hold no playable card, and the drawn
//!   card is *not* played this turn — the turn passes after drawing.
//! - If the draw pile runs out mid-draw, the discard pile (except its top
//!   card) is shuffled back into the draw pile. If no draw is possible at
//!   all and you cannot play, you **pass**.
//! - Emptying your hand wins. If neither seat can play or draw (both are
//!   reduced to passing), the seat with fewer cards wins; equal hands draw.
//! - No draw penalties for 8s (no +2/+4) and no jokers.
//!
//! # Moves
//! [`CrazyMove::Play`] encodes as `card * 4 + chosen_suit`, where `card` is
//! the card byte (`rank * 4 + suit`, rank 1–13 — see
//! [`crate::games::blackjack`]) and `chosen_suit` is 0–3: codes 16–223.
//! [`CrazyMove::Draw`] is code 1000 and [`CrazyMove::Pass`] is code 1001.
//! `decode_move` accepts exactly those ranges; the suit in hand and the
//! match rules are checked by legality, not by decoding.
//!
//! # Cards, replay and the RNG
//! A card is one byte: `rank * 4 + suit`, rank 1–13 (1 = ace, 11 = jack,
//! 12 = queen, 13 = king), suit 0–3 (0 = spades, 1 = hearts, 2 = diamonds,
//! 3 = clubs) — the Blackjack convention, reused verbatim via
//! `card_rank`/`card_suit`/`encode_card`. Hands are kept sorted by
//! (suit, rank).
//!
//! The deck is shuffled once at construction over a `u64` SplitMix64 state
//! carried in the game state (the same stepping as
//! [`crate::games::pig`]/[`crate::games::blackjack`]). Play consumes no RNG
//! except the discard reshuffle, which shuffles with that same carried
//! state, so a seed plus the move log always rebuilds the position
//! byte-for-byte. `last_played` is updated only by a Play; Draw and Pass
//! leave it unchanged.

use crate::games::blackjack::{card_rank, card_suit, encode_card};
use crate::rng::{GameRng, derive_seed};
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};
use rand::RngExt;

/// Fixed seed for `Default`: games constructed without an explicit seed
/// (tests, defaults) still get a deterministic, non-degenerate shuffle.
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

/// Cards in the single deck.
pub const DECK_SIZE: usize = 52;
/// Cards dealt to each seat.
pub const HAND_SIZE: usize = 7;

/// Move code: draw a card (only legal with no playable card).
pub const MOVE_DRAW: u32 = 1000;
/// Move code: pass the turn (only legal when neither play nor draw exists).
pub const MOVE_PASS: u32 = 1001;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub enum CrazyMove {
    /// Play `card` (a card byte in the mover's hand), naming `suit` as the
    /// new suit to match. For an 8 any suit 0–3 may be named; for any other
    /// card `suit` must be the card's own suit. Encodes as `card*4 + suit`.
    Play { card: u8, suit: u8 },
    /// Draw the top card of the draw pile (reshuffling the discard pile into
    /// it first if needed), then pass the turn. The drawn card is not
    /// played this turn. Code 1000.
    Draw,
    /// Pass the turn. Only legal with no playable card and no possible draw.
    /// Code 1001.
    Pass,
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
/// advances (Blackjack's `shuffled_shoe` pattern, over a slice).
fn fisher_yates(state: &mut u64, cards: &mut [u8]) {
    for i in (1..cards.len()).rev() {
        let j = (splitmix_next(state) % (i as u64 + 1)) as usize;
        cards.swap(i, j);
    }
}

/// A fresh 52-card deck shuffled by Fisher–Yates over `state`.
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

/// Cards are kept sorted by (suit, rank) so hands render and compare stably.
fn sort_hand(hand: &mut [u8]) {
    hand.sort_by_key(|&card| (card_suit(card), card_rank(card)));
}

/// A game of Crazy Eights for two seats.
#[derive(Clone, Debug, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
pub struct CrazyEights {
    /// Seat cards, each hand sorted by (suit, rank).
    hands: [Vec<u8>; 2],
    /// Undrawn cards; drawn with `pop()` (the end is the top).
    draw_pile: Vec<u8>,
    /// Played cards in play order; the last element is the top card.
    discard_pile: Vec<u8>,
    /// Suit the next play must match (or any 8 beats it).
    active_suit: u8,
    /// Card byte of the most recent Play, if any (Draw/Pass don't clear it).
    last_played: Option<u8>,
    /// SplitMix64 state after the deal shuffle; advanced only by reshuffles.
    rng_state: u64,
    to_move: Seat,
}

impl Default for CrazyEights {
    fn default() -> Self {
        Self::new(DEFAULT_SEED)
    }
}

impl CrazyEights {
    /// New game from `seed`: shuffle the deck, deal 7 cards to each seat
    /// (from the front of the shoe, alternating), then flip a starter from
    /// the front of the remaining shoe, burying any 8s at the far end and
    /// flipping the next card. The rest is the draw pile.
    pub fn new(seed: u64) -> Self {
        let mut rng_state = seed;
        let deck = shuffled_deck(&mut rng_state);

        let mut hands: [Vec<u8>; 2] = [Vec::new(), Vec::new()];
        for i in 0..2 * HAND_SIZE {
            hands[i % 2].push(deck[i]);
        }
        sort_hand(&mut hands[0]);
        sort_hand(&mut hands[1]);

        let mut rest: Vec<u8> = deck[2 * HAND_SIZE..].to_vec();
        // Flip the starter from the front; bury 8s at the far end. Bounded
        // in practice by the deck's four 8s (at most four can be in `rest`,
        // and the other 34+ cards are not 8s).
        let starter = loop {
            let card = rest.remove(0);
            if card_rank(card) != 8 {
                break card;
            }
            rest.push(card);
        };
        let active_suit = card_suit(starter);

        Self {
            hands,
            draw_pile: rest,
            discard_pile: vec![starter],
            active_suit,
            last_played: None,
            rng_state,
            to_move: 0,
        }
    }

    /// Cards held by `seat`, sorted by (suit, rank) (empty for a bad seat).
    pub fn hand(&self, seat: Seat) -> &[u8] {
        match self.hands.get(seat as usize) {
            Some(hand) => hand,
            None => &[],
        }
    }

    /// Cards remaining per seat: `[seat0, seat1]`.
    pub fn hand_counts(&self) -> [u8; 2] {
        [self.hands[0].len() as u8, self.hands[1].len() as u8]
    }

    /// The discard top card.
    pub fn top_card(&self) -> u8 {
        // The discard pile is never empty in play (it starts with the
        // starter and reshuffles keep the top), so 0 is unreachable.
        self.discard_pile.last().copied().unwrap_or(0)
    }

    /// The suit the next play must match (0–3).
    pub fn active_suit(&self) -> u8 {
        self.active_suit
    }

    /// Cards left in the draw pile.
    pub fn pond_count(&self) -> u8 {
        self.draw_pile.len() as u8
    }

    /// The most recently played card byte, if any card has been played.
    pub fn last_played(&self) -> Option<u8> {
        self.last_played
    }

    /// SplitMix64 state left behind by the deal shuffle (advanced only by
    /// reshuffles).
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }

    /// Whether `card` may be played on the current discard top: it matches
    /// the active suit, matches the top card's rank, or is an 8. This is
    /// seat-independent (hand membership and the suit rule are legality
    /// checks on top of it).
    pub fn is_playable(&self, card: u8) -> bool {
        card_suit(card) == self.active_suit
            || card_rank(card) == card_rank(self.top_card())
            || card_rank(card) == 8
    }

    /// Cards in `seat`'s hand that [`CrazyEights::is_playable`] accepts, in
    /// hand order.
    fn playable_cards(&self, seat: usize) -> Vec<u8> {
        self.hands[seat].iter().copied().filter(|&card| self.is_playable(card)).collect()
    }

    /// Whether a draw is possible right now, counting a discard reshuffle:
    /// the draw pile is non-empty, or the discard pile holds at least two
    /// cards (top plus something to recycle).
    fn can_draw(&self) -> bool {
        !self.draw_pile.is_empty() || self.discard_pile.len() >= 2
    }

    /// Whether `seat` is stuck: no playable card and no possible draw, so
    /// its only legal move is Pass. (Two stuck seats end the game — see
    /// [`Rules::outcome`] — so unlimited passing never loops.)
    fn seat_is_stuck(&self, seat: usize) -> bool {
        self.playable_cards(seat).is_empty() && !self.can_draw()
    }

    fn pass_turn(&mut self) {
        self.to_move = (self.to_move + 1) % 2;
    }

    /// Shuffle the discard pile minus its top card into a fresh draw pile.
    /// Returns `false` (changing nothing) when the discard pile has at
    /// most the top card.
    fn reshuffle_discard_into_draw_pile(&mut self) -> bool {
        if self.discard_pile.len() < 2 {
            return false;
        }
        let top = *self.discard_pile.last().expect("discard pile has a top card");
        let mut rest: Vec<u8> = self.discard_pile[..self.discard_pile.len() - 1].to_vec();
        fisher_yates(&mut self.rng_state, &mut rest);
        self.draw_pile = rest;
        self.discard_pile = vec![top];
        true
    }

    /// The suit an 8 should name: the most frequent suit in `seat`'s hand
    /// *after* playing `eight`, ties broken toward the first (lowest) suit.
    fn majority_suit_after(&self, seat: usize, eight: u8) -> u8 {
        let mut counts = [0u8; 4];
        for &card in &self.hands[seat] {
            if card != eight {
                counts[card_suit(card) as usize] += 1;
            }
        }
        let mut best = 0u8;
        for suit in 1..4u8 {
            if counts[suit as usize] > counts[best as usize] {
                best = suit;
            }
        }
        best
    }

    /// Medium/Hard eight play: the first playable 8 in hand order, naming
    /// its majority suit. Caller guarantees one exists.
    fn play_eight(&self, seat: usize, playables: &[u8]) -> CrazyMove {
        let card = playables
            .iter()
            .copied()
            .find(|&c| card_rank(c) == 8)
            .expect("caller guarantees a playable 8");
        CrazyMove::Play { card, suit: self.majority_suit_after(seat, card) }
    }
}

impl Rules for CrazyEights {
    type Move = CrazyMove;

    fn seats(&self) -> u8 {
        2
    }

    fn to_move(&self) -> Seat {
        self.to_move
    }

    fn legal_moves(&self, out: &mut Vec<CrazyMove>) {
        if self.outcome().is_over() {
            return;
        }
        let seat = self.to_move as usize;
        let playables = self.playable_cards(seat);
        if !playables.is_empty() {
            for card in playables {
                if card_rank(card) == 8 {
                    // An 8 is four distinct moves: one per chosen suit.
                    for suit in 0..4u8 {
                        out.push(CrazyMove::Play { card, suit });
                    }
                } else {
                    out.push(CrazyMove::Play { card, suit: card_suit(card) });
                }
            }
        } else if self.can_draw() {
            out.push(CrazyMove::Draw);
        } else {
            out.push(CrazyMove::Pass);
        }
    }

    fn apply(&mut self, mv: CrazyMove) {
        if self.outcome().is_over() || !self.is_legal(mv) {
            return;
        }
        debug_assert!(self.is_legal(mv), "illegal crazy eights move {mv:?} in {self:?}");
        let seat = self.to_move as usize;
        match mv {
            CrazyMove::Play { card, suit } => {
                if let Some(pos) = self.hands[seat].iter().position(|&c| c == card) {
                    self.hands[seat].remove(pos);
                }
                self.discard_pile.push(card);
                self.active_suit = suit;
                self.last_played = Some(card);
                // Emptying the hand wins (derived in `outcome`); the turn
                // only passes while the game continues.
                if !self.hands[seat].is_empty() {
                    self.pass_turn();
                }
            }
            CrazyMove::Draw => {
                if self.draw_pile.is_empty() {
                    self.reshuffle_discard_into_draw_pile();
                }
                if let Some(card) = self.draw_pile.pop() {
                    self.hands[seat].push(card);
                    sort_hand(&mut self.hands[seat]);
                }
                // The drawn card is never played this turn.
                self.pass_turn();
            }
            CrazyMove::Pass => {
                self.pass_turn();
            }
        }
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // `games_started == 0` is a plain reseed from `seed`. Restarts mix
        // the restart count in (Pig-style) so a restart never replays the
        // identical deal.
        if games_started == 0 {
            Self::new(seed)
        } else {
            Self::new(derive_seed(seed, games_started))
        }
    }

    fn outcome(&self) -> Outcome {
        let empty = [self.hands[0].is_empty(), self.hands[1].is_empty()];
        if empty[0] && empty[1] {
            // Unreachable in play (the game ends when a hand first empties);
            // both empty is a draw rather than a first-seat win.
            return Outcome::Draw;
        }
        if empty[0] {
            return Outcome::Won(0);
        }
        if empty[1] {
            return Outcome::Won(1);
        }
        // Both seats stuck (no play, no draw — Pass alone would loop
        // forever): fewer cards wins.
        if self.seat_is_stuck(0) && self.seat_is_stuck(1) {
            return match self.hands[0].len().cmp(&self.hands[1].len()) {
                std::cmp::Ordering::Less => Outcome::Won(0),
                std::cmp::Ordering::Greater => Outcome::Won(1),
                std::cmp::Ordering::Equal => Outcome::Draw,
            };
        }
        Outcome::Ongoing
    }

    fn is_legal(&self, mv: CrazyMove) -> bool {
        if self.outcome().is_over() {
            return false;
        }
        let seat = self.to_move as usize;
        match mv {
            CrazyMove::Play { card, suit } => {
                if !self.hands[seat].contains(&card) || !self.is_playable(card) {
                    return false;
                }
                if card_rank(card) == 8 { suit < 4 } else { suit == card_suit(card) }
            }
            CrazyMove::Draw => self.playable_cards(seat).is_empty() && self.can_draw(),
            CrazyMove::Pass => self.playable_cards(seat).is_empty() && !self.can_draw(),
        }
    }

    fn encode_move(&self, mv: CrazyMove) -> u32 {
        match mv {
            CrazyMove::Play { card, suit } => u32::from(card) * 4 + u32::from(suit),
            CrazyMove::Draw => MOVE_DRAW,
            CrazyMove::Pass => MOVE_PASS,
        }
    }

    fn decode_move(&self, code: u32) -> Option<CrazyMove> {
        match code {
            MOVE_DRAW => Some(CrazyMove::Draw),
            MOVE_PASS => Some(CrazyMove::Pass),
            // card byte 4..=55 (rank 1..=13) × chosen suit 0..=3 → 16..=223.
            // Codes below 16 are rank-0 card bytes; 224..=999 are ranks
            // above 13. Both are outside the documented range.
            16..=223 => Some(CrazyMove::Play { card: (code / 4) as u8, suit: (code % 4) as u8 }),
            _ => None,
        }
    }
}

impl AiPlayer for CrazyEights {
    fn choose_move(&self, difficulty: Difficulty, rng: &mut GameRng) -> CrazyMove {
        // A finished game has no move to choose; `Pass` is a harmless dummy
        // there (Session never asks once the outcome is over).
        if self.outcome().is_over() {
            return CrazyMove::Pass;
        }
        let seat = self.to_move as usize;
        let playables = self.playable_cards(seat);

        if difficulty == Difficulty::Easy {
            let mut moves = Vec::new();
            self.legal_moves(&mut moves);
            return moves[rng.random_range(0..moves.len())];
        }

        let non_eights: Vec<u8> =
            playables.iter().copied().filter(|&c| card_rank(c) != 8).collect();
        if !non_eights.is_empty() {
            // Medium plays its highest-rank non-8; Hard prefers the non-8
            // whose own suit keeps the most other cards in hand, only then
            // the higher rank. Either way an 8 is never spent while a plain
            // play exists, and a lone playable card (the winning last card)
            // is always that sole candidate.
            let chosen = if difficulty == Difficulty::Medium {
                let top_rank = non_eights.iter().map(|&c| card_rank(c)).max().expect("non-empty");
                let tied: Vec<u8> =
                    non_eights.iter().copied().filter(|&c| card_rank(c) == top_rank).collect();
                tied[rng.random_range(0..tied.len())]
            } else {
                let score = |card: u8| {
                    self.hands[seat]
                        .iter()
                        .filter(|&&c| c != card && card_suit(c) == card_suit(card))
                        .count()
                };
                let best =
                    non_eights.iter().map(|&c| (score(c), card_rank(c))).max().expect("non-empty");
                let tied: Vec<u8> = non_eights
                    .iter()
                    .copied()
                    .filter(|&c| (score(c), card_rank(c)) == best)
                    .collect();
                tied[rng.random_range(0..tied.len())]
            };
            return CrazyMove::Play { card: chosen, suit: card_suit(chosen) };
        }

        if !playables.is_empty() {
            // Only 8s are playable: spend one on its majority suit.
            return self.play_eight(seat, &playables);
        }

        // Stuck hand: the single forced legal move.
        if self.can_draw() { CrazyMove::Draw } else { CrazyMove::Pass }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::rng::seeded;
    use crate::session::{AiPlayer, SeatKind, Session};

    fn card(rank: u8, suit: u8) -> u8 {
        encode_card(rank, suit)
    }

    fn hand_key(card: u8) -> (u8, u8) {
        (card_suit(card), card_rank(card))
    }

    /// A game staged white-box: hands, piles, active suit and seat to move
    /// as given (hands are sorted, like real play keeps them).
    fn staged(
        hands: [&[u8]; 2],
        draw_pile: &[u8],
        discard_pile: &[u8],
        active_suit: u8,
        to_move: Seat,
    ) -> CrazyEights {
        let mut g = CrazyEights::new(7);
        g.hands = [hands[0].to_vec(), hands[1].to_vec()];
        sort_hand(&mut g.hands[0]);
        sort_hand(&mut g.hands[1]);
        g.draw_pile = draw_pile.to_vec();
        g.discard_pile = discard_pile.to_vec();
        g.active_suit = active_suit;
        g.last_played = None;
        g.to_move = to_move;
        g
    }

    fn total_cards(g: &CrazyEights) -> usize {
        g.hands[0].len() + g.hands[1].len() + g.draw_pile.len() + g.discard_pile.len()
    }

    fn legal(g: &CrazyEights) -> Vec<CrazyMove> {
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        moves
    }

    #[test]
    fn card_code_round_trip() {
        let g = CrazyEights::new(1);
        for rank in 1..=13u8 {
            for suit in 0..4u8 {
                let card = encode_card(rank, suit);
                for chosen in 0..4u8 {
                    let mv = CrazyMove::Play { card, suit: chosen };
                    let code = g.encode_move(mv);
                    assert_eq!(code, u32::from(card) * 4 + u32::from(chosen));
                    assert!((16..=223).contains(&code), "code {code}");
                    assert_eq!(g.decode_move(code), Some(mv), "code {code}");
                }
            }
        }
        // The extreme corners: A♠ (card 4) and K♣ (card 55).
        assert_eq!(g.encode_move(CrazyMove::Play { card: encode_card(1, 0), suit: 0 }), 16);
        assert_eq!(g.encode_move(CrazyMove::Play { card: encode_card(13, 3), suit: 3 }), 223);
        assert_eq!(g.encode_move(CrazyMove::Draw), 1000);
        assert_eq!(g.encode_move(CrazyMove::Pass), 1001);
        assert_eq!(g.decode_move(1000), Some(CrazyMove::Draw));
        assert_eq!(g.decode_move(1001), Some(CrazyMove::Pass));
        // Rank-0 card bytes (codes 0..16), ranks above 13 (224..1000),
        // and everything past Pass are outside the documented ranges.
        for code in [0u32, 1, 15, 224, 500, 999, 1002, u32::MAX] {
            assert_eq!(g.decode_move(code), None, "code {code}");
        }
    }

    #[test]
    fn deal_7_each_and_starter_is_never_an_eight() {
        let mut deck: Vec<u8> =
            (1..=13u8).flat_map(|r| (0..4u8).map(move |s| encode_card(r, s))).collect();
        deck.sort_unstable();
        for seed in 0..100u64 {
            let g = CrazyEights::new(seed);
            assert_eq!(g.seats(), 2);
            assert_eq!(g.to_move(), 0);
            assert_eq!(g.last_played(), None);
            assert_eq!(g.hand_counts(), [7, 7], "seed {seed}");
            assert_eq!(g.pond_count(), 37, "seed {seed}");
            assert_ne!(card_rank(g.top_card()), 8, "starter must not be an 8, seed {seed}");
            assert_eq!(g.active_suit(), card_suit(g.top_card()), "seed {seed}");
            assert_eq!(g.discard_pile, vec![g.top_card()], "seed {seed}");
            for seat in 0..2 {
                let hand = g.hand(seat);
                assert!(
                    hand.windows(2).all(|w| hand_key(w[0]) <= hand_key(w[1])),
                    "hand sorted by (suit, rank), seed {seed}"
                );
            }
            let mut all: Vec<u8> = g.hands[0].clone();
            all.extend_from_slice(&g.hands[1]);
            all.extend_from_slice(&g.draw_pile);
            all.extend_from_slice(&g.discard_pile);
            all.sort_unstable();
            assert_eq!(all, deck, "full deck conserved, seed {seed}");
        }
        // Same seed, same deal.
        assert_eq!(CrazyEights::new(42), CrazyEights::new(42));
        assert_eq!(CrazyEights::default(), CrazyEights::new(DEFAULT_SEED));

        // A seed whose first starter flip would be an 8: the 8 is buried at
        // the far end of the shoe (the draw pile's end, drawn first) and
        // the next card starts the discard pile.
        let seed = (0..100_000u64)
            .find(|&s| {
                let mut state = s;
                let shuffled = shuffled_deck(&mut state);
                card_rank(shuffled[2 * HAND_SIZE]) == 8
                    && card_rank(shuffled[2 * HAND_SIZE + 1]) != 8
            })
            .expect("some seed flips an 8 first");
        let mut state = seed;
        let shuffled = shuffled_deck(&mut state);
        let buried = shuffled[2 * HAND_SIZE];
        let g = CrazyEights::new(seed);
        assert_eq!(g.top_card(), shuffled[2 * HAND_SIZE + 1]);
        assert_ne!(card_rank(g.top_card()), 8);
        assert_eq!(g.draw_pile.last(), Some(&buried), "buried 8 ends up on top of the draw pile");
    }

    #[test]
    fn match_by_suit_rank_or_eight_legality() {
        // Top 9♥, hearts to match. Seat 0: a heart (suit match), a 9 of
        // clubs (rank match), an 8 (wild), and a dead 2♠.
        let mut g = staged(
            [&[card(4, 1), card(9, 3), card(8, 2), card(2, 0)], &[card(3, 3)]],
            &[card(6, 0)],
            &[card(9, 1)],
            1,
            0,
        );
        assert!(g.is_playable(card(4, 1)), "suit match");
        assert!(g.is_playable(card(9, 3)), "rank match");
        assert!(g.is_playable(card(8, 2)), "8 is wild");
        assert!(!g.is_playable(card(2, 0)), "no match");

        let moves = legal(&g);
        for suit in 0..4u8 {
            assert!(moves.contains(&CrazyMove::Play { card: card(8, 2), suit }));
        }
        assert!(moves.contains(&CrazyMove::Play { card: card(4, 1), suit: 1 }));
        assert!(moves.contains(&CrazyMove::Play { card: card(9, 3), suit: 3 }));
        assert!(!moves.contains(&CrazyMove::Play { card: card(2, 0), suit: 0 }));
        // A playable card exists: Draw and Pass are both illegal.
        assert!(!g.is_legal(CrazyMove::Draw));
        assert!(!g.is_legal(CrazyMove::Pass));
        // Every enumerated move is legal; a card in the other hand is not.
        assert!(moves.iter().all(|&mv| g.is_legal(mv)));
        assert!(!g.is_legal(CrazyMove::Play { card: card(3, 3), suit: 3 }));

        // The same cards are judged against whatever is on top now.
        g.active_suit = 0;
        g.discard_pile = vec![card(9, 0)];
        assert!(g.is_playable(card(2, 0)), "spades to match now");
        assert!(!g.is_playable(card(4, 1)), "hearts no longer match");
    }

    #[test]
    fn eight_sets_active_suit_to_chosen() {
        let mut g =
            staged([&[card(8, 2), card(5, 0)], &[card(3, 3)]], &[card(6, 0)], &[card(9, 1)], 1, 0);
        // Any suit may be named for an 8.
        for suit in 0..4u8 {
            assert!(g.is_legal(CrazyMove::Play { card: card(8, 2), suit }));
        }
        g.apply(CrazyMove::Play { card: card(8, 2), suit: 0 });
        assert_eq!(g.top_card(), card(8, 2));
        assert_eq!(g.active_suit(), 0, "the chosen suit (spades) is now live");
        assert_eq!(g.last_played(), Some(card(8, 2)));
        assert_eq!(g.hand_counts(), [1, 1]);
        assert_eq!(g.to_move(), 1, "turn passes after a play");

        // A non-8 naming a suit other than its own is illegal.
        let mut g =
            staged([&[card(4, 1), card(6, 0)], &[card(3, 3)]], &[card(6, 2)], &[card(9, 1)], 1, 0);
        assert!(g.is_legal(CrazyMove::Play { card: card(4, 1), suit: 1 }));
        for suit in [0u8, 2, 3] {
            assert!(
                !g.is_legal(CrazyMove::Play { card: card(4, 1), suit }),
                "non-8 with mismatched chosen suit {suit}"
            );
        }
        let before = g.clone();
        g.apply(CrazyMove::Play { card: card(4, 1), suit: 1 });
        assert_eq!(g.active_suit(), 1, "a plain play matches its own suit");
        assert_ne!(g, before);
    }

    #[test]
    fn illegal_play_and_draw_apply_are_noops() {
        // Top 9♥, hearts live. Seat 0 holds a dead 2♠ and a playable 4♥.
        let mut g =
            staged([&[card(2, 0), card(4, 1)], &[card(3, 3)]], &[card(9, 0)], &[card(9, 1)], 1, 0);
        let before = g.clone();
        g.apply(CrazyMove::Play { card: card(2, 0), suit: 0 });
        assert_eq!(g, before, "a non-matching card cannot be played");
        g.apply(CrazyMove::Play { card: card(9, 3), suit: 3 });
        assert_eq!(g, before, "a card not in hand cannot be played into existence");
        g.apply(CrazyMove::Draw);
        assert_eq!(g, before, "no drawing while a playable card is held");
        assert_eq!(total_cards(&g), 5, "no cards were created or destroyed");
    }

    #[test]
    fn draw_only_when_no_playable_card_and_turn_passes_after_draw() {
        // Top 9♥, hearts live. Seat 0 holds 2♠ and 3♣: nothing plays. The
        // draw pile's top (its last element, where `pop()` takes from) is
        // the 9♠ — a rank match if it could be played, which it cannot be
        // this turn.
        let mut g = staged(
            [&[card(2, 0), card(3, 3)], &[card(5, 1)]],
            &[card(6, 2), card(9, 0)],
            &[card(9, 1)],
            1,
            0,
        );
        assert_eq!(legal(&g), vec![CrazyMove::Draw]);
        assert!(!g.is_legal(CrazyMove::Pass), "a draw is possible, so Pass is not on offer");

        g.apply(CrazyMove::Draw);
        assert!(g.hand(0).contains(&card(9, 0)), "drawn card joins the hand");
        assert_eq!(g.top_card(), card(9, 1), "drawn card is not played this turn");
        assert_eq!(g.active_suit(), 1);
        assert_eq!(g.last_played(), None, "a draw is not a play");
        assert_eq!(g.to_move(), 1, "turn passes after drawing");
        assert_eq!(g.pond_count(), 1);

        // With any playable card in hand, Draw disappears entirely.
        let g =
            staged([&[card(2, 0), card(4, 1)], &[card(5, 1)]], &[card(9, 0)], &[card(9, 1)], 1, 0);
        assert!(!g.is_legal(CrazyMove::Draw));
        assert!(!legal(&g).contains(&CrazyMove::Draw));
    }

    #[test]
    fn draw_pile_reshuffle_preserves_top_and_card_total() {
        // Draw pile empty; discard holds two buried cards under the top.
        // Seat 0 (2♠) cannot play on 9♥/hearts and must draw.
        let top = card(9, 1);
        let mut g = staged(
            [&[card(2, 0)], &[card(5, 1), card(6, 3)]],
            &[],
            &[card(6, 0), card(7, 2), top],
            1,
            0,
        );
        let total_before = total_cards(&g);
        let rng_before = g.rng_state();
        assert_eq!(legal(&g), vec![CrazyMove::Draw], "reshuffle makes a draw legal");

        g.apply(CrazyMove::Draw);
        assert_eq!(g.discard_pile, vec![top], "discard keeps only the old top");
        assert_eq!(g.top_card(), top, "top card survives the reshuffle");
        assert_eq!(g.active_suit(), 1);
        assert_eq!(total_cards(&g), total_before, "cards are conserved");
        assert_eq!(g.hand_counts(), [2, 2], "one card drawn into seat 0's hand");
        assert_eq!(g.pond_count(), 1, "two recycled cards, one drawn");
        assert_ne!(g.rng_state(), rng_before, "the reshuffle consumed the carried RNG");
        assert_eq!(g.to_move(), 1);

        // The same reshuffle from the same state is deterministic (the
        // recycled order is a function of the carried RNG state).
        let mut again = staged(
            [&[card(2, 0)], &[card(5, 1), card(6, 3)]],
            &[],
            &[card(6, 0), card(7, 2), top],
            1,
            0,
        );
        again.rng_state = rng_before;
        again.apply(CrazyMove::Draw);
        assert_eq!(g, again);
    }

    #[test]
    fn pass_only_when_stuck_and_outcome_compares_hand_sizes() {
        // Top K♠, spades live, draw pile empty, discard is only the top:
        // no reshuffle is possible. Neither hand matches.
        let stuck = |hands: [&[u8]; 2]| staged(hands, &[], &[card(13, 0)], 0, 0);

        // Seat 0 stuck alone (seat 1 holds a playable spade): Pass is the
        // only move and the game continues.
        let mut g = stuck([&[card(2, 1)], &[card(5, 0)]]);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert_eq!(legal(&g), vec![CrazyMove::Pass]);
        assert!(!g.is_legal(CrazyMove::Draw));
        g.apply(CrazyMove::Pass);
        assert_eq!(g.to_move(), 1);
        assert!(legal(&g).iter().any(|&mv| matches!(mv, CrazyMove::Play { .. })));

        // Both stuck, unequal hands: fewer cards wins, and no move (not
        // even Pass) is legal once the outcome is terminal.
        let mut g = stuck([&[card(2, 1)], &[card(3, 2), card(4, 2)]]);
        assert_eq!(g.outcome(), Outcome::Won(0), "one card beats two when both are stuck");
        assert!(legal(&g).is_empty());
        assert!(!g.is_legal(CrazyMove::Pass));
        assert!(!g.is_legal(CrazyMove::Draw));
        let settled = g.clone();
        g.apply(CrazyMove::Pass);
        assert_eq!(g, settled, "applying after the end is a no-op");

        // Both stuck, equal hands: a draw.
        let g = stuck([&[card(2, 1)], &[card(3, 2)]]);
        assert_eq!(g.outcome(), Outcome::Draw);
        // ...and mirrored, seat 1 with fewer cards wins.
        let g = stuck([&[card(2, 1), card(6, 1)], &[card(3, 2)]]);
        assert_eq!(g.outcome(), Outcome::Won(1));
    }

    #[test]
    fn empty_hand_wins_immediately() {
        let mut g =
            staged([&[card(4, 1)], &[card(5, 1), card(6, 3)]], &[card(9, 0)], &[card(9, 1)], 1, 0);
        g.apply(CrazyMove::Play { card: card(4, 1), suit: 1 });
        assert_eq!(g.hand_counts(), [0, 2]);
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert!(legal(&g).is_empty());
        assert!(!g.is_legal(CrazyMove::Draw));
        let settled = g.clone();
        g.apply(CrazyMove::Play { card: card(5, 1), suit: 1 });
        assert_eq!(g, settled, "no moves apply after the win");

        // Going out on an 8 wins too (the named suit is irrelevant then).
        let mut g = staged([&[card(8, 2)], &[card(5, 1)]], &[card(9, 0)], &[card(9, 1)], 1, 0);
        g.apply(CrazyMove::Play { card: card(8, 2), suit: 3 });
        assert_eq!(g.outcome(), Outcome::Won(0));
    }

    #[test]
    fn hands_stay_sorted() {
        // Deal order is scrambled by the shuffle; hands come out sorted.
        for seed in 0..50u64 {
            let g = CrazyEights::new(seed);
            for seat in 0..2 {
                let hand = g.hand(seat);
                assert!(
                    hand.windows(2).all(|w| hand_key(w[0]) <= hand_key(w[1])),
                    "seed {seed} seat {seat}"
                );
            }
        }
        // A draw inserts into sorted position: 9♠ (suit 0, rank 9) lands
        // after 2♠ and before 3♣ (suit 3).
        let mut g =
            staged([&[card(2, 0), card(3, 3)], &[card(5, 1)]], &[card(9, 0)], &[card(9, 1)], 1, 0);
        g.apply(CrazyMove::Draw);
        assert_eq!(g.hand(0), &[card(2, 0), card(9, 0), card(3, 3)]);
    }

    #[test]
    fn ai_legal_at_all_difficulties() {
        for difficulty in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
            for seed in 0..8u64 {
                let mut g = CrazyEights::new(seed * 31 + 7);
                let mut rng = seeded(seed);
                for _ in 0..5_000 {
                    if g.outcome().is_over() {
                        break;
                    }
                    let mv = g.choose_move(difficulty, &mut rng);
                    assert!(
                        g.is_legal(mv),
                        "AI move {mv:?} must be legal ({difficulty:?}, seed {seed}) in {g:?}"
                    );
                    g.apply(mv);
                }
            }
        }
        // Finished games: the dummy move is Pass and never panics.
        let over = staged([&[], &[card(5, 1)]], &[], &[card(9, 1)], 1, 0);
        assert_eq!(over.outcome(), Outcome::Won(0));
        for difficulty in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
            assert_eq!(over.choose_move(difficulty, &mut seeded(1)), CrazyMove::Pass);
        }
        // Stuck hands get the forced move at every difficulty.
        let stuck = staged([&[card(2, 1)], &[card(5, 0)]], &[], &[card(13, 0)], 0, 0);
        for difficulty in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
            assert_eq!(stuck.choose_move(difficulty, &mut seeded(1)), CrazyMove::Pass);
        }
        let draws = staged([&[card(2, 1)], &[card(5, 0)]], &[card(6, 2)], &[card(13, 0)], 0, 0);
        for difficulty in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
            assert_eq!(draws.choose_move(difficulty, &mut seeded(1)), CrazyMove::Draw);
        }
    }

    #[test]
    fn hard_saves_eight_when_non_eight_playable() {
        // Top 9♥, hearts live: 4♥ plays plainly and 8♦ is wild. Neither
        // Medium nor Hard may spend the 8 while the 4♥ is playable.
        let g =
            staged([&[card(8, 2), card(4, 1)], &[card(6, 3)]], &[card(6, 0)], &[card(9, 1)], 1, 0);
        for difficulty in [Difficulty::Medium, Difficulty::Hard] {
            let mv = g.choose_move(difficulty, &mut seeded(3));
            assert_eq!(
                mv,
                CrazyMove::Play { card: card(4, 1), suit: 1 },
                "{difficulty:?} must play the plain card, not the 8"
            );
        }
    }

    #[test]
    fn hard_chooses_majority_suit_for_eight() {
        // Top K♣, clubs live: no plain card in seat 0's hand matches, so
        // the 8♠ must play. What remains is two hearts and a diamond, so
        // the named suit must be hearts — at Medium and Hard alike.
        let g = staged(
            [&[card(8, 0), card(2, 1), card(3, 1), card(5, 2)], &[card(6, 3)]],
            &[card(6, 0)],
            &[card(13, 3)],
            3,
            0,
        );
        assert_eq!(legal(&g).len(), 4, "only the four suit choices of the 8 play");
        for difficulty in [Difficulty::Medium, Difficulty::Hard] {
            assert_eq!(
                g.choose_move(difficulty, &mut seeded(5)),
                CrazyMove::Play { card: card(8, 0), suit: 1 },
                "{difficulty:?} names the majority suit"
            );
        }
        // Ties go to the first (lowest) suit: one heart, one diamond left.
        let g = staged(
            [&[card(8, 0), card(2, 1), card(5, 2)], &[card(6, 3)]],
            &[card(6, 0)],
            &[card(13, 3)],
            3,
            0,
        );
        assert_eq!(
            g.choose_move(Difficulty::Hard, &mut seeded(5)),
            CrazyMove::Play { card: card(8, 0), suit: 1 },
            "heart/diamond tie resolves to hearts (suit 1 < 2)"
        );
        // An 8 played as the last card has no remaining hand to count:
        // every suit ties at zero, so suit 0 is named — and the game is won.
        let mut g = staged([&[card(8, 0)], &[card(6, 3)]], &[card(6, 0)], &[card(13, 3)], 3, 0);
        let mv = g.choose_move(Difficulty::Hard, &mut seeded(5));
        assert_eq!(mv, CrazyMove::Play { card: card(8, 0), suit: 0 });
        g.apply(mv);
        assert_eq!(g.outcome(), Outcome::Won(0), "the winning last card always plays");
    }

    #[test]
    fn medium_plays_highest_non_eight() {
        // Top 9♥, hearts live: 4♥ and Q♥ both play, Q♥ is higher. The 8♠
        // is playable too but Medium holds it back exactly like Hard.
        let g = staged(
            [&[card(4, 1), card(12, 1), card(8, 0)], &[card(6, 3)]],
            &[card(6, 0)],
            &[card(9, 1)],
            1,
            0,
        );
        assert_eq!(
            g.choose_move(Difficulty::Medium, &mut seeded(9)),
            CrazyMove::Play { card: card(12, 1), suit: 1 }
        );
        // Hard scores by same-suit company instead: both hearts keep one
        // other heart, so the tie still resolves to the higher rank (Q♥).
        assert_eq!(
            g.choose_move(Difficulty::Hard, &mut seeded(9)),
            CrazyMove::Play { card: card(12, 1), suit: 1 }
        );
        // With hearts live every heart plays, and each heart keeps the
        // other three as suit company — a four-way score tie that the
        // higher-rank tie-break resolves to K♥.
        let g = staged(
            [&[card(1, 1), card(2, 1), card(3, 1), card(13, 1)], &[card(6, 3)]],
            &[card(6, 0)],
            &[card(9, 1)],
            1,
            0,
        );
        assert_eq!(
            g.choose_move(Difficulty::Hard, &mut seeded(9)),
            CrazyMove::Play { card: card(13, 1), suit: 1 },
            "equal suit company: higher rank breaks the tie"
        );
        // Discriminating case: top 9♥, hearts live; hand A♥, 2♥, 9♠.
        // All three play (hearts by suit, 9♠ by rank). Each heart keeps
        // one fellow heart after play (score 1); the 9♠ keeps no fellow
        // spades (score 0), so Hard plays a heart even though 9 > 2 > 1,
        // and the higher-rank tie-break picks 2♥ over A♥. Medium ignores
        // suit company and plays the 9♠.
        let g = staged(
            [&[card(1, 1), card(2, 1), card(9, 0)], &[card(6, 3)]],
            &[card(6, 0)],
            &[card(9, 1)],
            1,
            0,
        );
        assert_eq!(
            g.choose_move(Difficulty::Hard, &mut seeded(9)),
            CrazyMove::Play { card: card(2, 1), suit: 1 },
            "Hard prefers the card keeping more of its suit in hand; heart tie goes to higher rank"
        );
        assert_eq!(
            g.choose_move(Difficulty::Medium, &mut seeded(9)),
            CrazyMove::Play { card: card(9, 0), suit: 0 },
            "Medium ignores suit company and plays the higher rank"
        );
    }

    /// Deterministic scripted strategy: always the first legal move.
    fn first_legal(g: &CrazyEights) -> CrazyMove {
        legal(g)[0]
    }

    #[test]
    fn replay_determinism_same_seed_same_moves() {
        // A dealt game played on a fixed script replays byte-for-byte.
        let mut first = CrazyEights::new(0xC0FFEE);
        let mut moves = Vec::new();
        for _ in 0..300 {
            if first.outcome().is_over() {
                break;
            }
            let mv = first_legal(&first);
            assert!(first.is_legal(mv));
            moves.push(mv);
            first.apply(mv);
        }
        let mut replay = CrazyEights::new(0xC0FFEE);
        for &mv in &moves {
            assert!(replay.is_legal(mv), "replayed move {mv:?} must be legal");
            replay.apply(mv);
        }
        assert_eq!(first, replay);

        // Reshuffle mid-game: start from a staged near-empty position whose
        // first moves must recycle the discard pile (via the carried RNG),
        // then play the script out; replaying the log from the same staged
        // start rebuilds the identical state, RNG included.
        // Seat 0 (2♠ only) cannot play on 9♥/hearts and must draw into the
        // reshuffle; seat 1 then plays its 4♥, so the game runs on past
        // the recycling for several moves.
        let initial = staged(
            [&[card(2, 0)], &[card(3, 3), card(4, 1)]],
            &[],
            &[card(6, 0), card(7, 2), card(9, 1)],
            1,
            0,
        );
        let mut first = initial.clone();
        let mut moves = Vec::new();
        for _ in 0..200 {
            if first.outcome().is_over() {
                break;
            }
            let mv = first_legal(&first);
            moves.push(mv);
            first.apply(mv);
        }
        assert_eq!(first_legal(&initial), CrazyMove::Draw);
        assert!(moves.len() > 2, "the staged game should run past the first reshuffle");
        let mut replay = initial;
        for &mv in &moves {
            assert!(replay.is_legal(mv), "replayed move {mv:?} must be legal");
            replay.apply(mv);
        }
        assert_eq!(first, replay, "reshuffle replay is deterministic");
    }

    #[test]
    fn fresh_state_redeals() {
        let g = CrazyEights::new(9);
        assert_eq!(g.fresh_state(42, 0), CrazyEights::new(42), "games_started 0 is a plain reseed");
        let fresh1 = g.fresh_state(42, 1);
        let fresh2 = g.fresh_state(42, 2);
        assert_ne!(fresh1, g, "a restart deals a fresh game");
        assert_ne!(fresh1, fresh2, "each restart count deals differently");
        assert_eq!(fresh1.hand_counts(), [7, 7]);
        assert_eq!(fresh1.to_move(), 0);
        assert_ne!(card_rank(fresh1.top_card()), 8);
    }

    #[test]
    fn session_ai_turn_loop_terminates() {
        // AI (seat 1) against a scripted human (seat 0 rotates through its
        // legal moves by step and seed, so a repeated position is not
        // replayed identically forever). Termination is still stochastic
        // in principle (the AI breaks ties with the session RNG), so scan
        // seeds for a game that finishes inside the guard and assert on
        // that seed — the same shape as a play-out test.
        fn terminates(seed: u64) -> bool {
            let mut s = Session::new(
                CrazyEights::new(seed),
                vec![SeatKind::Human, SeatKind::Ai(Difficulty::Hard)],
                seed,
            );
            for step in 0..10_000usize {
                if s.outcome().is_over() {
                    return true;
                }
                if s.ai_to_move() {
                    if s.play_ai().is_none() {
                        return false;
                    }
                } else {
                    let mut moves = Vec::new();
                    s.state().legal_moves(&mut moves);
                    assert!(!moves.is_empty(), "ongoing game with no human move, seed {seed}");
                    let mv = moves[(step + seed as usize) % moves.len()];
                    assert!(s.play_human(mv).is_ok(), "scripted move must be legal");
                }
            }
            s.outcome().is_over()
        }
        let seed = (0..20u64).find(|&seed| terminates(seed));
        assert!(seed.is_some(), "some seed's AI-vs-scripted game should terminate");
    }
}
