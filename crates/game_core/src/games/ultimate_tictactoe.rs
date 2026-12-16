//! Ultimate Tic Tac Toe: a 3×3 meta-board of 3×3 sub-boards.
//!
//! Seat 0 (X) plays first. A move code is a cell `0..81`: the sub-board is
//! `cell / 9` and the inner cell is `cell % 9` (both row-major, 0-based).
//!
//! The sub-board the next seat must play in is dictated by the inner cell of
//! the previous move. If that sub-board is finished — won by either seat or
//! drawn (full with no line) — the next seat may play in any unfinished
//! sub-board instead. Winning a sub-board with three in a row marks it for
//! the seat; a full sub-board with no line is drawn. Three won sub-boards in
//! a meta row, column or diagonal win the game; when every sub-board is
//! finished with no meta line the game is a draw.
//!
//! **AI:** Easy plays a random legal move. Medium takes a meta win, then a
//! sub-board win, then blocks the opponent's immediate sub-board win (all
//! 1-ply), otherwise plays randomly. Hard is a 1-ply search scoring the
//! resulting position, in tier order: meta win ≫ sub-board win > blocking a
//! sub-board win > creating a two-in-a-row > avoiding sending the opponent
//! to a favourable board (one where they win a sub-board — above all a meta
//! win — or, when sent to a finished board, anywhere at all).

use crate::ai::pick;
use crate::rng::GameRng;
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};

/// Empty cell.
pub const EMPTY: i8 = -1;
/// Sub-board still open (neither won nor drawn).
pub const SUB_OPEN: i8 = -1;
/// Sub-board full with no winning line.
pub const SUB_DRAWN: i8 = 2;

pub const CELLS: u8 = 81;
pub const SUB_BOARDS: u8 = 9;

/// The eight winning lines of a 3×3 board, inner cells (and meta sub-boards).
pub const LINES: [[u8; 3]; 8] =
    [[0, 1, 2], [3, 4, 5], [6, 7, 8], [0, 3, 6], [1, 4, 7], [2, 5, 8], [0, 4, 8], [2, 4, 6]];

/// The winning line `seat` holds on sub-board `board`, if any.
fn winning_line_on(cells: &[i8], board: u8, seat: i8) -> Option<[u8; 3]> {
    let base = board as usize * 9;
    LINES
        .iter()
        .copied()
        .find(|line| line.iter().all(|&inner| cells.get(base + inner as usize) == Some(&seat)))
}

fn sub_board_has_empty(cells: &[i8], board: u8) -> bool {
    let base = board as usize * 9;
    (0..9usize).any(|i| cells.get(base + i) == Some(&EMPTY))
}

/// Lines on sub-board `board` holding exactly two `seat` marks and one empty.
fn two_in_row_on(cells: &[i8], board: u8, seat: i8) -> usize {
    let base = board as usize * 9;
    LINES
        .iter()
        .filter(|line| {
            let marks = line.iter().filter(|&&inner| cells[base + inner as usize] == seat).count();
            let empties =
                line.iter().filter(|&&inner| cells[base + inner as usize] == EMPTY).count();
            marks == 2 && empties == 1
        })
        .count()
}

/// The winning meta line `seat` holds over the sub-board results, if any.
fn meta_line_on(sub_results: &[i8], seat: i8) -> Option<[u8; 3]> {
    LINES
        .iter()
        .copied()
        .find(|line| line.iter().all(|&b| sub_results.get(b as usize) == Some(&seat)))
}

/// An Ultimate Tic Tac Toe position. `cells[i]` is `-1` for empty, otherwise
/// the seat owning cell `i` (`i / 9` is its sub-board, `i % 9` its inner
/// cell); `sub_results[b]` is `-1` while sub-board `b` is open, the winning
/// seat once it is won, or [`SUB_DRAWN`] once it is full with no line.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub struct UltimateTicTacToe {
    cells: [i8; CELLS as usize],
    sub_results: [i8; SUB_BOARDS as usize],
    /// Sub-board the seat to move is sent to by the opponent's last inner
    /// cell. `None` means any unfinished sub-board may be played in; a
    /// finished target is resolved to `None` when the move is applied.
    active: Option<u8>,
    to_move: Seat,
}

impl Default for UltimateTicTacToe {
    fn default() -> Self {
        Self::new()
    }
}

impl UltimateTicTacToe {
    /// The empty initial position, seat 0 to move with a free choice of board.
    pub fn new() -> Self {
        Self {
            cells: [EMPTY; CELLS as usize],
            sub_results: [SUB_OPEN; SUB_BOARDS as usize],
            active: None,
            to_move: 0,
        }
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

    /// Seat owning `cell` (`0..81`), or `None` if it is empty or out of range.
    pub fn cell(&self, cell: u8) -> Option<Seat> {
        if cell >= CELLS {
            return None;
        }
        match self.cells[cell as usize] {
            EMPTY => None,
            seat => Some(seat as Seat),
        }
    }

    /// All 81 cells as `-1` (empty) or the owning seat — the FFI board shape.
    pub fn cells(&self) -> [i8; CELLS as usize] {
        self.cells
    }

    /// Sub-board results: `-1` open, the winning seat, or [`SUB_DRAWN`] (2).
    pub fn sub_results(&self) -> [i8; SUB_BOARDS as usize] {
        self.sub_results
    }

    /// Result of one sub-board: `-1` open, the winning seat, or
    /// [`SUB_DRAWN`] (2); `None` for an out-of-range board.
    pub fn sub_result(&self, board: u8) -> Option<i8> {
        (board < SUB_BOARDS).then(|| self.sub_results[board as usize])
    }

    /// Sub-boards won by each seat: `[seat 0, seat 1]`.
    pub fn scores(&self) -> [u8; 2] {
        [
            self.sub_results.iter().filter(|&&r| r == 0).count() as u8,
            self.sub_results.iter().filter(|&&r| r == 1).count() as u8,
        ]
    }

    /// The sub-board the seat to move must play in, or `None` when any
    /// unfinished sub-board is allowed (including once the game is over, and
    /// when the board dictated by the last move is already finished).
    pub fn active_board(&self) -> Option<u8> {
        self.playable_board()
    }

    /// The sub-board in play for the seat to move, resolving a dictated
    /// board that is finished (or full) to a free choice.
    fn playable_board(&self) -> Option<u8> {
        if self.outcome().is_over() {
            return None;
        }
        match self.active {
            Some(b)
                if b < SUB_BOARDS
                    && self.sub_results[b as usize] == SUB_OPEN
                    && sub_board_has_empty(&self.cells, b) =>
            {
                Some(b)
            }
            _ => None,
        }
    }

    /// The three meta sub-boards of the winning line, or empty while the
    /// meta board has no winner.
    pub fn winning_line(&self) -> Vec<u8> {
        for seat in [0i8, 1] {
            if let Some(line) = meta_line_on(&self.sub_results, seat) {
                return line.to_vec();
            }
        }
        Vec::new()
    }

    /// The three inner cells of `board`'s winning line, or empty while that
    /// sub-board is open, drawn, or out of range.
    pub fn sub_winning_line(&self, board: u8) -> Vec<u8> {
        if board >= SUB_BOARDS {
            return Vec::new();
        }
        let result = self.sub_results[board as usize];
        if result != 0 && result != 1 {
            return Vec::new();
        }
        winning_line_on(&self.cells, board, result).map(|line| line.to_vec()).unwrap_or_default()
    }
}

impl Rules for UltimateTicTacToe {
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
        let playable = self.playable_board();
        for cell in 0..CELLS {
            let board = cell / 9;
            if self.cells[cell as usize] != EMPTY || self.sub_results[board as usize] != SUB_OPEN {
                continue;
            }
            if let Some(forced) = playable {
                if forced != board {
                    continue;
                }
            }
            out.push(cell);
        }
    }

    fn apply(&mut self, mv: u8) {
        let mover = self.to_move;
        debug_assert!(
            self.is_legal(mv),
            "illegal Ultimate Tic Tac Toe move {mv} by seat {mover} on {self:?}"
        );
        if mv >= CELLS || self.cells[mv as usize] != EMPTY {
            return;
        }
        self.cells[mv as usize] = mover as i8;

        let board = mv / 9;
        let board_idx = board as usize;
        if self.sub_results[board_idx] == SUB_OPEN {
            if winning_line_on(&self.cells, board, mover as i8).is_some() {
                self.sub_results[board_idx] = mover as i8;
            } else if !sub_board_has_empty(&self.cells, board) {
                self.sub_results[board_idx] = SUB_DRAWN;
            }
        }

        // The inner cell played dictates the opponent's sub-board; a
        // finished target instead gives the opponent a free choice.
        let dest = mv % 9;
        self.active = if self.sub_results[dest as usize] == SUB_OPEN
            && sub_board_has_empty(&self.cells, dest)
        {
            Some(dest)
        } else {
            None
        };
        self.to_move = 1 - mover;
    }

    fn outcome(&self) -> Outcome {
        if meta_line_on(&self.sub_results, 0).is_some() {
            return Outcome::Won(0);
        }
        if meta_line_on(&self.sub_results, 1).is_some() {
            return Outcome::Won(1);
        }
        if self.sub_results.iter().all(|&r| r != SUB_OPEN) {
            Outcome::Draw
        } else {
            Outcome::Ongoing
        }
    }

    fn is_legal(&self, mv: u8) -> bool {
        if mv >= CELLS || self.outcome().is_over() {
            return false;
        }
        let board = mv / 9;
        if self.cells[mv as usize] != EMPTY || self.sub_results[board as usize] != SUB_OPEN {
            return false;
        }
        match self.playable_board() {
            Some(forced) => forced == board,
            None => true,
        }
    }

    fn move_squares(&self, mv: u8) -> Vec<u8> {
        vec![mv]
    }

    fn encode_move(&self, mv: u8) -> u32 {
        mv as u32
    }

    fn decode_move(&self, code: u32) -> Option<u8> {
        (code < CELLS as u32).then_some(code as u8)
    }
}

impl AiPlayer for UltimateTicTacToe {
    fn choose_move(&self, difficulty: Difficulty, rng: &mut GameRng) -> u8 {
        choose_with(self, difficulty, rng).unwrap_or(0) // finished game: harmless dummy, see checkers
    }
}

/// Picks a move for the seat to move, or `None` if there are no legal moves.
///
/// Easy: uniformly random legal move. Medium: a meta-winning move if one
/// exists, else a sub-board-winning move, else a cell blocking the
/// opponent's immediate sub-board win, else random (ties broken randomly).
/// Hard: the move whose resulting position scores best under
/// [`score_move`] (ties broken randomly).
pub fn choose_move(
    game: &UltimateTicTacToe,
    difficulty: Difficulty,
    rng: &mut GameRng,
) -> Option<u8> {
    choose_with(game, difficulty, rng)
}

fn choose_with(game: &UltimateTicTacToe, difficulty: Difficulty, rng: &mut GameRng) -> Option<u8> {
    let mut legal = Vec::new();
    game.legal_moves(&mut legal);
    if legal.is_empty() {
        return None;
    }
    match difficulty {
        Difficulty::Easy => Some(pick(rng, &legal)),
        Difficulty::Medium => {
            let seat = game.to_move;
            let meta_wins: Vec<u8> = legal
                .iter()
                .copied()
                .filter(|&mv| {
                    let mut next = *game;
                    next.apply(mv);
                    next.outcome() == Outcome::Won(seat)
                })
                .collect();
            if !meta_wins.is_empty() {
                return Some(pick(rng, &meta_wins));
            }
            let sub_wins: Vec<u8> = legal
                .iter()
                .copied()
                .filter(|&mv| {
                    let mut next = *game;
                    next.apply(mv);
                    next.sub_results[(mv / 9) as usize] == seat as i8
                })
                .collect();
            if !sub_wins.is_empty() {
                return Some(pick(rng, &sub_wins));
            }
            let opp_wins = sub_winning_moves_for(game, 1 - seat);
            let blocks: Vec<u8> =
                legal.iter().copied().filter(|mv| opp_wins.contains(mv)).collect();
            if !blocks.is_empty() {
                return Some(pick(rng, &blocks));
            }
            Some(pick(rng, &legal))
        }
        Difficulty::Hard => {
            let seat = game.to_move;
            let mut best_score = i32::MIN;
            let mut best: Vec<u8> = Vec::new();
            for mv in legal {
                let score = score_move(game, mv, seat);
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

/// Every move that would win its sub-board for `seat` if it were `seat`'s
/// turn on an open sub-board, ignoring the dictated board. Used to spot
/// threats the seat to move must block, and wins it would take when sent
/// (freely, or to that exact board) after a candidate move.
fn sub_winning_moves_for(game: &UltimateTicTacToe, seat: Seat) -> Vec<u8> {
    let mut out = Vec::new();
    for board in 0..SUB_BOARDS {
        if game.sub_results[board as usize] != SUB_OPEN {
            continue;
        }
        for inner in 0..9u8 {
            let cell = board * 9 + inner;
            if game.cells[cell as usize] != EMPTY {
                continue;
            }
            let mut trial = game.cells;
            trial[cell as usize] = seat as i8;
            if winning_line_on(&trial, board, seat as i8).is_some() {
                out.push(cell);
            }
        }
    }
    out
}

/// Whether winning sub-board `board` would complete a meta line for `seat`
/// (the other two sub-boards of some line are already `seat`'s, and `board`
/// is still open).
fn completes_meta_if_won(game: &UltimateTicTacToe, board: u8, seat: Seat) -> bool {
    if game.sub_results[board as usize] != SUB_OPEN {
        return false;
    }
    LINES.iter().any(|line| {
        line.contains(&board)
            && line.iter().all(|&b| b == board || game.sub_results[b as usize] == seat as i8)
    })
}

/// Meta-board positional score from `seat`'s point of view: sub-boards won,
/// with the centre board weighted extra, plus open meta lines holding two
/// or one of `seat`'s sub-boards (negated for the opponent).
fn meta_positional(game: &UltimateTicTacToe, seat: Seat) -> i32 {
    let me = seat as i8;
    let them = (1 - seat) as i8;
    let mut score = 0;
    for (board, &result) in game.sub_results.iter().enumerate() {
        if result == me {
            score += 1000;
            if board == 4 {
                score += 250;
            }
        } else if result == them {
            score -= 1000;
            if board == 4 {
                score -= 250;
            }
        }
    }
    for line in &LINES {
        let mine = line.iter().filter(|&&b| game.sub_results[b as usize] == me).count();
        let theirs = line.iter().filter(|&&b| game.sub_results[b as usize] == them).count();
        if mine > 0 && theirs > 0 {
            continue;
        }
        if theirs == 0 {
            score += match mine {
                2 => 500,
                1 => 80,
                _ => 0,
            };
        } else if mine == 0 {
            score -= match theirs {
                2 => 500,
                1 => 80,
                _ => 0,
            };
        }
    }
    score
}

/// Static inner-cell weights (centre and corners strongest); a small
/// tie-breaker well below every tactical tier.
const INNER_WEIGHTS: [i32; 9] = [15, 5, 20, 5, 30, 5, 20, 5, 15];

/// 1-ply score of playing `mv` as `seat` on `game`, from `seat`'s point of
/// view. Tiers, highest first: a meta win outright; winning the sub-board;
/// blocking the opponent's immediate sub-board win; (meta positional value
/// of sub-boards won and threatened); creating two-in-a-rows on the played
/// sub-board and defending a meta-threatened board; then penalties for
/// sending the opponent somewhere favourable — a board where they win a
/// sub-board (far worse if that wins the meta board), or a free choice of
/// board when the dictated board is finished.
fn score_move(game: &UltimateTicTacToe, mv: u8, seat: Seat) -> i32 {
    let opp = 1 - seat;
    let board = mv / 9;
    let blocks = sub_winning_moves_for(game, opp).contains(&mv);
    let defends_meta_threat = completes_meta_if_won(game, board, opp);

    let mut next = *game;
    next.apply(mv);
    match next.outcome() {
        Outcome::Won(winner) => return if winner == seat { 1_000_000 } else { -1_000_000 },
        Outcome::Lost(_) => return -1_000_000,
        Outcome::Ongoing | Outcome::Draw => {}
    }

    let mut score = 0;
    let won_sub = next.sub_results[board as usize] == seat as i8;
    if won_sub {
        score += 20_000;
    }
    if blocks {
        score += 10_000;
    }
    score += meta_positional(&next, seat);
    if !won_sub && next.sub_results[board as usize] == SUB_OPEN {
        score += two_in_row_on(&next.cells, board, seat as i8) as i32 * 600;
    }
    if defends_meta_threat {
        score += 700;
    }
    score += INNER_WEIGHTS[(mv % 9) as usize];

    if !next.outcome().is_over() {
        match next.active_board() {
            Some(dest) => {
                let opp_wins = sub_winning_moves_for(&next, opp);
                if opp_wins.iter().any(|&m| m / 9 == dest) {
                    score -= 1_500;
                    if completes_meta_if_won(&next, dest, opp) {
                        score -= 25_000;
                    }
                }
                score -= two_in_row_on(&next.cells, dest, opp as i8) as i32 * 250;
            }
            None => {
                // Sent to a finished board: the opponent chooses freely.
                score -= 400;
                let opp_wins = sub_winning_moves_for(&next, opp);
                if !opp_wins.is_empty() {
                    score -= 1_500;
                    if opp_wins.iter().any(|&m| completes_meta_if_won(&next, m / 9, opp)) {
                        score -= 25_000;
                    }
                }
            }
        }
    }

    // Tiny material tie-breaker over marks on still-open sub-boards.
    let mut diff = 0i32;
    for (i, &c) in next.cells.iter().enumerate() {
        if next.sub_results[i / 9] != SUB_OPEN {
            continue;
        }
        if c == seat as i8 {
            diff += 1;
        } else if c == opp as i8 {
            diff -= 1;
        }
    }
    score + diff * 2
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::rng::seeded;

    fn legal(g: &UltimateTicTacToe) -> Vec<u8> {
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        moves
    }

    /// A crafted-position builder: 81 empty cells except `(cell, seat)`
    /// pairs from `marks`, with the given sub-board results, dictated board
    /// and seat to move.
    fn crafted(
        marks: &[(u8, Seat)],
        sub_results: [i8; 9],
        active: Option<u8>,
        to_move: Seat,
    ) -> UltimateTicTacToe {
        let mut cells = [EMPTY; CELLS as usize];
        for &(cell, seat) in marks {
            cells[cell as usize] = seat as i8;
        }
        UltimateTicTacToe { cells, sub_results, active, to_move }
    }

    #[test]
    fn initial_position_and_move_codes() {
        let g = UltimateTicTacToe::new();
        assert_eq!(g.seats(), 2);
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.active_board(), None);
        assert_eq!(g.cells(), [EMPTY; 81]);
        assert_eq!(g.sub_results(), [SUB_OPEN; 9]);
        assert_eq!(g.scores(), [0, 0]);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert_eq!(legal(&g), (0..81u8).collect::<Vec<u8>>());
        for mv in 0..CELLS {
            assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv));
        }
        assert_eq!(g.decode_move(81), None);
        assert_eq!(g.decode_move(u32::MAX), None);
        assert!(!g.is_legal(81));
    }

    #[test]
    fn forced_board_constraint() {
        let mut g = UltimateTicTacToe::new();
        // Seat 0 plays board 0, inner cell 4 (the centre): seat 1 is sent
        // to sub-board 4 and may play nowhere else.
        g.apply(4);
        assert_eq!(g.to_move(), 1);
        assert_eq!(g.active_board(), Some(4));
        assert_eq!(legal(&g), (36..45u8).collect::<Vec<u8>>());
        assert!(g.is_legal(36));
        assert!(!g.is_legal(0), "empty but wrong sub-board");
        assert!(!g.is_legal(4), "occupied");
        // Seat 1 replies in board 4, inner cell 0: seat 0 is sent to board 0.
        g.apply(36);
        assert_eq!(g.active_board(), Some(0));
        assert_eq!(legal(&g), vec![0, 1, 2, 3, 5, 6, 7, 8]);
    }

    #[test]
    fn free_move_when_sent_to_a_finished_board() {
        // Sub-board 0 already won by seat 0; seat 1, sent to board 1, plays
        // its inner cell 0 — pointing seat 0 at the finished board 0, which
        // frees seat 0 to play in any unfinished sub-board.
        let mut g = crafted(
            &[(0, 0), (1, 0), (2, 0)],
            [0, SUB_OPEN, SUB_OPEN, SUB_OPEN, SUB_OPEN, SUB_OPEN, SUB_OPEN, SUB_OPEN, SUB_OPEN],
            Some(1),
            1,
        );
        assert_eq!(g.active_board(), Some(1));
        g.apply(9); // board 1, inner cell 0
        assert_eq!(g.active_board(), None);
        assert!(g.is_legal(18), "board 2 is open to a free move");
        assert!(!g.is_legal(3), "board 0 is finished, despite its empty cells");
        assert!(!g.is_legal(9), "occupied");
        assert!(legal(&g).iter().all(|&m| m / 9 != 0));

        // The same resolution applies to a crafted dictated finished board.
        let g = crafted(
            &[(0, 0), (1, 0), (2, 0)],
            [0, SUB_OPEN, SUB_OPEN, SUB_OPEN, SUB_OPEN, SUB_OPEN, SUB_OPEN, SUB_OPEN, SUB_OPEN],
            Some(0),
            1,
        );
        assert_eq!(g.active_board(), None);
        assert!(g.is_legal(40));
        assert!(!g.is_legal(3));
    }

    #[test]
    fn sub_board_win_is_marked() {
        let mut g = crafted(&[(0, 0), (1, 0)], [SUB_OPEN; 9], Some(0), 0);
        g.apply(2);
        assert_eq!(g.cell(2), Some(0));
        assert_eq!(g.sub_results()[0], 0);
        assert_eq!(g.sub_result(0), Some(0));
        assert_eq!(g.sub_winning_line(0), vec![0u8, 1, 2]);
        assert_eq!(g.scores(), [1, 0]);
        // One sub-board wins nothing yet, and inner cell 2 sends seat 1 to
        // the still-open board 2. No further marks may enter board 0.
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert_eq!(g.active_board(), Some(2));
        assert!(!g.is_legal(3));
    }

    #[test]
    fn sub_board_draw_is_marked() {
        // Board 0 with one cell left and no line either side can complete:
        //   X O X / X O O / O X .   (seat 0 to play the last cell)
        let mut g = crafted(
            &[(0, 0), (1, 1), (2, 0), (3, 0), (4, 1), (5, 1), (6, 1), (7, 0)],
            [SUB_OPEN; 9],
            Some(0),
            0,
        );
        g.apply(8);
        assert_eq!(g.sub_results()[0], SUB_DRAWN);
        assert_eq!(g.sub_winning_line(0), Vec::<u8>::new());
        assert_eq!(g.scores(), [0, 0]);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        // Inner cell 8 sends seat 1 to the open board 8.
        assert_eq!(g.active_board(), Some(8));
    }

    #[test]
    fn meta_win_ends_the_game() {
        // Seat 0 owns sub-boards 0 and 1 and has two in a row on board 2.
        let mut g = crafted(
            &[
                (0, 0),
                (1, 0),
                (2, 0), //
                (9, 0),
                (10, 0),
                (11, 0), //
                (18, 0),
                (19, 0),
            ],
            [0, 0, SUB_OPEN, SUB_OPEN, SUB_OPEN, SUB_OPEN, SUB_OPEN, SUB_OPEN, SUB_OPEN],
            Some(2),
            0,
        );
        g.apply(20);
        assert_eq!(g.sub_results()[2], 0);
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert_eq!(g.winning_line(), vec![0u8, 1, 2]);
        assert!(legal(&g).is_empty());
        assert!(!g.is_legal(40), "no moves after a meta win");
    }

    #[test]
    fn full_meta_board_without_a_line_is_a_draw() {
        // Meta results with no three-in-a-row for either seat, board 4 drawn:
        //   0 1 0 / 1 2 0 / 1 0 1
        let results: [i8; 9] = [0, 1, 0, 1, SUB_DRAWN, 0, 1, 0, 1];
        let mut cells = [EMPTY; CELLS as usize];
        for (board, &result) in results.iter().enumerate() {
            if result == SUB_DRAWN {
                // The drawn pattern of `sub_board_draw_is_marked`, completed.
                let pattern: [i8; 9] = [0, 1, 0, 0, 1, 1, 1, 0, 0];
                for inner in 0..9 {
                    cells[board * 9 + inner] = pattern[inner];
                }
            } else {
                for inner in 0..3u8 {
                    cells[board * 9 + inner as usize] = result;
                }
            }
        }
        let g = UltimateTicTacToe { cells, sub_results: results, active: None, to_move: 0 };
        assert_eq!(g.sub_results(), results);
        assert_eq!(g.outcome(), Outcome::Draw);
        assert_eq!(g.winning_line(), Vec::<u8>::new());
        assert!(legal(&g).is_empty());
        assert!(!g.is_legal(40));
    }

    #[test]
    fn ai_legality_and_takes_the_meta_win() {
        // The meta-win position of `meta_win_ends_the_game`, seat 0 to move:
        // cell 20 wins the sub-board and the meta board at once.
        let g = crafted(
            &[
                (0, 0),
                (1, 0),
                (2, 0), //
                (9, 0),
                (10, 0),
                (11, 0), //
                (18, 0),
                (19, 0),
            ],
            [0, 0, SUB_OPEN, SUB_OPEN, SUB_OPEN, SUB_OPEN, SUB_OPEN, SUB_OPEN, SUB_OPEN],
            Some(2),
            0,
        );
        for seed in 0..5u64 {
            assert_eq!(choose_move(&g, Difficulty::Medium, &mut seeded(seed)), Some(20));
            assert_eq!(choose_move(&g, Difficulty::Hard, &mut seeded(seed)), Some(20));
        }

        // Every difficulty returns a legal move at every step of playouts,
        // and each playout terminates within the 81 available cells.
        for seed in 0..3u64 {
            let mut g = UltimateTicTacToe::new();
            let mut rng = seeded(seed);
            let mut steps = 0usize;
            while !g.outcome().is_over() {
                for difficulty in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
                    let mv = choose_move(&g, difficulty, &mut seeded(seed * 100 + steps as u64))
                        .expect("a move exists while ongoing");
                    assert!(g.is_legal(mv), "{difficulty:?} chose illegal {mv} on {g:?}");
                }
                let mv = g.choose_move(Difficulty::Hard, &mut rng);
                assert!(g.is_legal(mv), "AiPlayer chose illegal {mv}");
                g.apply(mv);
                steps += 1;
                assert!(steps <= 81, "too many moves: {g:?}");
            }
            assert!(legal(&g).is_empty());
        }
    }

    #[test]
    fn medium_blocks_a_sub_board_win() {
        // Seat 1 threatens inner cells 0-1-2 on board 0; seat 0, sent to
        // board 0 with no win of its own there, must block at cell 2.
        let g = crafted(&[(0, 1), (1, 1)], [SUB_OPEN; 9], Some(0), 0);
        for seed in 0..5u64 {
            assert_eq!(choose_move(&g, Difficulty::Medium, &mut seeded(seed)), Some(2));
        }
    }

    #[test]
    fn move_sequences_replay_through_from_moves() {
        let g = UltimateTicTacToe::from_moves(&[4, 36, 0]).expect("legal sequence");
        assert_eq!(g.cell(4), Some(0));
        assert_eq!(g.cell(36), Some(1));
        assert_eq!(g.cell(0), Some(0));
        assert_eq!(g.to_move(), 1);
        // Cell 0 sent seat 1 to board 0; replaying a wrong-board move fails.
        assert_eq!(UltimateTicTacToe::from_moves(&[4, 0]), None);
    }
}
