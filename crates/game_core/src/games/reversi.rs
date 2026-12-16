//! Reversi (Othello) on an 8×8 board.
//!
//! Seat 0 (Black) owns two centre discs and moves first; seat 1 is White.
//! Cells are numbered `0..64` row-major: cell `r * 8 + c` for row
//! `r`, column `c` (both 0-based, row 0 at the top).
//!
//! A legal move places a disc on an empty cell so that, in at least one of
//! the eight directions, it brackets one or more opponent discs against one
//! of the mover's existing discs; every bracketed disc flips. If the next
//! seat has no legal move the turn passes automatically (handled inside
//! [`Rules::apply`]), so a pass is never a move in the log and replays stay
//! deterministic. The game ends when neither seat can move (including a
//! full board, or one seat being wiped out); the seat with more discs wins
//! and equal counts draw.
//!
//! Initial position: seat 0 at `(3, 3)` and `(4, 4)`, seat 1 at `(3, 4)` and
//! `(4, 3)`.
//!
//! **AI:** Easy plays a random legal move; Medium greedily maximises the
//! number of discs flipped; Hard is a 1-ply search scoring the resulting
//! position by disc difference, a static positional table (corners strong,
//! the squares next to a corner weak, edges favourable), and mobility —
//! principally the opponent's, since a seat with no moves must pass.

use crate::ai::pick;
use crate::rng::GameRng;
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};

pub const ROWS: u8 = 8;
pub const COLS: u8 = 8;
pub const CELLS: u8 = ROWS * COLS;

const EMPTY: i8 = -1;

/// The eight ray directions as `(d_row, d_col)`.
const DIRECTIONS: [(i32, i32); 8] =
    [(-1, -1), (-1, 0), (-1, 1), (0, -1), (0, 1), (1, -1), (1, 0), (1, 1)];

/// Static positional weights, row-major. Corners are valuable, the squares
/// orthogonally/diagonally adjacent to a corner are liabilities while the
/// corner is empty, and edges are generally good squares to own.
const WEIGHTS: [i32; 64] = [
    120, -20, 20, 5, 5, 20, -20, 120, //
    -20, -40, -5, -5, -5, -5, -40, -20, //
    20, -5, 15, 3, 3, 15, -5, 20, //
    5, -5, 3, 3, 3, 3, -5, 5, //
    5, -5, 3, 3, 3, 3, -5, 5, //
    20, -5, 15, 3, 3, 15, -5, 20, //
    -20, -40, -5, -5, -5, -5, -40, -20, //
    120, -20, 20, 5, 5, 20, -20, 120,
];

#[inline]
const fn index(row: u8, col: u8) -> usize {
    row as usize * COLS as usize + col as usize
}

/// A Reversi position. `board[i]` is `-1` for empty, otherwise the seat
/// (0 or 1) owning the disc on cell `i`. The position fully determines the
/// game — there is no randomness in the state.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub struct Reversi {
    board: [i8; CELLS as usize],
    to_move: Seat,
}

impl Default for Reversi {
    fn default() -> Self {
        Self::new()
    }
}

impl Reversi {
    /// The standard initial position (see module docs).
    pub fn new() -> Self {
        let mut board = [EMPTY; CELLS as usize];
        board[index(3, 3)] = 0;
        board[index(4, 4)] = 0;
        board[index(3, 4)] = 1;
        board[index(4, 3)] = 1;
        Self { board, to_move: 0 }
    }

    /// Plays `moves` in order from the initial position. `None` if any move
    /// is illegal (including playing after the game has ended).
    pub fn from_moves(moves: &[u8]) -> Option<Self> {
        let mut g = Self::new();
        for &mv in moves {
            if !g.is_legal(mv) {
                return None;
            }
            g.apply(mv);
        }
        Some(g)
    }

    /// Seat owning the disc on `cell` (`row * 8 + col`), or `None` if the
    /// cell is empty or out of range.
    pub fn cell(&self, cell: u8) -> Option<Seat> {
        if cell >= CELLS {
            return None;
        }
        match self.board[cell as usize] {
            EMPTY => None,
            seat => Some(seat as Seat),
        }
    }

    /// Seat owning the disc at (`row`, `col`), or `None` if empty/out of range.
    pub fn cell_at(&self, row: u8, col: u8) -> Option<Seat> {
        self.cell(row.wrapping_mul(COLS).wrapping_add(col)).filter(|_| row < ROWS && col < COLS)
    }

    /// All 64 cells as `-1` (empty) or the owning seat — the FFI board shape.
    pub fn cells(&self) -> [i8; CELLS as usize] {
        self.board
    }

    /// Number of discs owned by `seat` (0 for an out-of-range seat).
    pub fn disc_count(&self, seat: Seat) -> u16 {
        if seat > 1 {
            return 0;
        }
        self.board.iter().filter(|&&c| c == seat as i8).count() as u16
    }

    /// Disc counts by seat: `[seat 0, seat 1]`.
    pub fn scores(&self) -> [u16; 2] {
        [self.disc_count(0), self.disc_count(1)]
    }

    /// Every disc `seat` would flip by playing `mv` (excluding the placed
    /// disc itself). Empty if the placement is out of range, on an occupied
    /// cell, or flips nothing. Independent of whose turn it is.
    pub fn flips_for(&self, seat: Seat, mv: u8) -> Vec<u8> {
        let mut flipped = Vec::new();
        self.collect_flips(seat, mv, &mut flipped);
        flipped
    }

    /// Appends every disc `seat` would flip by playing `mv` (direction
    /// order, as [`Self::flips_for`]) to `out`, reusing the caller's buffer.
    /// The per-direction opponent run rides in a stack buffer: a run lies
    /// on one length-≤8 line through the placed cell, so it holds ≤7 cells.
    fn collect_flips(&self, seat: Seat, mv: u8, out: &mut Vec<u8>) {
        if seat > 1 || mv >= CELLS || self.board[mv as usize] != EMPTY {
            return;
        }
        let opp = (1 - seat) as i8;
        let me = seat as i8;
        let row = (mv / COLS) as i32;
        let col = (mv % COLS) as i32;
        for &(dr, dc) in &DIRECTIONS {
            let mut run = [0u8; 8];
            let mut run_len = 0usize;
            let (mut r, mut c) = (row + dr, col + dc);
            while (0..ROWS as i32).contains(&r)
                && (0..COLS as i32).contains(&c)
                && self.board[index(r as u8, c as u8)] == opp
            {
                run[run_len] = (r * COLS as i32 + c) as u8;
                run_len += 1;
                r += dr;
                c += dc;
            }
            // The run counts only if it is bracketed by one of `seat`'s discs.
            if run_len > 0
                && (0..ROWS as i32).contains(&r)
                && (0..COLS as i32).contains(&c)
                && self.board[index(r as u8, c as u8)] == me
            {
                out.extend_from_slice(&run[..run_len]);
            }
        }
    }

    /// Whether `seat` playing `mv` would flip at least one disc (the
    /// allocation-free predicate behind [`Self::legal_moves_for`]).
    fn flips_any(&self, seat: Seat, mv: u8) -> bool {
        if seat > 1 || mv >= CELLS || self.board[mv as usize] != EMPTY {
            return false;
        }
        let opp = (1 - seat) as i8;
        let me = seat as i8;
        let row = (mv / COLS) as i32;
        let col = (mv % COLS) as i32;
        for &(dr, dc) in &DIRECTIONS {
            let (mut r, mut c) = (row + dr, col + dc);
            let mut run_len = 0usize;
            while (0..ROWS as i32).contains(&r)
                && (0..COLS as i32).contains(&c)
                && self.board[index(r as u8, c as u8)] == opp
            {
                run_len += 1;
                r += dr;
                c += dc;
            }
            if run_len > 0
                && (0..ROWS as i32).contains(&r)
                && (0..COLS as i32).contains(&c)
                && self.board[index(r as u8, c as u8)] == me
            {
                return true;
            }
        }
        false
    }

    /// Discs the seat to move would flip by playing `mv`.
    pub fn flips_for_move(&self, mv: u8) -> Vec<u8> {
        self.flips_for(self.to_move, mv)
    }

    /// All legal placements for `seat` on this board, regardless of turn:
    /// empty cells that flip at least one opponent disc. Independent of
    /// [`Rules::outcome`] (a finished board may still have raw placements
    /// for neither seat — which is exactly how game-over is detected).
    pub fn legal_moves_for(&self, seat: Seat) -> Vec<u8> {
        if seat > 1 {
            return Vec::new();
        }
        (0..CELLS).filter(|&mv| self.flips_any(seat, mv)).collect()
    }

    /// Whether `seat` has any legal placement on this board.
    pub fn has_legal_move_for(&self, seat: Seat) -> bool {
        seat <= 1 && (0..CELLS).any(|mv| self.flips_any(seat, mv))
    }
}

impl Rules for Reversi {
    type Move = u8;

    fn seats(&self) -> u8 {
        2
    }

    fn to_move(&self) -> Seat {
        self.to_move
    }

    fn legal_moves(&self, out: &mut Vec<u8>) {
        if self.outcome().is_over() {
            return;
        }
        out.extend(self.legal_moves_for(self.to_move));
    }

    fn apply(&mut self, mv: u8) {
        let mover = self.to_move;
        let flipped = self.flips_for(mover, mv);
        debug_assert!(
            mv < CELLS && self.board[mv as usize] == EMPTY && !flipped.is_empty(),
            "illegal Reversi move {mv} by seat {mover} on {self:?}"
        );
        if mv >= CELLS {
            return;
        }
        self.board[mv as usize] = mover as i8;
        for cell in flipped {
            self.board[cell as usize] = mover as i8;
        }
        // Hand over, passing automatically when the next seat has no move
        // but the mover does. When neither can move the game is over and
        // `to_move` is meaningless; leave it on the opponent.
        let opp = 1 - mover;
        self.to_move = if self.has_legal_move_for(opp) || !self.has_legal_move_for(mover) {
            opp
        } else {
            mover
        };
    }

    fn outcome(&self) -> Outcome {
        if self.has_legal_move_for(0) || self.has_legal_move_for(1) {
            return Outcome::Ongoing;
        }
        let [s0, s1] = self.scores();
        match s0.cmp(&s1) {
            std::cmp::Ordering::Greater => Outcome::Won(0),
            std::cmp::Ordering::Less => Outcome::Won(1),
            std::cmp::Ordering::Equal => Outcome::Draw,
        }
    }

    fn is_legal(&self, mv: u8) -> bool {
        mv < CELLS
            && !self.outcome().is_over()
            && self.board[mv as usize] == EMPTY
            && self.flips_any(self.to_move, mv)
    }

    fn move_squares(&self, mv: u8) -> Vec<u8> {
        // Flipped cells first, placed cell last.
        let mut squares = self.flips_for_move(mv);
        squares.push(mv);
        squares
    }

    fn encode_move(&self, mv: u8) -> u32 {
        mv as u32
    }

    fn decode_move(&self, code: u32) -> Option<u8> {
        (code < CELLS as u32).then_some(code as u8)
    }
}

impl AiPlayer for Reversi {
    fn choose_move(&self, difficulty: Difficulty, rng: &mut GameRng) -> u8 {
        choose_with(self, difficulty, rng).unwrap_or(0) // finished game: harmless dummy, see checkers
    }
}

/// Picks a move for the seat to move, or `None` if there are no legal moves.
///
/// Easy: uniformly random legal move. Medium: a move flipping the most
/// discs (ties broken randomly). Hard: the move whose resulting position
/// scores best under [`evaluate_for`] (ties broken randomly).
pub fn choose_move(game: &Reversi, difficulty: Difficulty, rng: &mut GameRng) -> Option<u8> {
    choose_with(game, difficulty, rng)
}

fn choose_with(game: &Reversi, difficulty: Difficulty, rng: &mut GameRng) -> Option<u8> {
    let mut legal = Vec::new();
    game.legal_moves(&mut legal);
    if legal.is_empty() {
        return None;
    }
    match difficulty {
        Difficulty::Easy => Some(pick(rng, &legal)),
        Difficulty::Medium => {
            let seat = game.to_move;
            let best_flips = legal.iter().map(|&mv| game.flips_for(seat, mv).len()).max()?;
            let best: Vec<u8> = legal
                .iter()
                .copied()
                .filter(|&mv| game.flips_for(seat, mv).len() == best_flips)
                .collect();
            Some(pick(rng, &best))
        }
        Difficulty::Hard => {
            let seat = game.to_move;
            let mut best_score = i32::MIN;
            let mut best: Vec<u8> = Vec::new();
            for mv in legal {
                let mut next = *game;
                next.apply(mv);
                let score = evaluate_for(&next, seat);
                if score > best_score {
                    best_score = score;
                    best.clear();
                    best.push(mv);
                } else if score == best_score {
                    best.push(mv);
                }
            }
            Some(pick(rng, &best))
        }
    }
}

/// Static score of `next` from `seat`'s point of view, after `seat` has
/// just moved: terminal results dominate, then positional weights, disc
/// difference, and mobility (own moves minus the opponent's, with an extra
/// penalty per opponent move — an opponent with no move must pass).
fn evaluate_for(next: &Reversi, seat: Seat) -> i32 {
    let opp = 1 - seat;
    let diff = next.disc_count(seat) as i32 - next.disc_count(opp) as i32;
    match next.outcome() {
        Outcome::Won(winner) => {
            let sign = if winner == seat { 1 } else { -1 };
            sign * 100_000 + diff * 100
        }
        Outcome::Draw => diff * 100,
        Outcome::Lost(_) | Outcome::Ongoing => {
            let positional: i32 = next.board.iter().enumerate().fold(0, |acc, (i, &c)| {
                if c == seat as i8 {
                    acc + WEIGHTS[i]
                } else if c == opp as i8 {
                    acc - WEIGHTS[i]
                } else {
                    acc
                }
            });
            let my_mobility = next.legal_moves_for(seat).len() as i32;
            let opp_mobility = next.legal_moves_for(opp).len() as i32;
            positional + diff + (my_mobility - opp_mobility) * 12 - opp_mobility * 6
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::rng::seeded;
    use crate::session::{SeatKind, Session};

    fn legal(g: &Reversi) -> Vec<u8> {
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        moves
    }

    /// A board literal builder for crafted positions: 64 cells of `-1`
    /// except `(cell, seat)` pairs from `discs`.
    fn crafted(discs: &[(u8, Seat)], to_move: Seat) -> Reversi {
        let mut board = [EMPTY; CELLS as usize];
        for &(cell, seat) in discs {
            board[cell as usize] = seat as i8;
        }
        Reversi { board, to_move }
    }

    #[test]
    fn initial_position_has_four_legal_moves() {
        let g = Reversi::new();
        assert_eq!(g.seats(), 2);
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.cell(27), Some(0));
        assert_eq!(g.cell(36), Some(0));
        assert_eq!(g.cell(28), Some(1));
        assert_eq!(g.cell(35), Some(1));
        assert_eq!(g.cell(0), None);
        assert_eq!(g.scores(), [2, 2]);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        // (2,4), (3,5), (4,2), (5,3)
        assert_eq!(legal(&g), vec![20, 29, 34, 43]);
        // White's openings mirror Black's.
        assert_eq!(
            crafted(&[(27, 0), (36, 0), (28, 1), (35, 1)], 1).legal_moves_for(1),
            vec![19, 26, 37, 44]
        );
    }

    #[test]
    fn known_flip_sequence() {
        let mut g = Reversi::new();
        // Black (2,4) flips (3,4) going down to (4,4).
        assert_eq!(g.flips_for_move(20), vec![28]);
        assert_eq!(g.move_squares(20), vec![28, 20]);
        g.apply(20);
        assert_eq!(g.cell(20), Some(0));
        assert_eq!(g.cell(28), Some(0));
        assert_eq!(g.scores(), [4, 1]);
        assert_eq!(g.to_move(), 1);
        // White's replies: (2,3) flipping (3,3), (2,5) flipping (3,4),
        // or (4,5) flipping (4,4).
        assert_eq!(legal(&g), vec![19, 21, 37]);
        assert_eq!(g.flips_for_move(19), vec![27]);
        g.apply(19);
        assert_eq!(g.cell(27), Some(1));
        assert_eq!(g.scores(), [3, 3]);
        assert_eq!(g.to_move(), 0);
        // Black answers (2,2): flips (2,3) rightwards (bracketed by the
        // disc on (2,4)) and (3,3) diagonally (bracketed by (4,4)).
        assert!(g.is_legal(18), "expected (2,2)=18 to be legal, legal={:?}", legal(&g));
        assert_eq!(g.flips_for_move(18), vec![19, 27]);
        g.apply(18);
        assert_eq!(g.cell(19), Some(0));
        assert_eq!(g.cell(27), Some(0));
        assert_eq!(g.scores(), [6, 1]);
    }

    #[test]
    fn flips_along_multiple_directions_at_once() {
        // Plus shape: Black discs north and east of the centre brackets,
        // White discs between them and the empty centre (3,3)=27.
        let g = crafted(&[(19, 1), (11, 0), (28, 1), (29, 0)], 0);
        // North flips are reported before east flips (direction order).
        assert_eq!(g.flips_for_move(27), vec![19, 28]);
        let mut g = g;
        g.apply(27);
        assert_eq!(g.scores(), [5, 0]);
        // White was wiped out: nobody can bracket anything, game over.
        assert_eq!(g.outcome(), Outcome::Won(0));
    }

    #[test]
    fn turn_passes_when_the_next_seat_has_no_move() {
        // Black discs at (3,3) and (0,7); White discs at (3,4) and (0,6).
        // Black plays (3,5)=29 flipping (3,4). White then has discs only at
        // (0,6): every placement through a Black disc runs off the edge or
        // hits White's own disc first, so White must pass — but Black still
        // has (0,5)=5, flipping (0,6) against (0,7), so play continues.
        let mut g = crafted(&[(27, 0), (28, 1), (6, 1), (7, 0)], 0);
        assert!(g.is_legal(29));
        g.apply(29);
        assert_eq!(g.cell(28), Some(0));
        assert_eq!(g.legal_moves_for(1), Vec::<u8>::new());
        assert!(g.legal_moves_for(0).contains(&5));
        assert_eq!(g.to_move(), 0, "turn must pass back to Black");
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert_eq!(legal(&g), g.legal_moves_for(0));
    }

    #[test]
    fn game_over_scoring_by_disc_count() {
        // Full boards: no placements exist for either seat.
        let mut board = [0i8; CELLS as usize];
        board[40..].fill(1);
        let g = Reversi { board, to_move: 0 };
        assert_eq!(g.scores(), [40, 24]);
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert!(legal(&g).is_empty());
        assert!(!g.is_legal(0));

        let mut board = [1i8; CELLS as usize];
        board[40..].fill(0);
        let g = Reversi { board, to_move: 1 };
        assert_eq!(g.outcome(), Outcome::Won(1));

        let mut board = [0i8; CELLS as usize];
        board[32..].fill(1);
        let g = Reversi { board, to_move: 0 };
        assert_eq!(g.outcome(), Outcome::Draw);
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = Reversi::new();
        for mv in 0..CELLS {
            assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv));
        }
        assert_eq!(g.decode_move(64), None);
        assert_eq!(g.decode_move(u32::MAX), None);
        assert!(!g.is_legal(64));
        assert!(!g.is_legal(27), "occupied centre cell");
        assert!(!g.is_legal(0), "empty corner flips nothing on move one");
    }

    #[test]
    fn ai_returns_legal_moves_at_every_level() {
        let mut g = Reversi::new();
        for _ in 0..12 {
            let mut rng = seeded(99);
            for d in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
                let mv = choose_move(&g, d, &mut rng).expect("a move exists");
                assert!(g.is_legal(mv), "{d:?} chose illegal {mv} on {g:?}");
            }
            g.apply(legal(&g)[0]);
            if g.outcome().is_over() {
                return;
            }
        }
    }

    #[test]
    fn medium_takes_the_biggest_flip() {
        // (0,0)=0 flips two discs rightwards; (3,2)=26 flips one.
        let g = crafted(&[(1, 1), (2, 1), (3, 0), (28, 0), (27, 1)], 0);
        assert_eq!(g.flips_for(0, 0), vec![1, 2]);
        assert_eq!(g.flips_for(0, 26), vec![27]);
        for seed in 0..5 {
            assert_eq!(choose_move(&g, Difficulty::Medium, &mut seeded(seed)), Some(0));
        }
    }

    #[test]
    fn hard_takes_an_available_corner() {
        // Corner (0,0)=0 flips (0,1); the only alternative, (3,2)=26,
        // flips one interior disc. The corner's positional weight wins.
        let g = crafted(&[(1, 1), (2, 0), (28, 0), (27, 1)], 0);
        assert_eq!(g.flips_for(0, 0), vec![1]);
        assert_eq!(g.flips_for(0, 26), vec![27]);
        for seed in 0..5 {
            assert_eq!(choose_move(&g, Difficulty::Hard, &mut seeded(seed)), Some(0));
        }
    }

    #[test]
    fn session_ai_moves_and_undo_replays_through_passes() {
        let mut s =
            Session::new(Reversi::new(), vec![SeatKind::Human, SeatKind::Ai(Difficulty::Hard)], 42);
        s.play_human(20).unwrap();
        assert!(s.ai_to_move());
        let reply = s.play_ai().expect("AI replies");
        assert_eq!(s.state().cell(reply), Some(1));
        assert_eq!(s.to_move(), 0);
        assert!(s.can_undo());
        s.undo().unwrap();
        assert_eq!(s.history().len(), 0);
        assert_eq!(s.state().scores(), [2, 2]);
        assert_eq!(s.to_move(), 0);

        // AI moving first as Black.
        let mut s =
            Session::new(Reversi::new(), vec![SeatKind::Ai(Difficulty::Easy), SeatKind::Human], 7);
        assert!(s.ai_to_move());
        let mv = s.play_ai().expect("AI opens");
        assert_eq!(s.state().cell(mv), Some(0));
        assert_eq!(s.to_move(), 1);
    }

    #[test]
    fn random_playout_terminates_with_consistent_scores() {
        // Deterministic playouts at every difficulty must end with a
        // disc-majority outcome and no overlapping discs anywhere.
        for seed in 0..6u64 {
            let mut g = Reversi::new();
            let mut rng = seeded(seed);
            let mut steps = 0;
            while !g.outcome().is_over() {
                let d = [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard]
                    [(seed as usize + steps) % 3];
                let mv = g.choose_move(d, &mut rng);
                assert!(g.is_legal(mv), "AI chose illegal {mv}");
                g.apply(mv);
                steps += 1;
                assert!(steps <= 60, "too many moves: {g:?}");
                let [s0, s1] = g.scores();
                assert_eq!(s0 as usize + s1 as usize, 4 + steps, "each move adds one disc");
            }
            let [s0, s1] = g.scores();
            assert_eq!(
                g.outcome(),
                if s0 > s1 {
                    Outcome::Won(0)
                } else if s1 > s0 {
                    Outcome::Won(1)
                } else {
                    Outcome::Draw
                }
            );
            assert!(legal(&g).is_empty());
        }
    }
}
