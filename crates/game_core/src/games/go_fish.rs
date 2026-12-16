//! Go Fish: two seats ask for ranks, catch cards, and lay down books.
//!
//! # Rules
//! - Two seats; seat 0 moves first. Each seat is dealt five cards from a
//!   shuffled 52-card deck; the rest is the pond (`shoe[drawn..]`). Hands are
//!   kept sorted by (rank, suit) at all times.
//! - On your turn, **Ask** for a rank you hold. If the opponent holds any
//!   cards of that rank, take them all and ask again. Otherwise **Go Fish**:
//!   draw one card from the pond — drawing the rank you asked for asks again,
//!   drawing any other rank passes the turn. If the pond is empty a miss
//!   simply passes the turn.
//! - Completing all four cards of a rank lays a **book** down automatically
//!   (inside `apply`, and at construction for a dealt four-of-a-kind). Most
//!   books wins: at thirteen books the higher book count wins, equal counts
//!   draw. A seat with an empty hand and cards left in the pond has one move:
//!   **Draw** a card, which passes the turn regardless of the card drawn.
//!   If the pond is exhausted while a hand is empty, that seat can
//!   neither ask nor draw, so the game settles by books rather than
//!   soft-locking the seat to move with no legal move. (In real play the
//!   book-collection invariant — a hand never rests holding four of a
//!   rank — makes this unreachable; it guards staged states.)
//!
//! # Cards, moves, and replay
//! A card is one byte: `rank * 4 + suit`, rank 1–13 (1 = ace, 11 = jack,
//! 12 = queen, 13 = king) and suit 0–3 (0 = spades, 1 = hearts, 2 = diamonds,
//! 3 = clubs), via `crate::games::blackjack::{encode_card, card_rank}`.
//! [`GoFishMove::Draw`] encodes as code 0 and [`GoFishMove::Ask`]`(rank)` as
//! code `rank` (1–13).
//!
//! The deck is shuffled once at construction by Fisher–Yates over a `u64`
//! SplitMix64 state carried in the game state (the same stepping as Pig); the
//! post-shuffle state is stored so a position plus its move log rebuilds
//! byte-for-byte, including the AI's public-history memory
//! (`asks_seen`, updated in `apply`).
//!
//! # Hidden information
//! The core state holds both hands; what a UI masks is a presentation choice
//! (wave-3 spec §C8: the `BoardView` carries both hands, the UI masks the
//! non-human seat in VsAi and shows both hands face-up in local pass-and-play).

use crate::games::blackjack::{card_rank, card_suit, encode_card};
use crate::rng::{GameRng, derive_seed};
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};
use rand::RngExt;

/// Fixed seed for `Default`: games constructed without an explicit seed
/// (tests, defaults) still get a deterministic, non-degenerate shuffle.
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

/// Cards in the single-deck shoe.
pub const SHOE_SIZE: usize = 52;

/// Cards dealt to each seat.
pub const HAND_SIZE: usize = 5;

/// Move code: draw one card from the pond (only legal with an empty hand).
pub const MOVE_DRAW: u32 = 0;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub enum GoFishMove {
    /// Draw one card from the pond. Legal only when the mover's hand is
    /// empty and the pond is non-empty; the turn passes afterwards.
    Draw,
    /// Ask the opponent for `rank` (1–13), a rank the mover holds.
    Ask(u8),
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

/// Sorts a hand by (rank, suit). Card bytes already order that way
/// numerically (`rank * 4 + suit`, suits 0–3), but sort on the decoded pair
/// so the invariant reads at the call site.
fn sort_hand(hand: &mut Vec<u8>) {
    hand.sort_by_key(|&card| (card_rank(card), card_suit(card)));
}

/// A game of Go Fish between two seats.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct GoFish {
    /// Both hands, each sorted by (rank, suit).
    hands: [Vec<u8>; 2],
    /// The shuffled deck; `drawn` is the index of the pond's front card.
    shoe: [u8; SHOE_SIZE],
    drawn: usize,
    /// Books laid down per seat.
    books: [u8; 2],
    /// `booked_ranks[rank]` (index 0 unused): the rank is a completed book.
    booked_ranks: [bool; 14],
    /// `asks_seen[seat][rank]`: the seat has publicly asked for that rank.
    /// This is the AI's whole memory — public history, rebuilt by replay.
    asks_seen: [[bool; 14]; 2],
    /// Rank of the last ask: 0 = none yet (or the last move was a Draw).
    last_ask_rank: u8,
    /// Cards taken by the last ask: 0 = "go fish" (or no ask yet).
    last_caught: u8,
    /// Card drawn by the last Go Fish / Draw move: -1 = none, else a card byte.
    last_drew: i8,
    /// SplitMix64 state after the initial shuffle; carried so the position
    /// (seed + move log) rebuilds byte-for-byte, mirroring Pig.
    rng_state: u64,
    to_move: Seat,
}

impl Default for GoFish {
    fn default() -> Self {
        Self::new(DEFAULT_SEED)
    }
}

impl GoFish {
    /// New game from `seed`: shuffle a fresh deck, deal five cards to seat 0
    /// then five to seat 1 off the shoe front (the rest is the pond), sort
    /// both hands, and lay down any dealt books immediately.
    pub fn new(seed: u64) -> Self {
        let mut rng_state = seed;
        let shoe = shuffled_shoe(&mut rng_state);
        let mut game = Self {
            hands: [Vec::new(), Vec::new()],
            shoe,
            drawn: 0,
            books: [0, 0],
            booked_ranks: [false; 14],
            asks_seen: [[false; 14]; 2],
            last_ask_rank: 0,
            last_caught: 0,
            last_drew: -1,
            rng_state,
            to_move: 0,
        };
        for _ in 0..HAND_SIZE {
            if let Some(card) = game.draw_card() {
                game.hands[0].push(card);
            }
        }
        for _ in 0..HAND_SIZE {
            if let Some(card) = game.draw_card() {
                game.hands[1].push(card);
            }
        }
        sort_hand(&mut game.hands[0]);
        sort_hand(&mut game.hands[1]);
        game.collect_books(0);
        game.collect_books(1);
        game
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

    /// Cards left in the pond.
    pub fn pond_count(&self) -> u8 {
        (SHOE_SIZE - self.drawn.min(SHOE_SIZE)) as u8
    }

    /// Books laid down by seat: `[seat0, seat1]`.
    pub fn books(&self) -> [u8; 2] {
        self.books
    }

    /// Rank of the last ask: 0 = none yet, else 1–13.
    pub fn last_ask_rank(&self) -> u8 {
        self.last_ask_rank
    }

    /// Cards taken by the last ask: 0 = go fish / no ask yet.
    pub fn last_caught(&self) -> u8 {
        self.last_caught
    }

    /// Card drawn by the last Go Fish / Draw move, if any.
    pub fn last_drew(&self) -> Option<u8> {
        if self.last_drew >= 0 { Some(self.last_drew as u8) } else { None }
    }

    /// Distinct ranks held by `seat`, ascending. Empty for a bad seat.
    pub fn ranks_held(&self, seat: Seat) -> Vec<u8> {
        let mut ranks = Vec::new();
        for &card in self.hand(seat) {
            let rank = card_rank(card);
            if !ranks.contains(&rank) {
                ranks.push(rank);
            }
        }
        ranks.sort_unstable();
        ranks
    }

    /// Whether `seat` has publicly asked for `rank` this game (0 or >13 has
    /// never been asked). The AI's memory, exposed here for tests and the FFI.
    pub fn asks_seen(&self, seat: Seat, rank: u8) -> bool {
        match seat {
            0 | 1 if (1..=13).contains(&rank) => self.asks_seen[seat as usize][rank as usize],
            _ => false,
        }
    }

    /// Whether `rank` (1–13) has been booked by either seat.
    pub fn is_booked(&self, rank: u8) -> bool {
        (1..=13).contains(&rank) && self.booked_ranks[rank as usize]
    }

    /// SplitMix64 state left behind by the initial shuffle.
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }

    /// Cards already dealt/drawn from the shoe.
    pub fn drawn(&self) -> usize {
        self.drawn
    }

    fn draw_card(&mut self) -> Option<u8> {
        let card = *self.shoe.get(self.drawn)?;
        self.drawn += 1;
        Some(card)
    }

    /// Copies of `rank` in `seat`'s hand (`seat` must be 0 or 1 internally).
    fn count_rank(&self, seat: usize, rank: u8) -> u8 {
        self.hands[seat].iter().filter(|&&card| card_rank(card) == rank).count() as u8
    }

    /// Lays down every completed rank in `seat`'s hand: removes all four
    /// cards, bumps the seat's book count, and marks the rank booked.
    fn collect_books(&mut self, seat: usize) {
        for rank in 1..=13u8 {
            if self.count_rank(seat, rank) == 4 {
                self.hands[seat].retain(|&card| card_rank(card) != rank);
                self.books[seat] += 1;
                self.booked_ranks[rank as usize] = true;
            }
        }
    }

    fn pass_turn(&mut self) {
        self.to_move = 1 - self.to_move;
    }

    /// Legal moves for `seat`, ignoring whose turn it is (shared by
    /// `legal_moves`, `outcome`, and the AI): `[Draw]` for an empty hand
    /// with a non-empty pond, else one `Ask` per distinct held, unbooked
    /// rank in ascending order.
    fn legal_moves_for(&self, seat: Seat, out: &mut Vec<GoFishMove>) {
        let hand = self.hand(seat);
        if hand.is_empty() {
            if self.pond_count() > 0 {
                out.push(GoFishMove::Draw);
            }
            return;
        }
        for rank in self.ranks_held(seat) {
            if !self.booked_ranks[rank as usize] {
                out.push(GoFishMove::Ask(rank));
            }
        }
    }

    /// The winner by book count: more books wins, equal books draw.
    fn books_outcome(&self) -> Outcome {
        match self.books[0].cmp(&self.books[1]) {
            std::cmp::Ordering::Greater => Outcome::Won(0),
            std::cmp::Ordering::Less => Outcome::Won(1),
            std::cmp::Ordering::Equal => Outcome::Draw,
        }
    }
}

impl Rules for GoFish {
    type Move = GoFishMove;

    fn seats(&self) -> u8 {
        2
    }

    fn to_move(&self) -> Seat {
        self.to_move
    }

    fn legal_moves(&self, out: &mut Vec<GoFishMove>) {
        if self.outcome().is_over() {
            return;
        }
        self.legal_moves_for(self.to_move, out);
    }

    fn apply(&mut self, mv: GoFishMove) {
        if self.outcome().is_over() || !self.is_legal(mv) {
            return;
        }
        debug_assert!(self.is_legal(mv), "illegal go-fish move {mv:?} in {self:?}");
        let seat = self.to_move as usize;
        let opponent = 1 - seat;
        match mv {
            GoFishMove::Ask(rank) => {
                if !(1..=13).contains(&rank) || !self.ranks_held(self.to_move).contains(&rank) {
                    return;
                }
                self.asks_seen[seat][rank as usize] = true;
                self.last_ask_rank = rank;
                self.last_drew = -1;

                // Everything the opponent holds of that rank changes hands.
                let mut caught: Vec<u8> = Vec::new();
                let mut rest: Vec<u8> = Vec::with_capacity(self.hands[opponent].len());
                for &card in &self.hands[opponent] {
                    if card_rank(card) == rank {
                        caught.push(card);
                    } else {
                        rest.push(card);
                    }
                }
                if !caught.is_empty() {
                    self.last_caught = caught.len() as u8;
                    self.hands[opponent] = rest;
                    self.hands[seat].extend(caught);
                    sort_hand(&mut self.hands[seat]);
                    self.collect_books(seat);
                    // Caught: the same seat asks again.
                    return;
                }

                // Go Fish: draw one from the pond when there is one.
                self.last_caught = 0;
                match self.draw_card() {
                    Some(card) => {
                        self.last_drew = card as i8;
                        let drawn_rank = card_rank(card);
                        self.hands[seat].push(card);
                        sort_hand(&mut self.hands[seat]);
                        self.collect_books(seat);
                        if drawn_rank != rank {
                            self.pass_turn();
                        }
                        // Drew the asked rank: the same seat asks again.
                    }
                    None => self.pass_turn(),
                }
            }
            GoFishMove::Draw => {
                if !self.hands[seat].is_empty() || self.pond_count() == 0 {
                    return;
                }
                match self.draw_card() {
                    Some(card) => {
                        self.last_ask_rank = 0;
                        self.last_caught = 0;
                        self.last_drew = card as i8;
                        self.hands[seat].push(card);
                        sort_hand(&mut self.hands[seat]);
                        self.collect_books(seat);
                        self.pass_turn();
                    }
                    None => {}
                }
            }
        }
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // `games_started == 0` is a plain reseed from `seed`. Restarts mix
        // the restart count in (Pig pattern) so a restart never re-deals the
        // identical game.
        if games_started == 0 {
            Self::new(seed)
        } else {
            Self::new(derive_seed(seed, games_started))
        }
    }

    fn outcome(&self) -> Outcome {
        if self.books[0] + self.books[1] == 13 {
            return self.books_outcome();
        }
        // Pond exhausted with an empty hand: that seat can neither ask
        // (no ranks held) nor draw (no pond), so if it is to move the game
        // would soft-lock with `Ongoing` and no legal move. Settle by
        // books instead. (Unreachable in real play — with an empty pond
        // every unbooked copy sits in a hand, and book collection means
        // the other hand cannot be holding all of them — but staged
        // states must not deadlock.)
        if self.pond_count() == 0 && (self.hands[0].is_empty() || self.hands[1].is_empty()) {
            return self.books_outcome();
        }
        // Safety net: neither seat can move (both hands empty with an empty
        // pond in staged states) — settle it by books. Hands plus pond always
        // hold every unbooked card and hands are book-collected, so in real
        // play this is unreachable, but it must not loop forever if staged.
        let mut moves0 = Vec::new();
        let mut moves1 = Vec::new();
        self.legal_moves_for(0, &mut moves0);
        self.legal_moves_for(1, &mut moves1);
        if moves0.is_empty() && moves1.is_empty() { self.books_outcome() } else { Outcome::Ongoing }
    }

    fn is_legal(&self, mv: GoFishMove) -> bool {
        if self.outcome().is_over() {
            return false;
        }
        match mv {
            GoFishMove::Draw => self.hand(self.to_move).is_empty() && self.pond_count() > 0,
            GoFishMove::Ask(rank) => {
                (1..=13).contains(&rank)
                    && !self.booked_ranks[rank as usize]
                    && self.ranks_held(self.to_move).contains(&rank)
            }
        }
    }

    fn encode_move(&self, mv: GoFishMove) -> u32 {
        match mv {
            GoFishMove::Draw => MOVE_DRAW,
            GoFishMove::Ask(rank) => rank as u32,
        }
    }

    fn decode_move(&self, code: u32) -> Option<GoFishMove> {
        match code {
            0 => Some(GoFishMove::Draw),
            1..=13 => Some(GoFishMove::Ask(code as u8)),
            _ => None,
        }
    }
}

/// One random rank from a non-empty candidate list, picked with the session
/// AI rng (never `apply`, never stored in state).
fn pick_rank(rng: &mut GameRng, ranks: &[u8]) -> u8 {
    ranks[rng.random_range(0..ranks.len())]
}

impl AiPlayer for GoFish {
    /// Simplified-memory AI. The memory is public history only, carried in
    /// state so replay rebuilds it: `asks_seen[opponent]` (ranks the opponent
    /// revealed holding by asking) plus the public `books`/`booked_ranks`.
    ///
    /// - Easy: a random rank from the AI's own hand.
    /// - Medium: prefer ranks the opponent has asked for that the AI also
    ///   holds, among those the rank with most copies in hand (rng breaks
    ///   ties); otherwise a random held rank.
    /// - Hard: the Medium order, but first drop any rank that cannot succeed
    ///   because all four copies are already accounted for by the AI's own
    ///   hand plus a booked rank; if dropping leaves nothing, fall back to
    ///   the Medium order over every legal rank.
    ///
    /// All difficulties filter to legal asks; an empty hand draws. A finished
    /// game returns the dummy `Draw` (Session never asks there).
    fn choose_move(&self, difficulty: Difficulty, rng: &mut GameRng) -> GoFishMove {
        if self.outcome().is_over() {
            return GoFishMove::Draw;
        }
        let seat = self.to_move as usize;
        if seat > 1 || self.hands[seat].is_empty() {
            return GoFishMove::Draw;
        }
        let opponent = 1 - seat;

        let mut legal = Vec::new();
        self.legal_moves_for(self.to_move, &mut legal);
        let all_ranks: Vec<u8> = legal
            .iter()
            .filter_map(|&mv| match mv {
                GoFishMove::Ask(rank) => Some(rank),
                GoFishMove::Draw => None,
            })
            .collect();
        if all_ranks.is_empty() {
            return GoFishMove::Draw;
        }

        // Medium (and Hard's candidate order): opponent-revealed ranks
        // first, most copies in hand wins among them, ties by rng.
        let medium_pick = |pool: &[u8], rng: &mut GameRng| -> u8 {
            let preferred: Vec<u8> = pool
                .iter()
                .copied()
                .filter(|&rank| self.asks_seen[opponent][rank as usize])
                .collect();
            if preferred.is_empty() {
                return pick_rank(rng, pool);
            }
            let best = preferred.iter().map(|&rank| self.count_rank(seat, rank)).max().unwrap_or(0);
            let tied: Vec<u8> = preferred
                .iter()
                .copied()
                .filter(|&rank| self.count_rank(seat, rank) == best)
                .collect();
            pick_rank(rng, &tied)
        };

        match difficulty {
            Difficulty::Easy => GoFishMove::Ask(pick_rank(rng, &all_ranks)),
            Difficulty::Medium => GoFishMove::Ask(medium_pick(&all_ranks, rng)),
            Difficulty::Hard => {
                let viable: Vec<u8> = all_ranks
                    .iter()
                    .copied()
                    .filter(|&rank| {
                        let booked_copies = if self.booked_ranks[rank as usize] { 4 } else { 0 };
                        self.count_rank(seat, rank) + booked_copies < 4
                    })
                    .collect();
                let pool = if viable.is_empty() { &all_ranks } else { &viable };
                GoFishMove::Ask(medium_pick(pool, rng))
            }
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

    /// A game staged with explicit hands and pond front (`pond_front` is
    /// drawn front-first). The rest of the shoe keeps the remaining deck
    /// cards in rank/suit order ahead of the pond front, so `pond_count()`
    /// starts at `pond_front.len()` and draws see exactly `pond_front`.
    fn staged(h0: &[u8], h1: &[u8], pond_front: &[u8], to_move: Seat) -> GoFish {
        let mut g = GoFish::new(7);
        g.hands = [h0.to_vec(), h1.to_vec()];
        sort_hand(&mut g.hands[0]);
        sort_hand(&mut g.hands[1]);
        g.books = [0, 0];
        g.booked_ranks = [false; 14];
        g.asks_seen = [[false; 14]; 2];
        g.last_ask_rank = 0;
        g.last_caught = 0;
        g.last_drew = -1;
        g.to_move = to_move;

        let mut shoe: Vec<u8> = Vec::with_capacity(SHOE_SIZE);
        for rank in 1..=13u8 {
            for suit in 0..4u8 {
                let c = card(rank, suit);
                if !h0.contains(&c) && !h1.contains(&c) && !pond_front.contains(&c) {
                    shoe.push(c);
                }
            }
        }
        shoe.extend_from_slice(pond_front);
        // Pad the already-drawn region (never drawn in these tests) so the
        // shoe is a full 52 array with the pond front at its tail end.
        let mut pad = 0usize;
        while shoe.len() < SHOE_SIZE {
            shoe.insert(0, card(1 + (pad % 13) as u8, (pad % 4) as u8));
            pad += 1;
        }
        assert_eq!(shoe.len(), SHOE_SIZE);
        g.shoe.copy_from_slice(&shoe);
        g.drawn = SHOE_SIZE - pond_front.len();
        g
    }

    fn sorted_by_rank_suit(hand: &[u8]) -> bool {
        hand.windows(2)
            .all(|w| (card_rank(w[0]), card_suit(w[0])) <= (card_rank(w[1]), card_suit(w[1])))
    }

    #[test]
    fn deal_5_each_pond_42_sorted_hands() {
        let g = GoFish::new(42);
        assert_eq!(g.seats(), 2);
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.hand_counts(), [5, 5]);
        assert_eq!(g.pond_count(), 42);
        assert_eq!(g.books(), [0, 0]);
        assert!(sorted_by_rank_suit(g.hand(0)));
        assert!(sorted_by_rank_suit(g.hand(1)));

        // Every card appears exactly once across hands and pond.
        let mut all: Vec<u8> = Vec::new();
        all.extend_from_slice(g.hand(0));
        all.extend_from_slice(g.hand(1));
        all.extend_from_slice(&g.shoe[g.drawn..]);
        all.sort_unstable();
        let mut deck: Vec<u8> =
            (1..=13u8).flat_map(|r| (0..4u8).map(move |s| encode_card(r, s))).collect();
        deck.sort_unstable();
        assert_eq!(all, deck);

        // Deterministic per seed.
        assert_eq!(g, GoFish::new(42));
        assert_ne!(g.shoe, GoFish::new(43).shoe);
    }

    #[test]
    fn ask_transfers_all_of_rank_and_keeps_turn() {
        let mut g = staged(
            &[card(13, 0), card(2, 0)],
            &[card(13, 1), card(13, 2), card(3, 0)],
            &[card(5, 0)],
            0,
        );
        assert!(g.is_legal(GoFishMove::Ask(13)));
        g.apply(GoFishMove::Ask(13));

        assert_eq!(g.to_move(), 0, "a catch asks again");
        assert_eq!(g.last_ask_rank(), 13);
        assert_eq!(g.last_caught(), 2);
        assert_eq!(g.last_drew(), None);
        assert!(g.asks_seen(0, 13), "the public ask is remembered");
        assert!(!g.asks_seen(1, 13));
        assert_eq!(g.hand(1), &[card(3, 0)]);
        assert_eq!(g.count_rank(0, 13), 3);
        assert!(sorted_by_rank_suit(g.hand(0)));
    }

    #[test]
    fn ask_miss_draws_matching_rank_and_keeps_turn() {
        let mut g = staged(&[card(7, 0), card(2, 0)], &[card(3, 0)], &[card(7, 1), card(9, 0)], 0);
        g.apply(GoFishMove::Ask(7));

        assert_eq!(g.to_move(), 0, "drawing the asked rank asks again");
        assert_eq!(g.last_ask_rank(), 7);
        assert_eq!(g.last_caught(), 0);
        assert_eq!(g.last_drew(), Some(card(7, 1)));
        assert_eq!(g.hand(0).contains(&card(7, 1)), true);
        assert_eq!(g.pond_count(), 1);
    }

    #[test]
    fn ask_miss_draws_other_rank_and_passes() {
        let mut g = staged(&[card(7, 0), card(2, 0)], &[card(3, 0)], &[card(9, 0), card(4, 0)], 0);
        g.apply(GoFishMove::Ask(7));

        assert_eq!(g.to_move(), 1, "any other drawn rank passes the turn");
        assert_eq!(g.last_ask_rank(), 7);
        assert_eq!(g.last_caught(), 0);
        assert_eq!(g.last_drew(), Some(card(9, 0)));
        assert!(g.hand(0).contains(&card(9, 0)));
        assert!(sorted_by_rank_suit(g.hand(0)));
    }

    #[test]
    fn ask_miss_with_empty_pond_just_passes() {
        let mut g = staged(&[card(7, 0)], &[card(3, 0)], &[], 0);
        assert_eq!(g.pond_count(), 0);
        g.apply(GoFishMove::Ask(7));

        assert_eq!(g.to_move(), 1);
        assert_eq!(g.last_ask_rank(), 7);
        assert_eq!(g.last_caught(), 0);
        assert_eq!(g.last_drew(), None, "nothing to draw, nothing drawn");
        assert_eq!(g.hand(0), &[card(7, 0)]);
    }

    #[test]
    fn book_completes_at_four_and_ranks_leave_hand() {
        let mut g = staged(
            &[card(7, 0), card(7, 1), card(2, 0)],
            &[card(7, 2), card(7, 3)],
            &[card(9, 0)],
            0,
        );
        g.apply(GoFishMove::Ask(7));

        assert_eq!(g.books(), [1, 0]);
        assert!(g.is_booked(7));
        assert_eq!(g.hand(0), &[card(2, 0)], "all four 7s left the hand");
        assert_eq!(g.to_move(), 0, "the catch still keeps the turn");
        assert_eq!(g.last_caught(), 2);
        // The booked rank is never offered again.
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert_eq!(moves, vec![GoFishMove::Ask(2)]);
    }

    #[test]
    fn book_also_completes_on_the_drawn_card() {
        // Ask 7, miss, and the pond deals the fourth 7: book, and because it
        // is the asked rank the turn is kept.
        let mut g = staged(
            &[card(7, 0), card(7, 1), card(7, 2)],
            &[card(3, 0)],
            &[card(7, 3), card(9, 0)],
            0,
        );
        g.apply(GoFishMove::Ask(7));

        assert_eq!(g.last_drew(), Some(card(7, 3)));
        assert_eq!(g.books(), [1, 0]);
        assert!(g.is_booked(7));
        assert!(g.hand(0).is_empty());
        assert_eq!(g.to_move(), 0);
    }

    #[test]
    fn ask_illegal_for_rank_not_held_or_booked() {
        let mut g = staged(&[card(2, 0)], &[card(3, 0)], &[card(9, 0)], 0);
        assert!(g.is_legal(GoFishMove::Ask(2)));
        assert!(!g.is_legal(GoFishMove::Ask(9)), "rank not held");
        assert!(!g.is_legal(GoFishMove::Ask(0)));
        assert!(!g.is_legal(GoFishMove::Ask(14)));
        assert!(!g.is_legal(GoFishMove::Draw), "hand is not empty");

        g.booked_ranks[2] = true;
        assert!(!g.is_legal(GoFishMove::Ask(2)), "booked ranks cannot be asked");
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.is_empty() || !moves.contains(&GoFishMove::Ask(2)));
    }

    #[test]
    fn empty_hand_draw_code_and_pass() {
        let mut g = staged(&[], &[card(3, 0)], &[card(5, 0), card(9, 0)], 0);
        assert!(g.is_legal(GoFishMove::Draw));
        assert!(!g.is_legal(GoFishMove::Ask(5)));
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert_eq!(moves, vec![GoFishMove::Draw]);

        g.apply(GoFishMove::Draw);
        assert_eq!(g.hand(0), &[card(5, 0)]);
        assert_eq!(g.last_ask_rank(), 0);
        assert_eq!(g.last_caught(), 0);
        assert_eq!(g.last_drew(), Some(card(5, 0)));
        assert_eq!(g.to_move(), 1, "Draw always passes the turn");
        assert_eq!(g.pond_count(), 1);
    }

    #[test]
    fn win_by_books_at_13_and_draw_on_equal_books() {
        let mut g = staged(&[card(2, 0)], &[card(3, 0)], &[card(9, 0)], 0);
        g.books = [7, 6];
        assert_eq!(g.outcome(), Outcome::Won(0));

        g.books = [6, 7];
        assert_eq!(g.outcome(), Outcome::Won(1));

        // Exhaustion safety net: nobody can move, books decide — equal draws.
        let mut stuck = staged(&[], &[], &[], 0);
        stuck.books = [6, 6];
        assert_eq!(stuck.outcome(), Outcome::Draw);
        stuck.books = [8, 4];
        assert_eq!(stuck.outcome(), Outcome::Won(0));

        // A game whose hands still share a rank is ongoing even with the
        // pond empty: the ask can still transfer cards.
        let live = staged(&[card(2, 0)], &[card(2, 1)], &[], 0);
        assert_eq!(live.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn empty_hand_with_empty_pond_settles_by_books() {
        // Seat 0 has booked its last card (empty hand) and the pond is
        // exhausted: seat 0 can neither ask nor draw, and seat 1 asking an
        // empty hand only passes back. No future book is possible, so the
        // game settles by books instead of soft-locking the seat to move.
        let mut g = staged(&[], &[card(3, 0)], &[], 0);
        g.books = [2, 1];
        assert_eq!(g.outcome(), Outcome::Won(0));
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.is_empty(), "an empty-handed seat to move has no legal move");
        g.to_move = 1;
        assert_eq!(g.outcome(), Outcome::Won(0), "settled whoever is to move");
    }

    #[test]
    fn last_event_fields_describe_each_branch() {
        // Catch: caught > 0, nothing drawn.
        let mut catch = staged(&[card(11, 0)], &[card(11, 1), card(4, 0)], &[card(6, 0)], 1);
        catch.apply(GoFishMove::Ask(11));
        assert_eq!((catch.last_ask_rank(), catch.last_caught(), catch.last_drew()), (11, 1, None));
        assert_eq!(catch.to_move(), 1);

        // Miss, draw matches: caught 0, drew the asked rank, turn kept.
        let mut match_draw = staged(&[card(4, 0)], &[card(3, 0)], &[card(4, 1)], 0);
        match_draw.apply(GoFishMove::Ask(4));
        assert_eq!(
            (match_draw.last_ask_rank(), match_draw.last_caught(), match_draw.last_drew()),
            (4, 0, Some(card(4, 1)))
        );
        assert_eq!(match_draw.to_move(), 0);

        // Miss, draw differs: caught 0, drew another rank, turn passed.
        let mut other = staged(&[card(4, 0)], &[card(3, 0)], &[card(8, 1)], 0);
        other.apply(GoFishMove::Ask(4));
        assert_eq!(
            (other.last_ask_rank(), other.last_caught(), other.last_drew()),
            (4, 0, Some(card(8, 1)))
        );
        assert_eq!(other.to_move(), 1);

        // Miss, pond empty: caught 0, drew nothing, turn passed.
        let mut dry = staged(&[card(4, 0)], &[card(3, 0)], &[], 0);
        dry.apply(GoFishMove::Ask(4));
        assert_eq!((dry.last_ask_rank(), dry.last_caught(), dry.last_drew()), (4, 0, None));
        assert_eq!(dry.to_move(), 1);

        // Empty-hand Draw: no ask, the drawn card recorded, turn passed.
        let mut draw = staged(&[], &[card(3, 0)], &[card(12, 2)], 0);
        draw.apply(GoFishMove::Draw);
        assert_eq!(
            (draw.last_ask_rank(), draw.last_caught(), draw.last_drew()),
            (0, 0, Some(card(12, 2)))
        );
        assert_eq!(draw.to_move(), 1);
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = GoFish::new(1);
        assert_eq!(g.encode_move(GoFishMove::Draw), MOVE_DRAW);
        assert_eq!(g.encode_move(GoFishMove::Draw), 0);
        for rank in 1..=13u8 {
            let mv = GoFishMove::Ask(rank);
            assert_eq!(g.encode_move(mv), u32::from(rank));
            assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv));
        }
        assert_eq!(g.decode_move(0), Some(GoFishMove::Draw));
        assert_eq!(g.decode_move(1), Some(GoFishMove::Ask(1)));
        assert_eq!(g.decode_move(13), Some(GoFishMove::Ask(13)));
        assert_eq!(g.decode_move(14), None);
        assert_eq!(g.decode_move(u32::MAX), None);
    }

    #[test]
    fn ai_always_legal_all_difficulties() {
        for seed in 0..50u64 {
            let g = GoFish::new(seed);
            assert!(!g.outcome().is_over(), "fresh deal {seed}");
            for difficulty in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
                let mv = g.choose_move(difficulty, &mut seeded(seed.wrapping_add(1)));
                assert!(g.is_legal(mv), "seed {seed} {difficulty:?} chose {mv:?}");
            }
        }

        // Empty hand with a pond: every difficulty draws.
        let g = staged(&[], &[card(3, 0)], &[card(5, 0)], 0);
        for difficulty in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
            assert_eq!(g.choose_move(difficulty, &mut seeded(3)), GoFishMove::Draw);
        }

        // Finished game: the dummy Draw, never a panic, never asked by Session.
        let mut done = staged(&[card(2, 0)], &[card(3, 0)], &[], 0);
        done.books = [7, 6];
        assert!(done.outcome().is_over());
        assert_eq!(done.choose_move(Difficulty::Hard, &mut seeded(3)), GoFishMove::Draw);
    }

    #[test]
    fn medium_asks_rank_opponent_revealed() {
        // Seat 1 (AI, to move) holds two 2s and a king; seat 0 has publicly
        // asked for both 2s and kings. Medium prefers opponent-revealed
        // ranks and, among them, the rank with most copies in hand: the 2s.
        let mut g = staged(
            &[card(2, 0), card(13, 0)],
            &[card(2, 1), card(2, 2), card(13, 1), card(9, 0)],
            &[card(6, 0)],
            1,
        );
        g.asks_seen[0][2] = true;
        g.asks_seen[0][13] = true;
        for seed in 0..10u64 {
            assert_eq!(
                g.choose_move(Difficulty::Medium, &mut seeded(seed)),
                GoFishMove::Ask(2),
                "seed {seed}"
            );
        }

        // Without any opponent ask, Medium falls back to a random held rank
        // (still always legal).
        let blind = staged(
            &[card(2, 0), card(13, 0)],
            &[card(2, 1), card(2, 2), card(13, 1), card(9, 0)],
            &[card(6, 0)],
            1,
        );
        for seed in 0..10u64 {
            let mv = blind.choose_move(Difficulty::Medium, &mut seeded(seed));
            assert!(blind.is_legal(mv), "seed {seed} chose {mv:?}");
        }
    }

    #[test]
    fn hard_avoids_provably_pointless_ask() {
        // Seat 1 (AI, to move) staged holding all four 9s plus a 5; seat 0
        // has asked for both 9s and 5s. Medium takes the revealed rank with
        // most copies — the 9s — but every 9 is already in the AI's own hand,
        // so no 9 can be in the opponent's hand: Hard drops the 9s and asks
        // for the 5 instead. (Staged hands bypass book collection, which is
        // exactly the provably-pointless shape Hard guards against.)
        let mut g = staged(
            &[card(5, 1), card(3, 0)],
            &[card(9, 0), card(9, 1), card(9, 2), card(9, 3), card(5, 0)],
            &[card(6, 0)],
            1,
        );
        g.asks_seen[0][9] = true;
        g.asks_seen[0][5] = true;
        assert_eq!(g.choose_move(Difficulty::Medium, &mut seeded(1)), GoFishMove::Ask(9));
        for seed in 0..10u64 {
            assert_eq!(
                g.choose_move(Difficulty::Hard, &mut seeded(seed)),
                GoFishMove::Ask(5),
                "seed {seed}"
            );
        }
    }

    #[test]
    fn replay_determinism_same_seed_same_asks() {
        fn first_legal(g: &GoFish) -> GoFishMove {
            let mut moves = Vec::new();
            g.legal_moves(&mut moves);
            moves[0]
        }

        let mut first = GoFish::new(0xC0FFEE);
        let mut log = Vec::new();
        for _ in 0..500 {
            if first.outcome().is_over() {
                break;
            }
            let mut moves = Vec::new();
            first.legal_moves(&mut moves);
            if moves.is_empty() {
                break;
            }
            let mv = first_legal(&first);
            assert!(first.is_legal(mv));
            log.push(mv);
            first.apply(mv);
        }
        assert!(!log.is_empty());

        let mut replay = GoFish::new(0xC0FFEE);
        for &mv in &log {
            assert!(replay.is_legal(mv));
            replay.apply(mv);
        }
        assert_eq!(first, replay, "seed + move log rebuilds the state");
        assert_eq!(first.rng_state(), GoFish::new(0xC0FFEE).rng_state());
    }

    #[test]
    fn fresh_state_redeals() {
        let g = GoFish::new(9);
        let fresh0 = g.fresh_state(42, 0);
        assert_eq!(fresh0, GoFish::new(42), "games_started 0 is a plain reseed");
        let fresh1 = g.fresh_state(42, 1);
        let fresh2 = g.fresh_state(42, 2);
        assert_ne!(fresh1.shoe, fresh2.shoe, "each restart deals a new shoe");
        assert_ne!(fresh1.shoe, g.shoe);
        assert_eq!(fresh1.hand_counts(), [5, 5]);
        assert_eq!(fresh1.pond_count(), 42);
        assert_eq!(fresh1.books(), [0, 0]);
        assert_eq!(fresh1.to_move(), 0);
    }

    #[test]
    fn illegal_apply_is_noop_and_over_apply_is_noop() {
        let mut g = staged(&[card(2, 0)], &[card(3, 0)], &[card(9, 0)], 0);
        let before = g.clone();
        g.apply(GoFishMove::Ask(9));
        assert_eq!(g, before, "asking for an unheld rank changes nothing");
        g.apply(GoFishMove::Draw);
        assert_eq!(g, before, "Draw with cards in hand changes nothing");

        g.books = [7, 6];
        let finished = g.clone();
        g.apply(GoFishMove::Ask(2));
        assert_eq!(g, finished, "no moves apply after the game ends");
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.is_empty());
        assert!(!g.is_legal(GoFishMove::Ask(2)));
    }
}
