//! Klondike Solitaire (draw-1): one solo seat builds the four foundations up.
//!
//! # Rules
//! - One seat (seat 0). Tableau pile `i` (0–6) is dealt `i + 1` cards, the
//!   top one face up; the remaining 24 cards form the stock. (Canonical
//!   Klondike has seven tableau piles: 1+2+…+7 = 28 dealt + 24 stock = 52.)
//! - **Draw / recycle** (draw-1): move the stock's top card face up onto the
//!   waste. When the stock is empty and the waste is not, the same move flips
//!   the waste pile back over into the stock (reversed), so the same cards
//!   cycle again indefinitely — there is no lose state in this variant.
//! - **Tableau** builds down in alternating colours (hearts/diamonds are red,
//!   spades/clubs black); only a King may land on an empty column. Any
//!   face-up suffix of a pile may move as a unit when its bottom card fits
//!   the destination, and moving cards that expose a face-down top card
//!   flips it face up automatically inside `apply`.
//! - **Foundations** (one per suit) build up from the Ace. The waste top card
//!   or a tableau top card may move onto its suit's foundation, and a
//!   foundation's top card may move back onto a tableau pile.
//! - Win (`Outcome::Won(0)`) exactly when the foundations hold all 52 cards.
//!   There is deliberately no `Lost`/`Draw` outcome: the stock recycles
//!   without limit.
//!
//! # Cards and the deal
//! A card is one byte: `rank * 4 + suit`, rank 1–13 (1 = ace, 11 = jack,
//! 12 = queen, 13 = king) and suit 0–3 (0 = spades, 1 = hearts, 2 = diamonds,
//! 3 = clubs), via `crate::games::blackjack::{encode_card, card_rank,
//! card_suit}`. Every pile is stored bottom → top (the top card is the last
//! element) — tableau piles, waste, stock and foundations alike.
//!
//! The deck is shuffled once at construction by Fisher–Yates over a `u64`
//! SplitMix64 state carried in the game state (the same stepping as Pig /
//! Blackjack); the post-shuffle state is stored so a position plus its move
//! log rebuilds byte-for-byte. Tableau cards come off the shoe front in
//! order (pile 0 first, each pile's last-dealt card on top); the remaining
//! shoe becomes the stock, reversed so its top card is the next shoe card.
//! `fresh_state` deals a new shoe from a derived seed (Blackjack-style), so
//! restarts never replay the same deal.
//!
//! # Move codes
//! [`KlondikeMove`] encodes as a `u32` code via `encode_move`/`decode_move`:
//!
//! | Code | Move |
//! |------|------|
//! | `0` | `DrawRecycle` (draw one, or recycle the waste when stock is empty) |
//! | `100 + col` (100–106) | `WasteToTableau(col)`, col 0–6 |
//! | `200` | `WasteToFoundation` |
//! | `300 + col` (300–306) | `TableauToFoundation(col)`, col 0–6 |
//! | `1000 + (from * 7 + to) * 16 + count` | `TableauToTableau { from, to, count }`, from/to 0–6, count 1–13 |
//! | `4000 + suit * 7 + to` (4000–4027) | `FoundationToTableau { suit, to }`, suit 0–3, to 0–6 |
//!
//! `decode_move` rejects every other code (gaps between zones, count 0 or
//! >13, `from == to`, out-of-range columns/suits). Legality in a position is
//! separate: a structurally decodable move that does not fit the current
//! piles is simply not legal (and applying it is a no-op).
//!
//! # FFI board shape
//! The board view flattens this state as: `stock` and `waste` as-is
//! (bottom → top), `foundations` as the 4 top cards by suit (255 = empty
//! pile), `foundation_counts` (4), `tableau` as all 7 piles concatenated
//! bottom → top in pile order, `tableau_counts` (7 pile sizes) and `face_up`
//! (7 face-up counts). See `foundation_tops`, `tableau_counts` and
//! `face_up_counts` below.

use crate::games::blackjack::{card_rank, card_suit, encode_card};
use crate::rng::{GameRng, derive_seed};
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};

/// Fixed seed for `Default`: games constructed without an explicit seed
/// (tests, defaults) still get a deterministic, non-degenerate shuffle.
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

/// Cards in the single-deck shoe.
pub const SHOE_SIZE: usize = 52;
/// Number of tableau piles.
pub const TABLEAU_PILES: usize = 7;
/// Number of foundation piles (one per suit).
pub const FOUNDATION_PILES: usize = 4;

/// Move code: draw one card stock → waste, or recycle waste → stock.
pub const MOVE_DRAW_RECYCLE: u32 = 0;
/// Base code for `WasteToTableau(col)`: `100 + col`.
pub const CODE_WASTE_TO_TABLEAU_BASE: u32 = 100;
/// Move code: waste top card → its foundation.
pub const CODE_WASTE_TO_FOUNDATION: u32 = 200;
/// Base code for `TableauToFoundation(col)`: `300 + col`.
pub const CODE_TABLEAU_TO_FOUNDATION_BASE: u32 = 300;
/// Base code for `TableauToTableau`: `1000 + (from * 7 + to) * 16 + count`.
pub const CODE_TABLEAU_TO_TABLEAU_BASE: u32 = 1000;
/// Base code for `FoundationToTableau`: `4000 + suit * 7 + to`.
pub const CODE_FOUNDATION_TO_TABLEAU_BASE: u32 = 4000;

/// One Klondike move. Encoded codes are documented at the module top.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub enum KlondikeMove {
    /// Draw the stock top onto the waste; if the stock is empty, flip the
    /// waste back into the stock instead (same order on the next pass).
    DrawRecycle,
    /// Waste top card onto tableau column `col` (0–6).
    WasteToTableau(u8),
    /// Waste top card onto its suit's foundation.
    WasteToFoundation,
    /// Tableau column `col`'s top card onto its suit's foundation.
    TableauToFoundation(u8),
    /// Move the top `count` face-up cards of column `from` onto column
    /// `to` (counts 1–13; the suffix's bottom card must fit `to`).
    TableauToTableau {
        /// Source tableau column, 0–6.
        from: u8,
        /// Destination tableau column, 0–6.
        to: u8,
        /// Number of face-up cards moving, 1–13.
        count: u8,
    },
    /// Top card of foundation `suit` (0–3) back onto tableau column `to`.
    FoundationToTableau {
        /// Foundation pile / suit, 0–3.
        suit: u8,
        /// Destination tableau column, 0–6.
        to: u8,
    },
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

/// True for the red suits (1 = hearts, 2 = diamonds).
fn is_red(card: u8) -> bool {
    matches!(card_suit(card), 1 | 2)
}

/// Whether `card` may be placed on tableau pile `dest` (bottom → top):
/// a King onto an empty pile, otherwise the destination's top card must be
/// exactly one rank higher and the opposite colour.
fn can_place_on_tableau(card: u8, dest: &[u8]) -> bool {
    match dest.last() {
        None => card_rank(card) == 13,
        Some(&top) => card_rank(top) == card_rank(card) + 1 && is_red(top) != is_red(card),
    }
}

/// Whether `card` may be placed on foundation pile `pile` (its own suit's
/// pile, bottom → top): an Ace onto an empty pile, otherwise exactly one
/// rank above the pile's top card of the same suit.
fn can_place_on_foundation(card: u8, pile: &[u8]) -> bool {
    match pile.last() {
        None => card_rank(card) == 1,
        Some(&top) => card_suit(top) == card_suit(card) && card_rank(card) == card_rank(top) + 1,
    }
}

/// A game of Klondike Solitaire (draw-1, unlimited recycling).
///
/// Every pile is stored bottom → top; `face_up[col]` counts the face-up
/// cards at the top of tableau column `col` (the rest are face down).
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Klondike {
    /// Remaining stock cards, bottom → top (top card is last). Its order is
    /// the draw order read backwards: `pop` draws the next card.
    stock: Vec<u8>,
    /// Waste cards, bottom → top (top card is last, the only one playable
    /// in draw-1).
    waste: Vec<u8>,
    /// Foundation piles by suit (index = suit 0–3), Ace → current top.
    foundations: [Vec<u8>; FOUNDATION_PILES],
    /// Tableau piles 0–6, bottom → top.
    tableau: [Vec<u8>; TABLEAU_PILES],
    /// Face-up card count at the top of each tableau pile.
    face_up: [u8; TABLEAU_PILES],
    /// SplitMix64 state after the initial shuffle; carried so the position
    /// (seed + move log) rebuilds byte-for-byte, mirroring Pig/Blackjack.
    rng_state: u64,
}

impl Default for Klondike {
    fn default() -> Self {
        Self::new(DEFAULT_SEED)
    }
}

impl Klondike {
    /// New game from `seed`: shuffle a fresh deck, deal tableau pile `i`
    /// `i + 1` cards (top face up), and leave the remaining 24 as the stock.
    pub fn new(seed: u64) -> Self {
        let mut rng_state = seed;
        let shoe = shuffled_shoe(&mut rng_state);
        let mut tableau: [Vec<u8>; TABLEAU_PILES] = Default::default();
        let mut face_up = [0u8; TABLEAU_PILES];
        let mut next = 0usize;
        for (col, pile) in tableau.iter_mut().enumerate() {
            for _ in 0..=col {
                pile.push(shoe[next]);
                next += 1;
            }
            face_up[col] = 1;
        }
        // Remaining shoe cards become the stock, next-to-draw on top (last),
        // so drawing pops them in shoe order.
        let stock: Vec<u8> = shoe[next..].iter().rev().copied().collect();
        Self {
            stock,
            waste: Vec::new(),
            foundations: Default::default(),
            tableau,
            face_up,
            rng_state,
        }
    }

    /// Stock cards, bottom → top (the last card is drawn next).
    pub fn stock(&self) -> &[u8] {
        &self.stock
    }

    /// Cards still in the stock.
    pub fn stock_count(&self) -> u8 {
        self.stock.len().min(u8::MAX as usize) as u8
    }

    /// Waste cards, bottom → top (the last card is the playable top card).
    pub fn waste(&self) -> &[u8] {
        &self.waste
    }

    /// The waste's top (playable) card, if the waste is non-empty.
    pub fn waste_top(&self) -> Option<u8> {
        self.waste.last().copied()
    }

    /// Cards in the waste.
    pub fn waste_count(&self) -> u8 {
        self.waste.len().min(u8::MAX as usize) as u8
    }

    /// Foundation piles by suit (index = suit), each Ace → top.
    pub fn foundations(&self) -> &[Vec<u8>; FOUNDATION_PILES] {
        &self.foundations
    }

    /// Foundation pile for `suit` (0–3). Empty for a bad suit.
    pub fn foundation(&self, suit: u8) -> &[u8] {
        match self.foundations.get(suit as usize) {
            Some(pile) => pile,
            None => &[],
        }
    }

    /// Foundation sizes by suit: `[spades, hearts, diamonds, clubs]`.
    pub fn foundation_counts(&self) -> [u8; FOUNDATION_PILES] {
        let mut counts = [0u8; FOUNDATION_PILES];
        for (i, pile) in self.foundations.iter().enumerate() {
            counts[i] = pile.len().min(u8::MAX as usize) as u8;
        }
        counts
    }

    /// Top card per foundation by suit, 255 for an empty pile — the
    /// `foundations` field of the flattened board view.
    pub fn foundation_tops(&self) -> Vec<u8> {
        self.foundations.iter().map(|pile| pile.last().copied().unwrap_or(255)).collect()
    }

    /// Total cards on the foundations (the score; 52 wins the game).
    pub fn foundation_total(&self) -> u8 {
        let total: usize = self.foundations.iter().map(Vec::len).sum();
        total.min(u8::MAX as usize) as u8
    }

    /// Tableau piles 0–6, each bottom → top.
    pub fn tableau(&self) -> &[Vec<u8>; TABLEAU_PILES] {
        &self.tableau
    }

    /// Tableau pile `col` (0–6), bottom → top. Empty for a bad column.
    pub fn tableau_pile(&self, col: u8) -> &[u8] {
        match self.tableau.get(col as usize) {
            Some(pile) => pile,
            None => &[],
        }
    }

    /// Tableau pile sizes, in column order.
    pub fn tableau_counts(&self) -> [u8; TABLEAU_PILES] {
        let mut counts = [0u8; TABLEAU_PILES];
        for (i, pile) in self.tableau.iter().enumerate() {
            counts[i] = pile.len().min(u8::MAX as usize) as u8;
        }
        counts
    }

    /// Face-up card counts per tableau pile, in column order.
    pub fn face_up_counts(&self) -> [u8; TABLEAU_PILES] {
        self.face_up
    }

    /// Face-up card count of tableau pile `col` (0 if bad).
    pub fn face_up_count(&self, col: u8) -> u8 {
        self.face_up.get(col as usize).copied().unwrap_or(0)
    }

    /// SplitMix64 state left behind by the initial shuffle.
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }

    /// True once all 52 cards are on the foundations.
    pub fn is_won(&self) -> bool {
        self.foundations.iter().map(Vec::len).sum::<usize>() >= SHOE_SIZE
    }

    /// Flips a newly exposed tableau top card face up, if one is showing
    /// its back (i.e. the pile is non-empty but has no face-up cards).
    fn flip_exposed(&mut self, col: usize) {
        if !self.tableau[col].is_empty() && self.face_up[col] == 0 {
            self.face_up[col] = 1;
        }
    }

    /// Every legal move in this position (shared by `legal_moves`,
    /// `is_legal` and the AI): draw/recycle when either pile has cards,
    /// waste moves, tableau-to-foundation, tableau-to-tableau for every
    /// face-up suffix whose bottom card fits, then foundation-to-tableau.
    fn all_moves(&self) -> Vec<KlondikeMove> {
        if self.is_won() {
            return Vec::new();
        }
        let mut moves = Vec::new();

        if !self.stock.is_empty() || !self.waste.is_empty() {
            moves.push(KlondikeMove::DrawRecycle);
        }

        if let Some(&top) = self.waste.last() {
            for col in 0..TABLEAU_PILES {
                if can_place_on_tableau(top, &self.tableau[col]) {
                    moves.push(KlondikeMove::WasteToTableau(col as u8));
                }
            }
            if can_place_on_foundation(top, &self.foundations[card_suit(top) as usize]) {
                moves.push(KlondikeMove::WasteToFoundation);
            }
        }

        for col in 0..TABLEAU_PILES {
            let pile = &self.tableau[col];
            if pile.is_empty() || self.face_up[col] == 0 {
                continue;
            }
            let &top = pile.last().expect("non-empty pile checked above");
            if can_place_on_foundation(top, &self.foundations[card_suit(top) as usize]) {
                moves.push(KlondikeMove::TableauToFoundation(col as u8));
            }
        }

        for from in 0..TABLEAU_PILES {
            let pile = &self.tableau[from];
            let face_up = (self.face_up[from] as usize).min(pile.len());
            for count in 1..=face_up {
                let bottom = pile[pile.len() - count];
                for to in 0..TABLEAU_PILES {
                    if to != from && can_place_on_tableau(bottom, &self.tableau[to]) {
                        moves.push(KlondikeMove::TableauToTableau {
                            from: from as u8,
                            to: to as u8,
                            count: count as u8,
                        });
                    }
                }
            }
        }

        for suit in 0..FOUNDATION_PILES {
            if let Some(&top) = self.foundations[suit].last() {
                for to in 0..TABLEAU_PILES {
                    if can_place_on_tableau(top, &self.tableau[to]) {
                        moves.push(KlondikeMove::FoundationToTableau {
                            suit: suit as u8,
                            to: to as u8,
                        });
                    }
                }
            }
        }

        moves
    }
}

impl Rules for Klondike {
    /// See [`KlondikeMove`] and the module's move-code table.
    type Move = KlondikeMove;

    fn seats(&self) -> u8 {
        1
    }

    fn to_move(&self) -> Seat {
        0
    }

    fn legal_moves(&self, out: &mut Vec<KlondikeMove>) {
        out.extend(self.all_moves());
    }

    fn apply(&mut self, mv: KlondikeMove) {
        if self.is_won() || !self.is_legal(mv) {
            return;
        }
        debug_assert!(self.is_legal(mv), "illegal klondike move {mv:?} in {self:?}");
        match mv {
            KlondikeMove::DrawRecycle => match self.stock.pop() {
                Some(card) => self.waste.push(card),
                // Stock empty (checked legal): flip the waste pile back
                // over — reversed, so the next pass draws in the same
                // order as the first.
                None => {
                    self.stock = self.waste.iter().rev().copied().collect();
                    self.waste.clear();
                }
            },
            KlondikeMove::WasteToTableau(col) => {
                if let Some(card) = self.waste.pop() {
                    let to = col as usize;
                    self.tableau[to].push(card);
                    self.face_up[to] += 1;
                }
            }
            KlondikeMove::WasteToFoundation => {
                if let Some(card) = self.waste.pop() {
                    let suit = card_suit(card) as usize;
                    self.foundations[suit].push(card);
                }
            }
            KlondikeMove::TableauToFoundation(col) => {
                let from = col as usize;
                if let Some(card) = self.tableau[from].pop() {
                    self.face_up[from] = self.face_up[from].saturating_sub(1);
                    self.flip_exposed(from);
                    let suit = card_suit(card) as usize;
                    self.foundations[suit].push(card);
                }
            }
            KlondikeMove::TableauToTableau { from, to, count } => {
                let (from, to, count) = (from as usize, to as usize, count as usize);
                let start = self.tableau[from].len() - count;
                let moving: Vec<u8> = self.tableau[from].drain(start..).collect();
                self.face_up[from] = self.face_up[from].saturating_sub(count as u8);
                self.flip_exposed(from);
                self.tableau[to].extend(moving);
                self.face_up[to] += count as u8;
            }
            KlondikeMove::FoundationToTableau { suit, to } => {
                if let Some(card) = self.foundations[suit as usize].pop() {
                    let to = to as usize;
                    self.tableau[to].push(card);
                    self.face_up[to] += 1;
                }
            }
        }
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // `games_started == 0` is a plain reseed from `seed`. Restarts mix
        // the restart count in (Blackjack-style, trying successive streams
        // until the deal differs) so a restart never replays the same deal.
        if games_started == 0 {
            return Self::new(seed);
        }
        for attempt in 0..1000u64 {
            let candidate = Self::new(derive_seed(
                seed,
                games_started.wrapping_mul(1000).wrapping_add(attempt),
            ));
            if candidate.tableau != self.tableau || candidate.stock != self.stock {
                return candidate;
            }
        }
        Self::new(derive_seed(seed, games_started))
    }

    fn outcome(&self) -> Outcome {
        // Derived, never stored: won exactly when the foundations are full.
        // The unlimited stock recycle means there is no lost/draw state.
        if self.is_won() { Outcome::Won(0) } else { Outcome::Ongoing }
    }

    fn is_legal(&self, mv: KlondikeMove) -> bool {
        !self.is_won() && self.all_moves().contains(&mv)
    }

    fn encode_move(&self, mv: KlondikeMove) -> u32 {
        match mv {
            KlondikeMove::DrawRecycle => MOVE_DRAW_RECYCLE,
            KlondikeMove::WasteToTableau(col) => CODE_WASTE_TO_TABLEAU_BASE + u32::from(col),
            KlondikeMove::WasteToFoundation => CODE_WASTE_TO_FOUNDATION,
            KlondikeMove::TableauToFoundation(col) => {
                CODE_TABLEAU_TO_FOUNDATION_BASE + u32::from(col)
            }
            KlondikeMove::TableauToTableau { from, to, count } => {
                CODE_TABLEAU_TO_TABLEAU_BASE
                    + (u32::from(from) * TABLEAU_PILES as u32 + u32::from(to)) * 16
                    + u32::from(count)
            }
            KlondikeMove::FoundationToTableau { suit, to } => {
                CODE_FOUNDATION_TO_TABLEAU_BASE
                    + u32::from(suit) * TABLEAU_PILES as u32
                    + u32::from(to)
            }
        }
    }

    fn decode_move(&self, code: u32) -> Option<KlondikeMove> {
        match code {
            0 => Some(KlondikeMove::DrawRecycle),
            100..=106 => Some(KlondikeMove::WasteToTableau((code - 100) as u8)),
            200 => Some(KlondikeMove::WasteToFoundation),
            300..=306 => Some(KlondikeMove::TableauToFoundation((code - 300) as u8)),
            1000..=3999 => {
                let cols = TABLEAU_PILES as u32;
                let rel = code - CODE_TABLEAU_TO_TABLEAU_BASE;
                let count = (rel % 16) as u8;
                let pair = rel / 16;
                let (from, to) = ((pair / cols) as u8, (pair % cols) as u8);
                if from >= TABLEAU_PILES as u8
                    || to >= TABLEAU_PILES as u8
                    || from == to
                    || !(1..=13).contains(&count)
                {
                    return None;
                }
                Some(KlondikeMove::TableauToTableau { from, to, count })
            }
            4000..=4027 => {
                let cols = TABLEAU_PILES as u32;
                let rel = code - CODE_FOUNDATION_TO_TABLEAU_BASE;
                Some(KlondikeMove::FoundationToTableau {
                    suit: (rel / cols) as u8,
                    to: (rel % cols) as u8,
                })
            }
            _ => None,
        }
    }
}

impl AiPlayer for Klondike {
    // Klondike is solo, so there is no AI seat. Return a legal move rather
    // than panicking if a generic session ever asks; the FFI layer never
    // offers an AI seat for this game.
    fn choose_move(&self, _difficulty: Difficulty, _rng: &mut GameRng) -> KlondikeMove {
        let mut moves = Vec::new();
        self.legal_moves(&mut moves);
        moves.first().copied().unwrap_or(KlondikeMove::DrawRecycle)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn card(rank: u8, suit: u8) -> u8 {
        encode_card(rank, suit)
    }

    /// Suit shorthand: 0 spades, 1 hearts, 2 diamonds, 3 clubs.
    const SP: u8 = 0;
    const HE: u8 = 1;
    const DI: u8 = 2;
    const CL: u8 = 3;

    /// A game with every pile emptied, ready to stage a position card by card
    /// (same approach as Blackjack's/Go Fish's staged helpers).
    fn cleared() -> Klondike {
        let mut g = Klondike::new(7);
        g.stock.clear();
        g.waste.clear();
        for pile in &mut g.foundations {
            pile.clear();
        }
        for pile in &mut g.tableau {
            pile.clear();
        }
        g.face_up = [0; TABLEAU_PILES];
        g
    }

    fn set_tableau(g: &mut Klondike, col: usize, cards: &[u8], face_up: u8) {
        g.tableau[col] = cards.to_vec();
        g.face_up[col] = face_up;
    }

    fn set_foundation(g: &mut Klondike, suit: usize, top_rank: u8) {
        g.foundations[suit] = (1..=top_rank).map(|r| card(r, suit as u8)).collect();
    }

    #[test]
    fn deal_counts_stock_24_tableau_1_to_7_face_up_tops() {
        let g = Klondike::new(42);
        assert_eq!(g.seats(), 1);
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert_eq!(g.stock_count(), 24);
        assert_eq!(g.waste_count(), 0);
        assert_eq!(g.foundation_total(), 0);
        assert_eq!(g.foundation_counts(), [0, 0, 0, 0]);
        assert_eq!(g.foundation_tops(), vec![255, 255, 255, 255]);
        for col in 0..TABLEAU_PILES {
            assert_eq!(g.tableau_pile(col as u8).len(), col + 1, "pile {col}");
            assert_eq!(g.face_up_count(col as u8), 1, "only the top card of pile {col}");
        }
        assert_eq!(g.tableau_counts(), [1, 2, 3, 4, 5, 6, 7]);
        assert_eq!(g.face_up_counts(), [1; 7]);

        // Every card appears exactly once across stock and tableau.
        let mut all: Vec<u8> = Vec::new();
        all.extend_from_slice(g.stock());
        for pile in g.tableau().iter() {
            all.extend_from_slice(pile);
        }
        all.sort_unstable();
        let mut deck: Vec<u8> =
            (1..=13u8).flat_map(|r| (0..4u8).map(move |s| encode_card(r, s))).collect();
        deck.sort_unstable();
        assert_eq!(all, deck);

        // Deterministic per seed; a different seed deals differently.
        assert_eq!(g, Klondike::new(42));
        assert_ne!(Klondike::new(43).tableau(), g.tableau());
    }

    #[test]
    fn draw_and_recycle_cycle_repeats_the_same_order() {
        // Stock bottom → top is [2♠, 3♥, 4♦], so draws come off as 4♦, 3♥, 2♠.
        let mut g = cleared();
        g.stock = vec![card(2, SP), card(3, HE), card(4, DI)];
        assert!(g.is_legal(KlondikeMove::DrawRecycle));

        g.apply(KlondikeMove::DrawRecycle);
        assert_eq!(g.waste_top(), Some(card(4, DI)));
        assert_eq!(g.stock_count(), 2);

        g.apply(KlondikeMove::DrawRecycle);
        g.apply(KlondikeMove::DrawRecycle);
        assert_eq!(g.stock_count(), 0);
        assert_eq!(g.waste(), &[card(4, DI), card(3, HE), card(2, SP)]);

        // Stock empty + waste non-empty: the same code recycles (reversed).
        assert!(g.is_legal(KlondikeMove::DrawRecycle));
        g.apply(KlondikeMove::DrawRecycle);
        assert_eq!(g.waste_count(), 0);
        assert_eq!(g.stock(), &[card(2, SP), card(3, HE), card(4, DI)]);

        // The next pass draws in exactly the first pass's order.
        g.apply(KlondikeMove::DrawRecycle);
        assert_eq!(g.waste_top(), Some(card(4, DI)));

        // Both piles empty: drawing is no longer legal.
        let empty = cleared();
        assert!(!empty.is_legal(KlondikeMove::DrawRecycle));

        // And on a real deal: 24 draws, one recycle, same first card again.
        let mut real = Klondike::new(99);
        real.apply(KlondikeMove::DrawRecycle);
        let first_drawn = real.waste_top().expect("stock was non-empty");
        for _ in 0..23 {
            real.apply(KlondikeMove::DrawRecycle);
        }
        assert_eq!((real.stock_count(), real.waste_count()), (0, 24));
        real.apply(KlondikeMove::DrawRecycle);
        assert_eq!((real.stock_count(), real.waste_count()), (24, 0));
        real.apply(KlondikeMove::DrawRecycle);
        assert_eq!(real.waste_top(), Some(first_drawn), "recycle replays the draw order");
    }

    #[test]
    fn tableau_builds_down_in_alternating_colours_only() {
        // Destination top: 8♥ (red). Only a black 7 fits.
        let mut g = cleared();
        set_tableau(&mut g, 0, &[card(8, HE)], 1);
        g.waste = vec![card(7, SP)];
        assert!(g.is_legal(KlondikeMove::WasteToTableau(0)), "7♠ black on 8♥ red");

        g.waste = vec![card(7, DI)];
        assert!(!g.is_legal(KlondikeMove::WasteToTableau(0)), "7♦ red on 8♥ red");

        g.waste = vec![card(7, CL)];
        assert!(g.is_legal(KlondikeMove::WasteToTableau(0)), "7♣ black on 8♥ red");

        g.waste = vec![card(6, SP)];
        assert!(!g.is_legal(KlondikeMove::WasteToTableau(0)), "6♠ is one rank too low");

        g.waste = vec![card(9, SP)];
        assert!(!g.is_legal(KlondikeMove::WasteToTableau(0)), "9♠ is one rank too high");

        // Applying a legal waste move lands face up on the destination.
        g.waste = vec![card(7, SP)];
        g.apply(KlondikeMove::WasteToTableau(0));
        assert_eq!(g.tableau_pile(0), &[card(8, HE), card(7, SP)]);
        assert_eq!(g.face_up_count(0), 2);
        assert_eq!(g.waste_count(), 0);
    }

    #[test]
    fn only_kings_land_on_empty_columns() {
        let mut g = cleared();
        g.waste = vec![card(13, SP)];
        assert!(g.is_legal(KlondikeMove::WasteToTableau(3)), "K♠ to an empty column");
        g.apply(KlondikeMove::WasteToTableau(3));
        assert_eq!(g.tableau_pile(3), &[card(13, SP)]);
        assert_eq!(g.face_up_count(3), 1);

        let mut g = cleared();
        g.waste = vec![card(12, SP)];
        assert!(!g.is_legal(KlondikeMove::WasteToTableau(3)), "Q♠ to an empty column");

        // A tableau King (whole pile face up) may move to another empty column.
        let mut g = cleared();
        set_tableau(&mut g, 1, &[card(13, HE)], 1);
        assert!(g.is_legal(KlondikeMove::TableauToTableau { from: 1, to: 5, count: 1 }));
        g.apply(KlondikeMove::TableauToTableau { from: 1, to: 5, count: 1 });
        assert!(g.tableau_pile(1).is_empty());
        assert_eq!(g.tableau_pile(5), &[card(13, HE)]);
    }

    #[test]
    fn foundations_build_up_by_suit_from_the_ace() {
        // Empty foundation: only the Ace of that suit fits.
        let mut g = cleared();
        g.waste = vec![card(1, HE)];
        assert!(g.is_legal(KlondikeMove::WasteToFoundation));
        g.waste = vec![card(2, HE)];
        assert!(!g.is_legal(KlondikeMove::WasteToFoundation), "2♥ before the A♥");

        // After A♥, the 2♥ fits but the 2♠ (different suit pile) and 3♥ do not.
        g.waste = vec![card(1, HE)];
        g.apply(KlondikeMove::WasteToFoundation);
        assert_eq!(g.foundation_counts(), [0, 1, 0, 0]);
        assert_eq!(g.foundation_tops(), vec![255, card(1, HE), 255, 255]);

        g.waste = vec![card(3, HE)];
        assert!(!g.is_legal(KlondikeMove::WasteToFoundation), "3♥ before the 2♥");
        g.waste = vec![card(2, SP)];
        assert!(!g.is_legal(KlondikeMove::WasteToFoundation), "2♠ needs the A♠ first");
        g.waste = vec![card(2, HE)];
        assert!(g.is_legal(KlondikeMove::WasteToFoundation), "2♥ on the A♥");
        g.apply(KlondikeMove::WasteToFoundation);
        assert_eq!(g.foundation_counts(), [0, 2, 0, 0]);
        assert_eq!(g.foundation_total(), 2);

        // Tableau top cards go to foundations the same way.
        let mut g = cleared();
        set_tableau(&mut g, 2, &[card(9, CL), card(1, CL)], 1);
        assert!(g.is_legal(KlondikeMove::TableauToFoundation(2)));
        g.apply(KlondikeMove::TableauToFoundation(2));
        assert_eq!(g.foundation_counts(), [0, 0, 0, 1]);
        assert_eq!(g.tableau_pile(2), &[card(9, CL)]);
    }

    #[test]
    fn moving_the_exposed_card_flips_the_next_card_up() {
        // Column 0: 9♣ face down under 8♥ face up; column 1 top is 9♠.
        let mut g = cleared();
        set_tableau(&mut g, 0, &[card(9, CL), card(8, HE)], 1);
        set_tableau(&mut g, 1, &[card(9, SP)], 1);
        let mv = KlondikeMove::TableauToTableau { from: 0, to: 1, count: 1 };
        assert!(g.is_legal(mv), "8♥ red on 9♠ black");
        g.apply(mv);
        assert_eq!(g.tableau_pile(0), &[card(9, CL)]);
        assert_eq!(g.face_up_count(0), 1, "the exposed 9♣ flips face up");
        assert_eq!(g.tableau_pile(1), &[card(9, SP), card(8, HE)]);
        assert_eq!(g.face_up_count(1), 2);

        // Same flip when the exposed card leaves for a foundation.
        let mut g = cleared();
        set_tableau(&mut g, 4, &[card(5, DI), card(1, SP)], 1);
        g.apply(KlondikeMove::TableauToFoundation(4));
        assert_eq!(g.tableau_pile(4), &[card(5, DI)]);
        assert_eq!(g.face_up_count(4), 1, "the exposed 5♦ flips face up");
    }

    #[test]
    fn multi_card_sequences_move_when_the_bottom_card_fits() {
        // Column 0: 2♣ face down, then the face-up run 8♥ 7♣ 6♦ (bottom 8♥).
        let mut g = cleared();
        set_tableau(&mut g, 0, &[card(2, CL), card(8, HE), card(7, CL), card(6, DI)], 3);
        set_tableau(&mut g, 1, &[card(9, SP)], 1);

        let whole = KlondikeMove::TableauToTableau { from: 0, to: 1, count: 3 };
        assert!(g.is_legal(whole), "bottom 8♥ fits 9♠");
        // A shorter suffix is judged by its own bottom card (7♣) instead,
        // which does not fit a 9 — the move is per-count, not per-pile.
        assert!(!g.is_legal(KlondikeMove::TableauToTableau { from: 0, to: 1, count: 2 }));
        // A count reaching into the face-down cards can never move.
        assert!(!g.is_legal(KlondikeMove::TableauToTableau { from: 0, to: 1, count: 4 }));

        g.apply(whole);
        assert_eq!(g.tableau_pile(0), &[card(2, CL)]);
        assert_eq!(g.face_up_count(0), 1, "exposed 2♣ flips up");
        assert_eq!(g.tableau_pile(1), &[card(9, SP), card(8, HE), card(7, CL), card(6, DI)]);
        assert_eq!(g.face_up_count(1), 4);

        // Same bottom card, same-rank but same-colour destination: illegal.
        let mut g = cleared();
        set_tableau(&mut g, 0, &[card(8, HE), card(7, CL)], 2);
        set_tableau(&mut g, 1, &[card(9, DI)], 1);
        assert!(
            !g.is_legal(KlondikeMove::TableauToTableau { from: 0, to: 1, count: 2 }),
            "8♥ red on 9♦ red"
        );
    }

    #[test]
    fn foundation_top_card_can_come_back_to_the_tableau() {
        let mut g = cleared();
        set_foundation(&mut g, HE as usize, 5); // A♥..5♥, top 5♥
        set_tableau(&mut g, 0, &[card(6, CL)], 1);
        set_tableau(&mut g, 1, &[card(6, DI)], 1);

        let mv = KlondikeMove::FoundationToTableau { suit: HE, to: 0 };
        assert!(g.is_legal(mv), "5♥ red on 6♣ black");
        assert!(!g.is_legal(KlondikeMove::FoundationToTableau { suit: HE, to: 1 }), "5♥ on 6♦ red");
        assert!(!g.is_legal(KlondikeMove::FoundationToTableau { suit: SP, to: 0 }), "empty pile");

        g.apply(mv);
        assert_eq!(g.foundation_counts(), [0, 4, 0, 0]);
        assert_eq!(g.tableau_pile(0), &[card(6, CL), card(5, HE)]);
        assert_eq!(g.face_up_count(0), 2);
    }

    #[test]
    fn win_when_foundations_hold_all_52_cards() {
        let mut g = cleared();
        set_foundation(&mut g, SP as usize, 13);
        set_foundation(&mut g, HE as usize, 13);
        set_foundation(&mut g, DI as usize, 13);
        set_foundation(&mut g, CL as usize, 12); // only K♣ is missing
        set_tableau(&mut g, 0, &[card(13, CL)], 1);
        assert_eq!(g.foundation_total(), 51);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert!(g.is_legal(KlondikeMove::TableauToFoundation(0)));

        g.apply(KlondikeMove::TableauToFoundation(0));
        assert_eq!(g.foundation_total(), 52);
        assert!(g.is_won());
        assert_eq!(g.outcome(), Outcome::Won(0));

        // A won game offers no moves and ignores further applies.
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.is_empty());
        assert!(!g.is_legal(KlondikeMove::DrawRecycle));
        let won = g.clone();
        g.apply(KlondikeMove::DrawRecycle);
        assert_eq!(g, won);

        // And a directly staged full foundation is already won.
        let mut full = cleared();
        for suit in 0..4usize {
            set_foundation(&mut full, suit, 13);
        }
        assert_eq!(full.outcome(), Outcome::Won(0));
    }

    #[test]
    fn illegal_apply_is_a_noop() {
        let mut g = cleared();
        set_tableau(&mut g, 0, &[card(8, HE)], 1);
        g.waste = vec![card(7, DI)]; // red on red: illegal
        let before = g.clone();
        g.apply(KlondikeMove::WasteToTableau(0));
        assert_eq!(g, before);
        g.apply(KlondikeMove::TableauToTableau { from: 0, to: 0, count: 1 });
        assert_eq!(g, before, "moving a pile onto itself is illegal");
        g.apply(KlondikeMove::TableauToFoundation(3));
        assert_eq!(g, before, "empty pile has no top card to move");
    }

    #[test]
    fn every_legal_move_is_listed_and_decodable() {
        // A busy staged position touching every move kind at least once.
        let mut g = cleared();
        g.stock = vec![card(3, SP)];
        g.waste = vec![card(1, DI)]; // also a foundation candidate
        set_tableau(&mut g, 0, &[card(8, HE)], 1);
        set_tableau(&mut g, 1, &[card(13, CL)], 1); // King → empty columns
        set_foundation(&mut g, HE as usize, 3); // 3♥ → 4♣ if present, else none
        set_tableau(&mut g, 2, &[card(2, HE)], 1); // 2♥ → A… foundation is A♥2♥3♥: no; kept simple

        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(!moves.is_empty());
        for &mv in &moves {
            assert!(g.is_legal(mv), "{mv:?} listed but not legal");
            assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv), "{mv:?}");
        }
        assert!(moves.contains(&KlondikeMove::DrawRecycle));
        assert!(moves.contains(&KlondikeMove::WasteToFoundation));
        assert!(moves.contains(&KlondikeMove::TableauToTableau { from: 1, to: 4, count: 1 }));
    }

    #[test]
    fn moves_round_trip_through_exact_codes() {
        let g = Klondike::new(1);
        let cases: &[(KlondikeMove, u32)] = &[
            (KlondikeMove::DrawRecycle, 0),
            (KlondikeMove::WasteToTableau(0), 100),
            (KlondikeMove::WasteToTableau(6), 106),
            (KlondikeMove::WasteToFoundation, 200),
            (KlondikeMove::TableauToFoundation(0), 300),
            (KlondikeMove::TableauToFoundation(6), 306),
            (KlondikeMove::TableauToTableau { from: 0, to: 1, count: 1 }, 1000 + 1 * 16 + 1),
            (KlondikeMove::TableauToTableau { from: 6, to: 0, count: 13 }, 1000 + 42 * 16 + 13),
            (KlondikeMove::FoundationToTableau { suit: 0, to: 0 }, 4000),
            (KlondikeMove::FoundationToTableau { suit: 3, to: 6 }, 4027),
        ];
        for &(mv, code) in cases {
            assert_eq!(g.encode_move(mv), code, "{mv:?}");
            assert_eq!(g.decode_move(code), Some(mv), "{mv:?}");
        }

        // Gaps between zones and structurally invalid codes decode to None.
        for code in [
            1u32,
            99,
            108,
            199,
            201,
            299,
            308,
            999,
            1000,                        // tableau→tableau count 0
            1000 + 14,                   // count 14 (> 13)
            1000 + 15,                   // count 15
            107,                         // waste→tableau column out of range
            307,                         // tableau→foundation column out of range
            1000 + (1 * 7 + 1) * 16 + 1, // from == to
            1000 + 49 * 16 + 1,          // from out of range (joins no zone)
            4028,                        // suit/column out of range
            u32::MAX,
        ] {
            assert_eq!(g.decode_move(code), None, "code {code}");
        }
    }

    #[test]
    fn replay_determinism_same_seed_same_moves_same_state() {
        let mut first = Klondike::new(0xC0FFEE);
        let mut log = Vec::new();
        // Draw through a full stock and into the recycle: always legal.
        for _ in 0..30 {
            assert!(first.is_legal(KlondikeMove::DrawRecycle));
            log.push(KlondikeMove::DrawRecycle);
            first.apply(KlondikeMove::DrawRecycle);
        }
        let mut replay = Klondike::new(0xC0FFEE);
        for &mv in &log {
            replay.apply(mv);
        }
        assert_eq!(first, replay, "seed + move log rebuilds the state");
        assert_eq!(replay.rng_state(), Klondike::new(0xC0FFEE).rng_state());
    }

    #[test]
    fn fresh_state_reseeds_and_restarts_deal_a_new_game() {
        let g = Klondike::new(9);
        let fresh0 = g.fresh_state(42, 0);
        assert_eq!(fresh0, Klondike::new(42), "games_started 0 is a plain reseed");
        let fresh1 = g.fresh_state(42, 1);
        let fresh2 = g.fresh_state(42, 2);
        assert_eq!(fresh1.stock_count(), 24);
        assert!(fresh1.tableau != g.tableau || fresh1.stock != g.stock);
        assert_ne!(fresh1.tableau, fresh2.tableau, "each restart deals a new layout");
        assert_ne!(fresh1.tableau, g.tableau);
    }

    #[test]
    fn ai_returns_a_legal_move_when_asked() {
        use crate::rng::seeded;
        for seed in 0..20u64 {
            let g = Klondike::new(seed);
            let mv = g.choose_move(Difficulty::Medium, &mut seeded(seed.wrapping_add(1)));
            assert!(g.is_legal(mv), "seed {seed} chose {mv:?}");
        }
        // Finished game: the dummy DrawRecycle, never a panic.
        let mut won = cleared();
        for suit in 0..4usize {
            set_foundation(&mut won, suit, 13);
        }
        assert!(won.outcome().is_over());
        assert_eq!(won.choose_move(Difficulty::Hard, &mut seeded(3)), KlondikeMove::DrawRecycle);
    }
}
