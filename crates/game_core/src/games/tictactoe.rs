//! Tic Tac Toe on a 3×3 board, stored as two 9-bit masks.
//!
//! Seat 0 plays X and always moves first. Cells are numbered 0–8, row by row.
//! The AI searches the whole game tree, so Hard never loses, from either side.
//! (The old app's AI always searched as O, so it played badly as X; see
//! PARITY.md.)

use crate::ai::{Searchable, negamax_best_moves};
use crate::rng::GameRng;
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};
use rand::RngExt;

pub const LINES: [[u8; 3]; 8] =
    [[0, 1, 2], [3, 4, 5], [6, 7, 8], [0, 3, 6], [1, 4, 7], [2, 5, 8], [0, 4, 8], [2, 4, 6]];

const fn line_mask(line: [u8; 3]) -> u16 {
    (1 << line[0]) | (1 << line[1]) | (1 << line[2])
}

const LINE_MASKS: [u16; 8] = {
    let mut masks = [0u16; 8];
    let mut i = 0;
    while i < 8 {
        masks[i] = line_mask(LINES[i]);
        i += 1;
    }
    masks
};

const FULL: u16 = 0x1FF;

#[derive(
    Clone, Copy, Debug, Default, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize,
)]
pub struct TicTacToe {
    x: u16,
    o: u16,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Mark {
    Empty,
    X,
    O,
}

impl TicTacToe {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn cell(&self, index: u8) -> Mark {
        if index >= 9 {
            return Mark::Empty;
        }
        let Some(bit) = 1u16.checked_shl(u32::from(index)) else {
            return Mark::Empty;
        };
        if self.x & bit != 0 {
            Mark::X
        } else if self.o & bit != 0 {
            Mark::O
        } else {
            Mark::Empty
        }
    }

    pub fn cells(&self) -> [Mark; 9] {
        std::array::from_fn(|i| self.cell(i as u8))
    }

    /// The three cells of the winning line, if the game has been won.
    pub fn winning_line(&self) -> Option<[u8; 3]> {
        LINE_MASKS.iter().position(|&m| self.x & m == m || self.o & m == m).map(|i| LINES[i])
    }

    fn occupied(&self) -> u16 {
        self.x | self.o
    }
}

impl Rules for TicTacToe {
    type Move = u8;

    fn seats(&self) -> u8 {
        2
    }

    fn to_move(&self) -> Seat {
        if self.x.count_ones() == self.o.count_ones() { 0 } else { 1 }
    }

    fn legal_moves(&self, out: &mut Vec<u8>) {
        if self.outcome().is_over() {
            return;
        }
        let free = !self.occupied() & FULL;
        out.extend((0..9u8).filter(|&i| free & (1 << i) != 0));
    }

    fn apply(&mut self, mv: u8) {
        if mv >= 9 {
            return;
        }
        let bit = 1 << mv;
        debug_assert!(self.occupied() & bit == 0, "cell {mv} is taken");
        if self.to_move() == 0 {
            self.x |= bit;
        } else {
            self.o |= bit;
        }
    }

    fn outcome(&self) -> Outcome {
        for &m in &LINE_MASKS {
            if self.x & m == m {
                return Outcome::Won(0);
            }
            if self.o & m == m {
                return Outcome::Won(1);
            }
        }
        if self.occupied() == FULL { Outcome::Draw } else { Outcome::Ongoing }
    }

    fn is_legal(&self, mv: u8) -> bool {
        mv < 9 && self.occupied() & (1 << mv) == 0 && !self.outcome().is_over()
    }

    fn move_squares(&self, mv: u8) -> Vec<u8> {
        vec![mv]
    }

    fn encode_move(&self, mv: u8) -> u32 {
        mv as u32
    }

    fn decode_move(&self, code: u32) -> Option<u8> {
        (code < 9).then_some(code as u8)
    }
}

impl Searchable for TicTacToe {
    fn evaluate(&self) -> i32 {
        // The search always reaches the end of the game, so this is never used.
        0
    }
}

impl TicTacToe {
    /// Every move with the best result under perfect play.
    pub fn best_moves(&self) -> Vec<u8> {
        negamax_best_moves(self, 9).0
    }

    /// A move that wins immediately, if there is one.
    fn winning_move(&self) -> Option<u8> {
        let mut moves = Vec::new();
        self.legal_moves(&mut moves);
        moves.into_iter().find(|&mv| {
            let mut next = *self;
            next.apply(mv);
            next.outcome() == Outcome::Won(self.to_move())
        })
    }
}

impl AiPlayer for TicTacToe {
    fn choose_move(&self, difficulty: Difficulty, rng: &mut GameRng) -> u8 {
        let mut legal = Vec::new();
        self.legal_moves(&mut legal);
        if legal.is_empty() {
            return 0; // finished game: harmless dummy, see checkers
        }
        let random = |rng: &mut GameRng, from: &[u8]| from[rng.random_range(0..from.len())];
        match difficulty {
            // Random, but still takes an immediate win so it isn't comically bad.
            Difficulty::Easy => self.winning_move().unwrap_or_else(|| random(rng, &legal)),
            // Plays perfectly two times in three, otherwise a random move.
            Difficulty::Medium => {
                if let Some(win) = self.winning_move() {
                    win
                } else if rng.random_range(0..3) == 0 {
                    random(rng, &legal)
                } else {
                    random(rng, &self.best_moves())
                }
            }
            // Perfect play, choosing randomly among equally good moves.
            Difficulty::Hard => random(rng, &self.best_moves()),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::rng::seeded;
    use crate::session::{SeatKind, Session};

    fn play(moves: &[u8]) -> TicTacToe {
        let mut g = TicTacToe::new();
        for &m in moves {
            assert!(g.is_legal(m), "move {m} should be legal");
            g.apply(m);
        }
        g
    }

    #[test]
    fn detects_wins_draws_and_turns() {
        assert_eq!(TicTacToe::new().to_move(), 0);
        let g = play(&[0, 3, 1, 4, 2]);
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert_eq!(g.winning_line(), Some([0, 1, 2]));
        assert!(!g.is_legal(5), "no moves after a win");

        let g = play(&[4, 0, 8, 2, 1, 7, 6, 3, 5]);
        assert_eq!(g.outcome(), Outcome::Draw);
        assert_eq!(g.winning_line(), None);
    }

    #[test]
    fn empty_board_is_a_draw_with_perfect_play() {
        let (_, score) = negamax_best_moves(&TicTacToe::new(), 9);
        assert_eq!(score, 0);
    }

    #[test]
    fn hard_takes_a_win_and_blocks_a_threat() {
        let mut rng = seeded(1);
        // X to move with 0,1 placed: must win at 2.
        let g = play(&[0, 3, 1, 4]);
        assert_eq!(g.choose_move(Difficulty::Hard, &mut rng), 2);
        // O to move, X threatens 0-1-2: O must block at 2 (the old AI got this wrong as X).
        let g = play(&[0, 4, 1]);
        assert_eq!(g.choose_move(Difficulty::Hard, &mut rng), 2);
    }

    /// Hard never loses: try every possible line of opponent play, for both seats.
    #[test]
    fn hard_never_loses_from_either_seat() {
        fn explore(g: TicTacToe, ai_seat: Seat, rng: &mut GameRng) {
            match g.outcome() {
                Outcome::Won(s) => assert_eq!(s, ai_seat, "AI lost: {g:?}"),
                Outcome::Lost(_) => unreachable!("Tic-Tac-Toe has no solo loss outcome"),
                Outcome::Draw => {}
                Outcome::Ongoing if g.to_move() == ai_seat => {
                    let mut next = g;
                    next.apply(g.choose_move(Difficulty::Hard, rng));
                    explore(next, ai_seat, rng);
                }
                Outcome::Ongoing => {
                    let mut moves = Vec::new();
                    g.legal_moves(&mut moves);
                    for m in moves {
                        let mut next = g;
                        next.apply(m);
                        explore(next, ai_seat, rng);
                    }
                }
            }
        }
        let mut rng = seeded(7);
        explore(TicTacToe::new(), 0, &mut rng);
        explore(TicTacToe::new(), 1, &mut rng);
    }

    #[test]
    fn session_ai_moves_first_when_it_plays_x() {
        let mut s = Session::new(
            TicTacToe::new(),
            vec![SeatKind::Ai(Difficulty::Hard), SeatKind::Human],
            42,
        );
        assert!(s.ai_to_move());
        assert!(s.play_ai().is_some());
        assert!(!s.ai_to_move());
        assert_eq!(s.to_move(), 1);
        // Humans can't move for the AI's seat.
        let mut s2 = s.clone();
        let free = (0..9).find(|&c| s2.state().cell(c) == Mark::Empty).unwrap();
        s2.play_human(free).unwrap();
        assert_eq!(s2.play_human(free), Err(crate::PlayError::NotYourTurn));
    }

    #[test]
    fn undo_against_ai_returns_to_the_humans_turn() {
        let mut s = Session::new(
            TicTacToe::new(),
            vec![SeatKind::Human, SeatKind::Ai(Difficulty::Hard)],
            3,
        );
        assert!(!s.can_undo());
        s.play_human(4).unwrap();
        s.play_ai().unwrap();
        assert!(s.can_undo());
        s.undo().unwrap();
        assert_eq!(s.history().len(), 0);
        assert_eq!(s.to_move(), 0);
        assert!(!s.can_undo());
    }

    #[test]
    fn undo_with_ai_first_keeps_the_ai_opening() {
        let mut s = Session::new(
            TicTacToe::new(),
            vec![SeatKind::Ai(Difficulty::Easy), SeatKind::Human],
            5,
        );
        s.play_ai().unwrap();
        // Nothing to undo yet: the only move is the AI's opening.
        assert!(!s.can_undo());
        let free = (0..9).find(|&c| s.state().cell(c) == Mark::Empty).unwrap();
        s.play_human(free).unwrap();
        s.play_ai().unwrap();
        s.undo().unwrap();
        // Back to the human's turn with the AI's opening still on the board.
        assert_eq!(s.history().len(), 1);
        assert_eq!(s.to_move(), 1);
    }

    #[test]
    fn undo_is_disabled_after_the_game_ends() {
        let mut s = Session::new(TicTacToe::new(), vec![SeatKind::Human; 2], 0);
        for m in [0, 3, 1, 4, 2] {
            s.play_human(m).unwrap();
        }
        assert!(s.outcome().is_over());
        assert!(!s.can_undo());
    }

    #[test]
    fn local_undo_takes_back_one_move() {
        let mut s = Session::new(TicTacToe::new(), vec![SeatKind::Human; 2], 0);
        s.play_human(0).unwrap();
        s.play_human(4).unwrap();
        s.undo().unwrap();
        assert_eq!(s.history(), &[0]);
        assert_eq!(s.to_move(), 1);
    }

    #[test]
    fn cell_out_of_range_is_empty_not_a_panic() {
        let g = TicTacToe::new();
        assert_eq!(g.cell(9), Mark::Empty);
        assert_eq!(g.cell(16), Mark::Empty);
        assert_eq!(g.cell(u8::MAX), Mark::Empty);
    }

    #[test]
    fn moves_round_trip_through_codes() {
        for m in 0..9u8 {
            let g = TicTacToe::new();
            assert_eq!(g.decode_move(g.encode_move(m)), Some(m));
        }
        assert_eq!(TicTacToe::new().decode_move(9), None);
    }
}
