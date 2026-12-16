//! Tower of Hanoi: move a stack of discs from peg 0 to peg 2, one disc at a
//! time, never placing a larger disc on a smaller one.
//!
//! A 1-seat `Rules` game (like WordHunch solo and Sudoku's solo play), so it
//! plugs into the turn-game session/ViewModel pattern rather than the puzzle
//! session. Seat 0 is the only player; the game is won when every disc is on
//! peg 2. There is no loss condition and no move limit — undo and restart
//! are the session's job.
//!
//! # State and moves
//! `peg_of_disc[i]` is the peg (0, 1 or 2) holding disc `i`, where index 0 is
//! the smallest disc. A move names the pegs only — `(from << 2) | to` —
//! because the moving disc is always the top (smallest) disc on `from`.

use crate::rules::{Outcome, Rules, Seat};

const NUM_PEGS: u8 = 3;
/// The peg every disc must reach to win.
const TARGET_PEG: u8 = 2;

#[derive(Clone, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub struct Hanoi {
    /// `peg_of_disc[i]` = peg of disc `i`; index 0 is the smallest disc.
    peg_of_disc: Vec<u8>,
}

impl Hanoi {
    /// A fresh tower of `discs` discs, all on peg 0.
    pub fn new(discs: u8) -> Self {
        Self { peg_of_disc: vec![0; discs as usize] }
    }

    /// Number of discs in this game.
    pub fn discs(&self) -> u8 {
        self.peg_of_disc.len() as u8
    }

    /// Peg of each disc, smallest first: `peg_of()[i]` is disc `i`'s peg.
    pub fn peg_of(&self) -> &[u8] {
        &self.peg_of_disc
    }

    /// The fewest moves that solve this tower: `2^N - 1`, saturating at
    /// [`u16::MAX`] for towers too tall to count in 16 bits.
    pub fn min_moves(&self) -> u16 {
        let n = self.discs() as u32;
        if n > 16 { u16::MAX } else { ((1u32 << n) - 1) as u16 }
    }

    /// Index of the top disc on `peg` (the smallest disc there), if any.
    fn top_disc(&self, peg: u8) -> Option<usize> {
        // Index 0 is the smallest disc, so the first hit is the top disc.
        self.peg_of_disc.iter().position(|&p| p == peg)
    }

    fn can_move(&self, from: u8, to: u8) -> bool {
        if from >= NUM_PEGS || to >= NUM_PEGS || from == to || self.outcome().is_over() {
            return false;
        }
        let Some(from_top) = self.top_disc(from) else { return false };
        match self.top_disc(to) {
            None => true,
            // The destination's top disc must be larger (higher index).
            Some(to_top) => from_top < to_top,
        }
    }
}

const fn encode_pair(from: u8, to: u8) -> u16 {
    ((from as u16) << 2) | to as u16
}

impl Rules for Hanoi {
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
        for from in 0..NUM_PEGS {
            for to in 0..NUM_PEGS {
                if self.can_move(from, to) {
                    out.push(encode_pair(from, to));
                }
            }
        }
    }

    fn apply(&mut self, mv: u16) {
        if self.outcome().is_over() {
            return;
        }
        let from = mv >> 2;
        let to = mv & 0b11;
        if from >= NUM_PEGS as u16 || to >= NUM_PEGS as u16 || from == to {
            return;
        }
        debug_assert!(self.is_legal(mv), "illegal Hanoi move {mv}");
        if let Some(disc) = self.top_disc(from as u8) {
            self.peg_of_disc[disc] = to as u8;
        }
    }

    fn fresh_state(&self, _seed: u64, _games_started: u64) -> Self {
        Hanoi::new(self.discs())
    }

    fn outcome(&self) -> Outcome {
        if self.peg_of_disc.iter().all(|&p| p == TARGET_PEG) {
            Outcome::Won(0)
        } else {
            Outcome::Ongoing
        }
    }

    fn is_legal(&self, mv: u16) -> bool {
        let from = mv >> 2;
        let to = mv & 0b11;
        if from >= NUM_PEGS as u16 || to >= NUM_PEGS as u16 {
            return false;
        }
        self.can_move(from as u8, to as u8)
    }

    fn encode_move(&self, mv: u16) -> u32 {
        mv as u32
    }

    fn decode_move(&self, code: u32) -> Option<u16> {
        let from = code >> 2;
        let to = code & 0b11;
        if from < NUM_PEGS as u32 && to < NUM_PEGS as u32 && from != to {
            Some(encode_pair(from as u8, to as u8))
        } else {
            None
        }
    }

    fn move_squares(&self, mv: u16) -> Vec<u8> {
        let from = mv >> 2;
        let to = mv & 0b11;
        if from >= NUM_PEGS as u16 || to >= NUM_PEGS as u16 {
            return Vec::new();
        }
        vec![from as u8, to as u8]
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn code(from: u8, to: u8) -> u16 {
        encode_pair(from, to)
    }

    fn legal(g: &Hanoi) -> Vec<u16> {
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        moves
    }

    #[test]
    fn initial_position_and_moves() {
        let g = Hanoi::new(3);
        assert_eq!(g.discs(), 3);
        assert_eq!(g.peg_of(), &[0, 0, 0]);
        assert_eq!(g.seats(), 1);
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert_eq!(g.min_moves(), 7);
        // Only the smallest disc can move, and only off peg 0.
        assert_eq!(legal(&g), vec![code(0, 1), code(0, 2)]);
    }

    #[test]
    fn min_moves_by_disc_count() {
        assert_eq!(Hanoi::new(1).min_moves(), 1);
        assert_eq!(Hanoi::new(3).min_moves(), 7);
        assert_eq!(Hanoi::new(4).min_moves(), 15);
        assert_eq!(Hanoi::new(5).min_moves(), 31);
    }

    #[test]
    fn moving_updates_peg_of() {
        let mut g = Hanoi::new(3);
        assert!(g.is_legal(code(0, 1)));
        g.apply(code(0, 1));
        assert_eq!(g.peg_of(), &[1, 0, 0]);
        assert!(g.is_legal(code(1, 2)));
        g.apply(code(1, 2));
        assert_eq!(g.peg_of(), &[2, 0, 0]);
        assert_eq!(g.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn larger_disc_cannot_land_on_smaller() {
        let mut g = Hanoi::new(3);
        g.apply(code(0, 2)); // smallest disc onto peg 2
        assert_eq!(g.peg_of(), &[2, 0, 0]);
        // Peg 0's top disc (size 2) may not land on peg 2's smaller top disc.
        assert!(!g.is_legal(code(0, 2)));
        assert!(!legal(&g).contains(&code(0, 2)));
        assert_eq!(legal(&g), vec![code(0, 1), code(2, 0), code(2, 1)]);
    }

    #[test]
    fn optimal_three_disc_solve_wins() {
        let mut g = Hanoi::new(3);
        let solution = [(0, 2), (0, 1), (2, 1), (0, 2), (1, 0), (1, 2), (0, 2)];
        assert_eq!(solution.len() as u16, g.min_moves());
        for (from, to) in solution {
            let mv = code(from, to);
            assert!(g.is_legal(mv), "move {from}->{to} should be legal");
            g.apply(mv);
        }
        assert_eq!(g.peg_of(), &[2, 2, 2]);
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert!(legal(&g).is_empty(), "no moves after a win");
        assert!(!g.is_legal(code(2, 0)));
    }

    #[test]
    fn fresh_state_restarts_the_tower() {
        let mut g = Hanoi::new(4);
        g.apply(code(0, 1));
        g.apply(code(0, 2));
        let fresh = g.fresh_state(0, 1);
        assert_eq!(fresh.discs(), 4);
        assert_eq!(fresh.peg_of(), &[0, 0, 0, 0]);
        assert_eq!(fresh.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn encode_decode_round_trip_and_rejects_bad_codes() {
        let g = Hanoi::new(3);
        for from in 0..3u8 {
            for to in 0..3u8 {
                if from == to {
                    continue;
                }
                let mv = code(from, to);
                assert_eq!(mv, ((from as u16) << 2) | to as u16);
                assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv));
            }
        }
        // Same-peg and out-of-range pegs are not moves.
        assert_eq!(g.decode_move(0), None); // 0 -> 0
        assert_eq!(g.decode_move(5), None); // 1 -> 1
        assert_eq!(g.decode_move(3), None); // 0 -> 3
        assert_eq!(g.decode_move(7), None); // 1 -> 3
        assert_eq!(g.decode_move(12), None); // 3 -> 0
        assert_eq!(g.decode_move(u32::MAX), None);
        assert!(!g.is_legal(0));
        assert!(!g.is_legal(3));
    }
}
