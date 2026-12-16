//! Shared AI search.
//!
//! [`negamax_best_moves`] is a depth-limited negamax search with alpha-beta
//! pruning for two-player games without dice or hidden cards. It returns every
//! move that ties for the best score, so callers can break ties randomly and
//! the AI doesn't play the same game every time.

use crate::rng::GameRng;
use crate::rules::{Outcome, Rules};
use rand::RngExt;

/// Score for a won position. Wins found sooner score higher (`WIN - ply`),
/// so the AI takes the fastest win and delays a loss as long as it can.
pub const WIN: i32 = 1_000_000;

/// A game the generic search can play.
pub trait Searchable: Rules {
    /// Static score of a non-terminal position from the point of view of the
    /// seat to move. Positive is good for that seat.
    fn evaluate(&self) -> i32;
}

/// Score of `state` from the point of view of the seat to move, searched to `depth` plies.
pub fn negamax<G: Searchable>(state: &G, depth: u32, ply: u32, mut alpha: i32, beta: i32) -> i32 {
    match state.outcome() {
        Outcome::Won(seat) => {
            // The seat that just moved won, so the seat to move has lost.
            return if seat == state.to_move() { WIN - ply as i32 } else { -(WIN - ply as i32) };
        }
        Outcome::Lost(seat) => {
            return if seat == state.to_move() { -(WIN - ply as i32) } else { WIN - ply as i32 };
        }
        Outcome::Draw => return 0,
        Outcome::Ongoing => {}
    }
    if depth == 0 {
        return state.evaluate();
    }
    let mut moves = Vec::new();
    state.legal_moves(&mut moves);
    let mut best = -WIN - 1;
    for mv in moves {
        let mut next = state.clone();
        next.apply(mv);
        let score = -negamax(&next, depth - 1, ply + 1, -beta, -alpha);
        if score > best {
            best = score;
        }
        if best > alpha {
            alpha = best;
        }
        if alpha >= beta {
            break;
        }
    }
    best
}

/// Every legal move that ties for the best score at `depth`, with that score.
///
/// Each root move is searched with a full window, so ties are exact (a
/// narrowed window would make later moves look as good as the best one).
pub fn negamax_best_moves<G: Searchable>(state: &G, depth: u32) -> (Vec<G::Move>, i32) {
    let mut moves = Vec::new();
    state.legal_moves(&mut moves);
    let mut best_score = -WIN - 1;
    let mut best = Vec::new();
    for mv in moves {
        let mut next = state.clone();
        next.apply(mv);
        let score = -negamax(&next, depth.saturating_sub(1), 1, -WIN - 1, WIN + 1);
        if score > best_score {
            best_score = score;
            best.clear();
            best.push(mv);
        } else if score == best_score {
            best.push(mv);
        }
    }
    (best, best_score)
}

// ---------------------------------------------------------------------------
// Toolkit for game-specific searches (Four in a Row, Checkers, Dots & Boxes).
//
// The core never reads a clock, so a search is bounded by a node count instead
// of a time limit. Each game picks its node budget so that Hard stays inside
// PLAN.md §8 (≤ 1 s on a phone) and checks it with a criterion benchmark.
// ---------------------------------------------------------------------------

/// Counts searched positions so a search can stop when its budget is spent.
#[derive(Clone, Copy, Debug)]
pub struct NodeBudget {
    limit: u64,
    used: u64,
}

impl NodeBudget {
    pub fn new(limit: u64) -> Self {
        Self { limit, used: 0 }
    }

    /// Counts one node. Returns `false` once the budget is spent; the search
    /// should then unwind and discard the unfinished iteration.
    #[inline]
    pub fn tick(&mut self) -> bool {
        self.used += 1;
        self.used <= self.limit
    }

    #[inline]
    pub fn exhausted(&self) -> bool {
        self.used > self.limit
    }

    pub fn used(&self) -> u64 {
        self.used
    }

    pub fn limit(&self) -> u64 {
        self.limit
    }
}

/// How a stored score relates to the true score of a position.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum Bound {
    /// Nothing stored (empty slot).
    #[default]
    None,
    /// The score is exact.
    Exact,
    /// The true score is at least this (the search failed high).
    Lower,
    /// The true score is at most this (the search failed low).
    Upper,
}

/// One transposition-table slot.
#[derive(Clone, Copy, Debug, Default)]
pub struct TtEntry<K, M> {
    pub key: K,
    pub depth: u8,
    pub bound: Bound,
    pub score: i32,
    /// Best move found here, tried first when the position comes up again.
    pub best: Option<M>,
}

/// A fixed-size transposition table (a cache of positions already searched).
///
/// `K` is the full position key, used to reject index collisions; `index` is
/// any well-mixed hash of it. Replacement prefers deeper entries, but always
/// replaces entries of a different position searched to a similar depth.
#[derive(Clone, Debug)]
pub struct TransTable<K, M> {
    slots: Vec<TtEntry<K, M>>,
    mask: usize,
}

impl<K: Copy + Eq + Default, M: Copy + Default> TransTable<K, M> {
    /// A table with `2^log2_slots` slots.
    pub fn new(log2_slots: u32) -> Self {
        let len = 1usize << log2_slots;
        Self { slots: vec![TtEntry::default(); len], mask: len - 1 }
    }

    #[inline]
    pub fn probe(&self, key: K, index: u64) -> Option<&TtEntry<K, M>> {
        let e = &self.slots[index as usize & self.mask];
        (e.bound != Bound::None && e.key == key).then_some(e)
    }

    #[inline]
    pub fn store(
        &mut self,
        key: K,
        index: u64,
        depth: u8,
        bound: Bound,
        score: i32,
        best: Option<M>,
    ) {
        let e = &mut self.slots[index as usize & self.mask];
        if e.bound == Bound::None || e.key == key || depth + 2 >= e.depth {
            *e = TtEntry { key, depth, bound, score, best };
        }
    }
}

/// Scores at least this far from zero mean a forced win or loss was found.
pub const WIN_THRESHOLD: i32 = WIN - 1_000;

/// True for scores that mean a forced win or loss rather than an evaluation.
pub fn is_decisive(score: i32) -> bool {
    score.abs() >= WIN_THRESHOLD
}

/// A uniformly random element of a non-empty slice.
pub fn pick<T: Copy>(rng: &mut GameRng, items: &[T]) -> T {
    items[rng.random_range(0..items.len())]
}

/// Helpers for AI tests shared by the board games.
#[cfg(test)]
pub(crate) mod testing {
    use crate::rng::GameRng;
    use crate::rules::{Outcome, Rules, Seat};

    /// A move picker: the position and the AI's random source in, a move out.
    pub type Picker<'a, G> = &'a dyn Fn(&G, &mut GameRng) -> <G as Rules>::Move;

    /// Plays a game between `players[0]` (seat 0) and `players[1]`, checking
    /// every move is legal. Panics if it takes more than `max_moves` moves.
    pub fn play_game<G: Rules>(
        start: &G,
        players: [Picker<'_, G>; 2],
        rng: &mut GameRng,
        max_moves: usize,
    ) -> Outcome {
        let mut g = start.clone();
        for _ in 0..max_moves {
            if g.outcome().is_over() {
                return g.outcome();
            }
            let mv = players[g.to_move() as usize](&g, rng);
            assert!(g.is_legal(mv), "AI chose an illegal move {mv:?} in {g:?}");
            g.apply(mv);
        }
        assert!(g.outcome().is_over(), "game did not finish in {max_moves} moves");
        g.outcome()
    }

    /// Wins, draws and losses of `strong` against `weak` over `games` seeded
    /// games, alternating which seat `strong` plays.
    pub fn match_score<G: Rules>(
        start: &G,
        strong: Picker<'_, G>,
        weak: Picker<'_, G>,
        games: u64,
        max_moves: usize,
    ) -> (u32, u32, u32) {
        let (mut w, mut d, mut l) = (0, 0, 0);
        for i in 0..games {
            let strong_seat: Seat = (i % 2) as Seat;
            let players = if strong_seat == 0 { [strong, weak] } else { [weak, strong] };
            let mut rng = crate::rng::seeded(1000 + i);
            match play_game(start, players, &mut rng, max_moves) {
                Outcome::Won(s) if s == strong_seat => w += 1,
                Outcome::Won(_) => l += 1,
                Outcome::Lost(s) if s == strong_seat => l += 1,
                Outcome::Lost(_) => w += 1,
                _ => d += 1,
            }
        }
        // Shown with `cargo test -- --nocapture`.
        eprintln!("match {}: {w} wins, {d} draws, {l} losses", std::any::type_name::<G>());
        (w, d, l)
    }
}
