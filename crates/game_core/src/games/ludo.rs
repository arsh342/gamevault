//! Ludo. See PARITY.md §3.
//!
//! Board: 52 track cells (0–51). Seat s starts at square 1, 14, 27, 40.
//! Each seat has 4 pieces. Home column cells are 52–56, home is 56 (reached by exact roll).
//! Safe squares: the 4 start squares and 9, 22, 35, 48.
//! A 6 leaves home (to start square). Rolling 6, capturing, or reaching home grants another roll.
//! Three consecutive sixes forfeit the turn (the third six is not played).
//! Blockade: 2+ opponent pieces on one square cannot be captured.
//! A roll with no legal move passes the turn, even a six. Exact roll needed
//! to finish a piece. A seat that finishes all 4 is ranked and skipped;
//! the game ends when one seat remains — the first finisher wins.
//!
//! Move: (piece_index 0–3, steps 1–6). Encoded as piece | (steps << 8).

use crate::rng::GameRng;
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};
use rand::RngExt;

pub const TRACK: u8 = 52;
pub const HOME_COLUMN: u8 = 5;
const HOME_CELL: u8 = TRACK + HOME_COLUMN - 1; // 56
const START_SQUARE: [u8; 4] = [1, 14, 27, 40];
const SAFE_SQUARES: [u8; 8] = [1, 9, 14, 22, 27, 35, 40, 48];

pub const IN_YARD: u8 = u8::MAX;
pub const FINISHED: u8 = u8::MAX - 1;

fn is_safe(sq: u8) -> bool {
    SAFE_SQUARES.contains(&sq)
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
pub enum PieceState {
    InYard,
    OnBoard(u8),
    Finished,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum LudoError {
    GameOver,
    RollPending,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub struct LudoMove {
    pub piece: u8,
    pub steps: u8,
}

const PASSED_ROLL_PIECE: u8 = u8::MAX;

impl LudoMove {
    fn code(self) -> u32 {
        (self.piece as u32) | ((self.steps as u32) << 8)
    }
}

#[derive(Clone, Debug, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
pub struct Ludo {
    n_seats: u8,
    pieces: [[PieceState; 4]; 4],
    to_move: Seat,
    roll: u8,
    extra_roll: bool,
    /// Consecutive sixes rolled per seat (three in a row forfeits the turn).
    six_counts: [u8; 4],
    finished_order: Vec<Seat>,
    outcome: Outcome,
}

impl Default for Ludo {
    fn default() -> Self {
        Self::new(4)
    }
}

impl Ludo {
    /// New game with `n_seats` players (2–4). Seat 0 moves first.
    pub fn new(n_seats: u8) -> Self {
        assert!((2..=4).contains(&n_seats), "ludo needs 2 to 4 players");
        let mut pieces = [[PieceState::InYard; 4]; 4];
        for s in 0..4 {
            for p in 0..4 {
                pieces[s][p] = PieceState::InYard;
            }
        }
        Self {
            n_seats,
            pieces,
            to_move: 0,
            roll: 0,
            extra_roll: false,
            six_counts: [0; 4],
            finished_order: Vec::new(),
            outcome: Outcome::Ongoing,
        }
    }

    pub fn n_seats(&self) -> u8 {
        self.n_seats
    }

    /// Start square for a seat. Two-player games pair opposite starts (1 and 27),
    /// matching the legacy app; three-player uses 1/14/27.
    fn start_square(&self, seat: usize) -> u8 {
        match self.n_seats {
            2 => [1, 27][seat],
            3 => [1, 14, 27][seat],
            _ => START_SQUARE[seat],
        }
    }

    fn note_finished(&mut self, seat: Seat) {
        if !self.finished_order.contains(&seat) {
            self.finished_order.push(seat);
        }
    }

    pub fn roll(&self) -> u8 {
        self.roll
    }

    pub fn extra_roll(&self) -> bool {
        self.extra_roll
    }

    pub fn piece(&self, s: Seat, p: u8) -> PieceState {
        self.pieces[s as usize][p as usize]
    }

    /// Position of pawn `i` (0..n_seats*4) for the board view: board position
    /// 0–51 on track, −1 = in base, 52–55 = home column, 56 = home.
    pub fn pawn_position(&self, i: usize) -> i8 {
        let seat = (i / 4) as Seat;
        let piece = (i % 4) as u8;
        match self.pieces[seat as usize][piece as usize] {
            PieceState::InYard => -1,
            PieceState::OnBoard(sq) => sq as i8,
            PieceState::Finished => HOME_CELL as i8,
        }
    }

    pub fn dice(&self) -> u8 {
        self.roll
    }

    pub fn roll_pending(&self) -> bool {
        self.roll > 0 && self.outcome() == Outcome::Ongoing
    }

    pub fn finished(&self) -> Vec<u8> {
        self.finished_order.iter().map(|&s| s as u8).collect()
    }

    pub fn roll_dice(&mut self, rng: &mut GameRng) -> Result<u8, LudoError> {
        if self.outcome().is_over() {
            return Err(LudoError::GameOver);
        }
        if self.roll != 0 {
            return Err(LudoError::RollPending);
        }
        // A bonus roll is consumed when the player rolls again.
        self.extra_roll = false;
        let value = rng.random_range(1..=6);
        self.roll = value;
        // Three consecutive sixes forfeit the turn outright.
        if self.note_roll(value) {
            self.roll = 0;
            self.to_move = self.next_active(self.to_move);
            return Ok(value);
        }
        // If no pawn can move, the roll resolves now and the turn passes
        // (even on a six — no bonus roll without a move).
        if !self.has_legal_move() {
            self.roll = 0;
            self.to_move = self.next_active(self.to_move);
            self.extra_roll = false;
        }
        Ok(value)
    }

    /// Bookkeeps the consecutive-sixes count for a fresh roll.
    /// Returns true when this was the third consecutive six (turn forfeited).
    fn note_roll(&mut self, value: u8) -> bool {
        let seat = self.to_move as usize;
        if value == 6 {
            self.six_counts[seat] += 1;
            if self.six_counts[seat] >= 3 {
                self.six_counts[seat] = 0;
                return true;
            }
        } else {
            self.six_counts[seat] = 0;
        }
        false
    }

    fn legal_moves_for_roll(&self) -> Vec<LudoMove> {
        if self.outcome().is_over() || self.roll == 0 {
            return Vec::new();
        }
        let seat = self.to_move as usize;
        let mut moves = Vec::new();
        for p in 0..4u8 {
            match self.pieces[seat][p as usize] {
                PieceState::InYard => {
                    if self.roll == 6 {
                        moves.push(LudoMove { piece: p, steps: 6 });
                    }
                }
                PieceState::OnBoard(sq) => {
                    if sq < TRACK {
                        let progress = (sq + TRACK - self.start_square(seat)) % TRACK;
                        let raw = progress as u32 + self.roll as u32;
                        if raw < TRACK as u32 {
                            moves.push(LudoMove { piece: p, steps: self.roll });
                        } else if raw == TRACK as u32 {
                            // enters home column cell 52
                            moves.push(LudoMove { piece: p, steps: self.roll });
                        } else {
                            let into_column = raw - TRACK as u32;
                            let home_cell = 52 + into_column;
                            if home_cell <= HOME_CELL as u32 {
                                moves.push(LudoMove { piece: p, steps: self.roll });
                            }
                        }
                    } else if sq + self.roll <= HOME_CELL {
                        // In the home column pieces step gradually; only finishing needs exact.
                        moves.push(LudoMove { piece: p, steps: self.roll });
                    }
                }
                PieceState::Finished => {}
            }
        }
        moves
    }

    fn opponents_on(&self, seat: usize, square: u8) -> bool {
        (0..self.n_seats as usize).any(|s| {
            s != seat
                && (0..4)
                    .any(|p| matches!(self.pieces[s][p], PieceState::OnBoard(sq) if sq == square))
        })
    }

    pub fn has_legal_move(&self) -> bool {
        !self.legal_moves_for_roll().is_empty()
    }

    pub fn apply_move(&mut self, mv: LudoMove) -> u8 {
        if mv.piece >= 4
            || self.pieces[self.to_move as usize][mv.piece as usize] == PieceState::Finished
        {
            return 0;
        }
        debug_assert!(self.is_legal_move(mv));
        let seat = self.to_move as usize;
        let start = self.start_square(seat);
        let piece = &mut self.pieces[seat][mv.piece as usize];
        let mut captured = 0u8;
        let mut reached_home = false;
        match *piece {
            PieceState::InYard => {
                *piece = PieceState::OnBoard(start);
            }
            PieceState::OnBoard(sq) => {
                if sq < TRACK {
                    let progress = (sq + TRACK - start) % TRACK;
                    let raw = progress as u32 + mv.steps as u32;
                    if raw < TRACK as u32 {
                        let dest = (sq + mv.steps) % TRACK;
                        *piece = PieceState::OnBoard(dest);
                        captured = self.capture_if_unsafe(seat, dest);
                    } else {
                        let into_column = raw - TRACK as u32;
                        let home_cell = 52 + into_column;
                        if home_cell == HOME_CELL as u32 {
                            *piece = PieceState::Finished;
                            reached_home = true;
                        } else {
                            *piece = PieceState::OnBoard(home_cell as u8);
                        }
                    }
                } else {
                    let dest = sq + mv.steps;
                    debug_assert!(dest <= HOME_CELL);
                    if dest == HOME_CELL {
                        *piece = PieceState::Finished;
                        reached_home = true;
                    } else {
                        *piece = PieceState::OnBoard(dest);
                    }
                }
            }
            PieceState::Finished => return 0,
        }
        self.resolve_turn(captured, reached_home);
        captured
    }

    fn capture_if_unsafe(&mut self, seat: usize, square: u8) -> u8 {
        if is_safe(square) {
            return 0;
        }
        // Blockade: any opponent seat with 2+ pieces on the square is safe
        // there — nothing on that square can be captured.
        for s in 0..self.n_seats as usize {
            if s == seat {
                continue;
            }
            let count = (0..4)
                .filter(|&p| matches!(self.pieces[s][p], PieceState::OnBoard(sq) if sq == square))
                .count();
            if count >= 2 {
                return 0;
            }
        }
        let mut captured = 0u8;
        for s in 0..self.n_seats as usize {
            if s == seat {
                continue;
            }
            for p in 0..4 {
                if let PieceState::OnBoard(sq) = self.pieces[s][p] {
                    if sq == square {
                        self.pieces[s][p] = PieceState::InYard;
                        captured += 1;
                    }
                }
            }
        }
        captured
    }

    fn resolve_turn(&mut self, captured: u8, reached_home: bool) {
        let just_six = self.roll == 6;
        self.extra_roll = just_six || captured > 0 || reached_home;
        if self.seat_finished(self.to_move as usize) {
            // A seat that just finished all four is ranked and skipped,
            // even when the finishing move would have earned an extra roll.
            // (Ranking happens here, not per piece reaching home, so
            // `finished_order[0]` is the first seat to finish all four.)
            self.note_finished(self.to_move);
            self.extra_roll = false;
            self.to_move = self.next_active(self.to_move);
        } else if !self.extra_roll {
            self.to_move = self.next_active(self.to_move);
        }
        self.roll = 0;
        self.outcome = self.compute_outcome();
    }

    fn seat_finished(&self, seat: usize) -> bool {
        self.pieces[seat].iter().all(|&st| st == PieceState::Finished)
    }

    /// Next seat after `from` that has not finished all four pieces.
    fn next_active(&self, from: Seat) -> Seat {
        let n = self.n_seats as usize;
        let mut next = (from as usize + 1) % n;
        while next != from as usize && self.seat_finished(next) {
            next = (next + 1) % n;
        }
        next as Seat
    }

    fn compute_outcome(&self) -> Outcome {
        // Rankings: the game continues past each finisher (finished seats
        // are skipped in turn order) and ends when one seat remains
        // unfinished; the first finisher is the winner.
        let active = (0..self.n_seats as usize).filter(|&s| !self.seat_finished(s)).count();
        if active <= 1 && !self.finished_order.is_empty() {
            return Outcome::Won(self.finished_order[0]);
        }
        Outcome::Ongoing
    }
}

impl Rules for Ludo {
    type Move = LudoMove;

    fn seats(&self) -> u8 {
        self.n_seats
    }

    fn to_move(&self) -> Seat {
        self.to_move
    }

    fn legal_moves(&self, out: &mut Vec<LudoMove>) {
        out.extend(self.legal_moves_for_roll());
    }

    fn apply(&mut self, mv: LudoMove) {
        if mv.piece == PASSED_ROLL_PIECE {
            debug_assert_eq!(self.roll, 0);
            debug_assert!((1..=6).contains(&mv.steps));
            // Replay of a resolved roll (no legal move, or a forfeiting
            // third six): bookkeep the six count, then pass the turn.
            self.note_roll(mv.steps);
            self.extra_roll = false;
            self.to_move = self.next_active(self.to_move);
            self.outcome = self.compute_outcome();
            return;
        }
        if mv.piece >= 4
            || self.pieces[self.to_move as usize][mv.piece as usize] == PieceState::Finished
        {
            return;
        }
        // Persist the die value in each pawn move so undo/replay can rebuild
        // the pending roll without a separate nondeterministic history entry.
        if self.roll == 0 {
            self.roll = mv.steps;
            self.note_roll(mv.steps);
        }
        self.apply_move(mv);
    }

    fn outcome(&self) -> Outcome {
        self.outcome
    }

    fn is_legal(&self, mv: LudoMove) -> bool {
        if self.outcome().is_over()
            || self.roll == 0
            || mv.piece >= 4
            || mv.steps < 1
            || mv.steps > 6
        {
            return false;
        }
        self.legal_moves_for_roll().contains(&mv)
    }

    fn move_squares(&self, mv: LudoMove) -> Vec<u8> {
        vec![mv.piece]
    }

    fn roll_online(&mut self, rng: &mut crate::rng::GameRng) -> Option<u8> {
        self.roll_dice(rng).ok()
    }

    fn encode_move(&self, mv: LudoMove) -> u32 {
        mv.code()
    }

    fn decode_move(&self, code: u32) -> Option<LudoMove> {
        let piece = (code & 0xFF) as u8;
        let steps = ((code >> 8) & 0xFF) as u8;
        if (piece < 4 || piece == PASSED_ROLL_PIECE) && steps >= 1 && steps <= 6 {
            Some(LudoMove { piece, steps })
        } else {
            None
        }
    }
}

impl AiPlayer for Ludo {
    fn choose_move(&self, difficulty: Difficulty, rng: &mut GameRng) -> LudoMove {
        let mut legal = Vec::new();
        self.legal_moves(&mut legal);
        if legal.is_empty() {
            return LudoMove { piece: 0, steps: 0 };
        }
        let hard = difficulty == Difficulty::Hard;
        let best = legal
            .iter()
            .max_by_key(|m| {
                (
                    self.move_score(self.to_move as usize, **m, hard),
                    self.travelled(self.to_move, m.piece),
                )
            })
            .copied()
            .unwrap_or(legal[0]);
        match difficulty {
            Difficulty::Easy => {
                if rng.random_range(0..3) == 0 {
                    legal[rng.random_range(0..legal.len())]
                } else {
                    best
                }
            }
            _ => best,
        }
    }
}

impl Ludo {
    fn travelled(&self, seat: Seat, piece: u8) -> u32 {
        match self.pieces[seat as usize][piece as usize] {
            PieceState::Finished => 1000,
            PieceState::OnBoard(sq) if sq < TRACK => {
                1 + ((sq + TRACK - self.start_square(seat as usize)) % TRACK) as u32
            }
            PieceState::OnBoard(sq) => 52 + (sq - TRACK) as u32,
            PieceState::InYard => 0,
        }
    }

    pub fn is_legal_move(&self, mv: LudoMove) -> bool {
        self.is_legal(mv)
    }

    /// Destination cell after `mv` (56 = finished), plus capture/safety/danger scoring.
    /// Hard additionally avoids squares an opponent can capture within one roll.
    fn move_score(&self, seat: usize, mv: LudoMove, hard: bool) -> i32 {
        let mut score = (self.travelled(seat as Seat, mv.piece) / 16) as i32;
        let dest: u16 = match self.pieces[seat][mv.piece as usize] {
            PieceState::InYard => {
                score += 30;
                self.start_square(seat) as u16
            }
            PieceState::OnBoard(sq) if sq < TRACK => {
                let progress =
                    (sq as u16 + TRACK as u16 - self.start_square(seat) as u16) % TRACK as u16;
                let raw = progress + mv.steps as u16;
                if raw < TRACK as u16 {
                    ((sq as u16 + mv.steps as u16) % TRACK as u16)
                } else {
                    // Home column/finish: progress 52..=56. (Was
                    // (TRACK-1)+raw = 103..108, so the finish bonus never fired
                    // for pawns entering the home column from the track.)
                    raw.min(HOME_CELL as u16)
                }
            }
            PieceState::OnBoard(sq) => sq as u16 + mv.steps as u16,
            PieceState::Finished => return score,
        };
        if dest == HOME_CELL as u16 {
            score += 100;
        } else if dest < TRACK as u16 {
            let d = dest as u8;
            if is_safe(d) {
                score += 20;
            } else {
                if self.opponents_on(seat, d) {
                    score += 50; // capture
                }
                if hard {
                    let danger = (0..self.n_seats as usize).any(|s| {
                        s != seat
                            && (0..4).any(|p| {
                                matches!(self.pieces[s][p], PieceState::OnBoard(o) if o < TRACK && {
                                    let dist = (d as u16 + TRACK as u16 - o as u16) % TRACK as u16;
                                    (1..=6).contains(&dist)
                                })
                            })
                    });
                    if danger {
                        score -= 40;
                    }
                }
            }
        }
        score
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::rng::seeded;
    use crate::session::{SeatKind, Session};

    #[test]
    fn only_a_six_leaves_home() {
        let g = Ludo::new(4);
        let mut gg = g.clone();
        gg.roll = 5;
        let mut moves = Vec::new();
        gg.legal_moves(&mut moves);
        assert!(moves.is_empty());
        gg.roll = 6;
        let mut moves = Vec::new();
        gg.legal_moves(&mut moves);
        assert_eq!(moves.len(), 4);
    }

    #[test]
    fn capturing_sends_opponent_home() {
        let mut g = Ludo::new(4);
        // Put seat 0's piece on square 5, seat 1's piece on landing square 6.
        g.pieces[0][0] = PieceState::OnBoard(5);
        g.pieces[1][0] = PieceState::OnBoard(6);
        g.to_move = 0;
        g.roll = 1;
        let m = LudoMove { piece: 0, steps: 1 };
        assert!(g.is_legal_move(m));
        let cap = g.apply_move(m);
        assert_eq!(cap, 1, "captured one opponent");
        assert_eq!(g.piece(1, 0), PieceState::InYard);
        assert_eq!(g.piece(0, 0), PieceState::OnBoard(6));
    }

    #[test]
    fn safe_squares_cannot_be_captured() {
        // Landing on an occupied safe square is legal; the opponent is not captured.
        let mut g = Ludo::new(4);
        g.pieces[0][0] = PieceState::OnBoard(8);
        g.pieces[1][0] = PieceState::OnBoard(9);
        g.to_move = 0;
        g.roll = 1;
        let m = LudoMove { piece: 0, steps: 1 };
        assert!(g.is_legal_move(m));
        let cap = g.apply_move(m);
        assert_eq!(cap, 0);
        assert_eq!(g.piece(1, 0), PieceState::OnBoard(9));
        assert_eq!(g.piece(0, 0), PieceState::OnBoard(9));
    }

    #[test]
    fn home_column_steps_gradually() {
        // A pawn in the home column steps cell by cell; only the final step needs an exact roll.
        let mut g = Ludo::new(4);
        g.pieces[0][0] = PieceState::OnBoard(52);
        g.to_move = 0;
        g.roll = 1;
        let m = LudoMove { piece: 0, steps: 1 };
        assert!(g.is_legal_move(m), "52->53 must be legal");
        g.apply_move(m);
        assert_eq!(g.piece(0, 0), PieceState::OnBoard(53));
        // 54 -> 55 likewise.
        let mut g = Ludo::new(4);
        g.pieces[0][0] = PieceState::OnBoard(54);
        g.to_move = 0;
        g.roll = 1;
        assert!(g.is_legal_move(LudoMove { piece: 0, steps: 1 }));
        g.apply_move(LudoMove { piece: 0, steps: 1 });
        assert_eq!(g.piece(0, 0), PieceState::OnBoard(55));
    }

    #[test]
    fn stacking_and_yard_exit_onto_own_pawn_allowed() {
        let mut g = Ludo::new(4);
        g.pieces[0][0] = PieceState::OnBoard(3);
        g.pieces[0][1] = PieceState::OnBoard(5);
        g.to_move = 0;
        g.roll = 2;
        assert!(
            g.is_legal_move(LudoMove { piece: 0, steps: 2 }),
            "stacking on own pawn must be legal"
        );
        // Yard exit onto own pawn sitting on the start square.
        let mut g = Ludo::new(4);
        g.pieces[0][0] = PieceState::OnBoard(START_SQUARE[0]);
        g.to_move = 0;
        g.roll = 6;
        assert!(g.is_legal_move(LudoMove { piece: 1, steps: 6 }));
    }

    #[test]
    fn two_player_uses_opposite_starts() {
        // RN 2P pairing: Red (start 1) vs Yellow (start 27), not adjacent Green (14).
        let mut g = Ludo::new(2);
        g.to_move = 1;
        g.roll = 6;
        assert!(g.is_legal_move(LudoMove { piece: 0, steps: 6 }));
        g.apply_move(LudoMove { piece: 0, steps: 6 });
        assert_eq!(g.piece(1, 0), PieceState::OnBoard(27));
    }

    #[test]
    fn pass_move_round_trips_through_codes() {
        let g = Ludo::new(2);
        let pass = LudoMove { piece: PASSED_ROLL_PIECE, steps: 5 };
        assert_eq!(g.decode_move(g.encode_move(pass)), Some(pass));
    }

    #[test]
    fn ai_does_not_panic_without_legal_moves() {
        let g = Ludo::new(4); // roll == 0: no legal moves
        let _ = g.choose_move(Difficulty::Hard, &mut seeded(5));
        let _ = g.choose_move(Difficulty::Easy, &mut seeded(5));
    }

    #[test]
    fn hard_ai_prefers_capture_over_furthest() {
        // Pawn 0 travelled furthest but cannot capture; pawn 1 captures. Hard must pick pawn 1.
        let mut g = Ludo::new(4);
        g.pieces[0][0] = PieceState::OnBoard(10);
        g.pieces[0][1] = PieceState::OnBoard(3);
        g.pieces[1][0] = PieceState::OnBoard(4);
        g.to_move = 0;
        g.roll = 1;
        let m = g.choose_move(Difficulty::Hard, &mut seeded(5));
        assert_eq!(m.piece, 1, "Hard should take the capture");
    }

    #[test]
    fn hard_avoids_danger_medium_takes_furthest() {
        // Pawn 0 (furthest) lands 6 ahead of an opponent (danger). Pawn 1 lands safe from danger.
        // Medium (no danger term) keeps furthest; Hard avoids danger.
        let mut g = Ludo::new(4);
        g.pieces[0][0] = PieceState::OnBoard(20); // dest 21, opponent at 15 is 6 behind
        g.pieces[0][1] = PieceState::OnBoard(3); // dest 4, no opponent behind
        g.pieces[1][0] = PieceState::OnBoard(15);
        g.to_move = 0;
        g.roll = 1;
        let med = g.choose_move(Difficulty::Medium, &mut seeded(5));
        let hard = g.choose_move(Difficulty::Hard, &mut seeded(5));
        assert_eq!(med.piece, 0, "Medium keeps furthest pawn");
        assert_eq!(hard.piece, 1, "Hard avoids the danger square");
    }

    #[test]
    fn exact_roll_needed_to_finish() {
        let mut g = Ludo::new(4);
        g.pieces[0][0] = PieceState::OnBoard(55);
        g.to_move = 0;
        g.roll = 2;
        assert!(!g.is_legal_move(LudoMove { piece: 0, steps: 2 }));
        g.roll = 1;
        assert!(g.is_legal_move(LudoMove { piece: 0, steps: 1 }));
        g.apply_move(LudoMove { piece: 0, steps: 1 });
        assert_eq!(g.piece(0, 0), PieceState::Finished);
    }

    #[test]
    fn track_entry_finish_scores_finish_bonus() {
        // Regression: a pawn finishing directly from the track (progress 51,
        // roll 5) must score the +100 finish bonus.
        let mut g = Ludo::new(4);
        g.pieces[0][0] = PieceState::OnBoard(0); // seat 0 starts on square 1: progress 51
        let score = g.move_score(0, LudoMove { piece: 0, steps: 5 }, true);
        assert_eq!(score, 3 + 100); // travelled/16 = 3, plus finish bonus
    }

    #[test]
    fn six_grants_extra_roll() {
        let mut g = Ludo::new(4);
        g.to_move = 0;
        g.roll = 6;
        g.apply_move(LudoMove { piece: 0, steps: 6 });
        assert!(g.extra_roll());
        assert_eq!(g.to_move, 0);
    }

    #[test]
    fn first_to_bring_all_home_wins() {
        // Rankings: one finisher does not end a 4-player game; the game
        // ends when a single seat remains unfinished, first finisher wins.
        let mut g = Ludo::new(4);
        for seat in 0..3 {
            for p in 0..4 {
                g.pieces[seat][p] = PieceState::Finished;
            }
            g.note_finished(seat as Seat);
            if seat < 2 {
                assert_eq!(
                    g.compute_outcome(),
                    Outcome::Ongoing,
                    "seat {seat} done, game continues"
                );
            }
        }
        // Three seats finished, one remains: game over, first finisher wins.
        assert_eq!(g.compute_outcome(), Outcome::Won(0));
        // Two-player: first finisher ends the game immediately.
        let mut g2 = Ludo::new(2);
        for p in 0..4 {
            g2.pieces[0][p] = PieceState::Finished;
        }
        g2.note_finished(0);
        assert_eq!(g2.compute_outcome(), Outcome::Won(0));
    }

    #[test]
    fn winner_is_first_to_finish_all_four_not_first_piece_home() {
        // Seat 0 homes a single piece first; that alone must not rank it.
        // Seat 1 then finishes all four and, in a two-player game, wins.
        let mut g = Ludo::new(2);
        g.pieces[0][0] = PieceState::OnBoard(55);
        g.to_move = 0;
        g.roll = 1;
        g.apply_move(LudoMove { piece: 0, steps: 1 });
        assert_eq!(g.piece(0, 0), PieceState::Finished);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert!(
            g.finished().is_empty(),
            "one home piece is not a ranking finish: {:?}",
            g.finished()
        );

        for p in 0..3 {
            g.pieces[1][p] = PieceState::Finished;
        }
        g.pieces[1][3] = PieceState::OnBoard(55);
        g.to_move = 1;
        g.roll = 1;
        g.apply_move(LudoMove { piece: 3, steps: 1 });
        assert_eq!(g.piece(1, 3), PieceState::Finished);
        assert_eq!(g.finished(), vec![1]);
        assert_eq!(g.outcome(), Outcome::Won(1), "first to bring all four home wins");
    }

    #[test]
    fn finished_seats_are_skipped_in_turn_order() {
        let mut g = Ludo::new(4);
        for p in 0..4 {
            g.pieces[0][p] = PieceState::Finished;
        }
        g.note_finished(0);
        g.to_move = 3;
        // A passed roll from seat 3 wraps past finished seat 0 to seat 1.
        g.apply(LudoMove { piece: PASSED_ROLL_PIECE, steps: 5 });
        assert_eq!(g.to_move(), 1);
    }

    #[test]
    fn if_only_one_piece_can_move_it_moves_automatically() {
        let mut g = Ludo::new(4);
        g.pieces[0][0] = PieceState::OnBoard(3);
        g.pieces[0][1] = PieceState::InYard;
        g.pieces[0][2] = PieceState::InYard;
        g.pieces[0][3] = PieceState::InYard;
        g.to_move = 0;
        g.roll = 1;
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert_eq!(moves.len(), 1);
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = Ludo::new(4);
        for p in 0..4u8 {
            for s in 1..=6u8 {
                let m = LudoMove { piece: p, steps: s };
                assert_eq!(g.decode_move(g.encode_move(m)), Some(m));
            }
        }
    }

    #[test]
    fn applying_move_for_finished_piece_is_a_noop() {
        // Via the Rules::apply entry point, including a fresh state with no
        // pending roll: the illegal move must not panic or mutate anything.
        let mut g = Ludo::new(4);
        g.pieces[0][0] = PieceState::Finished;
        g.to_move = 0;
        let mv = LudoMove { piece: 0, steps: 1 };
        assert!(!g.is_legal_move(mv));
        let before = g.clone();
        g.apply(mv);
        assert_eq!(g, before, "apply of a finished pawn's move leaves state unchanged");

        // The direct pub apply_move path with a pending roll is a no-op too.
        let mut g = Ludo::new(4);
        g.pieces[0][0] = PieceState::Finished;
        g.to_move = 0;
        g.roll = 1;
        let before = g.clone();
        assert_eq!(g.apply_move(mv), 0);
        assert_eq!(g, before, "apply_move of a finished pawn leaves state unchanged");
    }

    #[test]
    fn ai_picks_furthest_piece() {
        let mut g = Ludo::new(4);
        g.pieces[0][0] = PieceState::OnBoard(10);
        g.pieces[0][1] = PieceState::OnBoard(3);
        g.to_move = 0;
        g.roll = 1;
        let m = g.choose_move(Difficulty::Hard, &mut seeded(5));
        assert_eq!(m.piece, 0);
    }

    fn find_seed_for_rolls(want: &[u8]) -> u64 {
        for seed in 0..100_000u64 {
            let mut rng = seeded(seed);
            if want.iter().all(|&w| rng.random_range(1..=6) == w) {
                return seed;
            }
        }
        panic!("no seed produces {want:?}");
    }

    #[test]
    fn three_consecutive_sixes_forfeit_the_turn() {
        let mut rng = seeded(find_seed_for_rolls(&[6, 6, 6]));
        let mut g = Ludo::new(4);
        assert_eq!(g.roll_dice(&mut rng), Ok(6));
        g.apply_move(LudoMove { piece: 0, steps: 6 });
        assert_eq!(g.to_move(), 0, "first six grants extra roll");
        assert_eq!(g.roll_dice(&mut rng), Ok(6));
        g.apply_move(LudoMove { piece: 1, steps: 6 });
        assert_eq!(g.to_move(), 0, "second six grants extra roll");
        assert_eq!(g.six_counts[0], 2);
        assert_eq!(g.roll_dice(&mut rng), Ok(6));
        assert_eq!(g.roll, 0, "third six is not played");
        assert_eq!(g.to_move(), 1, "turn forfeits to the next seat");
        assert_eq!(g.six_counts[0], 0, "count resets after the forfeit");
    }

    #[test]
    fn blockade_of_two_cannot_be_captured() {
        let mut g = Ludo::new(4);
        g.pieces[0][0] = PieceState::OnBoard(5);
        g.pieces[1][0] = PieceState::OnBoard(6);
        g.pieces[1][1] = PieceState::OnBoard(6);
        g.to_move = 0;
        g.roll = 1;
        let captured = g.apply_move(LudoMove { piece: 0, steps: 1 });
        assert_eq!(captured, 0, "blockade is immune to capture");
        assert_eq!(g.piece(1, 0), PieceState::OnBoard(6));
        assert_eq!(g.piece(1, 1), PieceState::OnBoard(6));
        assert_eq!(g.piece(0, 0), PieceState::OnBoard(6));
    }

    #[test]
    fn six_with_no_legal_move_passes_turn() {
        // All four pawns in the home column need exact rolls <= 4.
        let mut g = Ludo::new(4);
        for (p, sq) in [(0, 55), (1, 54), (2, 53), (3, 52)] {
            g.pieces[0][p] = PieceState::OnBoard(sq);
        }
        let mut rng = seeded(find_seed_for_rolls(&[6]));
        assert_eq!(g.roll_dice(&mut rng), Ok(6));
        assert_eq!(g.roll, 0);
        assert_eq!(g.to_move(), 1, "no-move six passes (no bonus roll)");
        assert_eq!(g.six_counts[0], 1, "the six still counts for next time");
    }

    #[test]
    fn session_ai_and_turns() {
        let s =
            Session::new(Ludo::new(2), vec![SeatKind::Human, SeatKind::Ai(Difficulty::Easy)], 7);
        assert_eq!(s.to_move(), 0);
        assert!(!s.ai_to_move());
    }

    #[test]
    fn ai_turn_stops_before_the_next_ai_seat() {
        let ai = SeatKind::Ai(Difficulty::Easy);
        let mut session =
            Session::new(Ludo::new(4), vec![ai, ai, ai, SeatKind::Human], 7);

        for expected_seat in 1..=3 {
            assert!(session.ai_to_move());
            session.play_ludo_ai();
            assert_eq!(session.to_move(), expected_seat);
            assert_eq!(session.ai_to_move(), expected_seat < 3);
        }
    }
}
