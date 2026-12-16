//! Set: find sets of three cards on a shared board, solo.
//!
//! # Rules
//! - One seat (solo). The player taps cards to select/deselect them. A card
//!   is a move: the board position `0..21` (see [`Rules::apply`]).
//! - The third distinct card tapped completes a *claim*:
//!   - if the three cards form a set, `sets_found` grows by one, the three
//!     cards leave the board and their slots are refilled in place from the
//!     deck (in ascending position order), or left empty ([`EMPTY_SLOT`],
//!     255) once the deck is exhausted; the selection clears;
//!   - if they do not form a set, `mistakes` grows by one and **all three
//!     cards deselect** (the classic digital behaviour: a wrong claim does
//!     not leave two cards selected for the next attempt). Documented here
//!     because physical play would let the player keep thinking over two
//!     face-up cards.
//! - A set is three distinct cards where every attribute is either the same
//!   on all three cards or different on all three cards (see [`is_set`]).
//! - The board starts with 12 cards. When no set is present and the deck
//!   still has cards, three more cards are dealt automatically, growing the
//!   board to 15, then 18, then 21 ([`MAX_BOARD_SIZE`]); this repeats until
//!   a set is present or the deck/board cap is reached. (21 distinct cards
//!   always contain a set — the largest cap-set in this 4-attribute,
//!   3-value space has 20 cards — so the cap is never a dead end in a real
//!   game, only in a staged one.)
//! - The game ends when the deck is empty and no set remains on the board
//!   (including when the board is completely empty). Completion is always
//!   a win for seat 0: [`Outcome::Won(0)`]. The score is `sets_found`.
//! - Simplification vs. the physical game: on a grown board (15/18/21
//!   cards) claimed slots are still refilled from the deck, keeping the
//!   board at the grown size, rather than shrinking back towards 12 as
//!   physical SET does. Refills stop as soon as the deck runs out.
//!
//! # Cards
//! A card is one byte, id `0..81`, encoding four base-3 attributes:
//!
//! ```text
//! id        = (count - 1) * 27 + color * 9 + shape * 3 + shading
//! count     = id / 27 + 1            -- 1..3 shapes on the card
//! color     = (id / 9) % 3           -- 0 red, 1 green, 2 purple
//! shape     = (id / 3) % 3           -- 0 diamond, 1 oval, 2 squiggle
//! shading   = id % 3                 -- 0 filled, 1 striped, 2 outline
//! ```
//!
//! [`EMPTY_SLOT`] (255) marks a board slot with no card once the deck is
//! exhausted; it is never a real card id.
//!
//! # Replay and the RNG
//! A game is fully determined by the seed plus the tap log, so the deck is
//! shuffled at construction by Fisher–Yates over a `u64` SplitMix64 state
//! carried in the game state (the same stepping/finaliser as
//! [`crate::games::pig`] and [`crate::games::blackjack`]). The state is
//! advanced by the initial shuffle and then left untouched — dealing just
//! pops cards off the remaining deck. `fresh_state` deals a new deck from
//! a derived seed (WordHunch-style), so restarts never replay the same deal.
//!
//! # Move codes (FFI contract)
//! A move is a board position `0..21` and encodes as itself. The board view
//! for clients is `BoardView::SetGame { cards, selected, sets_found,
//! mistakes, deck_count }` (see [`SetGame::board`] and
//! [`SetGame::selected_flags`]).

use crate::rng::{GameRng, derive_seed};
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};

/// Cards in a SET deck: 3^4 combinations of the four attributes.
pub const DECK_SIZE: usize = 81;
/// Cards dealt to open the board.
pub const INITIAL_BOARD_SIZE: usize = 12;
/// Largest board, reached by repeatedly dealing 3 extra cards ([`INITIAL_BOARD_SIZE`]
/// + 3×3) while no set is present.
pub const MAX_BOARD_SIZE: usize = 21;
/// Board-slot value for "no card here" (claimed after the deck ran out).
pub const EMPTY_SLOT: u8 = 255;

/// Fixed seed for `Default`: games constructed without an explicit seed
/// (tests, defaults) still get a deterministic, non-degenerate shuffle.
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

/// Encodes a card id from its attributes: `count` 1–3 shapes, `color` 0–2
/// (red/green/purple), `shape` 0–2 (diamond/oval/squiggle), `shading` 0–2
/// (filled/striped/outline). See the module docs for the byte layout.
pub fn encode_card(count: u8, color: u8, shape: u8, shading: u8) -> u8 {
    debug_assert!(
        (1..=3).contains(&count) && color < 3 && shape < 3 && shading < 3,
        "bad SET card {count}/{color}/{shape}/{shading}"
    );
    (count - 1) * 27 + color * 9 + shape * 3 + shading
}

/// Decodes a card id into `(count, color, shape, shading)`: count 1–3,
/// the rest 0–2 (see [`encode_card`]). Only meaningful for ids `0..81`.
pub fn card_attributes(card: u8) -> (u8, u8, u8, u8) {
    (card / 27 + 1, (card / 9) % 3, (card / 3) % 3, card % 3)
}

/// Number of shapes on a card: 1–3.
pub fn card_count(card: u8) -> u8 {
    card / 27 + 1
}

/// Card colour digit: 0 red, 1 green, 2 purple.
pub fn card_color(card: u8) -> u8 {
    (card / 9) % 3
}

/// Card shape digit: 0 diamond, 1 oval, 2 squiggle.
pub fn card_shape(card: u8) -> u8 {
    (card / 3) % 3
}

/// Card shading digit: 0 filled, 1 striped, 2 outline.
pub fn card_shading(card: u8) -> u8 {
    card % 3
}

/// True when three cards form a set: distinct, valid (`0..81`) cards whose
/// every attribute is all-equal or all-different across the three cards.
pub fn is_set(a: u8, b: u8, c: u8) -> bool {
    if a >= DECK_SIZE as u8 || b >= DECK_SIZE as u8 || c >= DECK_SIZE as u8 {
        return false;
    }
    if a == b || b == c || a == c {
        return false;
    }
    let (ac, acol, ash, ashade) = card_attributes(a);
    let (bc, bcol, bshape, bshade) = card_attributes(b);
    let (cc, ccol, cshape, cshade) = card_attributes(c);
    let same_or_different =
        |x: u8, y: u8, z: u8| -> bool { (x == y && y == z) || (x != y && y != z && x != z) };
    same_or_different(ac, bc, cc)
        && same_or_different(acol, bcol, ccol)
        && same_or_different(ash, bshape, cshape)
        && same_or_different(ashade, bshade, cshade)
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

/// A fresh 81-card deck shuffled by Fisher–Yates over `state`, which the
/// shuffle advances (and leaves advanced, like Pig's dice state). Index 0
/// is the front of the deck — the next card dealt.
fn shuffled_deck(state: &mut u64) -> Vec<u8> {
    let mut deck: Vec<u8> = (0..DECK_SIZE as u8).collect();
    for i in (1..DECK_SIZE).rev() {
        let j = (splitmix_next(state) % (i as u64 + 1)) as usize;
        deck.swap(i, j);
    }
    deck
}

/// A solo Set game: 12–21 cards on the board, tapped three at a time.
///
/// The board is a `Vec` because it grows from 12 to at most
/// [`MAX_BOARD_SIZE`] cards while no set is present; claimed slots whose
/// replacement cannot be dealt stay in place as [`EMPTY_SLOT`] so board
/// positions (move codes) never shift mid-game.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct SetGame {
    /// SplitMix64 state after the initial shuffle; carried so the position
    /// (seed + tap log) rebuilds byte-for-byte, mirroring Blackjack. Dealing
    /// reads the deck, never this state.
    rng_state: u64,
    /// Board slots in position order: a card id `0..81`, or [`EMPTY_SLOT`]
    /// once the deck has run out and the slot's set was claimed. Length is
    /// 12–21 (see the module docs on growth).
    board: Vec<u8>,
    /// Remaining undealt cards, front (index 0) dealt next.
    deck: Vec<u8>,
    /// Currently tapped board positions, in tap order (0–2 between moves;
    /// a third tap resolves the claim and clears this).
    selected: Vec<u8>,
    /// Sets claimed so far — the solo score.
    sets_found: u16,
    /// Wrong claims (three tapped cards that were not a set) so far.
    mistakes: u16,
}

impl Default for SetGame {
    fn default() -> Self {
        Self::new(DEFAULT_SEED)
    }
}

impl SetGame {
    /// New game from `seed`: shuffle the 81-card deck, deal
    /// [`INITIAL_BOARD_SIZE`] cards, then deal 3 more at a time (to at most
    /// [`MAX_BOARD_SIZE`]) while no set is on the board and the deck lasts.
    pub fn new(seed: u64) -> Self {
        let mut rng_state = seed;
        let mut deck = shuffled_deck(&mut rng_state);
        let mut board = Vec::with_capacity(MAX_BOARD_SIZE);
        for _ in 0..INITIAL_BOARD_SIZE {
            board.push(deck.remove(0));
        }
        let mut game =
            Self { rng_state, board, deck, selected: Vec::new(), sets_found: 0, mistakes: 0 };
        game.grow_until_set_present();
        game
    }

    /// Board slots in position order (move-code order): a card id `0..81`,
    /// or [`EMPTY_SLOT`] (255) for a claimed slot that could not be refilled.
    pub fn board(&self) -> &[u8] {
        &self.board
    }

    /// Currently selected board positions, in tap order (at most 2 between
    /// moves; a third tap resolves immediately and clears the selection).
    pub fn selected(&self) -> &[u8] {
        &self.selected
    }

    /// Selection as one flag per board slot, aligned with [`SetGame::board`]
    /// — the shape the FFI board view carries.
    pub fn selected_flags(&self) -> Vec<bool> {
        self.board.iter().enumerate().map(|(pos, _)| self.selected.contains(&(pos as u8))).collect()
    }

    /// Whether `position` is currently tapped.
    pub fn is_selected(&self, position: u8) -> bool {
        self.selected.contains(&position)
    }

    /// Sets claimed so far (the score).
    pub fn sets_found(&self) -> u16 {
        self.sets_found
    }

    /// Wrong three-card claims so far.
    pub fn mistakes(&self) -> u16 {
        self.mistakes
    }

    /// Cards still in the deck (not yet dealt to the board).
    pub fn deck_count(&self) -> u16 {
        self.deck.len() as u16
    }

    /// Remaining undealt cards, front first.
    pub fn deck(&self) -> &[u8] {
        &self.deck
    }

    /// SplitMix64 state left behind by the initial shuffle.
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }

    /// True once the deck is empty and no set remains on the board.
    pub fn is_over(&self) -> bool {
        self.outcome().is_over()
    }

    /// The first set on the board as three board positions (lowest indices
    /// first). Empty slots are skipped. `None` when no three live cards
    /// form a set (e.g. fewer than 3 live cards, or a cleared board).
    pub fn find_set(&self) -> Option<(u8, u8, u8)> {
        let live: Vec<(u8, u8)> = self
            .board
            .iter()
            .enumerate()
            .filter(|&(_, &card)| card != EMPTY_SLOT)
            .map(|(pos, &card)| (pos as u8, card))
            .collect();
        for i in 0..live.len() {
            for j in i + 1..live.len() {
                for k in j + 1..live.len() {
                    if is_set(live[i].1, live[j].1, live[k].1) {
                        return Some((live[i].0, live[j].0, live[k].0));
                    }
                }
            }
        }
        None
    }

    /// Whether any three live cards on the board form a set.
    pub fn has_set_on_board(&self) -> bool {
        self.find_set().is_some()
    }

    /// Deals 3 more cards while no set is present, the deck has cards, and
    /// the board is below [`MAX_BOARD_SIZE`]. Called after the initial deal
    /// and after a claimed set is replaced (the replacement cards may leave
    /// a set-free board).
    fn grow_until_set_present(&mut self) {
        while !self.has_set_on_board() && !self.deck.is_empty() && self.board.len() < MAX_BOARD_SIZE
        {
            for _ in 0..3 {
                if self.deck.is_empty() {
                    break;
                }
                let card = self.deck.remove(0);
                self.board.push(card);
            }
        }
    }

    /// Resolves a completed three-card claim. `positions` are the tapped
    /// board positions (in tap order); replacement deals in ascending
    /// position order so the result does not depend on tap order.
    fn resolve_claim(&mut self, positions: &[u8]) {
        debug_assert_eq!(positions.len(), 3);
        let cards: Vec<u8> = positions.iter().map(|&pos| self.board[pos as usize]).collect();
        self.selected.clear();
        if is_set(cards[0], cards[1], cards[2]) {
            self.sets_found = self.sets_found.saturating_add(1);
            let mut ascending: Vec<u8> = positions.to_vec();
            ascending.sort_unstable();
            for pos in ascending {
                self.board[pos as usize] =
                    if self.deck.is_empty() { EMPTY_SLOT } else { self.deck.remove(0) };
            }
            // The refilled board may now hold no set; deal on if possible.
            self.grow_until_set_present();
        } else {
            // Wrong claim: count the mistake and deselect all three cards.
            self.mistakes = self.mistakes.saturating_add(1);
        }
    }
}

impl Rules for SetGame {
    /// A move is the board position tapped (0–20).
    type Move = u8;

    fn seats(&self) -> u8 {
        1
    }

    fn to_move(&self) -> Seat {
        0
    }

    fn legal_moves(&self, out: &mut Vec<u8>) {
        if self.outcome().is_over() {
            return;
        }
        out.extend(
            self.board
                .iter()
                .enumerate()
                .filter(|&(_, &card)| card != EMPTY_SLOT)
                .map(|(pos, _)| pos as u8),
        );
    }

    fn apply(&mut self, mv: u8) {
        if self.outcome().is_over() {
            return;
        }
        let pos = mv as usize;
        // Taps outside the board or on an empty slot are no-ops, not panics.
        if pos >= self.board.len() || self.board[pos] == EMPTY_SLOT {
            return;
        }
        debug_assert!(self.is_legal(mv), "illegal SET tap {mv} in {self:?}");
        // Toggle the tapped card.
        if let Some(at) = self.selected.iter().position(|&p| p == mv) {
            self.selected.remove(at);
            return;
        }
        self.selected.push(mv);
        if self.selected.len() == 3 {
            let claim = self.selected.clone();
            self.resolve_claim(&claim);
        }
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // `games_started == 0` is a plain reseed from `seed`. Restarts mix
        // the restart count in (WordHunch-style, trying successive streams
        // until the deal differs) so a restart never replays the same deal.
        if games_started == 0 {
            return Self::new(seed);
        }
        for attempt in 0..1000u64 {
            let candidate = Self::new(derive_seed(
                seed,
                games_started.wrapping_mul(1000).wrapping_add(attempt),
            ));
            if candidate.board != self.board || candidate.deck != self.deck {
                return candidate;
            }
        }
        Self::new(derive_seed(seed, games_started))
    }

    fn outcome(&self) -> Outcome {
        // Complete (and won, solo) once the deck is empty and no set
        // remains on the board — leftover cards, if any, are a cap-set the
        // player cannot claim. While the deck has cards a set-free board
        // is dealt up to, not terminal.
        if self.deck.is_empty() && !self.has_set_on_board() {
            Outcome::Won(0)
        } else {
            Outcome::Ongoing
        }
    }

    fn is_legal(&self, mv: u8) -> bool {
        let pos = mv as usize;
        pos < self.board.len() && self.board[pos] != EMPTY_SLOT && !self.outcome().is_over()
    }

    fn encode_move(&self, mv: u8) -> u32 {
        mv as u32
    }

    fn decode_move(&self, code: u32) -> Option<u8> {
        if code < MAX_BOARD_SIZE as u32 { Some(code as u8) } else { None }
    }
}

impl AiPlayer for SetGame {
    // Set is solo, so there is no AI seat. Return a legal tap rather than
    // panicking if a generic session ever asks; the FFI layer never offers
    // an AI seat for this game.
    fn choose_move(&self, _difficulty: Difficulty, _rng: &mut GameRng) -> u8 {
        let mut moves = Vec::new();
        self.legal_moves(&mut moves);
        moves.first().copied().unwrap_or(0)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Board position of a staged game's cards for readability.
    fn c(count: u8, color: u8, shape: u8, shading: u8) -> u8 {
        encode_card(count, color, shape, shading)
    }

    /// A game staged with `board`/`deck` as dealt (front of deck first) and
    /// a clean score/selection. The shuffle state keeps `new(7)`'s.
    fn staged(board: &[u8], deck: &[u8]) -> SetGame {
        let mut g = SetGame::new(7);
        g.board = board.to_vec();
        g.deck = deck.to_vec();
        g.selected.clear();
        g.sets_found = 0;
        g.mistakes = 0;
        g
    }

    /// Whether any three (live) cards in `cards` form a set.
    fn any_set(cards: &[u8]) -> bool {
        let live: Vec<u8> = cards.iter().copied().filter(|&card| card != EMPTY_SLOT).collect();
        for i in 0..live.len() {
            for j in i + 1..live.len() {
                for k in j + 1..live.len() {
                    if is_set(live[i], live[j], live[k]) {
                        return true;
                    }
                }
            }
        }
        false
    }

    /// A staged board holding two disjoint sets plus filler:
    /// positions 2/5/9 are `c(1,0,0,0) / c(2,0,0,0) / c(3,0,0,0)` (count
    /// varies) and positions 0/1/3 are `c(1,1,0,0..3)` (shading varies), so
    /// claiming one set always leaves the other. All ids are distinct.
    fn two_set_board() -> [u8; 12] {
        [9, 10, 0, 11, 20, 27, 21, 22, 33, 54, 44, 80]
    }

    #[test]
    fn card_encoding_round_trips_all_81_cards() {
        assert_eq!(encode_card(1, 0, 0, 0), 0);
        assert_eq!(encode_card(3, 2, 2, 2), 80);
        assert_eq!(card_attributes(0), (1, 0, 0, 0));
        assert_eq!(card_attributes(80), (3, 2, 2, 2));
        // 40 = 1*27 + 1*9 + 1*3 + 1.
        assert_eq!(card_attributes(40), (2, 1, 1, 1));
        let mut ids = Vec::new();
        for count in 1..=3u8 {
            for color in 0..3u8 {
                for shape in 0..3u8 {
                    for shading in 0..3u8 {
                        let id = c(count, color, shape, shading);
                        assert_eq!(card_attributes(id), (count, color, shape, shading));
                        assert_eq!(card_count(id), count);
                        assert_eq!(card_color(id), color);
                        assert_eq!(card_shape(id), shape);
                        assert_eq!(card_shading(id), shading);
                        ids.push(id);
                    }
                }
            }
        }
        ids.sort_unstable();
        assert_eq!(ids, (0..81u8).collect::<Vec<_>>(), "encoding covers 0..81 exactly once");
    }

    #[test]
    fn is_set_accepts_every_same_or_different_pattern() {
        // Every attribute different.
        assert!(is_set(c(1, 0, 0, 0), c(2, 1, 1, 1), c(3, 2, 2, 2)));
        // Exactly one attribute varies (all different), the rest are equal.
        assert!(is_set(c(1, 0, 0, 0), c(2, 0, 0, 0), c(3, 0, 0, 0)), "count varies");
        assert!(is_set(c(1, 0, 0, 0), c(1, 1, 0, 0), c(1, 2, 0, 0)), "color varies");
        assert!(is_set(c(1, 0, 0, 0), c(1, 0, 1, 0), c(1, 0, 2, 0)), "shape varies");
        assert!(is_set(c(1, 0, 0, 0), c(1, 0, 0, 1), c(1, 0, 0, 2)), "shading varies");
        // Mixed: count equal, color/shape/shading all different.
        assert!(is_set(c(1, 0, 0, 0), c(1, 1, 1, 1), c(1, 2, 2, 2)));
        // Mixed the other way: count/shape all different, color/shading equal.
        assert!(is_set(c(1, 0, 0, 0), c(2, 0, 1, 0), c(3, 0, 2, 0)));
    }

    #[test]
    fn is_set_rejects_two_same_one_different_in_any_attribute() {
        // Each triple breaks exactly one attribute ("two same, one
        // different"); the other three attributes are all-different.
        assert!(!is_set(c(1, 0, 0, 0), c(2, 1, 1, 1), c(2, 2, 2, 2)), "count 1,2,2");
        assert!(!is_set(c(1, 0, 0, 0), c(2, 1, 1, 1), c(3, 1, 2, 2)), "color 0,1,1");
        assert!(!is_set(c(1, 0, 0, 0), c(2, 1, 1, 1), c(3, 2, 1, 2)), "shape 0,1,1");
        assert!(!is_set(c(1, 0, 0, 0), c(2, 1, 1, 1), c(3, 2, 2, 1)), "shading 0,1,1");
        // Duplicates, empty slots and out-of-deck ids are never a set.
        assert!(!is_set(0, 0, 27));
        assert!(!is_set(0, 27, 27));
        assert!(!is_set(EMPTY_SLOT, 27, 54));
        assert!(!is_set(81, 27, 54));
    }

    #[test]
    fn deal_is_12_distinct_cards_when_the_first_12_hold_a_set() {
        // Some seeds deal a set in the first 12 (no growth); find one
        // deterministically rather than baking in a shuffle-specific seed.
        let seed = (0..10_000u64)
            .find(|&s| {
                let g = SetGame::new(s);
                g.board().len() == INITIAL_BOARD_SIZE && g.has_set_on_board()
            })
            .expect("some seed deals 12 cards holding a set");
        let g = SetGame::new(seed);
        let mut live = g.board().to_vec();
        live.sort_unstable();
        live.dedup();
        assert_eq!(g.board().len(), 12);
        assert_eq!(live.len(), 12, "the 12 dealt cards are distinct");
        assert!(live.iter().all(|&card| card < DECK_SIZE as u8));
        assert_eq!(g.deck_count(), 81 - 12);
        assert_eq!(g.selected(), &[] as &[u8]);
        assert_eq!(g.sets_found(), 0);
        assert_eq!(g.mistakes(), 0);
        assert_eq!(g.seats(), 1);
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn deal_is_deterministic_and_the_whole_deck_is_accounted_for() {
        let a = SetGame::new(42);
        let b = SetGame::new(42);
        assert_eq!(a, b, "same seed must deal the same game");
        assert_ne!(SetGame::new(43).board(), a.board(), "a different seed deals differently");
        // Board + deck is exactly one 81-card deck, whatever the growth.
        let mut all: Vec<u8> = a.board().iter().copied().filter(|&x| x != EMPTY_SLOT).collect();
        all.extend_from_slice(a.deck());
        all.sort_unstable();
        assert_eq!(all, (0..81u8).collect::<Vec<_>>());
        assert_eq!(a.rng_state(), SetGame::new(42).rng_state());
        assert!(a.board().len() >= 12 && a.board().len() <= MAX_BOARD_SIZE);
        assert_eq!(a.board().len() % 3, 0);
        assert!(a.has_set_on_board(), "a fresh board always offers a set");
    }

    #[test]
    fn board_grows_by_three_when_the_first_12_hold_no_set() {
        // Find a seed whose deal grew past 12. Growth appends, so the first
        // 12 slots are the original deal — which must hold no set.
        let seed = (0..10_000u64)
            .find(|&s| SetGame::new(s).board().len() > INITIAL_BOARD_SIZE)
            .expect("some seed deals a set-free first 12");
        let g = SetGame::new(seed);
        assert!(g.board().len() > 12, "board grew: {:?}", g.board());
        assert!((15..=MAX_BOARD_SIZE).contains(&g.board().len()));
        assert!(!any_set(&g.board()[..12]), "the original 12 held no set");
        assert!(g.has_set_on_board(), "growth stopped only once a set appeared");
        let live: Vec<u8> = g.board().iter().copied().filter(|&x| x != EMPTY_SLOT).collect();
        assert_eq!(live.len() + g.deck_count() as usize, DECK_SIZE);
    }

    #[test]
    fn grow_until_set_present_appends_the_next_deck_cards() {
        // 12 cards with no set among them (a cap-set), deck front [0, 2, 3].
        let cap12 = [30, 54, 57, 46, 69, 24, 61, 9, 32, 52, 25, 1];
        let mut g = staged(&cap12, &[0, 2, 3, 40]);
        assert!(!g.has_set_on_board());
        g.grow_until_set_present();
        assert_eq!(g.board().len(), 15);
        assert_eq!(&g.board()[12..], &[0, 2, 3], "growth deals the deck front, in order");
        assert_eq!(g.deck(), &[40]);
        assert!(g.has_set_on_board());
    }

    #[test]
    fn tapping_toggles_selection() {
        let mut g = staged(&two_set_board(), &[30, 31, 32, 40]);
        g.apply(4);
        assert_eq!(g.selected(), &[4]);
        assert!(g.is_selected(4));
        assert_eq!(g.selected_flags(), {
            let mut flags = vec![false; 12];
            flags[4] = true;
            flags
        });
        g.apply(6);
        assert_eq!(g.selected(), &[4, 6]);
        g.apply(4);
        assert_eq!(g.selected(), &[6], "tapping a selected card deselects it");
        g.apply(6);
        assert_eq!(g.selected(), &[] as &[u8]);
        assert_eq!(g.mistakes(), 0, "toggling cards never counts as a claim");
        assert_eq!(g.sets_found(), 0);
        assert_eq!(g.board(), &two_set_board());
    }

    #[test]
    fn tapping_an_empty_slot_or_off_the_board_is_a_no_op() {
        let mut board = two_set_board();
        board[3] = EMPTY_SLOT;
        let mut g = staged(&board, &[]);
        g.apply(4);
        let before = g.clone();
        g.apply(3); // empty slot
        g.apply(99); // off the board
        g.apply(255);
        assert_eq!(g, before);
        assert_eq!(g.selected(), &[4]);
    }

    #[test]
    fn valid_set_replaces_from_the_deck_and_counts() {
        // Claim positions 2/5/9 (the count-varying set), tapped out of order.
        let mut g = staged(&two_set_board(), &[30, 31, 32, 40]);
        for pos in [9u8, 2, 5] {
            assert!(g.is_legal(pos));
            g.apply(pos);
        }
        assert_eq!(g.sets_found(), 1);
        assert_eq!(g.mistakes(), 0);
        assert_eq!(g.selected(), &[] as &[u8], "the claim clears the selection");
        // Replacements refill the claimed slots in ascending position order.
        assert_eq!(g.board()[2], 30);
        assert_eq!(g.board()[5], 31);
        assert_eq!(g.board()[9], 32);
        assert_eq!(g.board().len(), 12, "the second set remains, so no growth");
        assert_eq!(g.deck(), &[40]);
        assert_eq!(g.deck_count(), 1);
        assert_eq!(g.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn valid_set_with_an_empty_deck_leaves_empty_slots() {
        let mut g = staged(&two_set_board(), &[]);
        for pos in [2u8, 5, 9] {
            g.apply(pos);
        }
        assert_eq!(g.sets_found(), 1);
        assert_eq!(g.board()[2], EMPTY_SLOT);
        assert_eq!(g.board()[5], EMPTY_SLOT);
        assert_eq!(g.board()[9], EMPTY_SLOT);
        assert_eq!(g.board().len(), 12, "slots stay put so positions never shift");
        // The untouched set at 0/1/3 keeps the game going.
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert!(!g.is_legal(2), "an emptied slot is not tappable");
    }

    #[test]
    fn invalid_set_clears_the_selection_and_counts_a_mistake() {
        // Positions 0/1/2 are cards 9/10/0: color runs 1,1,0 — not a set.
        let mut g = staged(&two_set_board(), &[30, 31, 32, 40]);
        g.apply(0);
        g.apply(1);
        assert_eq!(g.selected(), &[0, 1]);
        assert_eq!(g.mistakes(), 0);
        g.apply(2);
        assert_eq!(g.mistakes(), 1);
        assert_eq!(g.sets_found(), 0);
        assert_eq!(g.selected(), &[] as &[u8], "a wrong claim deselects all three");
        assert_eq!(g.board(), &two_set_board(), "a wrong claim changes no cards");
        assert_eq!(g.deck(), &[30, 31, 32, 40], "a wrong claim deals nothing");
    }

    #[test]
    fn replacement_leaving_no_set_grows_the_board() {
        // Claiming positions 1/2/5 (cards 2/43/75) and refilling with
        // 42/44/11 leaves a set-free 12 (the rest of the board plus the
        // refills); growth must then append the next three deck cards.
        let board = [20, 2, 43, 10, 71, 75, 7, 18, 65, 55, 47, 63];
        let mut g = staged(&board, &[42, 44, 11, 25, 19, 0]);
        for pos in [1u8, 2, 5] {
            g.apply(pos);
        }
        assert_eq!(g.sets_found(), 1);
        assert_eq!(g.board()[1], 42);
        assert_eq!(g.board()[2], 44);
        assert_eq!(g.board()[5], 11);
        assert_eq!(g.board().len(), 15, "set-free after refill, so 3 more cards are dealt");
        assert_eq!(&g.board()[12..], &[25, 19, 0]);
        assert!(g.deck().is_empty());
        assert!(g.has_set_on_board(), "the grown board offers a set again");
        assert_eq!(g.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn completion_when_the_deck_is_empty_and_the_board_is_cleared() {
        let mut board = [EMPTY_SLOT; 12];
        board[..3].copy_from_slice(&[c(1, 0, 0, 0), c(2, 0, 0, 0), c(3, 0, 0, 0)]);
        let mut g = staged(&board, &[]);
        assert_eq!(g.outcome(), Outcome::Ongoing, "a set remains, so play continues");
        for pos in [0u8, 1, 2] {
            g.apply(pos);
        }
        assert_eq!(g.sets_found(), 1);
        assert!(g.board().iter().all(|&x| x == EMPTY_SLOT));
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert!(g.is_over());
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.is_empty());
        let settled = g.clone();
        g.apply(0);
        assert_eq!(g, settled, "taps after completion are no-ops");
    }

    #[test]
    fn completion_with_leftover_cards_but_no_set() {
        // A set-free board with an empty deck is already over (Won solo),
        // even though cards remain face-up.
        let cap12 = [30, 54, 57, 46, 69, 24, 61, 9, 32, 52, 25, 1];
        let g = staged(&cap12, &[]);
        assert!(!g.has_set_on_board());
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert!(!g.is_legal(0));
    }

    #[test]
    fn legal_moves_are_the_live_positions_only_while_ongoing() {
        let mut g = staged(&two_set_board(), &[30]);
        assert!(g.is_legal(0));
        assert!(!g.is_legal(12), "past the board's end");
        assert!(!g.is_legal(255));
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert_eq!(moves, (0..12u8).collect::<Vec<_>>());

        let mut with_hole = two_set_board();
        with_hole[4] = EMPTY_SLOT;
        let g2 = staged(&with_hole, &[30]);
        let mut moves = Vec::new();
        g2.legal_moves(&mut moves);
        assert_eq!(moves.len(), 11);
        assert!(!moves.contains(&4), "empty slots are never offered");
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let seed = (0..10_000u64)
            .find(|&s| SetGame::new(s).board().len() == INITIAL_BOARD_SIZE)
            .expect("some seed deals exactly 12");
        let g = SetGame::new(seed);
        for pos in 0..12u8 {
            assert_eq!(g.decode_move(g.encode_move(pos)), Some(pos));
        }
        assert_eq!(g.decode_move(MAX_BOARD_SIZE as u32 - 1), Some(20));
        assert_eq!(g.decode_move(MAX_BOARD_SIZE as u32), None);
        assert_eq!(g.decode_move(u32::MAX), None);
        let mut codes = Vec::new();
        g.legal_move_codes(&mut codes);
        assert_eq!(codes, (0..12u32).collect::<Vec<_>>());
    }

    #[test]
    fn fresh_state_reseeds_and_restarts_deal_a_new_game() {
        let g = SetGame::new(9);
        let fresh0 = g.fresh_state(42, 0);
        assert_eq!(fresh0, SetGame::new(42), "games_started 0 is a plain reseed");
        let fresh1 = g.fresh_state(42, 1);
        let fresh2 = g.fresh_state(42, 2);
        assert_ne!(fresh1.board(), g.board(), "a restart never replays the same deal");
        assert_ne!(fresh1, fresh2, "each restart shuffles a new deck");
        assert_ne!(fresh1.rng_state(), fresh2.rng_state());
        assert_eq!(fresh1.sets_found(), 0);
        assert_eq!(fresh1.selected(), &[] as &[u8]);
    }

    #[test]
    fn a_full_game_of_first_sets_completes_and_replays() {
        let mut g = SetGame::new(0xC0FFEE);
        let mut moves = Vec::new();
        for _ in 0..200 {
            if g.is_over() {
                break;
            }
            let (a, b, c) = g.find_set().expect("an ongoing game offers a set");
            for pos in [a, b, c] {
                moves.push(pos);
                g.apply(pos);
            }
        }
        assert!(g.is_over(), "claiming every set must finish the deck");
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert_eq!(g.mistakes(), 0);
        assert_eq!(g.deck_count(), 0);
        // Every card is either claimed (3 per set) or still on the board.
        let live = g.board().iter().filter(|&&x| x != EMPTY_SLOT).count();
        assert_eq!(g.sets_found() as usize * 3 + live, DECK_SIZE);
        assert!(!g.has_set_on_board());

        let mut replay = SetGame::new(0xC0FFEE);
        for &mv in &moves {
            assert!(replay.is_legal(mv));
            replay.apply(mv);
        }
        assert_eq!(g, replay, "same seed + same taps = same game");
    }

    #[test]
    fn ai_fallback_returns_a_legal_tap() {
        let g = SetGame::new(3);
        let mut rng = crate::rng::seeded(1);
        let mv = <SetGame as AiPlayer>::choose_move(&g, Difficulty::Easy, &mut rng);
        assert!(g.is_legal(mv));
    }
}
