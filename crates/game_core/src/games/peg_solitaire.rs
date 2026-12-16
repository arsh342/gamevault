//! Peg Solitaire: jump pegs over adjacent pegs into empty holes, removing
//! the jumped peg, until one peg remains — or no jump is left.
//!
//! # Board (English / cross board, 33 holes)
//! A 7×7 lattice `(row, col)`, 0-based, minus the four 2×2 corners:
//! rows 0, 1, 5, 6 have valid cols 2–4; rows 2, 3, 4 have cols 0–6.
//! (33 holes is the English board; the triangular board has 15 holes.)
//! Hole indices 0–32 are row-major over valid cells only, so the centre
//! `(3, 3)` is hole [`CENTRE_HOLE`] (16) — the initial empty hole.
//!
//! # Rules
//! A jump `(from, to)` is legal iff `from` holds a peg, `to` is a valid
//! empty hole exactly two cells away in the same row or column, and the
//! midpoint hole holds a peg. Applying it clears `from` and the midpoint
//! and sets `to` (one peg fewer per jump). Leaving any single peg wins —
//! the classic "finish in the centre" is not required. Being stuck with
//! more than one peg loses.
//!
//! # Solo shape
//! A 1-seat `Rules` game (Hanoi/Hangman precedent): `to_move() == 0`
//! always, `Won(0)` / `Lost(0)`, never a draw, and no `AiPlayer`.
//! `fresh_state` ignores the seed (fixed start), so session undo/restart
//! rebuilds by replaying the move log exactly.
//!
//! # Moves
//! [`Rules::Move`] is a packed `u16` code: `from * 33 + to`, where `from`
//! and `to` are hole indices (0–32). [`Rules::move_squares`] is `[from, to]`.

use crate::rules::{Outcome, Rules, Seat};

/// Number of holes on the English board.
pub const HOLE_COUNT: usize = 33;

/// Side of the square lattice the holes sit on (7×7 minus the corners).
pub const GRID_SIZE: u8 = 7;

/// The centre hole `(3, 3)`: starts empty, the iconically best finish.
pub const CENTRE_HOLE: u8 = 16;

/// `(row, col)` of every hole, by hole index (row-major over valid cells).
pub const HOLE_COORD: [(u8, u8); HOLE_COUNT] = [
    (0, 2),
    (0, 3),
    (0, 4), //
    (1, 2),
    (1, 3),
    (1, 4), //
    (2, 0),
    (2, 1),
    (2, 2),
    (2, 3),
    (2, 4),
    (2, 5),
    (2, 6), //
    (3, 0),
    (3, 1),
    (3, 2),
    (3, 3),
    (3, 4),
    (3, 5),
    (3, 6), //
    (4, 0),
    (4, 1),
    (4, 2),
    (4, 3),
    (4, 4),
    (4, 5),
    (4, 6), //
    (5, 2),
    (5, 3),
    (5, 4), //
    (6, 2),
    (6, 3),
    (6, 4),
];

/// Hole index at `row * 7 + col`, or −1 for the 2×2 corner cells that
/// are not holes.
pub const COORD_TO_HOLE: [i8; 49] = [
    -1, -1, 0, 1, 2, -1, -1, //
    -1, -1, 3, 4, 5, -1, -1, //
    6, 7, 8, 9, 10, 11, 12, //
    13, 14, 15, 16, 17, 18, 19, //
    20, 21, 22, 23, 24, 25, 26, //
    -1, -1, 27, 28, 29, -1, -1, //
    -1, -1, 30, 31, 32, -1, -1,
];

/// Packs a jump into its move code: `from * 33 + to`.
const fn encode_jump(from: u8, to: u8) -> u16 {
    from as u16 * HOLE_COUNT as u16 + to as u16
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub struct PegSolitaire {
    /// `pegs[hole]` is true while a peg sits in that hole.
    pegs: [bool; HOLE_COUNT],
}

impl Default for PegSolitaire {
    fn default() -> Self {
        Self::new()
    }
}

impl PegSolitaire {
    /// The initial position: every hole filled except the centre (16).
    pub fn new() -> Self {
        let mut pegs = [true; HOLE_COUNT];
        pegs[CENTRE_HOLE as usize] = false;
        Self { pegs }
    }

    /// Whether `hole` is one of the 33 holes (every index 0–32 is).
    pub fn is_valid_hole(&self, hole: u8) -> bool {
        (hole as usize) < HOLE_COUNT
    }

    /// Whether a peg sits in `hole` (false for out-of-range holes).
    pub fn has_peg(&self, hole: u8) -> bool {
        self.is_valid_hole(hole) && self.pegs[hole as usize]
    }

    /// The pegs, by hole index.
    pub fn pegs(&self) -> [bool; HOLE_COUNT] {
        self.pegs
    }

    /// Pegs remaining. Jumps made so far are `32 - pegs_left()`.
    pub fn pegs_left(&self) -> u8 {
        self.pegs.iter().filter(|&&p| p).count() as u8
    }

    /// `(row, col)` of `hole`. Out-of-range holes return `(0, 0)`, which
    /// is not a hole; callers walking the board pass indices 0–32.
    pub fn coord_of(&self, hole: u8) -> (u8, u8) {
        if self.is_valid_hole(hole) { HOLE_COORD[hole as usize] } else { (0, 0) }
    }

    /// The hole at `(row, col)`, or `None` for a corner cell or any
    /// coordinate outside the 7×7 lattice.
    pub fn hole_at(&self, row: u8, col: u8) -> Option<u8> {
        if row >= GRID_SIZE || col >= GRID_SIZE {
            return None;
        }
        let hole = COORD_TO_HOLE[(row * GRID_SIZE + col) as usize];
        (hole >= 0).then_some(hole as u8)
    }

    /// Every legal jump starting at `from` (empty when `from` holds no
    /// peg, is out of range, or the game is over).
    pub fn legal_moves_for(&self, from: u8) -> Vec<u16> {
        if self.outcome().is_over() {
            return Vec::new();
        }
        self.jumps_from(from)
    }

    /// The midpoint hole of a same-row/column jump two apart, if the
    /// endpoints are valid holes in that relation at all.
    fn midpoint_hole(&self, from: u8, to: u8) -> Option<u8> {
        let (fr, fc) = HOLE_COORD.get(from as usize).copied()?;
        let (tr, tc) = HOLE_COORD.get(to as usize).copied()?;
        if fr == tr && fc.abs_diff(tc) == 2 {
            self.hole_at(fr, (fc + tc) / 2)
        } else if fc == tc && fr.abs_diff(tr) == 2 {
            self.hole_at((fr + tr) / 2, fc)
        } else {
            None
        }
    }

    /// Jump legality ignoring the game-over check (`outcome` needs a
    /// game-over-free predicate to decide `Lost` without recursing).
    fn can_jump(&self, from: u8, to: u8) -> bool {
        if !self.is_valid_hole(from) || !self.is_valid_hole(to) || from == to {
            return false;
        }
        if !self.has_peg(from) || self.has_peg(to) {
            return false;
        }
        self.midpoint_hole(from, to).is_some_and(|mid| self.has_peg(mid))
    }

    /// All jumps from `from`, ignoring the game-over check.
    fn jumps_from(&self, from: u8) -> Vec<u16> {
        if !self.is_valid_hole(from) || !self.has_peg(from) {
            return Vec::new();
        }
        let (row, col) = self.coord_of(from);
        let mut moves = Vec::new();
        for dir in [(0i16, -2i16), (0, 2), (-2, 0), (2, 0)] {
            let dest_row = row as i16 + dir.0;
            let dest_col = col as i16 + dir.1;
            if dest_row < 0 || dest_col < 0 {
                continue;
            }
            let Some(to) = self.hole_at(dest_row as u8, dest_col as u8) else {
                continue;
            };
            if self.can_jump(from, to) {
                moves.push(encode_jump(from, to));
            }
        }
        moves
    }

    fn has_any_jump(&self) -> bool {
        (0..HOLE_COUNT as u8).any(|from| !self.jumps_from(from).is_empty())
    }
}

impl Rules for PegSolitaire {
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
        for from in 0..HOLE_COUNT as u8 {
            out.extend(self.jumps_from(from));
        }
    }

    fn apply(&mut self, mv: u16) {
        if self.outcome().is_over() {
            return;
        }
        let from = mv / HOLE_COUNT as u16;
        let to = mv % HOLE_COUNT as u16;
        if from >= HOLE_COUNT as u16 || to >= HOLE_COUNT as u16 {
            return;
        }
        let (from, to) = (from as u8, to as u8);
        if !self.can_jump(from, to) {
            return;
        }
        debug_assert!(self.is_legal(mv), "illegal peg solitaire jump {from}->{to} in {self:?}");
        let mid = self.midpoint_hole(from, to).expect("can_jump implies a midpoint hole");
        self.pegs[from as usize] = false;
        self.pegs[mid as usize] = false;
        self.pegs[to as usize] = true;
    }

    fn fresh_state(&self, _seed: u64, _games_started: u64) -> Self {
        Self::new()
    }

    fn outcome(&self) -> Outcome {
        let left = self.pegs_left();
        if left == 1 {
            Outcome::Won(0)
        } else if left > 1 && !self.has_any_jump() {
            Outcome::Lost(0)
        } else {
            Outcome::Ongoing
        }
    }

    fn is_legal(&self, mv: u16) -> bool {
        let from = mv / HOLE_COUNT as u16;
        let to = mv % HOLE_COUNT as u16;
        if from >= HOLE_COUNT as u16 || to >= HOLE_COUNT as u16 {
            return false;
        }
        !self.outcome().is_over() && self.can_jump(from as u8, to as u8)
    }

    fn encode_move(&self, mv: u16) -> u32 {
        mv as u32
    }

    fn decode_move(&self, code: u32) -> Option<u16> {
        let from = code / HOLE_COUNT as u32;
        let to = code % HOLE_COUNT as u32;
        if from < HOLE_COUNT as u32 && to < HOLE_COUNT as u32 {
            Some((from * HOLE_COUNT as u32 + to) as u16)
        } else {
            None
        }
    }

    fn move_squares(&self, mv: u16) -> Vec<u8> {
        let from = mv / HOLE_COUNT as u16;
        let to = mv % HOLE_COUNT as u16;
        if from >= HOLE_COUNT as u16 || to >= HOLE_COUNT as u16 {
            return Vec::new();
        }
        vec![from as u8, to as u8]
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn code(from: u8, to: u8) -> u16 {
        encode_jump(from, to)
    }

    fn legal(g: &PegSolitaire) -> Vec<u16> {
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        moves
    }

    /// A position with pegs only in the given holes.
    fn with_pegs(holes: &[u8]) -> PegSolitaire {
        let mut pegs = [false; HOLE_COUNT];
        for &hole in holes {
            pegs[hole as usize] = true;
        }
        PegSolitaire { pegs }
    }

    #[test]
    fn board_has_33_holes_and_centre_starts_empty() {
        let g = PegSolitaire::new();
        assert_eq!(g.seats(), 1);
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.pegs_left(), 32);
        assert!(!g.has_peg(CENTRE_HOLE), "centre starts empty");
        assert_eq!(g.coord_of(CENTRE_HOLE), (3, 3));
        assert_eq!(g.hole_at(3, 3), Some(CENTRE_HOLE));
        assert_eq!(g.outcome(), Outcome::Ongoing);

        // The literal tables agree with the defining rule for all 49
        // coordinates: rows 0,1,5,6 have cols 2-4, rows 2,3,4 all cols.
        let row_widths = [3usize, 3, 7, 7, 7, 3, 3];
        for row in 0..7u8 {
            let mut next_hole =
                HOLE_COORD.iter().position(|&(r, _)| r == row).expect("every row has holes");
            for col in 0..7u8 {
                let valid = (2..=4).contains(&col) || (2..=4).contains(&row);
                let expected = if valid {
                    let hole = next_hole as u8;
                    next_hole += 1;
                    Some(hole)
                } else {
                    None
                };
                assert_eq!(g.hole_at(row, col), expected, "hole at ({row},{col})");
                assert_eq!(
                    COORD_TO_HOLE[(row * 7 + col) as usize],
                    expected.map_or(-1, |hole| hole as i8),
                    "table entry at ({row},{col})"
                );
            }
        }
        assert_eq!(HOLE_COORD.len(), 33);
        for (hole, &(row, col)) in HOLE_COORD.iter().enumerate() {
            assert_eq!(g.hole_at(row, col), Some(hole as u8), "coord_of inverse");
            assert_eq!(g.coord_of(hole as u8), (row, col));
            assert!(g.is_valid_hole(hole as u8));
        }
        assert!(!g.is_valid_hole(33));
        assert_eq!(g.hole_at(0, 0), None, "corner cells are not holes");
        assert_eq!(g.hole_at(7, 3), None, "off the lattice");
        assert!(!g.has_peg(33), "out of range has no peg");
        assert_eq!(row_widths.iter().sum::<usize>(), 33, "row widths 3,3,7,7,7,3,3");
    }

    #[test]
    fn initial_moves_are_the_four_centre_jumps() {
        let g = PegSolitaire::new();
        // (3,1)=14, (3,5)=18, (1,3)=4, (5,3)=28 all jump into centre 16.
        let mut moves = legal(&g);
        moves.sort_unstable();
        let mut expected = vec![code(14, 16), code(18, 16), code(4, 16), code(28, 16)];
        expected.sort_unstable();
        assert_eq!(moves, expected);
        assert_eq!(g.legal_moves_for(14), vec![code(14, 16)]);
        assert!(g.legal_moves_for(16).is_empty(), "empty hole cannot jump");
        assert!(g.legal_moves_for(0).is_empty(), "no jump starts at hole 0");
        assert!(g.legal_moves_for(33).is_empty());
    }

    #[test]
    fn jump_removes_jumped_peg_and_moves() {
        let mut g = PegSolitaire::new();
        let mv = code(14, 16);
        assert!(g.is_legal(mv));
        assert_eq!(g.move_squares(mv), vec![14, 16]);
        g.apply(mv);
        assert_eq!(g.pegs_left(), 31);
        assert!(!g.has_peg(14), "the jumping peg leaves its hole");
        assert!(!g.has_peg(15), "the jumped peg at the midpoint is removed");
        assert!(g.has_peg(16), "the peg lands in the destination");
        assert_eq!(g.outcome(), Outcome::Ongoing);
        // 17 -> 15 (midpoint 16) is now available; 18 -> 16 no longer is.
        assert!(g.is_legal(code(17, 15)));
        assert!(!g.is_legal(code(18, 16)));
    }

    #[test]
    fn cannot_jump_empty_midpoint_or_occupied_dest_or_diagonally() {
        // Empty midpoint: 14 -> 16 is blocked (15 empty) even though the
        // board is ongoing via 18 -> 16 (midpoint 17).
        let g = with_pegs(&[14, 17, 18]);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert!(!g.is_legal(code(14, 16)), "midpoint 15 is empty");
        assert!(g.is_legal(code(18, 16)), "same shape with a midpoint jumps");

        // Occupied destination: the midpoint peg is fine, the landing
        // hole is not.
        let g = with_pegs(&[14, 15, 16]);
        assert!(!g.is_legal(code(14, 16)), "destination 16 is occupied");

        // Adjacent (distance 1) and same-hole codes are not jumps.
        let g = with_pegs(&[14, 15]);
        assert!(!g.is_legal(code(14, 15)), "distance 1 does not jump");
        assert!(!g.is_legal(code(14, 14)), "from == to does not jump");

        // Diagonal two-away with the diagonal midpoint filled; the board
        // stays ongoing via 17 -> 19 so only the diagonal rule blocks it.
        // Every orthogonal midpoint of 8 (3, 7, 9, 15) is empty, so 8 has
        // no orthogonal jump either.
        let g = with_pegs(&[8, 16, 17, 18]); // (2,2), (3,3), (3,4), (3,5); dest (4,4)=24 empty
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert!(!g.is_legal(code(8, 24)), "diagonals never jump");
        assert!(g.legal_moves_for(8).is_empty());

        // Out-of-range and empty source holes.
        let g = PegSolitaire::new();
        assert!(!g.is_legal(code(16, 14)), "empty source cannot jump");
        assert!(!g.is_legal(33 * 33), "from = 33 is out of range");

        // Applying an illegal move is a harmless no-op.
        let mut g = with_pegs(&[14, 17, 18]);
        let before = g;
        g.apply(code(14, 16));
        assert_eq!(g, before);
    }

    #[test]
    fn no_diagonal_adjacency_in_move_generation() {
        // Pegs at (2,2)=8, (3,3)=16, (4,4)=24: a diagonal line. No
        // orthogonal jump exists, so the board is dead despite every
        // peg touching another diagonally.
        let g = with_pegs(&[8, 16, 24]);
        assert!(legal(&g).is_empty(), "diagonal neighbours generate no moves");
        assert_eq!(g.outcome(), Outcome::Lost(0));
    }

    #[test]
    fn single_peg_anywhere_wins() {
        for hole in [0u8, 16, 32, 7] {
            let g = with_pegs(&[hole]);
            assert_eq!(g.pegs_left(), 1);
            assert_eq!(g.outcome(), Outcome::Won(0), "one peg at {hole} wins");
            assert!(legal(&g).is_empty(), "no moves after a win");
            assert!(!g.is_legal(code(hole, CENTRE_HOLE)));
        }
        // The centre finish wins too (trivially the same rule).
        assert_eq!(with_pegs(&[CENTRE_HOLE]).outcome(), Outcome::Won(0));
    }

    #[test]
    fn stuck_with_multiple_pegs_loses() {
        // Two pegs far apart: no shared row/column jump exists.
        let g = with_pegs(&[0, 32]);
        assert_eq!(g.pegs_left(), 2);
        assert!(legal(&g).is_empty());
        assert_eq!(g.outcome(), Outcome::Lost(0));
        assert!(g.legal_moves_for(0).is_empty(), "nothing legal once over");

        // Same-row neighbours 3+ apart with an empty midpoint also lose.
        let g = with_pegs(&[13, 19]);
        assert_eq!(g.outcome(), Outcome::Lost(0));
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = PegSolitaire::new();
        for from in 0..33u8 {
            for to in 0..33u8 {
                let mv = code(from, to);
                assert_eq!(mv, from as u16 * 33 + to as u16);
                assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv));
                assert_eq!(g.move_squares(mv), vec![from, to]);
            }
        }
        // Bounds: 32*33+32 = 1088 is the last decodable code (from = to
        // = 32 still decodes; legality rejects it separately).
        assert_eq!(g.decode_move(1088), Some(1088));
        assert!(!g.is_legal(1088));
        assert_eq!(g.decode_move(1089), None, "from = 33 is out of range");
        assert_eq!(g.decode_move(u32::MAX), None);
        assert_eq!(g.decode_move(33 * 33 + 5), None);
        assert!(g.move_squares(1089).is_empty());
    }

    #[test]
    fn fresh_state_restores_initial_board() {
        let mut g = PegSolitaire::new();
        g.apply(code(14, 16));
        let fresh = g.fresh_state(123, 7);
        assert_eq!(fresh, PegSolitaire::new());
        assert_eq!(fresh.pegs_left(), 32);
        assert!(!fresh.has_peg(CENTRE_HOLE));
        assert_eq!(fresh.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn replay_from_move_log_rebuilds_state() {
        // Play greedily (first legal jump each step), recording the log,
        // then rebuild from initial + log: must land byte-for-byte equal.
        let mut g = PegSolitaire::new();
        let mut log: Vec<u16> = Vec::new();
        loop {
            let moves = legal(&g);
            let Some(&mv) = moves.first() else { break };
            assert!(g.is_legal(mv), "generated move {mv} must be legal");
            g.apply(mv);
            log.push(mv);
            if log.len() > 31 {
                break;
            }
        }
        assert!(!log.is_empty(), "the initial position has jumps");
        assert_eq!(g.pegs_left() as usize, 32 - log.len());

        let mut rebuilt = PegSolitaire::new();
        for &mv in &log {
            rebuilt.apply(mv);
        }
        assert_eq!(rebuilt, g);
        assert_eq!(rebuilt.pegs(), g.pegs());
        assert_eq!(rebuilt.outcome(), g.outcome());
    }
}
