//! Gomoku (Five in a Row, free-style) on a 15×15 board.
//!
//! - Seat 0 places the first (dark) stone and moves first; seat 1 places
//!   the second (light) stone. Seats strictly alternate.
//! - A move is the cell index `row * 15 + col` (rows and columns 0-based,
//!   row 0 at the top as drawn). Its `u32` code is the same number.
//! - Free-style win rule: five **or more** stones of one seat in an
//!   unbroken line — horizontal, vertical or either diagonal — wins, so
//!   an overline of six or more also counts. A full board with no such
//!   line is a draw.
//!
//! **AI:** a threat heuristic rather than a tree search (the branching
//! factor is far too large for one). Every level first takes an immediate
//! win and blocks the opponent's immediate win. Candidate cells are the
//! empty cells within two cells of an existing stone, scored by the
//! pattern each placement makes in the four directions (five, four, open
//! three, …), both for the mover and — at a lower weight — for the
//! opponent's stone it would prevent:
//! - Easy: a uniformly random candidate cell.
//! - Medium: the heuristic's best cells, with a weaker defence weight and
//!   a random pick among near-best cells, so it stays beatable.
//! - Hard: the heuristic's best cell (random among exact ties), with the
//!   full defence weight.

use crate::ai::pick;
use crate::rng::GameRng;
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};

pub const SIZE: usize = 15;
pub const CELLS: usize = SIZE * SIZE;

/// The centre cell (row 7, column 7), the AI's opening move.
const CENTRE: u16 = 7 * SIZE as u16 + 7;

const DIRECTIONS: [(i32, i32); 4] = [(0, 1), (1, 0), (1, 1), (1, -1)];

#[inline]
const fn in_board(row: i32, col: i32) -> bool {
    row >= 0 && col >= 0 && row < SIZE as i32 && col < SIZE as i32
}

#[inline]
fn at(row: i32, col: i32) -> usize {
    row as usize * SIZE + col as usize
}

/// A Gomoku position. `cells[i]` is the stone at cell `i` (`row * 15 + col`),
/// or `None` when empty. `moves` is the number of stones placed, so the seat
/// to move is `moves % 2` (seat 0 first).
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub struct Gomoku {
    cells: [Option<Seat>; CELLS],
    moves: u16,
    last_move: Option<u16>,
}

impl Default for Gomoku {
    fn default() -> Self {
        Self { cells: [None; CELLS], moves: 0, last_move: None }
    }
}

impl Gomoku {
    pub fn new() -> Self {
        Self::default()
    }

    /// Plays `moves` in order from the empty board. `None` if any is illegal.
    pub fn from_moves(moves: &[u16]) -> Option<Self> {
        let mut g = Self::new();
        for &mv in moves {
            if !g.is_legal(mv) {
                return None;
            }
            g.apply(mv);
        }
        Some(g)
    }

    /// Cell index of `(row, col)`: `row * 15 + col`.
    #[must_use]
    pub const fn cell_index(row: u16, col: u16) -> u16 {
        row * SIZE as u16 + col
    }

    /// Row (0-based from the top) of a cell index.
    #[must_use]
    pub const fn row_of(cell: u16) -> u16 {
        cell / SIZE as u16
    }

    /// Column (0-based from the left) of a cell index.
    #[must_use]
    pub const fn col_of(cell: u16) -> u16 {
        cell % SIZE as u16
    }

    /// The stone at a cell index, or `None` when empty or out of range.
    pub fn cell(&self, index: u16) -> Option<Seat> {
        self.cells.get(index as usize).copied().flatten()
    }

    /// The stone at `(row, col)`, or `None` when empty or out of range.
    pub fn cell_at(&self, row: u16, col: u16) -> Option<Seat> {
        if row as usize >= SIZE || col as usize >= SIZE {
            return None;
        }
        self.cells[Self::cell_index(row, col) as usize]
    }

    /// All cells, index `row * 15 + col`.
    pub fn cells(&self) -> [Option<Seat>; CELLS] {
        self.cells
    }

    /// Number of stones on the board.
    pub fn move_count(&self) -> u16 {
        self.moves
    }

    /// The last cell played, or `None` before the first move.
    pub fn last_move(&self) -> Option<u16> {
        self.last_move
    }

    /// True when every cell is occupied.
    pub fn is_full(&self) -> bool {
        self.moves as usize >= CELLS
    }

    /// Every cell that is part of a winning run of five or more of the
    /// winner's stones, in cell-index order. Empty unless the game is won.
    /// An overline contributes its whole run, and a move completing two
    /// lines at once contributes both.
    pub fn winning_line(&self) -> Vec<u16> {
        let Outcome::Won(seat) = self.outcome() else {
            return Vec::new();
        };
        let mut marked = [false; CELLS];
        for row in 0..SIZE as i32 {
            for col in 0..SIZE as i32 {
                if self.cells[at(row, col)] != Some(seat) {
                    continue;
                }
                for &(dr, dc) in &DIRECTIONS {
                    // Only start a run at its first stone.
                    let (pr, pc) = (row - dr, col - dc);
                    if in_board(pr, pc) && self.cells[at(pr, pc)] == Some(seat) {
                        continue;
                    }
                    let mut run = Vec::new();
                    let (mut r, mut c) = (row, col);
                    while in_board(r, c) && self.cells[at(r, c)] == Some(seat) {
                        run.push(at(r, c));
                        r += dr;
                        c += dc;
                    }
                    if run.len() >= 5 {
                        for i in run {
                            marked[i] = true;
                        }
                    }
                }
            }
        }
        (0..CELLS).filter(|&i| marked[i]).map(|i| i as u16).collect()
    }

    /// True if `seat` has an unbroken run of five or more anywhere.
    fn has_five(&self, seat: Seat) -> bool {
        for row in 0..SIZE as i32 {
            for col in 0..SIZE as i32 {
                if self.cells[at(row, col)] != Some(seat) {
                    continue;
                }
                for &(dr, dc) in &DIRECTIONS {
                    let (pr, pc) = (row - dr, col - dc);
                    if in_board(pr, pc) && self.cells[at(pr, pc)] == Some(seat) {
                        continue;
                    }
                    let mut len = 0u32;
                    let (mut r, mut c) = (row, col);
                    while in_board(r, c) && self.cells[at(r, c)] == Some(seat) {
                        len += 1;
                        if len >= 5 {
                            return true;
                        }
                        r += dr;
                        c += dc;
                    }
                }
            }
        }
        false
    }

    /// For a hypothetical stone of `seat` placed at (`row`, `col`): the
    /// length of the unbroken run through it in direction (`dr`, `dc`),
    /// and how many of the run's two ends are open (empty, in board).
    /// Assumes the placed cell itself is empty.
    fn run_and_open(&self, row: i32, col: i32, seat: Seat, dr: i32, dc: i32) -> (u32, u32) {
        let mut len = 1u32;
        let mut open = 0u32;
        for sign in [1i32, -1] {
            let (mut r, mut c) = (row + dr * sign, col + dc * sign);
            while in_board(r, c) && self.cells[at(r, c)] == Some(seat) {
                len += 1;
                r += dr * sign;
                c += dc * sign;
            }
            if in_board(r, c) && self.cells[at(r, c)].is_none() {
                open += 1;
            }
        }
        (len, open)
    }

    /// The most stones of `seat` (counting the hypothetical stone at
    /// (`row`, `col`)) in any five-cell window along (`dr`, `dc`) that
    /// contains the placed cell and no opposing stone. Catches broken
    /// patterns such as `XXX_X` that the unbroken run misses.
    fn window_best(&self, row: i32, col: i32, seat: Seat, dr: i32, dc: i32) -> u32 {
        let mut best = 0u32;
        for start in -4..=0 {
            let mut own = 1u32;
            let mut ok = true;
            for k in 0..5 {
                let off = start + k;
                if off == 0 {
                    continue;
                }
                let (r, c) = (row + dr * off, col + dc * off);
                if !in_board(r, c) {
                    ok = false;
                    break;
                }
                match self.cells[at(r, c)] {
                    Some(s) if s == seat => own += 1,
                    None => {}
                    Some(_) => {
                        ok = false;
                        break;
                    }
                }
            }
            if ok {
                best = best.max(own);
            }
        }
        best
    }

    /// Empty cells that would complete five in a row for `seat`.
    fn winning_moves_for(&self, seat: Seat) -> Vec<u16> {
        let mut out = Vec::new();
        for idx in 0..CELLS as u16 {
            if self.cells[idx as usize].is_some() {
                continue;
            }
            let (row, col) = (Self::row_of(idx) as i32, Self::col_of(idx) as i32);
            if DIRECTIONS.iter().any(|&(dr, dc)| self.run_and_open(row, col, seat, dr, dc).0 >= 5) {
                out.push(idx);
            }
        }
        out
    }

    /// Empty cells within two cells (Chebyshev distance) of any stone.
    /// The centre cell on an empty board.
    fn candidate_cells(&self) -> Vec<u16> {
        if self.moves == 0 {
            return vec![CENTRE];
        }
        let mut seen = [false; CELLS];
        for idx in 0..CELLS {
            if self.cells[idx].is_none() {
                continue;
            }
            let (row, col) = ((idx / SIZE) as i32, (idx % SIZE) as i32);
            for dr in -2..=2 {
                for dc in -2..=2 {
                    let (r, c) = (row + dr, col + dc);
                    if in_board(r, c) && self.cells[at(r, c)].is_none() {
                        seen[at(r, c)] = true;
                    }
                }
            }
        }
        (0..CELLS).filter(|&i| seen[i]).map(|i| i as u16).collect()
    }

    /// Heuristic score of placing `seat`'s stone at `cell`, summed over the
    /// four directions. With `attacking` the pattern scores as the mover's
    /// own threat; otherwise it scores as the threat the opponent is
    /// prevented from making there (at the `hard` defence weight).
    fn placement_score(&self, cell: u16, seat: Seat, attacking: bool, hard: bool) -> i64 {
        let (row, col) = (Self::row_of(cell) as i32, Self::col_of(cell) as i32);
        DIRECTIONS
            .iter()
            .map(|&(dr, dc)| {
                let tier = self.direction_tier(row, col, seat, dr, dc);
                tier_score(tier, attacking, hard)
            })
            .sum()
    }

    fn direction_tier(&self, row: i32, col: i32, seat: Seat, dr: i32, dc: i32) -> Tier {
        let (run, open) = self.run_and_open(row, col, seat, dr, dc);
        let window = self.window_best(row, col, seat, dr, dc);
        match run {
            5.. => Tier::Five,
            4 => match open {
                2.. => Tier::OpenFour,
                1 => Tier::Four,
                // Both ends closed: this direction can never reach five.
                _ => Tier::One,
            },
            3 => match open {
                2.. => Tier::OpenThree,
                1 => Tier::Three,
                _ => Tier::One,
            },
            2 => match open {
                2.. => Tier::OpenTwo,
                1 => Tier::Two,
                _ => Tier::One,
            },
            _ => {
                if window >= 5 {
                    Tier::Five
                } else if window == 4 {
                    Tier::BrokenFour
                } else if window == 3 {
                    Tier::BrokenThree
                } else if window == 2 {
                    Tier::BrokenTwo
                } else {
                    Tier::One
                }
            }
        }
    }
}

/// The pattern a placement makes in one direction, strongest last.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Tier {
    One,
    BrokenTwo,
    Two,
    OpenTwo,
    BrokenThree,
    Three,
    OpenThree,
    BrokenFour,
    Four,
    OpenFour,
    Five,
}

/// Score of a [`Tier`]. Own patterns outrank the defence against the same
/// pattern, and every four outranks every three: own four > block four >
/// own open three > block open three > … Medium defends more weakly.
fn tier_score(tier: Tier, attacking: bool, hard: bool) -> i64 {
    // (attack, block on Hard, block on Medium)
    let (attack, block_hard, block_medium) = match tier {
        Tier::Five => (1_000_000, 900_000, 900_000),
        Tier::OpenFour => (150_000, 90_000, 65_000),
        Tier::Four => (100_000, 80_000, 55_000),
        Tier::BrokenFour => (70_000, 60_000, 40_000),
        Tier::OpenThree => (12_000, 10_000, 6_000),
        Tier::Three => (3_000, 2_500, 1_500),
        Tier::BrokenThree => (1_500, 1_200, 700),
        Tier::OpenTwo => (250, 180, 100),
        Tier::Two => (50, 40, 20),
        Tier::BrokenTwo => (20, 15, 10),
        Tier::One => (2, 1, 1),
    };
    if attacking {
        attack
    } else if hard {
        block_hard
    } else {
        block_medium
    }
}

/// Combined heuristic score of `cell` for the seat to move: its own
/// patterns, the opponent patterns it prevents, and a small pull toward
/// the centre so equal threats favour central play.
fn candidate_score(game: &Gomoku, cell: u16, hard: bool) -> i64 {
    let me = game.to_move();
    let attack = game.placement_score(cell, me, true, hard);
    let defence = game.placement_score(cell, 1 - me, false, hard);
    let (row, col) = (Gomoku::row_of(cell) as i32, Gomoku::col_of(cell) as i32);
    let centrality = 14 - ((row - 7).abs() + (col - 7).abs()) as i64;
    attack + defence + centrality
}

fn scored_candidates(game: &Gomoku, candidates: &[u16], hard: bool) -> Vec<(u16, i64)> {
    candidates.iter().map(|&c| (c, candidate_score(game, c, hard))).collect()
}

impl Rules for Gomoku {
    type Move = u16;

    fn seats(&self) -> u8 {
        2
    }

    fn to_move(&self) -> Seat {
        (self.moves % 2) as Seat
    }

    fn legal_moves(&self, out: &mut Vec<u16>) {
        if self.outcome().is_over() {
            return;
        }
        out.extend((0..CELLS as u16).filter(|&i| self.cells[i as usize].is_none()));
    }

    fn apply(&mut self, mv: u16) {
        debug_assert!(self.is_legal(mv), "cell {mv} is not playable");
        let seat = self.to_move();
        self.cells[mv as usize] = Some(seat);
        self.moves += 1;
        self.last_move = Some(mv);
    }

    fn outcome(&self) -> Outcome {
        // In any reachable position only the seat that just moved can have
        // completed a line (play stops at the win), so checking seat 0
        // first never misattributes a win.
        if self.has_five(0) {
            Outcome::Won(0)
        } else if self.has_five(1) {
            Outcome::Won(1)
        } else if self.is_full() {
            Outcome::Draw
        } else {
            Outcome::Ongoing
        }
    }

    fn is_legal(&self, mv: u16) -> bool {
        (mv as usize) < CELLS && self.cells[mv as usize].is_none() && !self.outcome().is_over()
    }

    fn move_squares(&self, mv: u16) -> Vec<u8> {
        debug_assert!((mv as usize) < CELLS, "cell {mv} is off the board");
        vec![mv as u8]
    }

    fn encode_move(&self, mv: u16) -> u32 {
        mv as u32
    }

    fn decode_move(&self, code: u32) -> Option<u16> {
        (code < CELLS as u32).then_some(code as u16)
    }
}

/// Picks a move for the seat to move in `game`, or `None` when the game is
/// over. See the module docs for how each difficulty plays.
pub fn choose_move(game: &Gomoku, difficulty: Difficulty, rng: &mut GameRng) -> Option<u16> {
    if game.outcome().is_over() {
        return None;
    }
    if game.moves == 0 {
        return Some(CENTRE);
    }
    let me = game.to_move();
    // Every level takes its own immediate win first…
    let wins = game.winning_moves_for(me);
    if !wins.is_empty() {
        return Some(pick(rng, &wins));
    }
    // …and blocks the opponent's immediate win.
    let blocks = game.winning_moves_for(1 - me);
    if !blocks.is_empty() {
        return Some(pick(rng, &blocks));
    }
    let candidates = game.candidate_cells();
    if candidates.is_empty() {
        return None;
    }
    match difficulty {
        // Random near the stones, but the win/block above still happen.
        Difficulty::Easy => Some(pick(rng, &candidates)),
        Difficulty::Medium => {
            let scored = scored_candidates(game, &candidates, false);
            let best = scored.iter().map(|&(_, s)| s).max().expect("at least one candidate");
            // Near-best moves are all fair game, which keeps Medium beatable.
            let margin = (best / 10).max(25);
            let good: Vec<u16> =
                scored.iter().filter(|&&(_, s)| s >= best - margin).map(|&(c, _)| c).collect();
            Some(pick(rng, &good))
        }
        Difficulty::Hard => {
            let scored = scored_candidates(game, &candidates, true);
            let best = scored.iter().map(|&(_, s)| s).max().expect("at least one candidate");
            let ties: Vec<u16> =
                scored.iter().filter(|&&(_, s)| s == best).map(|&(c, _)| c).collect();
            Some(pick(rng, &ties))
        }
    }
}

impl AiPlayer for Gomoku {
    fn choose_move(&self, difficulty: Difficulty, rng: &mut GameRng) -> u16 {
        choose_move(self, difficulty, rng).unwrap_or(0) // finished game: harmless dummy, see checkers
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::rng::seeded;
    use crate::session::{SeatKind, Session};

    fn cell(row: u16, col: u16) -> u16 {
        Gomoku::cell_index(row, col)
    }

    /// Builds a position from the two seats' stones. Counts must be a legal
    /// alternating total (seat 0 has as many stones as seat 1, or one more).
    fn board_with(seat0: &[u16], seat1: &[u16]) -> Gomoku {
        assert!(
            seat0.len() == seat1.len() || seat0.len() == seat1.len() + 1,
            "stone counts must alternate from seat 0"
        );
        let mut g = Gomoku::new();
        for &c in seat0 {
            assert_eq!(g.cells[c as usize], None, "cell {c} listed twice");
            g.cells[c as usize] = Some(0);
        }
        for &c in seat1 {
            assert_eq!(g.cells[c as usize], None, "cell {c} listed twice");
            g.cells[c as usize] = Some(1);
        }
        g.moves = (seat0.len() + seat1.len()) as u16;
        g.last_move = if g.moves == 0 {
            None
        } else if g.to_move() == 1 {
            seat0.last().copied()
        } else {
            seat1.last().copied()
        };
        g
    }

    fn play_seq(moves: &[u16]) -> Gomoku {
        let mut g = Gomoku::new();
        for &m in moves {
            assert!(g.is_legal(m), "move {m} should be legal in {g:?}");
            g.apply(m);
        }
        g
    }

    #[test]
    fn seat_zero_moves_first_and_turns_alternate() {
        let mut g = Gomoku::new();
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.move_count(), 0);
        assert_eq!(g.last_move(), None);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        g.apply(cell(7, 7));
        assert_eq!(g.cell(cell(7, 7)), Some(0));
        assert_eq!(g.to_move(), 1);
        assert_eq!(g.last_move(), Some(cell(7, 7)));
        g.apply(cell(0, 0));
        assert_eq!(g.cell_at(0, 0), Some(1));
        assert_eq!(g.to_move(), 0);
        assert!(!g.is_legal(cell(7, 7)), "occupied cell");
        assert!(!g.is_legal(225), "off the board");
    }

    #[test]
    fn detects_horizontal_win() {
        // Seat 0 fills row 7, columns 3–7; seat 1 fills row 0, columns 0–3.
        let g = play_seq(&[
            cell(7, 3),
            cell(0, 0),
            cell(7, 4),
            cell(0, 1),
            cell(7, 5),
            cell(0, 2),
            cell(7, 6),
            cell(0, 3),
            cell(7, 7),
        ]);
        assert_eq!(g.outcome(), Outcome::Won(0));
        let expected: Vec<u16> = (3..=7).map(|c| cell(7, c)).collect();
        assert_eq!(g.winning_line(), expected);
    }

    #[test]
    fn detects_vertical_win() {
        let g = play_seq(&[
            cell(3, 7),
            cell(0, 0),
            cell(4, 7),
            cell(0, 1),
            cell(5, 7),
            cell(0, 2),
            cell(6, 7),
            cell(0, 3),
            cell(7, 7),
        ]);
        assert_eq!(g.outcome(), Outcome::Won(0));
        let expected: Vec<u16> = (3..=7).map(|r| cell(r, 7)).collect();
        assert_eq!(g.winning_line(), expected);
    }

    #[test]
    fn detects_diagonal_wins() {
        // Down-right diagonal for seat 0.
        let g = play_seq(&[
            cell(3, 3),
            cell(0, 14),
            cell(4, 4),
            cell(0, 13),
            cell(5, 5),
            cell(0, 12),
            cell(6, 6),
            cell(0, 11),
            cell(7, 7),
        ]);
        assert_eq!(g.outcome(), Outcome::Won(0));
        let expected: Vec<u16> = (3..=7).map(|r| cell(r, r)).collect();
        assert_eq!(g.winning_line(), expected);

        // Down-left (anti-)diagonal for seat 0.
        let g = play_seq(&[
            cell(3, 11),
            cell(0, 0),
            cell(4, 10),
            cell(0, 1),
            cell(5, 9),
            cell(0, 2),
            cell(6, 8),
            cell(0, 3),
            cell(7, 7),
        ]);
        assert_eq!(g.outcome(), Outcome::Won(0));
        let expected: Vec<u16> = (3..=7).map(|r| cell(r, 14 - r)).collect();
        assert_eq!(g.winning_line(), expected);
    }

    #[test]
    fn overline_of_six_is_a_win_and_reports_all_six() {
        // Seat 0 builds columns 3, 4, 5, 7, 8 on row 7 (no five yet), then
        // joins them at column 6 for six in a row. Free-style: still a win.
        let g = play_seq(&[
            cell(7, 3),
            cell(0, 0),
            cell(7, 4),
            cell(0, 1),
            cell(7, 5),
            cell(0, 2),
            cell(7, 7),
            cell(14, 12),
            cell(7, 8),
            cell(14, 13),
            cell(7, 6),
        ]);
        assert_eq!(g.outcome(), Outcome::Won(0));
        let expected: Vec<u16> = (3..=8).map(|c| cell(7, c)).collect();
        assert_eq!(g.winning_line(), expected);
        assert!(!g.is_legal(cell(7, 9)), "no moves after a win");
    }

    #[test]
    fn four_in_a_row_is_not_a_win() {
        let g = play_seq(&[
            cell(7, 3),
            cell(0, 0),
            cell(7, 4),
            cell(0, 1),
            cell(7, 5),
            cell(0, 2),
            cell(7, 6),
        ]);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert!(g.winning_line().is_empty());
        assert!(g.is_legal(cell(7, 7)), "the game continues at four");
    }

    #[test]
    fn full_board_without_five_is_a_draw() {
        // The colouring `(col + 2 * row) mod 4 < 2` has runs of at most two
        // in every direction (rows repeat seat pairs, columns alternate,
        // and both diagonals cycle with period four), so a full board in
        // this pattern has no winner. Counts: seat 0 fills 113 cells,
        // seat 1 fills 112, as alternating play from seat 0 requires.
        let mut g = Gomoku::new();
        for row in 0..SIZE as u16 {
            for col in 0..SIZE as u16 {
                let seat: Seat = if (col + 2 * row) % 4 < 2 { 0 } else { 1 };
                g.cells[cell(row, col) as usize] = Some(seat);
            }
        }
        g.moves = CELLS as u16;
        g.last_move = Some(cell(14, 13));
        assert_eq!(g.cells().iter().filter(|&&c| c == Some(0)).count(), 113);
        assert_eq!(g.cells().iter().filter(|&&c| c == Some(1)).count(), 112);
        assert!(g.is_full());
        assert_eq!(g.outcome(), Outcome::Draw);
        assert!(g.winning_line().is_empty());
        let mut legal = Vec::new();
        g.legal_moves(&mut legal);
        assert!(legal.is_empty());
        for d in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
            assert_eq!(choose_move(&g, d, &mut seeded(1)), None, "{d:?}");
        }
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = Gomoku::new();
        for m in [0u16, 1, 112, 224] {
            assert_eq!(g.decode_move(g.encode_move(m)), Some(m));
            assert_eq!(g.move_squares(m), vec![m as u8]);
        }
        assert_eq!(g.decode_move(225), None);
        assert_eq!(Gomoku::from_moves(&[cell(7, 7), cell(7, 7)]), None);
        assert!(Gomoku::from_moves(&[cell(7, 7), cell(0, 0)]).is_some());
    }

    #[test]
    fn ai_takes_an_immediate_win_at_every_level() {
        // Seat 0 to move with four on row 7 (columns 3–6), the left end
        // already blocked by seat 1: only column 7 completes five.
        let g = board_with(
            &[cell(7, 3), cell(7, 4), cell(7, 5), cell(7, 6)],
            &[cell(7, 2), cell(0, 0), cell(0, 2), cell(14, 14)],
        );
        assert_eq!(g.to_move(), 0);
        for d in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
            for seed in 0..5 {
                assert_eq!(choose_move(&g, d, &mut seeded(seed)), Some(cell(7, 7)), "{d:?}");
            }
        }
        assert_eq!(g.choose_move(Difficulty::Hard, &mut seeded(3)), cell(7, 7));
    }

    #[test]
    fn ai_blocks_an_immediate_win_at_every_level() {
        // Seat 1 has four on row 7 (columns 3–6) with the left end blocked
        // by seat 0: seat 0 to move must block column 7.
        let g = board_with(
            &[cell(7, 2), cell(0, 0), cell(0, 2), cell(14, 14)],
            &[cell(7, 3), cell(7, 4), cell(7, 5), cell(7, 6)],
        );
        assert_eq!(g.to_move(), 0);
        for d in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
            for seed in 0..5 {
                assert_eq!(choose_move(&g, d, &mut seeded(seed)), Some(cell(7, 7)), "{d:?}");
            }
        }
    }

    #[test]
    fn hard_extends_to_an_open_four() {
        // Seat 0 to move with three on row 7: either end makes an open four.
        let g = board_with(
            &[cell(7, 5), cell(7, 6), cell(7, 7)],
            &[cell(0, 0), cell(0, 14), cell(14, 0)],
        );
        let mv = choose_move(&g, Difficulty::Hard, &mut seeded(2)).expect("a move");
        assert!(mv == cell(7, 4) || mv == cell(7, 8), "expected an extending cell, got {mv}");
    }

    #[test]
    fn hard_blocks_an_open_three_at_an_end() {
        // Seat 1 has an open three on row 7: seat 0 must play one of its ends.
        let g = board_with(
            &[cell(0, 0), cell(0, 14), cell(14, 0)],
            &[cell(7, 5), cell(7, 6), cell(7, 7)],
        );
        assert_eq!(g.to_move(), 0);
        let mv = choose_move(&g, Difficulty::Hard, &mut seeded(2)).expect("a move");
        assert!(mv == cell(7, 4) || mv == cell(7, 8), "expected a blocking end, got {mv}");
    }

    #[test]
    fn easy_plays_near_an_existing_stone() {
        let g = board_with(&[cell(7, 7)], &[cell(0, 0)]);
        let stones = [cell(7, 7), cell(0, 0)];
        for seed in 0..20u64 {
            let mv = choose_move(&g, Difficulty::Easy, &mut seeded(seed)).expect("a move");
            assert!(g.is_legal(mv), "easy move {mv} must be legal");
            let (r, c) = (Gomoku::row_of(mv) as i32, Gomoku::col_of(mv) as i32);
            let near = stones.iter().any(|&s| {
                let (sr, sc) = (Gomoku::row_of(s) as i32, Gomoku::col_of(s) as i32);
                (r - sr).abs().max((c - sc).abs()) <= 2
            });
            assert!(near, "easy move {mv} is not within two cells of a stone");
        }
    }

    #[test]
    fn ai_opens_at_the_centre() {
        for d in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
            assert_eq!(choose_move(&Gomoku::new(), d, &mut seeded(9)), Some(CENTRE), "{d:?}");
        }
    }

    #[test]
    fn session_ai_moves_first_when_it_plays_seat_zero() {
        let mut s =
            Session::new(Gomoku::new(), vec![SeatKind::Ai(Difficulty::Hard), SeatKind::Human], 42);
        assert!(s.ai_to_move());
        assert_eq!(s.play_ai(), Some(CENTRE));
        assert_eq!(s.state().cell(CENTRE), Some(0));
        assert_eq!(s.to_move(), 1);
        assert!(!s.ai_to_move());
    }

    #[test]
    fn hard_vs_hard_plays_a_full_game_to_the_end() {
        let mut rng = seeded(46);
        let mut g = Gomoku::new();
        for _ in 0..CELLS {
            if g.outcome().is_over() {
                break;
            }
            let mv = choose_move(&g, Difficulty::Hard, &mut rng).expect("a move while ongoing");
            assert!(g.is_legal(mv), "AI chose an illegal move {mv} in {g:?}");
            g.apply(mv);
        }
        assert!(g.outcome().is_over(), "game did not finish: {g:?}");
        if let Outcome::Won(seat) = g.outcome() {
            let line = g.winning_line();
            assert!(line.len() >= 5, "winning line too short: {line:?}");
            for &c in &line {
                assert_eq!(g.cell(c), Some(seat));
            }
        }
    }
}
