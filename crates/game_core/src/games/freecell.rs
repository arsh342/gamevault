//! FreeCell: the classic one-seat patience game.
//!
//! # Rules
//! - One seat (seat 0, solo). All 52 cards are dealt face-up into eight
//!   tableau columns (first four columns 7 cards, last four 6 cards — see
//!   "Deal order" below). There is no stock or waste.
//! - Four **free cells** each park a single card. Four **foundations**, one
//!   per suit, build up from ace to king. The game is won when the
//!   foundations hold all 52 cards; it never "loses" on its own (a stuck
//!   position is simply left for undo — `Outcome` is only ever `Won` or
//!   `Ongoing`).
//! - Tableau columns build **downward in alternating colours**: a card or
//!   sequence may be placed on a column whose top card is one rank higher
//!   and of the opposite colour. Any card or movable sequence may occupy
//!   an **empty column** (classic FreeCell, unlike Klondike's King-only
//!   rule), subject to the capacity rule below.
//! - Only the top card of a column moves to a free cell or a foundation;
//!   free-cell and foundation cards move one at a time (a foundation top may
//!   move back onto the tableau).
//!
//! # Movable sequences (capacity)
//! The card(s) taken from a tableau column must be a valid descending
//! alternating-colour sequence ending at the column top: each card one rank
//! below the card before it, colours alternating. Its length must not
//! exceed the *movable capacity*
//!
//! ```text
//! (empty free cells + 1) × 2^(empty tableau columns)
//! ```
//!
//! (see [`FreeCell::movable_capacity`]). One refinement: when the
//! *destination* column is itself empty it cannot stage its own move, so
//! it is excluded from the exponent (moving onto an empty column with no
//! free cell therefore has effective capacity 1: only a single card fits).
//! Capacity is always ≥ 1, so singles are never capacity-blocked.
//!
//! # Deal order
//! [`FreeCell::new`] shuffles a 52-card deck with the SplitMix64
//! Fisher–Yates shuffle from [`crate::games::blackjack`], then deals one
//! card at a time across the columns: card `i` of the shoe goes to column
//! `i % 8`, appended to that column. Columns 0–3 therefore receive seven
//! cards and columns 4–7 six, in shoe order.
//!
//! # Cards
//! A card is one byte: `rank * 4 + suit`, rank 1–13 (1 = ace, 11 = jack,
//! 12 = queen, 13 = king) and suit 0–3 (0 = spades, 1 = hearts,
//! 2 = diamonds, 3 = clubs) — the Blackjack convention, reused verbatim via
//! `card_rank`/`card_suit`/`encode_card` from [`crate::games::blackjack`].
//! Red suits are hearts/diamonds (1, 2); black suits are spades/clubs
//! (0, 3 in the `suit` index). The board sentinel for an empty free cell or
//! foundation is 255 ([`EMPTY`]), which is never a real card byte (max 55).
//!
//! # Move encoding (`Move = u16`)
//! A move packs a 3-bit *kind*, a 4-bit *from zone*, a 4-bit *to zone* and
//! a 4-bit *count* into the low 15 bits; bit 0 is always 0:
//!
//! ```text
//! bits 15..13  kind
//! bits 12..9   from zone
//! bits 8..5    to zone
//! bits 4..1    count (1-based card count; 1 for every single-card move)
//! bit  0       reserved, must be 0
//! code = kind<<13 | from<<9 | to<<5 | count<<1
//! ```
//!
//! Zones: tableau columns **0–7**, free cells **8–11** (zone − 8 = cell
//! index), foundations **12–15** (zone − 12 = suit index). Kinds:
//!
//! | kind | name | from zone | to zone | count |
//! |---:|---|---|---|---:|
//! | 0 | TableauToTableau | 0–7 (column) | 0–7 (column) | 1–13 |
//! | 1 | TableauToFreeCell | 0–7 (column) | 8–11 (cell) | 1 |
//! | 2 | FreeCellToTableau | 8–11 (cell) | 0–7 (column) | 1 |
//! | 3 | TableauToFoundation | 0–7 (column) | 12–15 (suit) | 1 |
//! | 4 | FreeCellToFoundation | 8–11 (cell) | 12–15 (suit) | 1 |
//! | 5 | FoundationToTableau | 12–15 (suit) | 0–7 (column) | 1 |
//! | 6, 7 | reserved (never legal; `decode_move` returns `None`) | — | — | — |
//!
//! [`FreeCell::decode_move`] accepts exactly the structurally valid codes
//! above (right zone ranges, count in range, bit 0 clear); the position
//! legality (sequence, capacity, destination) is checked by
//! [`Rules::is_legal`]. Construct moves with `move_tableau_tableau` and
//! friends, which pack the fields above.
//!
//! # Replay and the RNG
//! A position is fully determined by the seed plus the move log: the deal
//! draws from the `u64` SplitMix64 state carried in the game state (the
//! Blackjack/Pig stepping), advanced once by the initial shuffle and then
//! left untouched — moves consume no RNG. `fresh_state` deals a new shoe
//! from a derived seed (Blackjack-style), so restarts never replay the
//! same deal.

use crate::games::blackjack::{card_rank, card_suit, encode_card};
use crate::rng::{GameRng, derive_seed};
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};

/// Fixed seed for `Default`: games constructed without an explicit seed
/// (tests, defaults) still get a deterministic, non-degenerate shuffle.
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

/// Sentinel for an empty free cell / foundation top in the board views.
/// Never a real card byte (cards are 4–55).
pub const EMPTY: u8 = 255;

/// Tableau columns, free cells and foundations.
pub const TABLEAU_COLUMNS: usize = 8;
pub const FREE_CELLS: usize = 4;
pub const FOUNDATIONS: usize = 4;

/// First free-cell zone in a packed move; cell index = zone − this.
pub const ZONE_FREE_BASE: u8 = 8;
/// First foundation zone in a packed move; suit = zone − this.
pub const ZONE_FOUNDATION_BASE: u8 = 12;

/// Packed-move kind: tableau sequence → tableau column (bits 15–13 = 0).
pub const KIND_TABLEAU_TO_TABLEAU: u8 = 0;
/// Packed-move kind: tableau top card → free cell (bits 15–13 = 1).
pub const KIND_TABLEAU_TO_FREE_CELL: u8 = 1;
/// Packed-move kind: free-cell card → tableau column (bits 15–13 = 2).
pub const KIND_FREE_CELL_TO_TABLEAU: u8 = 2;
/// Packed-move kind: tableau top card → its foundation (bits 15–13 = 3).
pub const KIND_TABLEAU_TO_FOUNDATION: u8 = 3;
/// Packed-move kind: free-cell card → its foundation (bits 15–13 = 4).
pub const KIND_FREE_CELL_TO_FOUNDATION: u8 = 4;
/// Packed-move kind: foundation top card → tableau column (bits 15–13 = 5).
pub const KIND_FOUNDATION_TO_TABLEAU: u8 = 5;

/// Packs a move from its fields: `kind<<13 | from<<9 | to<<5 | count<<1`.
/// Fields are masked to their bit widths; legality is a separate question
/// (see [`Rules::is_legal`]).
pub fn packed_move(kind: u8, from_zone: u8, to_zone: u8, count: u8) -> u16 {
    ((kind & 0b111) as u16) << 13
        | ((from_zone & 0xF) as u16) << 9
        | ((to_zone & 0xF) as u16) << 5
        | ((count & 0xF) as u16) << 1
}

/// Splits a packed move into `(kind, from_zone, to_zone, count)`, accepting
/// only structurally valid codes (see the module-level encoding table):
/// bit 0 clear, kind 0–5, zones in the kind's ranges, count 1–13 for a
/// tableau→tableau sequence and exactly 1 for every single-card kind.
pub fn unpack_move(mv: u16) -> Option<(u8, u8, u8, u8)> {
    if mv & 1 != 0 {
        return None;
    }
    let kind = ((mv >> 13) & 0b111) as u8;
    let from = ((mv >> 9) & 0xF) as u8;
    let to = ((mv >> 5) & 0xF) as u8;
    let count = ((mv >> 1) & 0xF) as u8;
    let in_tableau = |z: u8| z < TABLEAU_COLUMNS as u8;
    let in_free = |z: u8| (ZONE_FREE_BASE..ZONE_FREE_BASE + FREE_CELLS as u8).contains(&z);
    let in_foundation =
        |z: u8| (ZONE_FOUNDATION_BASE..ZONE_FOUNDATION_BASE + FOUNDATIONS as u8).contains(&z);
    let ok = match kind {
        KIND_TABLEAU_TO_TABLEAU => in_tableau(from) && in_tableau(to) && (1..=13).contains(&count),
        KIND_TABLEAU_TO_FREE_CELL => in_tableau(from) && in_free(to) && count == 1,
        KIND_FREE_CELL_TO_TABLEAU => in_free(from) && in_tableau(to) && count == 1,
        KIND_TABLEAU_TO_FOUNDATION => in_tableau(from) && in_foundation(to) && count == 1,
        KIND_FREE_CELL_TO_FOUNDATION => in_free(from) && in_foundation(to) && count == 1,
        KIND_FOUNDATION_TO_TABLEAU => in_foundation(from) && in_tableau(to) && count == 1,
        _ => false,
    };
    ok.then_some((kind, from, to, count))
}

/// Tableau→tableau packed move: the top `count` cards of column `from`
/// (a valid descending alternating sequence) onto column `to`.
pub fn move_tableau_tableau(from: u8, to: u8, count: u8) -> u16 {
    packed_move(KIND_TABLEAU_TO_TABLEAU, from, to, count)
}

/// Tableau→free-cell packed move: top card of column `from` into free
/// cell `cell` (0–3).
pub fn move_tableau_free_cell(from: u8, cell: u8) -> u16 {
    packed_move(KIND_TABLEAU_TO_FREE_CELL, from, ZONE_FREE_BASE + cell, 1)
}

/// Free-cell→tableau packed move: the card in free cell `cell` (0–3) onto
/// column `to`.
pub fn move_free_cell_tableau(cell: u8, to: u8) -> u16 {
    packed_move(KIND_FREE_CELL_TO_TABLEAU, ZONE_FREE_BASE + cell, to, 1)
}

/// Tableau→foundation packed move: top card of column `from` onto the
/// foundation of `suit` (0–3; legality also requires the card to be that
/// suit and the next rank up).
pub fn move_tableau_foundation(from: u8, suit: u8) -> u16 {
    packed_move(KIND_TABLEAU_TO_FOUNDATION, from, ZONE_FOUNDATION_BASE + suit, 1)
}

/// Free-cell→foundation packed move: the card in free cell `cell` (0–3)
/// onto the foundation of `suit` (0–3; same legality note as
/// [`move_tableau_foundation`]).
pub fn move_free_cell_foundation(cell: u8, suit: u8) -> u16 {
    packed_move(KIND_FREE_CELL_TO_FOUNDATION, ZONE_FREE_BASE + cell, ZONE_FOUNDATION_BASE + suit, 1)
}

/// Foundation→tableau packed move: the top card of the `suit` foundation
/// (0–3) onto column `to`. Moving a card back off a foundation is allowed.
pub fn move_foundation_tableau(suit: u8, to: u8) -> u16 {
    packed_move(KIND_FOUNDATION_TO_TABLEAU, ZONE_FOUNDATION_BASE + suit, to, 1)
}

/// One SplitMix64 step (the generator Blackjack/Pig carry): bump by the
/// golden-gamma constant, then the two xor-shift/multiply rounds.
fn splitmix_next(state: &mut u64) -> u64 {
    *state = state.wrapping_add(0x9E37_79B9_7F4A_7C15);
    let mut z = *state;
    z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    z ^ (z >> 31)
}

/// A fresh 52-card deck shuffled by Fisher–Yates over `state`, which the
/// shuffle advances (and leaves advanced, like Blackjack's shoe state).
fn shuffled_shoe(state: &mut u64) -> [u8; 52] {
    let mut shoe = [0u8; 52];
    let mut i = 0;
    for rank in 1..=13u8 {
        for suit in 0..4u8 {
            shoe[i] = encode_card(rank, suit);
            i += 1;
        }
    }
    for i in (1..52).rev() {
        let j = (splitmix_next(state) % (i as u64 + 1)) as usize;
        shoe.swap(i, j);
    }
    shoe
}

/// True for red cards (hearts suit 1, diamonds suit 2).
fn is_red(card: u8) -> bool {
    matches!(card_suit(card), 1 | 2)
}

/// True when `seq` (head first, top-of-column last) descends by one rank
/// per step with alternating colours — the only shape a movable tableau
/// sequence may have. A single card is always a valid sequence.
fn is_valid_sequence(seq: &[u8]) -> bool {
    seq.windows(2).all(|w| card_rank(w[0]) == card_rank(w[1]) + 1 && is_red(w[0]) != is_red(w[1]))
}

/// True when `card` may be placed on tableau column `dest`: on a non-empty
/// column it must be one rank below the column top and of the opposite
/// colour; on an empty column only a King may be placed.
fn can_place_on_tableau(card: u8, dest: &[u8]) -> bool {
    match dest.last() {
        // Classic FreeCell: any movable sequence may move to an empty column.
        None => true,
        Some(&top) => card_rank(top) == card_rank(card) + 1 && is_red(top) != is_red(card),
    }
}

/// A FreeCell position: seat 0 (solo) versus the layout.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct FreeCell {
    /// SplitMix64 state after the initial shuffle; carried so the position
    /// (seed + move log) rebuilds byte-for-byte, mirroring Blackjack.
    /// Moves never advance it.
    rng_state: u64,
    /// The shuffled deck, kept for deal-order transparency/tests; the deal
    /// consumes it entirely at construction.
    shoe: [u8; 52],
    /// Tableau columns, bottom card first; the last element is the column
    /// top. All cards are face-up.
    tableau: [Vec<u8>; TABLEAU_COLUMNS],
    /// Free cells by index; [`EMPTY`] (255) when unoccupied.
    free_cells: [u8; FREE_CELLS],
    /// Cards on each foundation, indexed by suit (0–3). A foundation holding
    /// `n` cards has top card `encode_card(n, suit)` and next accepts rank
    /// `n + 1`.
    foundation_counts: [u8; FOUNDATIONS],
}

impl Default for FreeCell {
    fn default() -> Self {
        Self::new(DEFAULT_SEED)
    }
}

impl FreeCell {
    /// New game from `seed`: shuffle a fresh deck, then deal one card at a
    /// time across the eight columns (card `i` → column `i % 8`), giving
    /// columns 0–3 seven cards and columns 4–7 six, all face-up.
    pub fn new(seed: u64) -> Self {
        let mut rng_state = seed;
        let shoe = shuffled_shoe(&mut rng_state);
        let mut tableau: [Vec<u8>; TABLEAU_COLUMNS] = Default::default();
        for (i, &card) in shoe.iter().enumerate() {
            tableau[i % TABLEAU_COLUMNS].push(card);
        }
        Self {
            rng_state,
            shoe,
            tableau,
            free_cells: [EMPTY; FREE_CELLS],
            foundation_counts: [0; FOUNDATIONS],
        }
    }

    /// Tableau columns, bottom card first (last element = column top).
    pub fn tableau(&self) -> &[Vec<u8>] {
        &self.tableau
    }

    /// Cards per tableau column, 8 entries (7,7,7,7,6,6,6,6) at the deal.
    pub fn tableau_counts(&self) -> [u8; TABLEAU_COLUMNS] {
        let mut counts = [0u8; TABLEAU_COLUMNS];
        for (i, col) in self.tableau.iter().enumerate() {
            counts[i] = col.len() as u8;
        }
        counts
    }

    /// All tableau cards flattened in column order (column 0 first, each
    /// column bottom→top) — the `BoardView::FreeCell.tableau` wire shape,
    /// to be sliced by [`FreeCell::tableau_counts`].
    pub fn tableau_flattened(&self) -> Vec<u8> {
        self.tableau.iter().flat_map(|c| c.iter().copied()).collect()
    }

    /// Free cells by index; 255 ([`EMPTY`]) when unoccupied.
    pub fn free_cells(&self) -> &[u8; FREE_CELLS] {
        &self.free_cells
    }

    /// Foundation top cards by suit (index = suit 0–3); 255 ([`EMPTY`])
    /// for an empty foundation.
    pub fn foundations(&self) -> [u8; FOUNDATIONS] {
        let mut tops = [EMPTY; FOUNDATIONS];
        for suit in 0..FOUNDATIONS {
            let n = self.foundation_counts[suit];
            if n > 0 {
                tops[suit] = encode_card(n, suit as u8);
            }
        }
        tops
    }

    /// Cards on each foundation, by suit (index = suit 0–3).
    pub fn foundation_counts(&self) -> [u8; FOUNDATIONS] {
        self.foundation_counts
    }

    /// Foundation top cards by suit as a `Vec` (255 = empty) — the Klondike
    /// `foundation_tops` shape; identical content to [`FreeCell::foundations`].
    pub fn foundation_tops(&self) -> Vec<u8> {
        self.foundations().to_vec()
    }

    /// Total cards on the foundations (0–52); the win is at 52.
    pub fn foundation_total(&self) -> u16 {
        self.foundation_counts.iter().map(|&n| n as u16).sum()
    }

    /// Number of unoccupied free cells.
    pub fn empty_free_cells(&self) -> u8 {
        self.free_cells.iter().filter(|&&c| c == EMPTY).count() as u8
    }

    /// Number of empty tableau columns.
    pub fn empty_columns(&self) -> u8 {
        self.tableau.iter().filter(|c| c.is_empty()).count() as u8
    }

    /// Maximum length of a sequence movable between tableau columns:
    /// `(empty free cells + 1) × 2^(empty tableau columns)`.
    ///
    /// This is the headline formula (the capacity for a move onto a
    /// non-empty column). A move whose destination is an empty column
    /// cannot use that column for staging, so its effective capacity
    /// excludes the destination from the exponent — see
    /// `supermove_capacity`.
    pub fn movable_capacity(&self) -> usize {
        (self.empty_free_cells() as usize + 1) << self.empty_columns()
    }

    /// Effective supermove capacity for a move onto column `to`: the
    /// headline formula, minus the destination itself when it is empty
    /// (an empty destination cannot help stage the cards moving onto it).
    fn supermove_capacity(&self, to: usize) -> usize {
        let empty = self.empty_columns() as usize;
        let staging = empty - usize::from(self.tableau[to].is_empty());
        (self.empty_free_cells() as usize + 1) << staging
    }

    /// True when all 52 cards are home on the foundations.
    pub fn is_won(&self) -> bool {
        self.foundation_total() >= 52
    }

    /// SplitMix64 state left behind by the initial shuffle.
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }

    /// The shuffled deck the deal was dealt from, in shoe order (card `i`
    /// went to column `i % 8`). Kept for deal transparency/tests.
    pub fn shoe(&self) -> &[u8; 52] {
        &self.shoe
    }

    /// Current top card of the `suit` foundation (rank = its card count),
    /// or `None` when that foundation is empty.
    fn foundation_top(&self, suit: usize) -> Option<u8> {
        let n = self.foundation_counts[suit];
        (n > 0).then(|| encode_card(n, suit as u8))
    }

    fn foundation_accepts(&self, card: u8) -> bool {
        card_rank(card) == self.foundation_counts[card_suit(card) as usize] + 1
    }
}

impl Rules for FreeCell {
    /// Packed `u16` move code (see the module-level encoding table).
    type Move = u16;

    fn seats(&self) -> u8 {
        1
    }

    fn to_move(&self) -> Seat {
        0
    }

    fn legal_moves(&self, out: &mut Vec<u16>) {
        if self.is_won() {
            return;
        }
        // Tableau→tableau: every valid-suffix length onto every other column.
        for from in 0..TABLEAU_COLUMNS as u8 {
            let len = self.tableau[from as usize].len();
            for count in 1..=(len.min(13) as u8) {
                for to in 0..TABLEAU_COLUMNS as u8 {
                    if to == from {
                        continue;
                    }
                    let mv = move_tableau_tableau(from, to, count);
                    if self.is_legal(mv) {
                        out.push(mv);
                    }
                }
            }
        }
        // Tableau top → each empty free cell.
        for from in 0..TABLEAU_COLUMNS as u8 {
            if self.tableau[from as usize].is_empty() {
                continue;
            }
            for cell in 0..FREE_CELLS as u8 {
                let mv = move_tableau_free_cell(from, cell);
                if self.is_legal(mv) {
                    out.push(mv);
                }
            }
        }
        // Free-cell card → tableau / foundation.
        for cell in 0..FREE_CELLS as u8 {
            if self.free_cells[cell as usize] == EMPTY {
                continue;
            }
            for to in 0..TABLEAU_COLUMNS as u8 {
                let mv = move_free_cell_tableau(cell, to);
                if self.is_legal(mv) {
                    out.push(mv);
                }
            }
            let suit = card_suit(self.free_cells[cell as usize]);
            let mv = move_free_cell_foundation(cell, suit);
            if self.is_legal(mv) {
                out.push(mv);
            }
        }
        // Tableau top → foundation.
        for from in 0..TABLEAU_COLUMNS as u8 {
            if let Some(&top) = self.tableau[from as usize].last() {
                let mv = move_tableau_foundation(from, card_suit(top));
                if self.is_legal(mv) {
                    out.push(mv);
                }
            }
        }
        // Foundation top → tableau.
        for suit in 0..FOUNDATIONS as u8 {
            if self.foundation_counts[suit as usize] == 0 {
                continue;
            }
            for to in 0..TABLEAU_COLUMNS as u8 {
                let mv = move_foundation_tableau(suit, to);
                if self.is_legal(mv) {
                    out.push(mv);
                }
            }
        }
    }

    fn apply(&mut self, mv: u16) {
        if self.is_won() || !self.is_legal(mv) {
            return;
        }
        let Some((kind, from, to, count)) = unpack_move(mv) else {
            return;
        };
        match kind {
            KIND_TABLEAU_TO_TABLEAU => {
                let src = from as usize;
                let start = self.tableau[src].len() - count as usize;
                let seq: Vec<u8> = self.tableau[src].drain(start..).collect();
                self.tableau[to as usize].extend(seq);
            }
            KIND_TABLEAU_TO_FREE_CELL => {
                let card = self.tableau[from as usize].pop().unwrap_or(EMPTY);
                self.free_cells[(to - ZONE_FREE_BASE) as usize] = card;
            }
            KIND_FREE_CELL_TO_TABLEAU => {
                let cell = (from - ZONE_FREE_BASE) as usize;
                let card = std::mem::replace(&mut self.free_cells[cell], EMPTY);
                self.tableau[to as usize].push(card);
            }
            KIND_TABLEAU_TO_FOUNDATION => {
                if let Some(card) = self.tableau[from as usize].pop() {
                    self.foundation_counts[card_suit(card) as usize] += 1;
                }
            }
            KIND_FREE_CELL_TO_FOUNDATION => {
                let cell = (from - ZONE_FREE_BASE) as usize;
                let card = std::mem::replace(&mut self.free_cells[cell], EMPTY);
                if card != EMPTY {
                    self.foundation_counts[card_suit(card) as usize] += 1;
                }
            }
            KIND_FOUNDATION_TO_TABLEAU => {
                let suit = (from - ZONE_FOUNDATION_BASE) as usize;
                if let Some(card) = self.foundation_top(suit) {
                    self.foundation_counts[suit] -= 1;
                    self.tableau[to as usize].push(card);
                }
            }
            _ => {}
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
            if candidate.tableau != self.tableau {
                return candidate;
            }
        }
        Self::new(derive_seed(seed, games_started))
    }

    fn outcome(&self) -> Outcome {
        if self.is_won() { Outcome::Won(0) } else { Outcome::Ongoing }
    }

    fn is_legal(&self, mv: u16) -> bool {
        if self.is_won() {
            return false;
        }
        let Some((kind, from, to, count)) = unpack_move(mv) else {
            return false;
        };
        match kind {
            KIND_TABLEAU_TO_TABLEAU => {
                if from == to || count as usize > self.supermove_capacity(to as usize) {
                    return false;
                }
                let col = &self.tableau[from as usize];
                if count as usize > col.len() {
                    return false;
                }
                let seq = &col[col.len() - count as usize..];
                is_valid_sequence(seq) && can_place_on_tableau(seq[0], &self.tableau[to as usize])
            }
            KIND_TABLEAU_TO_FREE_CELL => {
                self.tableau[from as usize].last().is_some()
                    && self.free_cells[(to - ZONE_FREE_BASE) as usize] == EMPTY
            }
            KIND_FREE_CELL_TO_TABLEAU => {
                let card = self.free_cells[(from - ZONE_FREE_BASE) as usize];
                card != EMPTY && can_place_on_tableau(card, &self.tableau[to as usize])
            }
            KIND_TABLEAU_TO_FOUNDATION => {
                let suit = (to - ZONE_FOUNDATION_BASE) as usize;
                match self.tableau[from as usize].last() {
                    Some(&top) => card_suit(top) as usize == suit && self.foundation_accepts(top),
                    None => false,
                }
            }
            KIND_FREE_CELL_TO_FOUNDATION => {
                let suit = (to - ZONE_FOUNDATION_BASE) as usize;
                let card = self.free_cells[(from - ZONE_FREE_BASE) as usize];
                card != EMPTY && card_suit(card) as usize == suit && self.foundation_accepts(card)
            }
            KIND_FOUNDATION_TO_TABLEAU => {
                let suit = (from - ZONE_FOUNDATION_BASE) as usize;
                match self.foundation_top(suit) {
                    Some(card) => can_place_on_tableau(card, &self.tableau[to as usize]),
                    None => false,
                }
            }
            _ => false,
        }
    }

    fn encode_move(&self, mv: u16) -> u32 {
        mv as u32
    }

    fn decode_move(&self, code: u32) -> Option<u16> {
        if code > u16::MAX as u32 {
            return None;
        }
        unpack_move(code as u16).map(|_| code as u16)
    }
}

impl AiPlayer for FreeCell {
    // FreeCell is solo; there is no AI seat. Return a legal move rather
    // than panicking if a generic session ever asks; the FFI layer never
    // offers an AI seat for this game.
    fn choose_move(&self, _difficulty: Difficulty, _rng: &mut GameRng) -> u16 {
        let mut moves = Vec::new();
        self.legal_moves(&mut moves);
        moves.first().copied().unwrap_or(0)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn card(rank: u8, suit: u8) -> u8 {
        encode_card(rank, suit)
    }

    // Suit indices: 0 spades, 1 hearts, 2 diamonds, 3 clubs.
    const S: u8 = 0;
    const H: u8 = 1;
    const D: u8 = 2;
    const C: u8 = 3;

    /// A position staged from explicit piles; columns are bottom→top.
    fn staged(tableau: [Vec<u8>; 8], free_cells: [u8; 4], foundation_counts: [u8; 4]) -> FreeCell {
        let mut g = FreeCell::new(7);
        g.tableau = tableau;
        g.free_cells = free_cells;
        g.foundation_counts = foundation_counts;
        g
    }

    fn empty_board() -> FreeCell {
        staged(Default::default(), [EMPTY; 4], [0; 4])
    }

    #[test]
    fn deal_sizes_are_7_7_7_7_6_6_6_6_all_face_up_and_complete() {
        let g = FreeCell::new(42);
        assert_eq!(g.tableau_counts(), [7, 7, 7, 7, 6, 6, 6, 6]);
        assert_eq!(g.seats(), 1);
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.free_cells(), &[EMPTY; 4]);
        assert_eq!(g.foundations(), [EMPTY; 4]);
        assert_eq!(g.foundation_counts(), [0; 4]);
        assert_eq!(g.foundation_total(), 0);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert!(!g.is_won());
        // Full deck exactly once: deal order is face-up, there is no stock.
        let mut flat = g.tableau_flattened();
        assert_eq!(flat.len(), 52);
        flat.sort_unstable();
        let mut deck: Vec<u8> =
            (1..=13u8).flat_map(|r| (0..4u8).map(move |s| encode_card(r, s))).collect();
        deck.sort_unstable();
        assert_eq!(flat, deck);
        // Fresh deal: all 4 free cells empty, no empty column → capacity 5.
        assert_eq!(g.movable_capacity(), 5);
    }

    #[test]
    fn deal_is_deterministic_round_robin_over_the_shoe() {
        let a = FreeCell::new(42);
        let b = FreeCell::new(42);
        assert_eq!(a, b, "same seed must deal the same game");
        // Documented order: shoe card i → column i % 8, appended in order.
        for i in 0..52 {
            assert_eq!(
                a.tableau()[i % 8][i / 8],
                a.shoe[i],
                "card {i} must land in column {}",
                i % 8
            );
        }
        // The shoe itself is one shuffled deck.
        let mut shoe = a.shoe.to_vec();
        shoe.sort_unstable();
        let mut deck: Vec<u8> =
            (1..=13u8).flat_map(|r| (0..4u8).map(move |s| encode_card(r, s))).collect();
        deck.sort_unstable();
        assert_eq!(shoe, deck);
        assert_ne!(FreeCell::new(43).shoe, a.shoe);
    }

    #[test]
    fn free_cell_parking_rules_top_card_only_into_empty_cell() {
        let mut g = empty_board();
        g.tableau[0] = vec![card(9, S), card(8, H)]; // top card 8♥
        g.tableau[1] = vec![card(4, C)];
        // Top card of column 0 may park in empty cell 2 (never a buried card —
        // the encoding has no buried position: only the top card can move).
        let park = move_tableau_free_cell(0, 2);
        assert!(g.is_legal(park));
        g.apply(park);
        assert_eq!(g.free_cells()[2], card(8, H), "the top card was parked");
        assert_eq!(g.tableau()[0], &[card(9, S)]);
        // An occupied cell refuses a second card.
        let park_again = move_tableau_free_cell(1, 2);
        assert!(!g.is_legal(park_again));
        let before = g.clone();
        g.apply(park_again);
        assert_eq!(g, before, "illegal parking is a no-op");
        // An empty column has no top card to park.
        assert!(!g.is_legal(move_tableau_free_cell(7, 0)));

        // With every free cell full, parking is illegal from anywhere.
        g.free_cells = [card(1, S), card(2, S), card(3, S), card(4, S)];
        for from in 0..8u8 {
            for cell in 0..4u8 {
                assert!(
                    !g.is_legal(move_tableau_free_cell(from, cell)),
                    "no parking with full free cells (from {from}, cell {cell})"
                );
            }
        }
    }

    #[test]
    fn tableau_build_requires_alternating_descending_sequence() {
        let mut g = empty_board();
        // Column 0 ends in a valid run: 9♠ 8♥ 7♣ (top). Column 1 tops at 10♥.
        g.tableau[0] = vec![card(5, D), card(9, S), card(8, H), card(7, C)];
        g.tableau[1] = vec![card(10, H)];
        // Whole 3-card run 9♠8♥7♣ onto 10♥ is legal (capacity 5 at deal-like
        // free cells, no empty columns... col2-7 are empty here, so capacity
        // is even larger) and preserves order.
        let mv = move_tableau_tableau(0, 1, 3);
        assert!(g.is_legal(mv));
        g.apply(mv);
        assert_eq!(g.tableau()[1], &[card(10, H), card(9, S), card(8, H), card(7, C)]);
        assert_eq!(g.tableau()[0], &[card(5, D)]);

        // Rank gap: an 8 cannot land on a 10.
        let mut g2 = empty_board();
        g2.tableau[0] = vec![card(8, H)];
        g2.tableau[1] = vec![card(10, H)];
        assert!(!g2.is_legal(move_tableau_tableau(0, 1, 1)), "8 on 10 skips a rank");

        // Same colour: 9♠ (black) cannot land on 10♣ (black).
        let mut g3 = empty_board();
        g3.tableau[0] = vec![card(9, S)];
        g3.tableau[1] = vec![card(10, C)];
        assert!(!g3.is_legal(move_tableau_tableau(0, 1, 1)), "same-colour builds are illegal");
        // …but 9♠ on 10♥ is fine.
        g3.tableau[1] = vec![card(10, H)];
        assert!(g3.is_legal(move_tableau_tableau(0, 1, 1)));

        // Broken run inside the moved stack: 9♠ 8♠ 7♥ — moving all three is
        // illegal (9♠→8♠ same colour), moving the valid suffix 8♠7♥ is not.
        let mut g4 = empty_board();
        g4.tableau[0] = vec![card(9, S), card(8, S), card(7, H)];
        g4.tableau[1] = vec![card(10, H)];
        g4.tableau[2] = vec![card(9, H)];
        assert!(!g4.is_legal(move_tableau_tableau(0, 1, 3)), "run must descend alternating");
        assert!(g4.is_legal(move_tableau_tableau(0, 2, 2)), "valid suffix 8♠7♥ onto 9♥");
        // Moving a column onto itself is never legal.
        assert!(!g4.is_legal(move_tableau_tableau(0, 0, 1)));
    }

    #[test]
    fn movable_capacity_formula_and_sequence_length_limit() {
        // Base: no empty free cell, no empty column → capacity 1.
        let mut g = empty_board();
        for col in g.tableau.iter_mut() {
            *col = vec![card(13, S)];
        }
        g.free_cells = [card(1, S), card(2, S), card(3, S), card(4, S)];
        assert_eq!(g.movable_capacity(), 1, "(0+1) × 2^0");

        // One empty free cell → 2; all four empty → 5.
        g.free_cells[0] = EMPTY;
        assert_eq!(g.movable_capacity(), 2, "(1+1) × 2^0");
        g.free_cells = [EMPTY; 4];
        assert_eq!(g.movable_capacity(), 5, "(4+1) × 2^0");

        // Empty columns double capacity per column.
        let mut g2 = empty_board();
        for col in g2.tableau.iter_mut().take(7) {
            *col = vec![card(13, S)];
        }
        g2.free_cells = [card(1, S), card(2, S), card(3, S), card(4, S)];
        assert_eq!(g2.movable_capacity(), 2, "(0+1) × 2^1 (one empty column)");
        g2.tableau[6].clear();
        assert_eq!(g2.movable_capacity(), 4, "(0+1) × 2^2 (two empty columns)");
        g2.free_cells[0] = EMPTY;
        assert_eq!(g2.movable_capacity(), 8, "(1+1) × 2^2");

        // The limit bites. Column 0 ends 9♠ 8♥ 7♣; destinations are staged
        // so each length would be rank/colour-legal absent capacity:
        // 7♣→8♦ (count 1), 8♥→9♣ (count 2), 9♠→10♥ (count 3).
        let staged_run = |free_cells: [u8; 4], empty_last: bool| {
            let mut g = empty_board();
            g.tableau[0] = vec![card(9, S), card(8, H), card(7, C)];
            g.tableau[1] = vec![card(10, H)];
            g.tableau[2] = vec![card(9, C)];
            g.tableau[3] = vec![card(8, D)];
            for col in g.tableau.iter_mut().skip(4) {
                *col = vec![card(13, S)];
            }
            if empty_last {
                g.tableau[7].clear();
            }
            g.free_cells = free_cells;
            g
        };
        let full = [card(1, S), card(2, S), card(3, S), card(4, S)];
        let one_free = [EMPTY, card(2, S), card(3, S), card(4, S)];

        let g_cap1 = staged_run(full, false);
        assert_eq!(g_cap1.movable_capacity(), 1, "no empty free cell, no empty column");
        assert!(g_cap1.is_legal(move_tableau_tableau(0, 3, 1)), "single 7♣ onto 8♦ at capacity 1");
        assert!(!g_cap1.is_legal(move_tableau_tableau(0, 2, 2)), "2-card run exceeds capacity 1");
        assert!(!g_cap1.is_legal(move_tableau_tableau(0, 1, 3)), "3-card run exceeds capacity 1");

        let g_cap2 = staged_run(one_free, false);
        assert_eq!(g_cap2.movable_capacity(), 2, "one empty free cell");
        assert!(g_cap2.is_legal(move_tableau_tableau(0, 2, 2)), "2-card run fits capacity 2");
        assert!(
            !g_cap2.is_legal(move_tableau_tableau(0, 1, 3)),
            "3-card run still exceeds capacity 2"
        );

        // An empty column doubles capacity even with no free cell available.
        let g_empty_col = staged_run(full, true);
        assert_eq!(g_empty_col.movable_capacity(), 2, "(0+1) × 2^1");
        assert!(
            g_empty_col.is_legal(move_tableau_tableau(0, 2, 2)),
            "2-card run fits via the empty column"
        );
        assert!(!g_empty_col.is_legal(move_tableau_tableau(0, 1, 3)), "3-card run exceeds it");

        // legal_moves agrees with is_legal on the capacity boundary.
        let mut moves = Vec::new();
        g_cap1.legal_moves(&mut moves);
        assert!(moves.contains(&move_tableau_tableau(0, 3, 1)));
        assert!(!moves.contains(&move_tableau_tableau(0, 2, 2)));
    }

    #[test]
    fn foundation_builds_up_by_suit_from_ace() {
        let mut g = empty_board();
        g.tableau[0] = vec![card(1, H)]; // A♥
        g.tableau[1] = vec![card(2, H)]; // 2♥
        g.tableau[2] = vec![card(1, S)]; // A♠
        // Ace up first; the 2 cannot jump ahead of it, and the ace cannot
        // go to a wrong-suit foundation zone.
        assert!(g.is_legal(move_tableau_foundation(0, H)));
        assert!(!g.is_legal(move_tableau_foundation(1, H)), "2♥ before A♥");
        assert!(!g.is_legal(move_tableau_foundation(0, S)), "A♥ onto the spades foundation");
        g.apply(move_tableau_foundation(0, H));
        assert_eq!(g.foundation_counts(), [0, 1, 0, 0]);
        assert_eq!(g.foundations()[H as usize], card(1, H));
        assert!(g.is_legal(move_tableau_foundation(1, H)), "2♥ now follows A♥");
        g.apply(move_tableau_foundation(1, H));
        assert_eq!(g.foundation_counts()[H as usize], 2);
        assert_eq!(g.foundation_total(), 2);

        // A buried ace (not the top card) cannot go up: only the top moves.
        // (The encoding names only the column, so this is the top-card rule.)
        g.tableau[2] = vec![card(1, S), card(5, D)];
        assert!(!g.is_legal(move_tableau_foundation(2, S)), "top card 5♦ is not the ace");
    }

    #[test]
    fn free_cell_card_moves_to_tableau_and_foundation() {
        let mut g = empty_board();
        g.tableau[0] = vec![card(9, H)];
        g.tableau[1] = vec![card(3, C)];
        g.free_cells[1] = card(8, S);
        g.free_cells[3] = card(1, D);
        // 8♠ onto 9♥ (alternating descending), and not onto 3♣.
        assert!(g.is_legal(move_free_cell_tableau(1, 0)));
        assert!(!g.is_legal(move_free_cell_tableau(1, 1)));
        g.apply(move_free_cell_tableau(1, 0));
        assert_eq!(g.free_cells()[1], EMPTY);
        assert_eq!(g.tableau()[0], &[card(9, H), card(8, S)]);
        // The parked ace goes straight home, clearing its cell.
        assert!(g.is_legal(move_free_cell_foundation(3, D)));
        assert!(!g.is_legal(move_free_cell_foundation(3, H)), "wrong foundation suit");
        g.apply(move_free_cell_foundation(3, D));
        assert_eq!(g.foundation_counts()[D as usize], 1);
        assert_eq!(g.free_cells()[3], EMPTY);
        // An empty cell has nothing to move.
        assert!(!g.is_legal(move_free_cell_tableau(1, 0)));
        assert!(!g.is_legal(move_free_cell_foundation(1, S)));
    }

    #[test]
    fn supermove_onto_empty_column_does_not_count_destination_column() {
        // One empty column (the destination, col 7) and no empty free cell:
        // the destination cannot stage its own move, so effective capacity
        // is (0+1) << 0 = 1, not (0+1) << 1 = 2. Only a single card may
        // move onto the empty column.
        let mut g = empty_board();
        g.tableau[0] = vec![card(13, S), card(12, H), card(11, C)];
        for col in g.tableau.iter_mut().skip(1).take(6) {
            *col = vec![card(13, C)];
        }
        g.free_cells = [card(1, S), card(2, S), card(3, S), card(4, S)];
        assert_eq!(g.movable_capacity(), 2, "headline formula counts the empty column");
        assert!(g.is_legal(move_tableau_tableau(0, 7, 1)), "a single card always fits capacity 1");
        assert!(
            !g.is_legal(move_tableau_tableau(0, 7, 2)),
            "2-card run onto the empty destination exceeds effective capacity 1"
        );
        assert!(!g.is_legal(move_tableau_tableau(0, 7, 3)), "3-card run likewise");

        // One empty free cell raises the effective capacity onto the empty
        // destination to (1+1) << 0 = 2: the 2-card suffix fits, the 3-run
        // still does not.
        g.free_cells[0] = EMPTY;
        assert!(g.is_legal(move_tableau_tableau(0, 7, 2)), "2-card suffix fits capacity 2");
        assert!(!g.is_legal(move_tableau_tableau(0, 7, 3)), "3-card run exceeds capacity 2");
    }

    #[test]
    fn king_headed_sequence_may_move_to_empty_column() {
        let mut g = empty_board();
        // Column 7 stays empty; column 0 ends K♠ Q♥ J♣ (top), column 1 ends
        // Q♥ (a King-less head), column 2 a lone King.
        g.tableau[0] = vec![card(13, S), card(12, H), card(11, C)];
        g.tableau[1] = vec![card(12, H)];
        g.tableau[2] = vec![card(13, D)];
        for col in g.tableau.iter_mut().skip(3).take(4) {
            *col = vec![card(6, C)];
        }
        // Any-length King-headed sequence (within the effective capacity
        // here: four free cells, and the empty destination excluded from
        // the exponent, so (4+1) << 0 = 5) moves to the empty column.
        assert_eq!(g.movable_capacity(), 10);
        assert!(g.is_legal(move_tableau_tableau(0, 7, 3)), "K♠Q♥J♣ onto empty column");
        assert!(g.is_legal(move_tableau_tableau(2, 7, 1)), "lone K♦ onto empty column");
        assert!(
            g.is_legal(move_tableau_tableau(1, 7, 1)),
            "classic FreeCell: any sequence may occupy an empty column"
        );
        g.apply(move_tableau_tableau(0, 7, 3));
        assert_eq!(g.tableau()[7], &[card(13, S), card(12, H), card(11, C)]);
        assert!(g.tableau()[0].is_empty());

        // The capacity rule still bounds moves onto an empty column: with no
        // empty free cell and exactly one empty column (the destination),
        // the destination cannot stage its own move, so the effective
        // capacity onto it is 1 and only a single card may move there.
        let mut tight = empty_board();
        tight.tableau[0] = vec![card(13, S), card(12, H), card(11, C)];
        for col in tight.tableau.iter_mut().skip(1).take(6) {
            *col = vec![card(13, C)];
        }
        // Column 7 stays empty.
        tight.free_cells = [card(1, S), card(2, S), card(3, S), card(4, S)];
        assert_eq!(tight.movable_capacity(), 2, "headline formula: (0+1) × 2^1");
        assert!(
            !tight.is_legal(move_tableau_tableau(0, 7, 3)),
            "3-card King run exceeds effective capacity 1 onto an empty column"
        );
        assert!(
            !tight.is_legal(move_tableau_tableau(0, 7, 2)),
            "the 2-card Q♥J♣ suffix also exceeds effective capacity 1"
        );
        assert!(tight.is_legal(move_tableau_tableau(0, 7, 1)), "a single card always fits");
    }

    #[test]
    fn foundation_top_may_move_back_to_tableau() {
        let mut g = empty_board();
        g.foundation_counts = [0, 5, 0, 0]; // hearts foundation tops at 5♥
        g.tableau[0] = vec![card(6, S)]; // 5♥ onto 6♠: legal
        g.tableau[1] = vec![card(6, H)]; // same colour: illegal
        g.tableau[2] = vec![card(7, S)]; // rank gap: illegal
        assert_eq!(g.foundations()[H as usize], card(5, H));
        assert!(g.is_legal(move_foundation_tableau(H, 0)));
        assert!(!g.is_legal(move_foundation_tableau(H, 1)));
        assert!(!g.is_legal(move_foundation_tableau(H, 2)));
        assert!(!g.is_legal(move_foundation_tableau(S, 0)), "empty foundation has no top");
        g.apply(move_foundation_tableau(H, 0));
        assert_eq!(g.foundation_counts()[H as usize], 4);
        assert_eq!(g.foundations()[H as usize], card(4, H));
        assert_eq!(g.tableau()[0], &[card(6, S), card(5, H)]);
        assert_eq!(g.foundation_total(), 4);
    }

    #[test]
    fn win_staging_last_king_home_solves_the_game() {
        // Foundations complete except clubs at 12; the last card in play is
        // K♣ on top of column 3.
        let mut g = staged(
            {
                let mut t: [Vec<u8>; 8] = Default::default();
                t[3] = vec![card(13, C)];
                t
            },
            [EMPTY; 4],
            [13, 13, 13, 12],
        );
        assert_eq!(g.foundation_total(), 51);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert!(!g.is_won());
        // The king goes to the clubs foundation zone (12 + suit 3 = 15).
        let mv = move_tableau_foundation(3, C);
        assert!(g.is_legal(mv));
        g.apply(mv);
        assert_eq!(g.foundation_counts(), [13, 13, 13, 13]);
        assert_eq!(g.foundations(), [card(13, S), card(13, H), card(13, D), card(13, C)]);
        assert_eq!(g.foundation_total(), 52);
        assert!(g.is_won());
        assert_eq!(g.outcome(), Outcome::Won(0));
        // Nothing is legal after the win, and apply is a no-op.
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.is_empty());
        assert!(!g.is_legal(move_tableau_free_cell(3, 0)));
        let settled = g.clone();
        g.apply(move_tableau_free_cell(3, 0));
        assert_eq!(g, settled);
    }

    #[test]
    fn packed_move_encoding_round_trips_and_rejects_bad_codes() {
        // Exact bit layouts (kind<<13 | from<<9 | to<<5 | count<<1):
        // tableau→tableau from 0, to 1, count 3.
        assert_eq!(move_tableau_tableau(0, 1, 3), 0 << 13 | 0 << 9 | 1 << 5 | 3 << 1);
        // tableau→free cell 2 from column 5: kind 1, to zone 10.
        assert_eq!(move_tableau_free_cell(5, 2), 1 << 13 | 5 << 9 | 10 << 5 | 1 << 1);
        // free cell 3 → foundation suit 2: kind 4, from zone 11, to zone 14.
        assert_eq!(move_free_cell_foundation(3, 2), 4 << 13 | 11 << 9 | 14 << 5 | 1 << 1);
        // foundation suit 1 → tableau column 6: kind 5, from zone 13.
        assert_eq!(move_foundation_tableau(1, 6), 5 << 13 | 13 << 9 | 6 << 5 | 1 << 1);

        let g = FreeCell::new(1);
        let cases: [(u16, (u8, u8, u8, u8)); 6] = [
            (move_tableau_tableau(0, 7, 13), (0, 0, 7, 13)),
            (move_tableau_free_cell(6, 0), (1, 6, 8, 1)),
            (move_free_cell_tableau(2, 5), (2, 10, 5, 1)),
            (move_tableau_foundation(4, 1), (3, 4, 13, 1)),
            (move_free_cell_foundation(1, 3), (4, 9, 15, 1)),
            (move_foundation_tableau(0, 3), (5, 12, 3, 1)),
        ];
        for (mv, parts) in cases {
            assert_eq!(unpack_move(mv), Some(parts), "move {mv:#06x}");
            assert_eq!(g.encode_move(mv), mv as u32);
            assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv));
        }
        // Reserved kinds, the always-zero bit 0, bad counts and bad zones.
        assert_eq!(g.decode_move(packed_move(6, 0, 1, 1) as u32), None);
        assert_eq!(g.decode_move(packed_move(7, 0, 1, 1) as u32), None);
        assert_eq!(g.decode_move(move_tableau_tableau(0, 1, 1) as u32 | 1), None);
        assert_eq!(g.decode_move(packed_move(0, 0, 1, 0) as u32), None, "count 0");
        assert_eq!(g.decode_move(packed_move(0, 0, 1, 14) as u32), None, "count 14 > 13");
        assert_eq!(
            g.decode_move(packed_move(1, 0, 8, 2) as u32),
            None,
            "single-card kind, count 2"
        );
        assert_eq!(
            g.decode_move(packed_move(0, 0, 8, 1) as u32),
            None,
            "tableau→tableau into a free zone"
        );
        assert_eq!(
            g.decode_move(packed_move(2, 0, 1, 1) as u32),
            None,
            "free→tableau from a tableau zone"
        );
        assert_eq!(
            g.decode_move(packed_move(3, 0, 11, 1) as u32),
            None,
            "to a free zone as foundation"
        );
        assert_eq!(g.decode_move(u16::MAX as u32), None);
        assert_eq!(g.decode_move(u32::MAX), None, "codes past u16 are not moves");
        // Structurally valid but positionally illegal still decodes; is_legal
        // is the position check (from == to here).
        let self_move = move_tableau_tableau(0, 0, 1);
        assert_eq!(g.decode_move(self_move as u32), Some(self_move));
        assert!(!g.is_legal(self_move));
    }

    #[test]
    fn deterministic_replay_same_seed_same_moves_same_state() {
        // Scripted run covering four move kinds.
        let mut g = empty_board();
        g.tableau[0] = vec![card(1, S)]; // A♠ → foundation
        g.tableau[1] = vec![card(3, D)]; // 3♦ → free cell, then onto 4♣
        g.tableau[2] = vec![card(4, C)];
        g.tableau[3] = vec![card(2, H)]; // 2♥ → hearts foundation once A♥ is home
        g.tableau[4] = vec![card(1, H)];
        let script = [
            move_tableau_foundation(0, S), // A♠ home
            move_tableau_foundation(4, H), // A♥ home
            move_tableau_foundation(3, H), // 2♥ home
            move_tableau_free_cell(1, 0),  // park 3♦
            move_free_cell_tableau(0, 2),  // 3♦ onto 4♣
        ];
        let initial = g.clone();
        for &mv in &script {
            assert!(g.is_legal(mv), "scripted move {mv:#06x} must be legal in {g:?}");
            g.apply(mv);
        }
        let mut replay = initial;
        for &mv in &script {
            replay.apply(mv);
        }
        assert_eq!(g, replay);
        assert_eq!(g.foundation_counts(), [1, 2, 0, 0]);
        assert_eq!(g.tableau()[2], &[card(4, C), card(3, D)]);
    }

    #[test]
    fn fresh_state_reseeds_and_restarts_deal_a_new_game() {
        let g = FreeCell::new(9);
        let fresh0 = g.fresh_state(42, 0);
        assert_eq!(fresh0, FreeCell::new(42), "games_started 0 is a plain reseed");
        let fresh1 = g.fresh_state(42, 1);
        let fresh2 = g.fresh_state(42, 2);
        assert_ne!(fresh1.tableau, fresh2.tableau, "each restart deals a new layout");
        assert_ne!(fresh1.tableau, g.tableau);
        assert_eq!(fresh1.tableau_counts(), [7, 7, 7, 7, 6, 6, 6, 6]);
    }

    #[test]
    fn legal_moves_are_all_legal_and_duplicate_free_at_deal() {
        let g = FreeCell::new(123);
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(!moves.is_empty());
        for &mv in &moves {
            assert!(g.is_legal(mv), "generated move {mv:#06x} must be legal");
            assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv));
        }
        let mut sorted = moves.clone();
        sorted.sort_unstable();
        sorted.dedup();
        assert_eq!(sorted.len(), moves.len(), "no duplicate legal moves");
        // The AI fallback (solo game: never offered an AI seat by the FFI)
        // must still return a legal move rather than panic.
        use crate::session::Difficulty as D;
        let mut rng = crate::rng::seeded(5);
        let choice = g.choose_move(D::Medium, &mut rng);
        assert!(g.is_legal(choice));
        // And on a won game it falls back to 0 without panicking.
        let mut won = empty_board();
        won.foundation_counts = [13, 13, 13, 13];
        assert_eq!(won.choose_move(D::Medium, &mut rng), 0);
    }
}
