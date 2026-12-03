//! Shared AI search.
//!
//! [`negamax_best_moves`] is a depth-limited negamax search with alpha-beta
//! pruning for two-player games without dice or hidden cards. It returns every
//! move that ties for the best score, so callers can break ties randomly and
//! the AI doesn't play the same game every time.

use crate::rules::{Outcome, Rules};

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
            return if seat == state.to_move() {
                WIN - ply as i32
            } else {
                -(WIN - ply as i32)
            };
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
