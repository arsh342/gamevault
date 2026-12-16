//! Match-3 Swap: swap adjacent gems to make lines of 3+, cascades refill.
//!
//! # Board
//! 8×8 cells, row-major in [`Match3Swap::gems`]. A cell holds a gem type
//! (`0..GEM_TYPES`, i.e. 0–4). Between moves the board is always full and
//! match-free: matches only exist transiently inside [`Rules::apply`].
//!
//! # Rules
//! - A move swaps two orthogonally adjacent gems. The swap must produce at
//!   least one run of 3+ equal gems horizontally or vertically; swaps that
//!   produce no match are illegal (and `apply` no-ops them).
//! - After a legal swap, every match clears, gems above fall down, and the
//!   emptied top cells refill with new random gems. If the refill creates
//!   new matches they clear too, and so on (cascades), all inside `apply`.
//! - Each cleared gem scores [`SCORE_PER_GEM`] × its cascade wave (the first
//!   clear is wave 1, the next cascade wave 2, and so on).
//! - Reaching [`Match3Swap::target`] score wins at once (latched, like
//!   Tile2048's 2048 tile). Running out of moves below target loses.
//! - If a board ever has no legal swap left (a "dead" board) it is
//!   reshuffled inside `apply` — dealing a fresh playable board — never as
//!   a player move and never costing a move.
//! - No special gems, boosters or timers in v1 (candidate scope cut).
//!
//! # Moves
//! `u16` swap codes: `a * 64 + b` for adjacent cells `a`, `b`
//! ([`encode_swap`]). `legal_moves` emits each swap once, canonically with
//! `a < b`; `is_legal`/`apply` also accept the reversed pair for robustness.
//! Encoding is the identity over `0..4096`, so codes cross the FFI/online
//! boundary unchanged.
//!
//! # Randomness and replay
//! Refills (and board generation, and reshuffles) draw from a SplitMix64
//! generator whose state is carried inside the game state — the same step
//! and finaliser as Pig's dice, Tile2048 and `crate::rng::derive_seed` — so
//! replaying the move log (undo, online checks) reproduces every refill
//! exactly. [`Match3Swap::new`] deals from its `seed`; [`Rules::fresh_state`]
//! reseeds from the session seed (game 0) or derives a fresh stream from
//! `seed`/`games_started` on later restarts, like Tile2048.
//!
//! # Board generation
//! Cells fill row-by-row avoiding any initial run of 3, and the result is
//! verified to have at least one legal swap before it is dealt (regenerated
//! with the advanced RNG state until playable). The reachable-board
//! invariant — full, match-free, at least one legal swap while the game is
//! ongoing — is what lets `outcome` stay a pure score/moves check.
//!
//! # Selection
//! Two-tap/swipe selection is a UI concern: the swap itself is a single
//! move, so no selection tap ever reaches the core. The state's `selected`
//! field echoes the first cell of the most recent swap (`-1` before the
//! first move) for parity with the candidate BoardView sketch.

use crate::rng::derive_seed;
use crate::rules::{Outcome, Rules, Seat};

/// Board width and height (8×8).
pub const SIZE: usize = 8;
/// Total cells on the board.
pub const CELLS: usize = 64;
/// Gem types in play; stored values run `0..GEM_TYPES`.
pub const GEM_TYPES: u8 = 5;
/// Score per cleared gem before the cascade-wave multiplier.
pub const SCORE_PER_GEM: u32 = 60;
/// Moves in a default game.
pub const DEFAULT_MOVE_LIMIT: u16 = 30;
/// Score that wins a default game.
pub const DEFAULT_TARGET: u32 = 3000;
/// Fixed seed [`Match3Swap::default`] deals from, so a default-constructed
/// game is still a playable, deterministic board.
pub const DEFAULT_SEED: u64 = 0x4D33_5357;

/// Safety bound on cascade waves inside one `apply`. Random refills make
/// long cascades vanishingly unlikely; the cap only guarantees termination.
const MAX_CASCADE_WAVES: u32 = 100;

/// The swap move code for cells `a` and `b` (`a < b` canonically), i.e.
/// `min(a, b) * 64 + max(a, b)`.
pub fn encode_swap(a: u8, b: u8) -> u16 {
    let (lo, hi) = if a <= b { (a, b) } else { (b, a) };
    u16::from(lo) * 64 + u16::from(hi)
}

/// Next SplitMix64 output, advancing `rng_state` (the same step and finaliser
/// as Pig's dice, Tile2048 and `crate::rng::derive_seed`).
fn next_u64(rng_state: &mut u64) -> u64 {
    *rng_state = rng_state.wrapping_add(0x9E37_79B9_7F4A_7C15);
    let mut z = *rng_state;
    z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    z ^ (z >> 31)
}

/// Whether cells `a` and `b` are orthogonally adjacent on the 8×8 board.
fn cells_adjacent(a: u8, b: u8) -> bool {
    if a as usize >= CELLS || b as usize >= CELLS {
        return false;
    }
    let (ar, ac) = (a as usize / SIZE, a as usize % SIZE);
    let (br, bc) = (b as usize / SIZE, b as usize % SIZE);
    (ar as i32 - br as i32).abs() + (ac as i32 - bc as i32).abs() == 1
}

/// Mask of cells that belong to a horizontal or vertical run of 3+ equal
/// gems. The board must be full (no empties) when this is called.
fn find_matches(gems: &[u8; CELLS]) -> [bool; CELLS] {
    let mut mask = [false; CELLS];
    // Horizontal runs.
    for r in 0..SIZE {
        let mut c = 0usize;
        while c < SIZE {
            let gem = gems[r * SIZE + c];
            let start = c;
            while c < SIZE && gems[r * SIZE + c] == gem {
                c += 1;
            }
            if c - start >= 3 {
                for cell in &mut mask[r * SIZE + start..r * SIZE + c] {
                    *cell = true;
                }
            }
        }
    }
    // Vertical runs.
    for c in 0..SIZE {
        let mut r = 0usize;
        while r < SIZE {
            let gem = gems[r * SIZE + c];
            let start = r;
            while r < SIZE && gems[r * SIZE + c] == gem {
                r += 1;
            }
            if r - start >= 3 {
                for row in start..r {
                    mask[row * SIZE + c] = true;
                }
            }
        }
    }
    mask
}

/// Whether swapping cells `a` and `b` (assumed in range) produces a match.
fn swap_produces_match(gems: &[u8; CELLS], a: u8, b: u8) -> bool {
    if gems[a as usize] == gems[b as usize] {
        return false; // swapping equal gems changes nothing
    }
    let mut next = *gems;
    next.swap(a as usize, b as usize);
    find_matches(&next).iter().any(|&hit| hit)
}

/// Whether the board has at least one legal (adjacent, match-making) swap.
fn has_legal_swap(gems: &[u8; CELLS]) -> bool {
    for pair in adjacent_pairs() {
        if swap_produces_match(gems, pair.0, pair.1) {
            return true;
        }
    }
    false
}

/// Every orthogonally adjacent pair `(a, b)` with `a < b`, in row-major
/// order (right neighbour, then down neighbour, per cell).
fn adjacent_pairs() -> Vec<(u8, u8)> {
    let mut pairs = Vec::with_capacity(112);
    for cell in 0..CELLS as u8 {
        let (r, c) = (cell as usize / SIZE, cell as usize % SIZE);
        if c + 1 < SIZE {
            pairs.push((cell, cell + 1));
        }
        if r + 1 < SIZE {
            pairs.push((cell, cell + SIZE as u8));
        }
    }
    pairs
}

/// Fills a board avoiding any initial run of 3. With 5 gem types at most
/// two types can be forbidden per cell, so a choice always exists.
fn generate_fill(rng_state: &mut u64) -> [u8; CELLS] {
    let mut gems = [0u8; CELLS];
    for idx in 0..CELLS {
        let (r, c) = (idx / SIZE, idx % SIZE);
        let mut forbidden = [false; GEM_TYPES as usize];
        if c >= 2 && gems[idx - 1] == gems[idx - 2] {
            forbidden[gems[idx - 1] as usize] = true;
        }
        if r >= 2 && gems[idx - SIZE] == gems[idx - 2 * SIZE] {
            forbidden[gems[idx - SIZE] as usize] = true;
        }
        let mut allowed = [0u8; GEM_TYPES as usize];
        let mut n = 0usize;
        for gem in 0..GEM_TYPES {
            if !forbidden[gem as usize] {
                allowed[n] = gem;
                n += 1;
            }
        }
        debug_assert!(n > 0, "5 gem types always leave a choice");
        let pick = (next_u64(rng_state) % n as u64) as usize;
        gems[idx] = allowed[pick];
    }
    gems
}

/// A match-free board with at least one legal swap, generated from (and
/// advancing) `rng_state`. Used for the opening deal and for dead-board
/// reshuffles; re-rolling only ever re-rolls the RNG stream, so the
/// result stays deterministic under move-log replay.
fn generate_playable(rng_state: &mut u64) -> [u8; CELLS] {
    // Keep filling from the continuing stream until a playable board is
    // dealt (the Tangram precedent) rather than ever returning a dead
    // board. Random 8×8 fills with 5 types have a legal swap with
    // overwhelming probability, so the first fill virtually always
    // returns; the stream advances on every fill regardless.
    loop {
        let gems = generate_fill(rng_state);
        if has_legal_swap(&gems) {
            return gems;
        }
    }
}

/// Drops each column's surviving gems to the bottom (order preserved) and
/// refills the emptied top cells with fresh random gems. Refill order is
/// columns left-to-right; within a column the top cells draw successive
/// SplitMix64 outputs. Deterministic under replay via `rng_state`.
fn collapse_and_refill(gems: &mut [u8; CELLS], cleared: &[bool; CELLS], rng_state: &mut u64) {
    for c in 0..SIZE {
        let mut survivors = [0u8; SIZE];
        let mut n = 0usize;
        for r in (0..SIZE).rev() {
            let i = r * SIZE + c;
            if !cleared[i] {
                survivors[n] = gems[i];
                n += 1;
            }
        }
        // survivors[0] is the bottom-most surviving gem; write bottom-up.
        let mut write_row = SIZE;
        for &gem in &survivors[..n] {
            write_row -= 1;
            gems[write_row * SIZE + c] = gem;
        }
        while write_row > 0 {
            write_row -= 1;
            gems[write_row * SIZE + c] = (next_u64(rng_state) % u64::from(GEM_TYPES)) as u8;
        }
    }
}

/// Match-3 position: board, score race, last-move diffs, and refill RNG.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Match3Swap {
    gems: [u8; CELLS],
    /// First cell of the most recent swap, or `-1` before the first move.
    /// Selection itself is UI-local (see the module docs).
    selected: i8,
    /// The two swapped cells of the most recent move (`[lo, hi]`), empty
    /// before the first move.
    last_swapped: Vec<u8>,
    /// Sorted, de-duplicated cells cleared by the most recent move's
    /// cascade (all waves). Empty before the first move.
    last_cleared: Vec<u8>,
    moves_left: u16,
    score: u32,
    target: u32,
    rng_state: u64,
}

impl Default for Match3Swap {
    fn default() -> Self {
        Self::new(DEFAULT_SEED)
    }
}

impl Match3Swap {
    /// New game with the default move limit and score target, dealt from
    /// `seed`. Use [`Rules::fresh_state`] for a seeded session restart;
    /// the session/FFI layer seeds the first game that way too.
    pub fn new(seed: u64) -> Self {
        Self::with_rng_state(seed)
    }

    /// Builds a position from explicit parts (saved games, tests, imported
    /// boards). The caller passes a full, match-free board; `target` is
    /// clamped to at least 1 so the win check stays meaningful.
    pub fn from_gems(
        gems: [u8; CELLS],
        score: u32,
        moves_left: u16,
        target: u32,
        rng_state: u64,
    ) -> Self {
        Self {
            gems,
            selected: -1,
            last_swapped: Vec::new(),
            last_cleared: Vec::new(),
            moves_left,
            score,
            target: target.max(1),
            rng_state,
        }
    }

    fn with_rng_state(rng_state: u64) -> Self {
        let mut rng_state = rng_state;
        let gems = generate_playable(&mut rng_state);
        Self {
            gems,
            selected: -1,
            last_swapped: Vec::new(),
            last_cleared: Vec::new(),
            moves_left: DEFAULT_MOVE_LIMIT,
            score: 0,
            target: DEFAULT_TARGET,
            rng_state,
        }
    }

    /// Gem types, row-major (`0..GEM_TYPES`).
    pub fn gems(&self) -> &[u8; CELLS] {
        &self.gems
    }

    pub fn score(&self) -> u32 {
        self.score
    }

    /// Score needed to win.
    pub fn target(&self) -> u32 {
        self.target
    }

    pub fn moves_left(&self) -> u16 {
        self.moves_left
    }

    /// First cell of the most recent swap, or `-1` before the first move.
    pub fn selected(&self) -> i8 {
        self.selected
    }

    /// The two swapped cells of the most recent move, empty before it.
    pub fn last_swapped(&self) -> &[u8] {
        &self.last_swapped
    }

    /// Cells cleared by the most recent move's cascade, sorted unique.
    pub fn last_cleared(&self) -> &[u8] {
        &self.last_cleared
    }

    /// Refill RNG state, exposed for deterministic-replay checks.
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }

    /// True once the game is won or lost.
    pub fn is_over(&self) -> bool {
        self.outcome().is_over()
    }

    /// Decodes a swap code into its unordered pair, if the code has the
    /// right shape (`< 4096`, both cells on the board, distinct cells).
    fn decode_pair(mv: u16) -> Option<(u8, u8)> {
        if mv >= 4096 {
            return None;
        }
        let (a, b) = ((mv / 64) as u8, (mv % 64) as u8);
        if a >= CELLS as u8 || b >= CELLS as u8 || a == b {
            return None;
        }
        Some((a, b))
    }
}

impl Rules for Match3Swap {
    type Move = u16;

    fn seats(&self) -> u8 {
        1
    }

    fn to_move(&self) -> Seat {
        0
    }

    fn legal_moves(&self, out: &mut Vec<u16>) {
        if self.outcome().is_over() {
            return;
        }
        for (a, b) in adjacent_pairs() {
            if swap_produces_match(&self.gems, a, b) {
                out.push(encode_swap(a, b));
            }
        }
    }

    fn apply(&mut self, mv: u16) {
        if self.outcome().is_over() {
            return;
        }
        let Some((a, b)) = Self::decode_pair(mv) else {
            return;
        };
        if !cells_adjacent(a, b) || !swap_produces_match(&self.gems, a, b) {
            return; // illegal swaps are no-ops (the caller checked legality)
        }
        debug_assert!(self.is_legal(mv));
        let (lo, hi) = if a <= b { (a, b) } else { (b, a) };
        self.gems.swap(a as usize, b as usize);
        self.last_swapped = vec![lo, hi];
        self.selected = lo as i8;
        self.moves_left = self.moves_left.saturating_sub(1);

        // Cascade: clear matches, collapse, refill, repeat. Each wave
        // scores SCORE_PER_GEM × wave per cleared gem.
        let mut cleared_all: Vec<u8> = Vec::new();
        let mut wave = 1u32;
        loop {
            let mask = find_matches(&self.gems);
            if !mask.iter().any(|&hit| hit) {
                break;
            }
            let cleared: Vec<u8> =
                mask.iter().enumerate().filter(|&(_, &hit)| hit).map(|(i, _)| i as u8).collect();
            let gained = cleared.len() as u32 * SCORE_PER_GEM * wave;
            self.score = self.score.saturating_add(gained);
            cleared_all.extend_from_slice(&cleared);
            collapse_and_refill(&mut self.gems, &mask, &mut self.rng_state);
            wave += 1;
            if wave > MAX_CASCADE_WAVES {
                break;
            }
        }
        cleared_all.sort_unstable();
        cleared_all.dedup();
        self.last_cleared = cleared_all;

        // Dead board: reshuffle inside apply (not a player move). Skipped
        // once the game is over — the final board stands for the result.
        if !self.outcome().is_over() && !has_legal_swap(&self.gems) {
            self.gems = generate_playable(&mut self.rng_state);
        }
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // Game 0 deals straight from the session seed; later restarts mix
        // in the game counter (as Tile2048 does) so restarting deals a new
        // board instead of replaying the opener.
        let rng_state = if games_started == 0 { seed } else { derive_seed(seed, games_started) };
        Self::with_rng_state(rng_state)
    }

    fn outcome(&self) -> Outcome {
        if self.score >= self.target {
            Outcome::Won(0)
        } else if self.moves_left == 0 {
            Outcome::Lost(0)
        } else {
            Outcome::Ongoing
        }
    }

    fn is_legal(&self, mv: u16) -> bool {
        if self.outcome().is_over() {
            return false;
        }
        match Self::decode_pair(mv) {
            Some((a, b)) => cells_adjacent(a, b) && swap_produces_match(&self.gems, a, b),
            None => false,
        }
    }

    fn encode_move(&self, mv: u16) -> u32 {
        u32::from(mv)
    }

    fn decode_move(&self, code: u32) -> Option<u16> {
        if code < 4096 { Some(code as u16) } else { None }
    }

    fn move_squares(&self, mv: u16) -> Vec<u8> {
        match Self::decode_pair(mv) {
            Some((a, b)) => {
                let (lo, hi) = if a <= b { (a, b) } else { (b, a) };
                vec![lo, hi]
            }
            None => Vec::new(),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::rules::{Outcome, Rules};

    fn legal(g: &Match3Swap) -> Vec<u16> {
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        moves
    }

    /// Match-free diagonal pattern (`(row + col) % 5`): every row and
    /// column steps by 1 each cell, so no run of 3 exists anywhere.
    fn diagonal_gems() -> [u8; CELLS] {
        let mut gems = [0u8; CELLS];
        for idx in 0..CELLS {
            gems[idx] = ((idx / SIZE + idx % SIZE) % GEM_TYPES as usize) as u8;
        }
        gems
    }

    /// Diagonal board with one deliberate legal swap: cells 0, 1 hold gem 0,
    /// cell 2 holds gem 1, and cell 10 (below cell 2) holds gem 0, so
    /// swapping 2 ↔ 10 completes `0, 0, 0` across the top row without
    /// creating any other match.
    fn crafted_with_swap(rng_state: u64) -> Match3Swap {
        let mut gems = diagonal_gems();
        gems[0] = 0;
        gems[1] = 0;
        gems[2] = 1;
        gems[10] = 0;
        Match3Swap::from_gems(gems, 0, DEFAULT_MOVE_LIMIT, DEFAULT_TARGET, rng_state)
    }

    #[test]
    fn generation_avoids_matches_and_has_a_legal_swap() {
        for seed in 0..50u64 {
            let g = Match3Swap::new(seed);
            assert!(g.gems().iter().all(|&v| v < GEM_TYPES), "seed {seed}");
            assert!(
                !find_matches(g.gems()).iter().any(|&hit| hit),
                "seed {seed} must deal match-free"
            );
            assert!(!legal(&g).is_empty(), "seed {seed} must deal a playable board");
            assert_eq!(g.score(), 0);
            assert_eq!(g.moves_left(), DEFAULT_MOVE_LIMIT);
            assert_eq!(g.target(), DEFAULT_TARGET);
            assert_eq!(g.selected(), -1);
            assert!(g.last_swapped().is_empty());
            assert!(g.last_cleared().is_empty());
            assert_eq!(g.outcome(), Outcome::Ongoing);
        }
        assert_eq!(Match3Swap::default().outcome(), Outcome::Ongoing);
        assert!(!legal(&Match3Swap::default()).is_empty());
    }

    #[test]
    fn generation_is_deterministic_per_seed() {
        assert_eq!(Match3Swap::new(42), Match3Swap::new(42));
        let boards: Vec<[u8; CELLS]> = (0..8u64).map(|s| *Match3Swap::new(s).gems()).collect();
        let mut distinct = boards.clone();
        distinct.sort();
        distinct.dedup();
        assert!(distinct.len() > 1, "different seeds should deal different boards");
    }

    #[test]
    fn fresh_state_reseeds_instead_of_replaying_the_opener() {
        let g = Match3Swap::new(11);
        let first = g.fresh_state(5, 0);
        assert_eq!(first, Match3Swap::new(5), "game 0 deals from the session seed");
        assert_eq!(first.outcome(), Outcome::Ongoing);
        assert!(!legal(&first).is_empty());
        let restarted = g.fresh_state(5, 1);
        assert_ne!(restarted.rng_state(), first.rng_state(), "later restarts derive a new stream");
        assert_eq!(restarted.outcome(), Outcome::Ongoing);
        assert!(!find_matches(restarted.gems()).iter().any(|&hit| hit));
    }

    #[test]
    fn swap_codes_round_trip_and_validate() {
        let g = Match3Swap::new(1);
        for code in 0..4096u32 {
            assert_eq!(g.decode_move(code), Some(code as u16), "code {code}");
            assert_eq!(g.encode_move(code as u16), code, "code {code}");
        }
        assert_eq!(g.decode_move(4096), None);
        assert_eq!(g.decode_move(u32::MAX), None);
        // Canonical pairs and their reversals are both legal shapes.
        assert_eq!(encode_swap(2, 10), 2 * 64 + 10);
        assert_eq!(encode_swap(10, 2), 2 * 64 + 10);
        assert_eq!(g.move_squares(encode_swap(10, 2)), vec![2, 10]);
        assert!(g.move_squares(4095).is_empty(), "same-cell code has no squares");
    }

    #[test]
    fn only_adjacent_match_making_swaps_are_legal() {
        let mut g = crafted_with_swap(7);
        let code = encode_swap(2, 10);
        assert!(g.is_legal(code));
        assert!(g.is_legal(encode_swap(10, 2)), "reversed pair is the same swap");
        assert!(legal(&g).contains(&code));
        assert!(
            legal(&g).iter().all(|&m| m == encode_swap(10, 2) || {
                let (a, b) = (m / 64, m % 64);
                a < b
            }),
            "legal_moves emits canonical a < b codes only"
        );
        // Non-adjacent, same-cell, and diagonal pairs are never legal.
        assert!(!g.is_legal(encode_swap(2, 18)), "two rows apart");
        assert!(!g.is_legal(encode_swap(2, 9)), "diagonal");
        assert!(!g.is_legal(2 * 64 + 2), "same cell");
        assert!(!g.is_legal(encode_swap(0, 1)), "equal gems swap to the same board");
        // A legal-looking code that makes no match is a no-op in apply.
        let before = g.clone();
        g.apply(encode_swap(0, 8)); // vertical neighbours, no match
        assert_eq!(g, before, "non-matching swap changes nothing");
        g.apply(code);
        assert!(g.moves_left() < before.moves_left(), "legal swap consumes a move");
    }

    #[test]
    fn legal_swap_scores_clears_and_leaves_a_playable_board() {
        let mut g = crafted_with_swap(12345);
        let moves_before = g.moves_left();
        g.apply(encode_swap(2, 10));
        assert_eq!(g.moves_left(), moves_before - 1);
        assert_eq!(g.last_swapped(), &[2, 10]);
        assert_eq!(g.selected(), 2, "selected echoes the swap origin");
        assert!(
            g.score() >= 3 * SCORE_PER_GEM,
            "the top-row match clears at least 3 gems, scored {}",
            g.score()
        );
        assert!(
            g.last_cleared().contains(&0)
                && g.last_cleared().contains(&1)
                && g.last_cleared().contains(&2),
            "top-row cells are reported cleared: {:?}",
            g.last_cleared()
        );
        let mut sorted = g.last_cleared().to_vec();
        sorted.sort_unstable();
        sorted.dedup();
        assert_eq!(sorted, g.last_cleared().to_vec(), "last_cleared is sorted unique");
        assert!(g.gems().iter().all(|&v| v < GEM_TYPES));
        assert!(
            !find_matches(g.gems()).iter().any(|&hit| hit),
            "cascades resolve fully inside apply"
        );
        if !g.is_over() {
            assert!(!legal(&g).is_empty(), "ongoing boards always have a legal swap");
        }
    }

    #[test]
    fn identical_seed_and_moves_replay_exactly() {
        let mut a = Match3Swap::new(99);
        let mut b = Match3Swap::new(99);
        for _ in 0..200 {
            if a.is_over() {
                break;
            }
            let moves = legal(&a);
            assert!(!moves.is_empty(), "ongoing game always has a legal move");
            a.apply(moves[0]);
            b.apply(moves[0]);
            assert_eq!(a, b, "identical seed + moves, identical state (refills included)");
        }
    }

    #[test]
    fn full_game_invariants_hold() {
        for seed in [1u64, 7, 42, 2024] {
            let mut g = Match3Swap::new(seed);
            let mut prev_score = 0u32;
            for _ in 0..400 {
                if g.is_over() {
                    break;
                }
                assert!(
                    !find_matches(g.gems()).iter().any(|&hit| hit),
                    "seed {seed}: board match-free between moves"
                );
                let moves = legal(&g);
                assert!(!moves.is_empty(), "seed {seed}: ongoing board playable (reshuffle works)");
                let moves_before = g.moves_left();
                g.apply(moves[0]);
                assert_eq!(g.moves_left(), moves_before - 1, "seed {seed}");
                assert!(g.score() >= prev_score, "seed {seed}: score never decreases");
                prev_score = g.score();
                assert!(g.gems().iter().all(|&v| v < GEM_TYPES), "seed {seed}");
                assert!(!find_matches(g.gems()).iter().any(|&hit| hit), "seed {seed}");
            }
            assert!(g.is_over(), "seed {seed}: game ends within the move limit");
        }
    }

    #[test]
    fn reaching_target_wins_and_latches() {
        let mut gems = diagonal_gems();
        gems[0] = 0;
        gems[1] = 0;
        gems[2] = 1;
        gems[10] = 0;
        // One small clear away from the target, with moves to spare.
        let mut g = Match3Swap::from_gems(gems, DEFAULT_TARGET - 1, 5, DEFAULT_TARGET, 3);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        g.apply(encode_swap(2, 10));
        assert!(g.score() >= g.target());
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert!(legal(&g).is_empty(), "no moves after a win");
        let settled = g.clone();
        g.apply(encode_swap(2, 10));
        assert_eq!(g, settled, "post-win applies are no-ops");
    }

    #[test]
    fn running_out_of_moves_below_target_loses() {
        let mut gems = diagonal_gems();
        gems[0] = 0;
        gems[1] = 0;
        gems[2] = 1;
        gems[10] = 0;
        // Last move, unreachable target: any single swap still loses.
        let mut g = Match3Swap::from_gems(gems, 0, 1, 1_000_000, 5);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        g.apply(encode_swap(2, 10));
        assert_eq!(g.moves_left(), 0);
        assert!(g.score() < g.target());
        assert_eq!(g.outcome(), Outcome::Lost(0));
        assert!(legal(&g).is_empty(), "no moves after a loss");
    }

    #[test]
    fn reshuffle_deals_a_playable_board() {
        // The diagonal `(row + col) % 5` pattern: match-free, and every row
        // and column cycles through all-distinct neighbours, so no single
        // adjacent swap can complete a run — a dead board.
        let dead = diagonal_gems();
        assert!(!find_matches(&dead).iter().any(|&hit| hit));
        assert!(!has_legal_swap(&dead), "fixture really is dead");
        let mut rng_state = 77u64;
        let board = generate_playable(&mut rng_state);
        assert!(!find_matches(&board).iter().any(|&hit| hit));
        assert!(has_legal_swap(&board));
    }

    #[test]
    fn defaults_are_sane() {
        assert!(DEFAULT_MOVE_LIMIT > 0);
        assert!(DEFAULT_TARGET > 0);
        assert_eq!(SIZE * SIZE, CELLS);
        assert_eq!(GEM_TYPES, 5);
        // from_gems clamps a zero target so outcome can never be a free win.
        let g = Match3Swap::from_gems([0; CELLS], 0, 5, 0, 1);
        assert_eq!(g.target(), 1);
        assert_eq!(g.outcome(), Outcome::Ongoing);
    }
}
