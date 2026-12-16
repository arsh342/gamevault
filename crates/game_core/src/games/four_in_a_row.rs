//! Four in a Row (renamed from "Connect 4"): 7 columns × 6 rows. See PARITY.md §2.
//!
//! - Seat 0 is **Red** and moves first; seat 1 is **Yellow**. Either seat can
//!   be the AI (the old app's AI never moved first when the player chose Yellow).
//! - A piece dropped in a column lands on the lowest empty cell.
//! - Four or more of one colour in a row (across, up or diagonally) wins. A full
//!   board without a line is a draw.
//!
//! **Coordinates:** columns 0–6 left to right, rows 0–5 **bottom to top**.
//!
//! **Move encoding:** a move is the column number (0–6); its `u32` code is the
//! same number.
//!
//! **Representation:** two bitboards, one per seat. Column `c` uses bits
//! `7c .. 7c+5` (bit `7c` is row 0), and bit `7c+6` is an always-empty sentinel
//! so that shifting a line pattern can't wrap into the next column.
//!
//! **AI** (each level is clearly different; the old app's Medium and Hard
//! were the same):
//! - Easy: random columns, but usually takes a win in one and usually blocks
//!   the opponent's win in one.
//! - Medium: a 6-ply search with a threat-based evaluation, picking randomly
//!   among moves close to the best.
//! - Hard: iterative-deepening negamax with alpha-beta, centre-first and
//!   threat-first move ordering, a transposition table and odd/even threat
//!   evaluation, bounded by a node budget ([`HARD_NODE_BUDGET`]).

use crate::ai::{Bound, NodeBudget, TransTable, WIN, WIN_THRESHOLD, is_decisive, pick};
use crate::rng::GameRng;
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};
use rand::RngExt;
use rand::seq::SliceRandom;

pub const COLS: u8 = 7;
pub const ROWS: u8 = 6;
const H1: u32 = ROWS as u32 + 1;
const CELLS: u8 = COLS * ROWS;

/// Bit of row 0 in every column.
const BOTTOM: u64 = {
    let mut b = 0u64;
    let mut c = 0;
    while c < COLS as u32 {
        b |= 1 << (c * H1);
        c += 1;
    }
    b
};
/// Every playable cell (sentinel rows excluded).
const BOARD: u64 = BOTTOM * ((1 << ROWS) - 1);
/// Cells in rows 0, 2 and 4, i.e. the 1st, 3rd and 5th row from the bottom.
/// Red (who moves first) profits from threats there, Yellow from the others.
const ODD_ROWS: u64 = BOTTOM * 0b010101;

/// Search order: centre columns first.
const CENTRE_ORDER: [u8; 7] = [3, 2, 4, 1, 5, 0, 6];

/// Node budget for Hard: about 30–40 ns per node, so roughly 0.15 s on an
/// Apple-silicon desktop in release builds, leaving room for slower phones
/// under PLAN.md §8's 1 s (see `benches/board_four_in_a_row.rs`).
pub const HARD_NODE_BUDGET: u64 = 4_000_000;
/// Fixed search depth for Medium.
pub const MEDIUM_DEPTH: u8 = 6;

#[inline]
const fn bit(col: u8, row: u8) -> u64 {
    1 << (col as u32 * H1 + row as u32)
}

#[inline]
const fn column_mask(col: u8) -> u64 {
    ((1 << ROWS) - 1) << (col as u32 * H1)
}

#[inline]
const fn top_bit(col: u8) -> u64 {
    bit(col, ROWS - 1)
}

/// True if `b` contains four in a row.
#[inline]
fn has_four(b: u64) -> bool {
    [1, H1, H1 - 1, H1 + 1].iter().any(|&d| {
        let m = b & (b >> d);
        m & (m >> (2 * d)) != 0
    })
}

/// Empty cells that would complete four in a row for `pieces`.
#[inline]
fn winning_cells_for(pieces: u64, mask: u64) -> u64 {
    // Vertical: three stacked below the cell.
    let mut r = (pieces << 1) & (pieces << 2) & (pieces << 3);
    for d in [H1, H1 - 1, H1 + 1] {
        let p = (pieces << d) & (pieces << (2 * d));
        r |= p & (pieces << (3 * d));
        r |= p & (pieces >> d);
        let p = (pieces >> d) & (pieces >> (2 * d));
        r |= p & (pieces << d);
        r |= p & (pieces >> (3 * d));
    }
    r & (BOARD ^ mask)
}

/// The cell each non-full column would fill next.
#[inline]
fn playable(mask: u64) -> u64 {
    (mask + BOTTOM) & BOARD
}

#[inline]
fn column_of(move_bit: u64) -> u8 {
    (move_bit.trailing_zeros() / H1) as u8
}

/// A Four in a Row position.
#[derive(
    Clone, Copy, Debug, Default, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize,
)]
pub struct FourInARow {
    /// Pieces of seat 0 (Red) and seat 1 (Yellow).
    pieces: [u64; 2],
    moves: u8,
}

impl FourInARow {
    pub fn new() -> Self {
        Self::default()
    }

    /// Plays `columns` in order from the empty board. `None` if any is illegal.
    pub fn from_moves(columns: &[u8]) -> Option<Self> {
        let mut g = Self::new();
        for &c in columns {
            if !g.is_legal(c) {
                return None;
            }
            g.apply(c);
        }
        Some(g)
    }

    fn mask(&self) -> u64 {
        self.pieces[0] | self.pieces[1]
    }

    /// Who has a piece at (`col`, `row`); row 0 is the bottom row.
    pub fn cell(&self, col: u8, row: u8) -> Option<Seat> {
        if col >= COLS || row >= ROWS {
            return None;
        }
        let b = bit(col, row);
        if self.pieces[0] & b != 0 {
            Some(0)
        } else if self.pieces[1] & b != 0 {
            Some(1)
        } else {
            None
        }
    }

    /// All cells, index `row * 7 + col` (row 0 at the bottom).
    pub fn cells(&self) -> [Option<Seat>; CELLS as usize] {
        std::array::from_fn(|i| self.cell(i as u8 % COLS, i as u8 / COLS))
    }

    /// Number of pieces in a column (0 for an out-of-range column).
    pub fn height(&self, col: u8) -> u8 {
        if col >= COLS {
            return 0;
        }
        (self.mask() & column_mask(col)).count_ones() as u8
    }

    /// The row a piece dropped in `col` would land in, or `None` if the column
    /// is full or out of range. Use it to animate the drop.
    pub fn landing_row(&self, col: u8) -> Option<u8> {
        (col < COLS).then(|| self.height(col)).filter(|&h| h < ROWS)
    }

    /// Number of pieces on the board.
    pub fn move_count(&self) -> u8 {
        self.moves
    }

    /// Every cell that is part of a line of four or more of the winner, as
    /// `(col, row)` sorted by column then row. Empty unless the game is won.
    pub fn winning_cells(&self) -> Vec<(u8, u8)> {
        let Outcome::Won(seat) = self.outcome() else {
            return Vec::new();
        };
        let b = self.pieces[seat as usize];
        let mut cells = 0u64;
        for d in [1, H1, H1 - 1, H1 + 1] {
            // Start cells of every run of four in direction d.
            let starts = b & (b >> d) & (b >> (2 * d)) & (b >> (3 * d));
            cells |= starts | (starts << d) | (starts << (2 * d)) | (starts << (3 * d));
        }
        let mut out = Vec::new();
        for col in 0..COLS {
            for row in 0..ROWS {
                if cells & bit(col, row) != 0 {
                    out.push((col, row));
                }
            }
        }
        out
    }

    fn search_pos(&self) -> Pos {
        let mask = self.mask();
        Pos { current: self.pieces[self.to_move() as usize], mask, moves: self.moves }
    }
}

impl Rules for FourInARow {
    type Move = u8;

    fn seats(&self) -> u8 {
        2
    }

    fn to_move(&self) -> Seat {
        self.moves % 2
    }

    fn legal_moves(&self, out: &mut Vec<u8>) {
        if self.outcome().is_over() {
            return;
        }
        let mask = self.mask();
        out.extend((0..COLS).filter(|&c| mask & top_bit(c) == 0));
    }

    fn apply(&mut self, col: u8) {
        if col >= COLS {
            return;
        }
        let mask = self.mask();
        debug_assert!(col < COLS && mask & top_bit(col) == 0, "column {col} is full");
        let b = (mask + bit(col, 0)) & column_mask(col);
        let seat = self.to_move() as usize;
        self.pieces[seat] |= b;
        self.moves += 1;
    }

    fn outcome(&self) -> Outcome {
        if self.moves > 0 {
            // Only the seat that just moved can have completed a line.
            let last = (self.moves - 1) % 2;
            if has_four(self.pieces[last as usize]) {
                return Outcome::Won(last);
            }
        }
        if self.moves >= CELLS { Outcome::Draw } else { Outcome::Ongoing }
    }

    fn is_legal(&self, col: u8) -> bool {
        col < COLS && self.mask() & top_bit(col) == 0 && !self.outcome().is_over()
    }

    fn move_squares(&self, mv: Self::Move) -> Vec<u8> {
        vec![mv]
    }

    fn encode_move(&self, col: u8) -> u32 {
        col as u32
    }

    fn decode_move(&self, code: u32) -> Option<u8> {
        (code < COLS as u32).then_some(code as u8)
    }
}

// ---------------------------------------------------------------------------
// Search
// ---------------------------------------------------------------------------

/// Search view of a position: the pieces of the side to move and all pieces.
#[derive(Clone, Copy, Debug)]
struct Pos {
    current: u64,
    mask: u64,
    moves: u8,
}

impl Pos {
    #[inline]
    fn opponent(&self) -> u64 {
        self.current ^ self.mask
    }

    #[inline]
    fn play(&self, move_bit: u64) -> Pos {
        Pos { current: self.opponent(), mask: self.mask | move_bit, moves: self.moves + 1 }
    }

    /// Unique key: `current + mask` sets one extra bit above each column.
    #[inline]
    fn key(&self) -> u64 {
        self.current + self.mask + BOTTOM
    }

    #[inline]
    fn winning_moves(&self) -> u64 {
        winning_cells_for(self.current, self.mask) & playable(self.mask)
    }

    /// Playable cells that don't hand the opponent an immediate win. If the
    /// opponent threatens to win now, only the block is returned; if they
    /// threaten twice, nothing is.
    #[inline]
    fn non_losing_moves(&self) -> u64 {
        let mut possible = playable(self.mask);
        let opp_wins = winning_cells_for(self.opponent(), self.mask);
        let forced = possible & opp_wins;
        if forced != 0 {
            if forced & (forced - 1) != 0 {
                return 0;
            }
            possible = forced;
        }
        // Don't play directly below an opponent's winning cell.
        possible & !(opp_wins >> 1)
    }
}

/// Weight of each cell: the number of lines of four through it. Index `row * 7 + col`.
const CELL_WEIGHT: [i32; 42] = [
    3, 4, 5, 7, 5, 4, 3, //
    4, 6, 8, 10, 8, 6, 4, //
    5, 8, 11, 13, 11, 8, 5, //
    5, 8, 11, 13, 11, 8, 5, //
    4, 6, 8, 10, 8, 6, 4, //
    3, 4, 5, 7, 5, 4, 3, //
];

fn cell_weights(mut b: u64) -> i32 {
    let mut sum = 0;
    while b != 0 {
        let i = b.trailing_zeros();
        b &= b - 1;
        sum += CELL_WEIGHT[((i % H1) * COLS as u32 + i / H1) as usize];
    }
    sum
}

/// Static score from the point of view of the side to move.
///
/// Counts potential lines (cell weights) and threats (empty cells that would
/// complete four). Threats on the row parity that favours their owner (odd
/// rows for Red, even rows for Yellow, counting rows from 1) are the ones that
/// decide endgames, so they count extra.
fn evaluate(p: &Pos) -> i32 {
    let me = p.current;
    let opp = p.opponent();
    let me_first = p.moves.is_multiple_of(2); // Red (seat 0) to move
    let (my_good_rows, opp_good_rows) =
        if me_first { (ODD_ROWS, !ODD_ROWS) } else { (!ODD_ROWS, ODD_ROWS) };
    let my_threats = winning_cells_for(me, p.mask);
    let opp_threats = winning_cells_for(opp, p.mask);
    let threat_score =
        |t: u64, good: u64| (t.count_ones() * 24 + (t & good).count_ones() * 40) as i32;
    let mut score = cell_weights(me) - cell_weights(opp);
    score += threat_score(my_threats, my_good_rows) - threat_score(opp_threats, opp_good_rows);
    // Small bonus for having the move.
    score + 2
}

struct Searcher {
    budget: NodeBudget,
    tt: TransTable<u64, u8>,
}

#[inline]
fn tt_index(key: u64) -> u64 {
    key.wrapping_mul(0x9E37_79B9_7F4A_7C15) >> 20
}

/// Mate scores are stored relative to the node, not the root.
#[inline]
fn to_tt(score: i32, ply: u32) -> i32 {
    if score >= WIN_THRESHOLD {
        score + ply as i32
    } else if score <= -WIN_THRESHOLD {
        score - ply as i32
    } else {
        score
    }
}

#[inline]
fn from_tt(score: i32, ply: u32) -> i32 {
    if score >= WIN_THRESHOLD {
        score - ply as i32
    } else if score <= -WIN_THRESHOLD {
        score + ply as i32
    } else {
        score
    }
}

/// Orders move bits: `first` (the cached best move), then by number of
/// threats the move creates, then centre first.
fn ordered_moves(p: &Pos, candidates: u64, first: Option<u8>) -> ([u64; 7], usize) {
    let mut list = [(0i32, 0u64); 7];
    let mut n = 0;
    for (rank, &col) in CENTRE_ORDER.iter().enumerate() {
        let mb = candidates & column_mask(col);
        if mb == 0 {
            continue;
        }
        let key = if Some(col) == first {
            i32::MAX
        } else {
            let threats = winning_cells_for(p.current | mb, p.mask | mb).count_ones() as i32;
            threats * 16 - rank as i32
        };
        list[n] = (key, mb);
        n += 1;
    }
    list[..n].sort_by_key(|&(key, _)| std::cmp::Reverse(key));
    let mut out = [0u64; 7];
    for i in 0..n {
        out[i] = list[i].1;
    }
    (out, n)
}

impl Searcher {
    fn new(budget: u64, log2_tt: u32) -> Self {
        Self { budget: NodeBudget::new(budget), tt: TransTable::new(log2_tt) }
    }

    /// Negamax with alpha-beta. Score is for the side to move in `p`, which
    /// is known not to have a win in one (the caller checks).
    fn negamax(&mut self, p: &Pos, depth: u8, ply: u32, mut alpha: i32, mut beta: i32) -> i32 {
        if !self.budget.tick() {
            return 0;
        }
        let next = p.non_losing_moves();
        if next == 0 {
            // Every move lets the opponent win right away.
            return -(WIN - ply as i32 - 1);
        }
        if p.moves >= CELLS - 2 {
            // Neither side can win any more.
            return 0;
        }
        if depth == 0 {
            return evaluate(p);
        }
        // Upper bound: we can't win with this move, so at best with our next one.
        let max = WIN - ply as i32 - 3;
        if beta > max {
            beta = max;
            if alpha >= beta {
                return beta;
            }
        }
        let key = p.key();
        let idx = tt_index(key);
        let mut tt_move = None;
        if let Some(e) = self.tt.probe(key, idx) {
            tt_move = e.best;
            if e.depth >= depth {
                let s = from_tt(e.score, ply);
                match e.bound {
                    Bound::Exact => return s,
                    Bound::Lower if s >= beta => return s,
                    Bound::Upper if s <= alpha => return s,
                    _ => {}
                }
            }
        }
        let alpha_orig = alpha;
        let (moves, n) = ordered_moves(p, next, tt_move);
        let mut best = -WIN - 1;
        let mut best_col = None;
        for &mb in &moves[..n] {
            // `next` only holds moves after which the opponent can't win at once,
            // which is the precondition for searching the child.
            let child = p.play(mb);
            let score = -self.negamax(&child, depth - 1, ply + 1, -beta, -alpha);
            if self.budget.exhausted() {
                return 0;
            }
            if score > best {
                best = score;
                best_col = Some(column_of(mb));
            }
            if best > alpha {
                alpha = best;
            }
            if alpha >= beta {
                break;
            }
        }
        let bound = if best <= alpha_orig {
            Bound::Upper
        } else if best >= beta {
            Bound::Lower
        } else {
            Bound::Exact
        };
        self.tt.store(key, idx, depth, bound, to_tt(best, ply), best_col);
        best
    }

    /// Scores each root move in `cols` (already known not to lose at once).
    /// `full_window` gives exact scores for every move (used by Medium to
    /// choose among near-best moves); otherwise later moves get a narrowed
    /// window and only the best score is exact. If the budget runs out, the
    /// moves searched so far are returned.
    fn root(&mut self, p: &Pos, cols: &[u8], depth: u8, full_window: bool) -> Vec<(u8, i32)> {
        let mut alpha = -WIN - 1;
        let mut scored = Vec::with_capacity(cols.len());
        for &col in cols {
            let mb = playable(p.mask) & column_mask(col);
            let child = p.play(mb);
            let score = if child.winning_moves() != 0 {
                -(WIN - 2)
            } else {
                let a = if full_window { -WIN - 1 } else { alpha };
                -self.negamax(&child, depth - 1, 1, -WIN - 1, -a)
            };
            if self.budget.exhausted() {
                break;
            }
            alpha = alpha.max(score);
            scored.push((col, score));
        }
        scored
    }
}

impl FourInARow {
    /// Columns that win immediately for the side to move.
    fn immediate_wins(&self, legal: &[u8]) -> Vec<u8> {
        let p = self.search_pos();
        let w = p.winning_moves();
        legal.iter().copied().filter(|&c| w & column_mask(c) != 0).collect()
    }

    /// Columns that stop the opponent winning on their next move (empty if
    /// they don't threaten one).
    fn blocks(&self, legal: &[u8]) -> Vec<u8> {
        let p = self.search_pos();
        let threats = winning_cells_for(p.opponent(), p.mask) & playable(p.mask);
        legal.iter().copied().filter(|&c| threats & column_mask(c) != 0).collect()
    }

    /// Legal columns that don't let the opponent win at once, or all legal
    /// columns if every move loses.
    fn safe_columns(&self, legal: &[u8]) -> Vec<u8> {
        let nl = self.search_pos().non_losing_moves();
        let safe: Vec<u8> = legal.iter().copied().filter(|&c| nl & column_mask(c) != 0).collect();
        if safe.is_empty() { legal.to_vec() } else { safe }
    }

    fn choose_easy(&self, legal: &[u8], rng: &mut GameRng) -> u8 {
        let wins = self.immediate_wins(legal);
        if !wins.is_empty() && rng.random_bool(0.9) {
            return pick(rng, &wins);
        }
        let blocks = self.blocks(legal);
        if !blocks.is_empty() && rng.random_bool(0.75) {
            return pick(rng, &blocks);
        }
        pick(rng, legal)
    }

    fn choose_medium(&self, legal: &[u8], rng: &mut GameRng) -> u8 {
        let wins = self.immediate_wins(legal);
        if !wins.is_empty() {
            return pick(rng, &wins);
        }
        let candidates = self.safe_columns(legal);
        if candidates.len() == 1 {
            return candidates[0];
        }
        let mut s = Searcher::new(u64::MAX, 14);
        let scored = s.root(&self.search_pos(), &candidates, MEDIUM_DEPTH, true);
        let best = scored.iter().map(|&(_, s)| s).max().expect("at least one move");
        // Near-best moves are all fair game, which keeps Medium beatable.
        let margin = if is_decisive(best) { 0 } else { 30 };
        let good: Vec<u8> =
            scored.iter().filter(|&&(_, s)| s >= best - margin).map(|&(c, _)| c).collect();
        pick(rng, &good)
    }

    /// Hard's choice with an explicit node budget (benchmarks and tests use smaller ones).
    pub fn choose_hard_with_budget(&self, budget: u64, rng: &mut GameRng) -> u8 {
        let mut legal = Vec::new();
        self.legal_moves(&mut legal);
        let wins = self.immediate_wins(&legal);
        if let Some(&w) = wins.first() {
            return w;
        }
        let mut cols = self.safe_columns(&legal);
        if cols.len() == 1 {
            return cols[0];
        }
        // Random order among equally ranked columns gives variety between games;
        // the stable sort then puts the centre first.
        cols.shuffle(rng);
        cols.sort_by_key(|c| CENTRE_ORDER.iter().position(|o| o == c));
        let p = self.search_pos();
        let mut s = Searcher::new(budget, 20);
        let remaining = CELLS - self.moves;
        let mut best_col = cols[0];
        for depth in 1..=remaining {
            let scored = s.root(&p, &cols, depth, false);
            let Some(&(first_col, first_score)) = scored.first() else {
                break;
            };
            // An unfinished iteration still counts: its first move is the
            // previous best, so anything that beat it is better.
            let (col, score) = scored
                .iter()
                .copied()
                .fold((first_col, first_score), |acc, x| if x.1 > acc.1 { x } else { acc });
            best_col = col;
            if s.budget.exhausted() || is_decisive(score) {
                break;
            }
            // Search the best move first next time.
            cols.retain(|&c| c != col);
            cols.insert(0, col);
        }
        best_col
    }
}

impl AiPlayer for FourInARow {
    fn choose_move(&self, difficulty: Difficulty, rng: &mut GameRng) -> u8 {
        let mut legal = Vec::new();
        self.legal_moves(&mut legal);
        if legal.is_empty() {
            return 0; // finished game: harmless dummy, see checkers
        }
        match difficulty {
            Difficulty::Easy => self.choose_easy(&legal, rng),
            Difficulty::Medium => self.choose_medium(&legal, rng),
            Difficulty::Hard => self.choose_hard_with_budget(HARD_NODE_BUDGET, rng),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ai::testing::{match_score, play_game};
    use crate::rng::seeded;
    use crate::session::{SeatKind, Session};
    use proptest::prelude::*;

    fn play(cols: &[u8]) -> FourInARow {
        FourInARow::from_moves(cols).expect("legal sequence")
    }

    /// Hard with a smaller budget in debug builds, so tests stay quick.
    fn hard(g: &FourInARow, rng: &mut GameRng) -> u8 {
        let budget = if cfg!(debug_assertions) { HARD_NODE_BUDGET / 15 } else { HARD_NODE_BUDGET };
        g.choose_hard_with_budget(budget, rng)
    }
    fn medium(g: &FourInARow, rng: &mut GameRng) -> u8 {
        g.choose_move(Difficulty::Medium, rng)
    }
    fn easy(g: &FourInARow, rng: &mut GameRng) -> u8 {
        g.choose_move(Difficulty::Easy, rng)
    }

    /// Checks the invariants every reachable position must satisfy.
    fn assert_valid(g: &FourInARow) {
        assert_eq!(g.pieces[0] & g.pieces[1], 0, "overlapping pieces");
        assert_eq!((g.pieces[0] | g.pieces[1]) & !BOARD, 0, "piece outside the board");
        let (r, y) = (g.pieces[0].count_ones(), g.pieces[1].count_ones());
        assert!(r == y || r == y + 1, "Red {r} / Yellow {y}");
        assert_eq!(r + y, g.moves as u32);
        for c in 0..COLS {
            let h = g.height(c);
            for row in 0..ROWS {
                assert_eq!(g.cell(c, row).is_some(), row < h, "floating piece in column {c}");
            }
        }
    }

    #[test]
    fn height_out_of_range_is_zero_not_a_panic() {
        let g = FourInARow::new();
        assert_eq!(g.height(7), 0);
        assert_eq!(g.height(10), 0);
        assert_eq!(g.height(u8::MAX), 0);
        assert_eq!(g.landing_row(u8::MAX), None);
    }

    #[test]
    fn apply_with_out_of_range_column_is_noop_not_panic() {
        let mut g = FourInARow::new();
        for col in [COLS, 9, u8::MAX] {
            g.apply(col);
            assert_eq!(g, FourInARow::new(), "column {col}");
            assert_eq!(g.move_count(), 0);
        }
    }

    #[test]
    fn red_moves_first_and_turns_alternate() {
        let g = FourInARow::new();
        assert_eq!(g.to_move(), 0);
        let g = play(&[3]);
        assert_eq!(g.to_move(), 1);
        assert_eq!(g.cell(3, 0), Some(0));
        let g = play(&[3, 3]);
        assert_eq!(g.cell(3, 1), Some(1));
        assert_eq!(g.to_move(), 0);
    }

    #[test]
    fn pieces_drop_to_the_lowest_empty_cell() {
        let mut g = FourInARow::new();
        for row in 0..ROWS {
            assert_eq!(g.landing_row(2), Some(row));
            g.apply(2);
            assert_eq!(g.height(2), row + 1);
        }
        assert_eq!(g.landing_row(2), None);
        assert!(!g.is_legal(2), "full column");
        assert!(!g.is_legal(7), "no column 7");
        assert_eq!(g.landing_row(9), None);
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert_eq!(moves, vec![0, 1, 3, 4, 5, 6]);
    }

    #[test]
    fn detects_horizontal_vertical_and_diagonal_wins() {
        // Horizontal along the bottom for Red.
        let g = play(&[0, 0, 1, 1, 2, 2, 3]);
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert_eq!(g.winning_cells(), vec![(0, 0), (1, 0), (2, 0), (3, 0)]);
        // Vertical for Yellow.
        let g = play(&[0, 6, 1, 6, 0, 6, 1, 6]);
        assert_eq!(g.outcome(), Outcome::Won(1));
        assert_eq!(g.winning_cells(), vec![(6, 0), (6, 1), (6, 2), (6, 3)]);
        // Rising diagonal (0,0) (1,1) (2,2) (3,3) for Red.
        let g = play(&[0, 1, 1, 2, 2, 3, 2, 3, 3, 6, 3]);
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert_eq!(g.winning_cells(), vec![(0, 0), (1, 1), (2, 2), (3, 3)]);
        // Falling diagonal (6,0) (5,1) (4,2) (3,3) for Red.
        let g = play(&[6, 5, 5, 4, 4, 3, 4, 3, 3, 0, 3]);
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert_eq!(g.winning_cells(), vec![(3, 3), (4, 2), (5, 1), (6, 0)]);
        // No moves after a win.
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.is_empty());
        assert!(!g.is_legal(1));
    }

    #[test]
    fn three_in_a_row_is_not_a_win() {
        let g = play(&[0, 0, 1, 1, 2]);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert!(g.winning_cells().is_empty());
    }

    #[test]
    fn winning_cells_include_every_cell_of_a_long_line() {
        // Red fills 0,1,2 and 4,5 on the bottom, then 3 joins them into six in a row.
        let g = play(&[0, 0, 1, 1, 2, 2, 4, 4, 5, 5, 3]);
        assert_eq!(g.outcome(), Outcome::Won(0));
        let cells = g.winning_cells();
        assert_eq!(cells, (0..6).map(|c| (c, 0)).collect::<Vec<_>>());
    }

    #[test]
    fn full_board_without_a_line_is_a_draw() {
        // Target colouring (row 0 at the bottom): rows alternate RRYYRRY / YYRRYYR,
        // which has no four in a row in any direction.
        let colour = |c: u8, r: u8| -> Seat { ((c / 2) % 2 + r % 2) % 2 };
        // Find an order of legal moves that builds it (depth-first search).
        fn build(g: FourInARow, colour: &dyn Fn(u8, u8) -> Seat, out: &mut Vec<u8>) -> bool {
            if g.move_count() == CELLS {
                return true;
            }
            for c in 0..COLS {
                if let Some(r) = g.landing_row(c)
                    && colour(c, r) == g.to_move()
                {
                    let mut next = g;
                    next.apply(c);
                    if next.outcome().is_over() && next.move_count() < CELLS {
                        continue;
                    }
                    out.push(c);
                    if build(next, colour, out) {
                        return true;
                    }
                    out.pop();
                }
            }
            false
        }
        let mut seq = Vec::new();
        assert!(build(FourInARow::new(), &colour, &mut seq));
        let g = play(&seq);
        assert_eq!(g.outcome(), Outcome::Draw);
        assert!(g.winning_cells().is_empty());
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = FourInARow::new();
        for c in 0..COLS {
            assert_eq!(g.decode_move(g.encode_move(c)), Some(c));
        }
        assert_eq!(g.decode_move(7), None);
    }

    #[test]
    fn every_level_takes_a_win_in_one() {
        // Red has three on the bottom row (0,1,2); column 3 wins.
        let g = play(&[0, 6, 1, 6, 2, 5]);
        for d in [Difficulty::Medium, Difficulty::Hard] {
            for seed in 0..5 {
                assert_eq!(g.choose_move(d, &mut seeded(seed)), 3, "{d:?}");
            }
        }
        // Easy takes it most of the time.
        let hits =
            (0..100).filter(|&s| g.choose_move(Difficulty::Easy, &mut seeded(s)) == 3).count();
        assert!(hits >= 80, "Easy took the win {hits}/100 times");
    }

    #[test]
    fn medium_and_hard_block_a_win_in_one() {
        // Yellow to move; Red threatens 0-1-2-3 on the bottom row at column 3.
        let g = play(&[0, 6, 1, 6, 2]);
        for d in [Difficulty::Medium, Difficulty::Hard] {
            for seed in 0..5 {
                assert_eq!(g.choose_move(d, &mut seeded(seed)), 3, "{d:?}");
            }
        }
        let hits =
            (0..100).filter(|&s| g.choose_move(Difficulty::Easy, &mut seeded(s)) == 3).count();
        assert!(hits >= 60, "Easy blocked {hits}/100 times");
    }

    #[test]
    fn hard_does_not_play_under_an_opponent_threat() {
        // Red has (1,1) (2,1) (3,1) on row 1 and threatens (0,1) and (4,1).
        // Playing column 0 or 4 now (row 0) would let Red win on top of it.
        let g = play(&[2, 1, 1, 3, 3, 6, 2]);
        assert!(g.immediate_wins(&[0, 1, 2, 3, 4, 5, 6]).is_empty());
        assert_eq!(g.to_move(), 1);
        let mv = g.choose_move(Difficulty::Hard, &mut seeded(1));
        let mut next = g;
        next.apply(mv);
        let mut replies = Vec::new();
        next.legal_moves(&mut replies);
        for r in replies {
            let mut after = next;
            after.apply(r);
            assert_ne!(after.outcome(), Outcome::Won(0), "Hard's {mv} let Red win with {r}");
        }
    }

    #[test]
    fn hard_finds_a_forced_win() {
        // Red to move with (1,0),(2,0) and a free bottom row: playing 3 makes
        // a double threat at 0 and 4 (and Red wins next move whatever Yellow does).
        let g = play(&[1, 1, 2, 2]);
        let mv = g.choose_move(Difficulty::Hard, &mut seeded(3));
        assert_eq!(mv, 3);
        let mut next = g;
        next.apply(mv);
        // Every Yellow reply loses at once.
        let mut replies = Vec::new();
        next.legal_moves(&mut replies);
        for r in replies {
            let mut after = next;
            after.apply(r);
            let win = after.immediate_wins(&[0, 1, 2, 3, 4, 5, 6]);
            assert!(!win.is_empty(), "no win after {mv} {r}");
        }
    }

    /// PARITY §2 BUG: if you chose Yellow, the AI never made the first move.
    #[test]
    fn ai_moves_first_when_it_plays_red() {
        for d in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
            let mut s = Session::new(FourInARow::new(), vec![SeatKind::Ai(d), SeatKind::Human], 9);
            assert!(s.ai_to_move());
            let mv = s.play_ai().expect("AI moves first");
            assert_eq!(s.state().cell(mv, 0), Some(0));
            assert_eq!(s.to_move(), 1);
            assert!(!s.ai_to_move());
        }
    }

    /// PARITY §2 BUG: Medium and Hard played the same. Now Hard beats Medium.
    #[test]
    fn hard_is_stronger_than_medium() {
        let (w, d, l) = match_score(&FourInARow::new(), &hard, &medium, 20, 42);
        assert!(w > l + 5, "Hard vs Medium: {w} wins, {d} draws, {l} losses");
    }

    #[test]
    fn medium_and_hard_choose_differently() {
        // Over a set of random openings, Medium's choice is not always Hard's.
        let mut rng = seeded(77);
        let mut differ = 0;
        for i in 0..30 {
            let mut g = FourInARow::new();
            for _ in 0..(4 + i % 6) {
                let mv = easy(&g, &mut rng);
                g.apply(mv);
                if g.outcome().is_over() {
                    break;
                }
            }
            if g.outcome().is_over() {
                continue;
            }
            if medium(&g, &mut seeded(i)) != hard(&g, &mut seeded(i)) {
                differ += 1;
            }
        }
        assert!(differ >= 5, "Medium matched Hard too often ({differ}/30 differ)");
    }

    #[test]
    fn hard_beats_easy() {
        let (w, d, l) = match_score(&FourInARow::new(), &hard, &easy, 20, 42);
        assert!(w >= 18, "Hard vs Easy: {w} wins, {d} draws, {l} losses");
    }

    #[test]
    fn medium_beats_easy() {
        let (w, d, l) = match_score(&FourInARow::new(), &medium, &easy, 20, 42);
        assert!(w >= 16, "Medium vs Easy: {w} wins, {d} draws, {l} losses");
    }

    #[test]
    fn ai_plays_from_both_seats_to_the_end() {
        for d in [Difficulty::Easy, Difficulty::Medium] {
            let p = move |g: &FourInARow, rng: &mut GameRng| g.choose_move(d, rng);
            let out = play_game(&FourInARow::new(), [&p, &p], &mut seeded(5), 42);
            assert!(out.is_over());
        }
    }

    proptest! {
        #![proptest_config(ProptestConfig::with_cases(200))]

        #[test]
        fn random_playouts_stay_valid(choices in proptest::collection::vec(0usize..7, 42)) {
            let mut g = FourInARow::new();
            let mut log = Vec::new();
            for &c in &choices {
                if g.outcome().is_over() {
                    break;
                }
                let mut moves = Vec::new();
                g.legal_moves(&mut moves);
                let mv = moves[c % moves.len()];
                prop_assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv));
                prop_assert_eq!(g.landing_row(mv), Some(g.height(mv)));
                g.apply(mv);
                log.push(mv);
                assert_valid(&g);
            }
            // 42 moves always end the game.
            prop_assert!(g.outcome().is_over());
            prop_assert_eq!(FourInARow::from_moves(&log), Some(g));
            if let Outcome::Won(s) = g.outcome() {
                let cells = g.winning_cells();
                prop_assert!(cells.len() >= 4);
                for (c, r) in cells {
                    prop_assert_eq!(g.cell(c, r), Some(s));
                }
            }
        }

        #[test]
        fn ai_never_plays_an_illegal_move(prefix in proptest::collection::vec(0usize..7, 0..30), seed in 0u64..1000) {
            let mut g = FourInARow::new();
            for &c in &prefix {
                if g.outcome().is_over() {
                    break;
                }
                let mut moves = Vec::new();
                g.legal_moves(&mut moves);
                g.apply(moves[c % moves.len()]);
            }
            prop_assume!(!g.outcome().is_over());
            let mut rng = seeded(seed);
            for mv in [easy(&g, &mut rng), medium(&g, &mut rng), g.choose_hard_with_budget(20_000, &mut rng)] {
                prop_assert!(g.is_legal(mv));
            }
        }
    }
}
