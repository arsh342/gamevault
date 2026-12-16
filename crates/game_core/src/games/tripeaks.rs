//! TriPeaks Solitaire (18-card variant): one solo seat clears three peaks.
//!
//! # Rules
//! - One seat (seat 0). The tableau is **3 independent pyramids × 6 cards =
//!   18 cards** (a deliberate simplification of classic TriPeaks, which
//!   deals 28 tableau cards over a shared 10-card bottom row); the
//!   remaining 33 cards are the stock after the opening waste flip.
//! - Positions are `0..18` with `pos = peak * 6 + offset`, peak 0–2 and
//!   offset `0 = top, 1 = mid-left, 2 = mid-right, 3 = base-left,
//!   4 = base-middle, 5 = base-right`.
//! - **Face-up is derived, never stored:** a card is face-up iff every
//!   card covering it has been removed — bases (3, 4, 5) cover nothing and
//!   start face-up; mid-left (1) is covered by (3, 4), mid-right (2) by
//!   (4, 5), and the top (0) by (1, 2). A removed card is not face-up.
//!   See [`covers`] and [`TriPeaks::is_face_up`].
//! - A face-up tableau card may be played onto the waste when its rank is
//!   exactly one above or below the waste top rank, **wrap allowed**
//!   (King ↔ Ace). Played cards go on the waste.
//! - **Draw-1, no recycle:** drawing pops the stock top onto the waste.
//!   Losing is possible here — the stock runs out for good.
//! - Scoring: removal +10, +5 per card newly uncovered by that removal,
//!   +50 for removing a pyramid top (offset 0).
//! - Win (`Outcome::Won(0)`) exactly when all 18 tableau cards are
//!   removed; `Outcome::Lost(0)` when the stock is empty and no position
//!   is playable. Never `Draw`.
//!
//! # Cards and the deal
//! A card is one byte: `rank * 4 + suit`, rank 1–13 (1 = ace, 11 = jack,
//! 12 = queen, 13 = king) and suit 0–3 (0 = spades, 1 = hearts, 2 =
//! diamonds, 3 = clubs), via
//! `crate::games::blackjack::{encode_card, card_rank}`. The deck is
//! shuffled once at construction by Fisher–Yates over a `u64` SplitMix64
//! state carried in the game state (the same stepping as Pig /
//! Blackjack / Klondike); the post-shuffle state is stored so a position
//! plus its move log rebuilds byte-for-byte. Tableau = `shoe[0..18]` by
//! position, the waste starts with `shoe[18]` (the initial flip), and
//! the stock is `shoe[19..]` reversed so `pop()` draws in shoe order
//! (Klondike pattern). Play consumes no randomness — the deal is the
//! whole game. `fresh_state` deals a new shoe from a derived seed
//! (Blackjack-style), so restarts never replay the same deal.
//!
//! # Move codes
//! [`TriPeaksMove`] encodes as a `u32` code via `encode_move` /
//! `decode_move`:
//!
//! | Code | Move |
//! |------|------|
//! | `0` | `Draw` |
//! | `1 + pos` (1–18) | `Play(pos)`, pos 0–17 |
//!
//! `decode_move` rejects every other code (never clamps). A structurally
//! decodable move that does not fit the current piles is simply not
//! legal (and applying it is a no-op).
//!
//! # FFI board shape
//! The board view flattens this state as: `tableau` (18 card bytes by
//! position), `removed` (18 bools), `face_up` (18 derived bools —
//! face-down cards are in the view, Klondike precedent, and the UI
//! renders them as backs), `waste` bottom → top (top = last), and
//! `stock_count` (the stock's order is never exposed — hidden
//! information, §C8), plus `score` and `removed_count`.

use crate::games::blackjack::{card_rank, encode_card};
use crate::rng::derive_seed;
use crate::rules::{Outcome, Rules, Seat};

/// Fixed seed for `Default`: games constructed without an explicit seed
/// (tests, defaults) still get a deterministic, non-degenerate shuffle.
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

/// Cards in the single-deck shoe.
pub const SHOE_SIZE: usize = 52;
/// Number of pyramids in the tableau.
pub const PEAK_COUNT: usize = 3;
/// Cards per pyramid (top, two mids, three bases).
pub const CARDS_PER_PEAK: usize = 6;
/// Total tableau cards: 3 peaks × 6.
pub const TABLEAU_COUNT: usize = PEAK_COUNT * CARDS_PER_PEAK;
/// Points for removing one tableau card.
pub const SCORE_PLAY: u16 = 10;
/// Points per card newly uncovered by a removal.
pub const SCORE_UNCOVER: u16 = 5;
/// Bonus points for removing a pyramid top (offset 0).
pub const SCORE_TOP_BONUS: u16 = 50;

/// Move code: draw one card stock → waste.
pub const MOVE_DRAW: u32 = 0;
/// Base code for `Play(pos)`: `1 + pos`.
pub const CODE_PLAY_BASE: u32 = 1;

/// Cards covering a top (offset 0), per peak: mid-left + mid-right.
const COVERS_TOP: [[u8; 2]; PEAK_COUNT] = [[1, 2], [7, 8], [13, 14]];
/// Cards covering a mid-left (offset 1), per peak: base-left + base-middle.
const COVERS_MID_LEFT: [[u8; 2]; PEAK_COUNT] = [[3, 4], [9, 10], [15, 16]];
/// Cards covering a mid-right (offset 2), per peak: base-middle + base-right.
const COVERS_MID_RIGHT: [[u8; 2]; PEAK_COUNT] = [[4, 5], [10, 11], [16, 17]];

/// Cards covering position `pos` (0–17): every listed card must be
/// removed before `pos` is face-up. Bases cover nothing, so their cover
/// list is empty; an out-of-range position also yields an empty list.
///
/// `pos = peak * 6 + offset` with offset 0 = top, 1 = mid-left,
/// 2 = mid-right, 3 = base-left, 4 = base-middle, 5 = base-right.
pub fn covers(pos: u8) -> &'static [u8] {
    if pos as usize >= TABLEAU_COUNT {
        return &[];
    }
    let peak = (pos as usize) / CARDS_PER_PEAK;
    match (pos as usize) % CARDS_PER_PEAK {
        0 => &COVERS_TOP[peak],
        1 => &COVERS_MID_LEFT[peak],
        2 => &COVERS_MID_RIGHT[peak],
        _ => &[],
    }
}

/// Whether ranks `a` and `b` (1–13) are exactly one step apart,
/// wrap allowed: `(a − b) mod 13 ∈ {1, 12}` (so King ↔ Ace counts).
/// Out-of-range ranks are never adjacent.
pub fn rank_adjacent(a: u8, b: u8) -> bool {
    if !(1..=13).contains(&a) || !(1..=13).contains(&b) {
        return false;
    }
    let diff = (i32::from(a) - i32::from(b)).rem_euclid(13);
    diff == 1 || diff == 12
}

/// One TriPeaks move. Encoded codes are documented at the module top.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub enum TriPeaksMove {
    /// Draw the stock top onto the waste (no recycle: the stock never
    /// comes back).
    Draw,
    /// Play tableau position `pos` (0–17) onto the waste.
    Play(u8),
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

/// A game of TriPeaks Solitaire (18-card tableau, draw-1, no recycle).
///
/// Face-up state is derived from `removed` via [`covers`] on every read,
/// so it can never drift out of sync with the removals.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct TriPeaks {
    /// Tableau card bytes by position 0–17 (removed cards keep their
    /// byte; `removed` says whether they are gone).
    tableau: [u8; TABLEAU_COUNT],
    /// Whether each tableau position has been played onto the waste.
    removed: [bool; TABLEAU_COUNT],
    /// Remaining stock cards, bottom → top (top card is last). Its order
    /// is the draw order read backwards: `pop` draws the next card.
    stock: Vec<u8>,
    /// Waste cards, bottom → top (top card is last, the one tableau
    /// cards must step against).
    waste: Vec<u8>,
    /// Points scored: plays + uncovers + top bonuses.
    score: u16,
    /// Tableau cards removed so far (0–18).
    removed_count: u8,
    /// SplitMix64 state after the initial shuffle; carried so the
    /// position (seed + move log) rebuilds byte-for-byte, mirroring
    /// Pig/Blackjack/Klondike. Play consumes none of it.
    rng_state: u64,
}

impl Default for TriPeaks {
    fn default() -> Self {
        Self::new(DEFAULT_SEED)
    }
}

impl TriPeaks {
    /// New game from `seed`: shuffle a fresh deck, deal the 18 tableau
    /// cards by position, flip `shoe[18]` onto the waste, and leave the
    /// remaining 33 as the stock.
    pub fn new(seed: u64) -> Self {
        let mut rng_state = seed;
        let shoe = shuffled_shoe(&mut rng_state);
        let mut tableau = [0u8; TABLEAU_COUNT];
        tableau.copy_from_slice(&shoe[0..TABLEAU_COUNT]);
        // Remaining shoe cards become the stock, next-to-draw on top
        // (last), so drawing pops them in shoe order.
        let stock: Vec<u8> = shoe[TABLEAU_COUNT + 1..].iter().rev().copied().collect();
        Self {
            tableau,
            removed: [false; TABLEAU_COUNT],
            stock,
            waste: vec![shoe[TABLEAU_COUNT]],
            score: 0,
            removed_count: 0,
            rng_state,
        }
    }

    /// Tableau card bytes by position 0–17.
    pub fn tableau(&self) -> &[u8; TABLEAU_COUNT] {
        &self.tableau
    }

    /// Whether tableau position `pos` (0–17) has been removed. False for
    /// an out-of-range position.
    pub fn removed(&self, pos: u8) -> bool {
        self.removed.get(pos as usize).copied().unwrap_or(false)
    }

    /// Whether tableau position `pos` (0–17) is face-up: not removed,
    /// and every card covering it (see [`covers`]) removed. Bases start
    /// face-up; a removed card is never face-up. False out of range.
    pub fn is_face_up(&self, pos: u8) -> bool {
        match self.removed.get(pos as usize) {
            Some(&gone) if !gone => covers(pos).iter().all(|&c| self.removed[c as usize]),
            _ => false,
        }
    }

    /// Waste cards, bottom → top (the last card is the playable top).
    pub fn waste(&self) -> &[u8] {
        &self.waste
    }

    /// The waste's top card, if the waste is non-empty (it always is
    /// in a dealt game: the initial flip).
    pub fn waste_top(&self) -> Option<u8> {
        self.waste.last().copied()
    }

    /// Cards still in the stock.
    pub fn stock_count(&self) -> u8 {
        self.stock.len().min(u8::MAX as usize) as u8
    }

    /// Points scored so far.
    pub fn score(&self) -> u16 {
        self.score
    }

    /// Tableau cards removed so far (0–18).
    pub fn removed_count(&self) -> u8 {
        self.removed_count
    }

    /// Whether tableau position `pos` can be played now: not removed,
    /// face-up, and its rank exactly one step (wrap allowed) from the
    /// waste top rank. False out of range or with an empty waste.
    pub fn is_playable(&self, pos: u8) -> bool {
        if !self.is_face_up(pos) {
            return false;
        }
        match self.waste_top() {
            Some(top) => rank_adjacent(card_rank(self.tableau[pos as usize]), card_rank(top)),
            None => false,
        }
    }

    /// SplitMix64 state left behind by the initial shuffle.
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }

    /// True once all 18 tableau cards have been removed.
    pub fn is_won(&self) -> bool {
        self.removed_count as usize >= TABLEAU_COUNT
    }

    /// Every legal move in this position (shared by `legal_moves`):
    /// `Draw` whenever the stock has cards (always offered, even when
    /// plays exist — the player chooses), plus `Play(pos)` per playable
    /// position.
    fn all_moves(&self) -> Vec<TriPeaksMove> {
        if self.outcome().is_over() {
            return Vec::new();
        }
        let mut moves = Vec::new();
        if !self.stock.is_empty() {
            moves.push(TriPeaksMove::Draw);
        }
        for pos in 0..TABLEAU_COUNT {
            if self.is_playable(pos as u8) {
                moves.push(TriPeaksMove::Play(pos as u8));
            }
        }
        moves
    }
}

impl Rules for TriPeaks {
    /// See [`TriPeaksMove`] and the module's move-code table.
    type Move = TriPeaksMove;

    fn seats(&self) -> u8 {
        1
    }

    fn to_move(&self) -> Seat {
        0
    }

    fn legal_moves(&self, out: &mut Vec<TriPeaksMove>) {
        out.extend(self.all_moves());
    }

    fn apply(&mut self, mv: TriPeaksMove) {
        if self.outcome().is_over() || !self.is_legal(mv) {
            return;
        }
        debug_assert!(self.is_legal(mv), "illegal tripeaks move {mv:?} in {self:?}");
        match mv {
            TriPeaksMove::Draw => {
                if let Some(card) = self.stock.pop() {
                    self.waste.push(card);
                }
            }
            TriPeaksMove::Play(pos) => {
                let pos = pos as usize;
                // Face-up set before the removal, so the score can pay
                // for exactly the cards this removal uncovers.
                let before: [bool; TABLEAU_COUNT] =
                    core::array::from_fn(|i| self.is_face_up(i as u8));
                let card = self.tableau[pos];
                self.removed[pos] = true;
                self.removed_count = self.removed_count.saturating_add(1);
                self.waste.push(card);
                let newly_uncovered = (0..TABLEAU_COUNT)
                    .filter(|&i| !before[i] && self.is_face_up(i as u8))
                    .count() as u16;
                let mut gain = SCORE_PLAY + SCORE_UNCOVER * newly_uncovered;
                if pos % CARDS_PER_PEAK == 0 {
                    gain += SCORE_TOP_BONUS;
                }
                self.score = self.score.saturating_add(gain);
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
            if candidate.tableau != self.tableau || candidate.waste_top() != self.waste_top() {
                return candidate;
            }
        }
        Self::new(derive_seed(seed, games_started))
    }

    fn outcome(&self) -> Outcome {
        // Derived, never stored: won exactly when all 18 are removed;
        // lost when the stock is exhausted (no recycle in this variant)
        // and no face-up card steps against the waste top. The waste is
        // necessarily non-empty here by construction.
        if self.is_won() {
            Outcome::Won(0)
        } else if self.stock.is_empty()
            && !(0..TABLEAU_COUNT).any(|pos| self.is_playable(pos as u8))
        {
            Outcome::Lost(0)
        } else {
            Outcome::Ongoing
        }
    }

    fn is_legal(&self, mv: TriPeaksMove) -> bool {
        if self.outcome().is_over() {
            return false;
        }
        match mv {
            TriPeaksMove::Draw => !self.stock.is_empty(),
            TriPeaksMove::Play(pos) => self.is_playable(pos),
        }
    }

    fn encode_move(&self, mv: TriPeaksMove) -> u32 {
        match mv {
            TriPeaksMove::Draw => MOVE_DRAW,
            TriPeaksMove::Play(pos) => CODE_PLAY_BASE + u32::from(pos),
        }
    }

    fn decode_move(&self, code: u32) -> Option<TriPeaksMove> {
        match code {
            0 => Some(TriPeaksMove::Draw),
            1..=18 => Some(TriPeaksMove::Play((code - 1) as u8)),
            _ => None,
        }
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

    /// A game with the deal emptied, ready to stage a position card by
    /// card (same approach as Klondike's/Blackjack's staged helpers).
    /// `tableau` bytes start at 0; tests place the cards they assert on.
    fn cleared() -> TriPeaks {
        let mut g = TriPeaks::new(7);
        g.tableau = [0; TABLEAU_COUNT];
        g.removed = [false; TABLEAU_COUNT];
        g.stock.clear();
        g.waste.clear();
        g.score = 0;
        g.removed_count = 0;
        g
    }

    /// Places `card(rank, suit)` at tableau position `pos`.
    fn place(g: &mut TriPeaks, pos: u8, rank: u8, suit: u8) {
        g.tableau[pos as usize] = card(rank, suit);
    }

    /// Marks `pos` removed (and keeps `removed_count` honest).
    fn remove(g: &mut TriPeaks, pos: u8) {
        if !g.removed[pos as usize] {
            g.removed[pos as usize] = true;
            g.removed_count += 1;
        }
    }

    #[test]
    fn deal_18_tableau_33_stock_1_waste_all_52_once() {
        let g = TriPeaks::new(42);
        assert_eq!(g.seats(), 1);
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert_eq!(g.tableau().len(), 18);
        assert_eq!(g.stock_count(), 33);
        assert_eq!(g.waste().len(), 1);
        assert_eq!(g.score(), 0);
        assert_eq!(g.removed_count(), 0);
        assert!((0..18u8).all(|pos| !g.removed(pos)));

        // Every card appears exactly once across tableau, waste, stock.
        let mut all: Vec<u8> = Vec::new();
        all.extend_from_slice(g.tableau());
        all.extend_from_slice(g.waste());
        all.extend_from_slice(&g.stock);
        all.sort_unstable();
        let mut deck: Vec<u8> =
            (1..=13u8).flat_map(|r| (0..4u8).map(move |s| encode_card(r, s))).collect();
        deck.sort_unstable();
        assert_eq!(all, deck);

        // Deterministic per seed; a different seed deals differently.
        assert_eq!(g, TriPeaks::new(42));
        assert_ne!(TriPeaks::new(43).tableau(), g.tableau());
    }

    #[test]
    fn face_up_initially_bases_only() {
        // Cover table, per peak: top needs both mids, mid-left needs
        // base-left+base-middle, mid-right needs base-middle+base-right.
        assert_eq!(covers(0), &[1, 2]);
        assert_eq!(covers(1), &[3, 4]);
        assert_eq!(covers(2), &[4, 5]);
        assert!(covers(3).is_empty());
        assert!(covers(4).is_empty());
        assert!(covers(5).is_empty());
        assert_eq!(covers(6), &[7, 8]);
        assert_eq!(covers(17), &[] as &[u8]);
        assert!(covers(18).is_empty(), "out of range has no covers");

        let mut g = TriPeaks::new(42);
        // 6 face-up at the deal: the three bases of each peak.
        let up: Vec<u8> = (0..18u8).filter(|&pos| g.is_face_up(pos)).collect();
        assert_eq!(up, vec![3, 4, 5, 9, 10, 11, 15, 16, 17]);

        // Removing base-left alone leaves mid-left face down…
        remove(&mut g, 3);
        assert!(!g.is_face_up(1), "mid-left still covered by base-middle");
        assert!(!g.is_face_up(3), "a removed card is not face-up");
        // …then base-middle flips mid-left up, mid-right still down.
        remove(&mut g, 4);
        assert!(g.is_face_up(1));
        assert!(!g.is_face_up(2), "mid-right still covered by base-right");
        assert!(!g.is_face_up(0), "top still covered by mid-right");
        remove(&mut g, 5);
        assert!(g.is_face_up(2));
        assert!(!g.is_face_up(0), "top needs both mids removed, not just face-up");
        // Both mids gone ⇒ the top flips up.
        remove(&mut g, 1);
        assert!(!g.is_face_up(0));
        remove(&mut g, 2);
        assert!(g.is_face_up(0));

        // Other peaks are untouched by peak 0's removals.
        assert!(g.is_face_up(9));
        assert!(!g.is_face_up(7));
        assert!(!g.is_face_up(6));
    }

    #[test]
    fn playable_requires_face_up_and_rank_step_with_wrap() {
        // rank_adjacent: ±1 and the King↔Ace wrap, nothing else.
        assert!(rank_adjacent(13, 1), "K on A wraps");
        assert!(rank_adjacent(1, 13), "A on K wraps");
        assert!(rank_adjacent(5, 6));
        assert!(rank_adjacent(6, 5));
        assert!(!rank_adjacent(5, 5), "same rank");
        assert!(!rank_adjacent(5, 7), "two steps");
        assert!(!rank_adjacent(12, 1), "Q is two below the wrap");
        assert!(!rank_adjacent(0, 1), "rank 0 is not a rank");
        assert!(!rank_adjacent(14, 1), "rank 14 is not a rank");

        // Waste top Ace: a King base is playable (wrap), a Queen is not.
        let mut g = cleared();
        g.waste = vec![card(1, SP)];
        place(&mut g, 3, 13, HE); // base-left, K
        place(&mut g, 4, 12, DI); // base-middle, Q
        place(&mut g, 5, 1, CL); // base-right, A (same rank)
        place(&mut g, 1, 13, CL); // mid-left K — right rank, face down
        assert!(g.is_playable(3), "K on A wraps");
        assert!(!g.is_playable(4), "Q on A is two steps");
        assert!(!g.is_playable(5), "A on A is the same rank");
        assert!(!g.is_playable(1), "face-down cards never play");
        assert!(!g.is_legal(TriPeaksMove::Play(1)));
        assert!(!g.is_playable(18), "out of range");

        // Waste top King: the Ace wraps onto it, the Queen steps down.
        let mut g = cleared();
        g.waste = vec![card(13, SP)];
        place(&mut g, 3, 1, HE);
        place(&mut g, 4, 12, DI);
        place(&mut g, 5, 11, CL); // J: two below K
        assert!(g.is_playable(3), "A on K wraps");
        assert!(g.is_playable(4), "Q on K steps down");
        assert!(!g.is_playable(5), "J on K is two steps");

        // A removed card never plays, even at a stepping rank.
        let mut g = cleared();
        g.waste = vec![card(5, SP)];
        place(&mut g, 3, 6, HE);
        remove(&mut g, 3);
        assert!(!g.is_playable(3));
        assert!(!g.is_legal(TriPeaksMove::Play(3)));

        // No waste top (staged only): nothing is playable.
        let mut g = cleared();
        place(&mut g, 3, 6, HE);
        assert!(!g.is_playable(3));
    }

    #[test]
    fn play_pushes_waste_scores_and_uncovers() {
        // One peak played in bottom-up order, each card stepping the
        // waste top by exactly one: 5 → 6 → 7 → 8 → 9 → 10 → J.
        let mut g = cleared();
        g.waste = vec![card(5, SP)];
        place(&mut g, 3, 6, HE); // base-left
        place(&mut g, 4, 7, DI); // base-middle
        place(&mut g, 5, 8, CL); // base-right
        place(&mut g, 1, 9, HE); // mid-left
        place(&mut g, 2, 10, DI); // mid-right
        place(&mut g, 0, 11, CL); // top

        // Base-left: +10, uncovers nothing (mid-left needs base-middle too).
        assert!(g.is_legal(TriPeaksMove::Play(3)));
        g.apply(TriPeaksMove::Play(3));
        assert!(g.removed(3));
        assert_eq!(g.waste_top(), Some(card(6, HE)), "played card lands on the waste");
        assert_eq!(g.score(), 10);
        assert_eq!(g.removed_count(), 1);
        assert!(!g.is_face_up(1));

        // Base-middle: +10 and +5 for uncovering mid-left only.
        g.apply(TriPeaksMove::Play(4));
        assert_eq!(g.waste_top(), Some(card(7, DI)));
        assert_eq!(g.score(), 10 + 15);
        assert!(g.is_face_up(1), "mid-left uncovered");
        assert!(!g.is_face_up(2), "mid-right still covered by base-right");

        // Base-right: +10 and +5 for uncovering mid-right.
        g.apply(TriPeaksMove::Play(5));
        assert_eq!(g.score(), 25 + 15);
        assert!(g.is_face_up(2));
        assert!(!g.is_face_up(0), "top still covered by both mids");

        // Mid-left: +10, uncovers nothing (top needs mid-right too).
        g.apply(TriPeaksMove::Play(1));
        assert_eq!(g.score(), 40 + 10);
        assert!(!g.is_face_up(0));

        // Mid-right: +10 and +5 for uncovering the top.
        g.apply(TriPeaksMove::Play(2));
        assert_eq!(g.score(), 50 + 15);
        assert!(g.is_face_up(0), "top uncovered");

        // Top: +10 and the +50 peak bonus, nothing left to uncover.
        g.apply(TriPeaksMove::Play(0));
        assert_eq!(g.waste_top(), Some(card(11, CL)));
        assert_eq!(g.score(), 65 + 60);
        assert_eq!(g.removed_count(), 6);
        assert_eq!(g.waste().len(), 1 + 6, "initial flip + six played cards");
    }

    #[test]
    fn draw_moves_stock_top_to_waste() {
        // Stock bottom → top is [2♠, 3♥, 4♦], so draws come off as
        // 4♦, 3♥, 2♠ (the dealt-game order: shoe order, reversed storage).
        let mut g = cleared();
        g.stock = vec![card(2, SP), card(3, HE), card(4, DI)];
        g.waste = vec![card(9, CL)];
        assert!(g.is_legal(TriPeaksMove::Draw));

        g.apply(TriPeaksMove::Draw);
        assert_eq!(g.waste_top(), Some(card(4, DI)));
        assert_eq!(g.stock_count(), 2);
        g.apply(TriPeaksMove::Draw);
        assert_eq!(g.waste_top(), Some(card(3, HE)));
        g.apply(TriPeaksMove::Draw);
        assert_eq!(g.waste(), &[card(9, CL), card(4, DI), card(3, HE), card(2, SP)]);
        assert_eq!(g.stock_count(), 0);

        // Draw-1 only, no recycle: with the stock empty, Draw is illegal
        // (here the game is also lost — no base steps against the 2 —
        // and the tableau bytes are 0, which never steps).
        assert!(!g.is_legal(TriPeaksMove::Draw));

        // On a real deal: 33 draws drain the stock in order, no recycle.
        let mut real = TriPeaks::new(99);
        let first_drawn = real.stock.last().copied().expect("stock was non-empty");
        for _ in 0..33 {
            assert!(real.is_legal(TriPeaksMove::Draw));
            real.apply(TriPeaksMove::Draw);
        }
        assert_eq!(real.stock_count(), 0);
        assert_eq!(real.waste().len(), 1 + 33);
        assert_eq!(real.waste()[1], first_drawn);
        assert!(!real.is_legal(TriPeaksMove::Draw), "stock never recycles");
    }

    #[test]
    fn win_at_18_removed_and_no_moves_after() {
        let mut g = cleared();
        // All but peak 2's base-right removed; the stock still has cards,
        // so the win (not exhaustion) is what ends the game.
        for pos in 0..17u8 {
            remove(&mut g, pos);
        }
        place(&mut g, 17, 6, HE);
        g.waste = vec![card(5, SP)];
        g.stock = vec![card(9, CL)];
        assert_eq!(g.removed_count(), 17);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert!(g.is_legal(TriPeaksMove::Play(17)));
        assert!(g.is_legal(TriPeaksMove::Draw), "draw is offered even when a play exists");

        g.apply(TriPeaksMove::Play(17));
        assert_eq!(g.removed_count(), 18);
        assert!(g.is_won());
        assert_eq!(g.outcome(), Outcome::Won(0));

        // A won game offers no moves and ignores further applies.
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.is_empty());
        assert!(!g.is_legal(TriPeaksMove::Draw));
        assert!(!g.is_legal(TriPeaksMove::Play(17)));
        let won = g.clone();
        g.apply(TriPeaksMove::Draw);
        g.apply(TriPeaksMove::Play(0));
        assert_eq!(g, won, "applying after the win is a no-op");
    }

    #[test]
    fn lost_when_stock_empty_and_nothing_playable() {
        // Stock empty, waste top 5, every face-up base ranks far away.
        let mut g = cleared();
        g.waste = vec![card(5, SP)];
        for pos in [3u8, 4, 5, 9, 10, 11, 15, 16, 17] {
            place(&mut g, pos, 9, HE);
        }
        assert_eq!(g.outcome(), Outcome::Lost(0));
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.is_empty());
        assert!(!g.is_legal(TriPeaksMove::Draw));

        // Same position with a stock card left: still ongoing (can draw).
        let mut g2 = g.clone();
        g2.stock = vec![card(2, CL)];
        assert_eq!(g2.outcome(), Outcome::Ongoing);
        assert!(g2.is_legal(TriPeaksMove::Draw));

        // Stock empty but a base steps against the waste: still ongoing.
        let mut g3 = g.clone();
        place(&mut g3, 3, 6, HE);
        assert_eq!(g3.outcome(), Outcome::Ongoing);
        assert!(g3.is_legal(TriPeaksMove::Play(3)));
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = TriPeaks::new(1);
        let cases: &[(TriPeaksMove, u32)] =
            &[(TriPeaksMove::Draw, 0), (TriPeaksMove::Play(0), 1), (TriPeaksMove::Play(17), 18)];
        for &(mv, code) in cases {
            assert_eq!(g.encode_move(mv), code, "{mv:?}");
            assert_eq!(g.decode_move(code), Some(mv), "{mv:?}");
        }
        for code in [19u32, 1_000, u32::MAX] {
            assert_eq!(g.decode_move(code), None, "code {code}");
        }
    }

    #[test]
    fn illegal_apply_is_a_noop() {
        let mut g = cleared();
        g.waste = vec![card(5, SP)];
        g.stock = vec![card(2, CL)];
        place(&mut g, 3, 9, HE); // two steps too high
        place(&mut g, 1, 6, HE); // stepping rank, but face down
        let before = g.clone();
        g.apply(TriPeaksMove::Play(3));
        assert_eq!(g, before, "non-stepping rank");
        g.apply(TriPeaksMove::Play(1));
        assert_eq!(g, before, "face-down card");
        g.apply(TriPeaksMove::Play(18));
        assert_eq!(g, before, "out of range");
        assert!(!g.is_legal(TriPeaksMove::Play(18)));
    }

    #[test]
    fn every_legal_move_is_listed_and_decodable() {
        let mut g = TriPeaks::new(42);
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.contains(&TriPeaksMove::Draw), "draw is always offered with stock left");
        for &mv in &moves {
            assert!(g.is_legal(mv), "{mv:?} listed but not legal");
            assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv), "{mv:?}");
        }
        // Each listed Play is a genuinely playable position.
        for &mv in &moves {
            if let TriPeaksMove::Play(pos) = mv {
                assert!(g.is_playable(pos), "{mv:?} listed but not playable");
            }
        }
    }

    #[test]
    fn replay_determinism_same_seed_same_moves() {
        // Greedy script: play the lowest playable position, else draw.
        // Each move either removes a card (≤18) or drains the stock
        // (≤33), so the game must settle within 51 moves.
        fn script(g: &TriPeaks) -> TriPeaksMove {
            let mut moves = Vec::new();
            g.legal_moves(&mut moves);
            moves
                .iter()
                .copied()
                .find(|mv| matches!(mv, TriPeaksMove::Play(_)))
                .unwrap_or(TriPeaksMove::Draw)
        }

        let mut first = TriPeaks::new(0xC0FFEE);
        let mut log = Vec::new();
        for _ in 0..100 {
            if first.outcome().is_over() {
                break;
            }
            let mv = script(&first);
            assert!(first.is_legal(mv), "scripted move {mv:?} must be legal");
            log.push(mv);
            first.apply(mv);
        }
        assert!(first.outcome().is_over(), "greedy script should settle the game");
        assert!(log.len() <= 51, "at most 18 plays + 33 draws, got {}", log.len());

        let mut replay = TriPeaks::new(0xC0FFEE);
        for &mv in &log {
            replay.apply(mv);
        }
        assert_eq!(first, replay, "seed + move log rebuilds the state");
        assert_eq!(replay.rng_state(), TriPeaks::new(0xC0FFEE).rng_state());
    }

    #[test]
    fn fresh_state_new_deal() {
        let g = TriPeaks::new(9);
        let fresh0 = g.fresh_state(42, 0);
        assert_eq!(fresh0, TriPeaks::new(42), "games_started 0 is a plain reseed");
        let fresh1 = g.fresh_state(42, 1);
        let fresh2 = g.fresh_state(42, 2);
        for fresh in [&fresh1, &fresh2] {
            assert_eq!(fresh.stock_count(), 33);
            assert_eq!(fresh.waste().len(), 1);
            assert!(
                fresh.tableau() != g.tableau() || fresh.waste_top() != g.waste_top(),
                "a restart never replays the same deal"
            );
        }
        assert_ne!(fresh1.tableau(), fresh2.tableau(), "each restart deals a new layout");
    }
}
