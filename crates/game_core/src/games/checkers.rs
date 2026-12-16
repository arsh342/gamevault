//! Checkers: American / English draughts on an 8×8 board. See PARITY.md §4.
//!
//! **Rules**
//! - Seat 0 is **Red** and moves first; seat 1 is **Black**. Each starts with
//!   12 men on the dark squares of its three home rows: Black on rows 0–2 at
//!   the top, Red on rows 5–7 at the bottom.
//! - Men move one square diagonally forward (Red up, Black down). Kings move
//!   one square diagonally in any direction (no flying kings).
//! - Capturing is compulsory. A capture jumps an adjacent enemy piece onto the
//!   empty square beyond it; men capture forward only, kings in any direction.
//!   A capturing piece must keep jumping while it can: a move is the **whole
//!   path**, so neither the AI nor the UI can stop part-way through a
//!   multi-jump or switch pieces (both were bugs in the old app). When several
//!   captures are possible the player may choose any of them (there is no
//!   "capture the most" rule). Captured pieces are removed when the move ends
//!   and can't be jumped twice.
//! - A man that reaches the far row is crowned king and the move ends there,
//!   even if the new king could jump again.
//! - You lose when you have no pieces or no legal move on your turn.
//! - Draws: 40 moves by each side (80 plies) with no capture and no man moving
//!   (only kings shuffling), or the same position with the same player to move
//!   occurring three times.
//!
//! **Squares:** the 32 dark squares are numbered 0–31 row by row from the
//! top-left: row `r` (0 = top, Black's side) holds squares `4r .. 4r+3`. On
//! even rows they sit in columns 1, 3, 5, 7; on odd rows in columns 0, 2, 4, 6.
//! Use [`square_coords`] and [`square_at`] to convert.
//!
//! **Move encoding:** a [`CheckersMove`] is the full path (start square, then
//! every landing square) plus the squares it captures. Its `u32` code is its
//! index in the position's legal-move list, which [`Rules::legal_moves`]
//! returns sorted, so codes are stable for a given position.
//!
//! **AI**
//! - Easy: a random legal move; when it must capture it often picks the
//!   biggest capture.
//! - Medium: a 4-ply search (plus forced captures), choosing randomly among
//!   moves close to the best.
//! - Hard: iterative-deepening alpha-beta with a transposition table, history
//!   move ordering, forced-capture extension (quiescence) and an evaluation
//!   of material, kings, advancement, back-row guard, centre control and
//!   mobility, bounded by [`HARD_NODE_BUDGET`].

use crate::ai::{Bound, NodeBudget, TransTable, WIN, WIN_THRESHOLD, is_decisive, pick};
use crate::rng::GameRng;
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};
use rand::RngExt;
use rand::seq::SliceRandom;

/// Plies without a capture or a man moving after which the game is drawn
/// (40 moves by each side).
pub const QUIET_PLY_LIMIT: u16 = 80;

/// Node budget for Hard (see `benches/board_checkers.rs`; PLAN.md §8 allows 1 s).
pub const HARD_NODE_BUDGET: u64 = 1_000_000;
/// Search depth for Medium, in plies (forced captures are searched further).
pub const MEDIUM_DEPTH: u8 = 4;

const NONE: u8 = u8::MAX;
/// Longest possible path: the start square and one landing per captured piece.
const MAX_PATH: usize = 13;

/// Row and column (both 0–7, row 0 at the top) of dark square `sq` (0–31).
pub const fn square_coords(sq: u8) -> (u8, u8) {
    let row = sq / 4;
    let col = 2 * (sq % 4) + if row.is_multiple_of(2) { 1 } else { 0 };
    (row, col)
}

/// The dark square at `row`, `col`, or `None` for light squares and
/// coordinates off the board.
pub const fn square_at(row: u8, col: u8) -> Option<u8> {
    if row >= 8 || col >= 8 || (row + col).is_multiple_of(2) {
        None
    } else {
        Some(row * 4 + col / 2)
    }
}

/// Diagonal directions: 0 up-left, 1 up-right, 2 down-left, 3 down-right.
const DIRS: [(i8, i8); 4] = [(-1, -1), (-1, 1), (1, -1), (1, 1)];

const fn step(sq: u8, dir: usize, dist: i8) -> u8 {
    let (r, c) = square_coords(sq);
    let nr = r as i8 + DIRS[dir].0 * dist;
    let nc = c as i8 + DIRS[dir].1 * dist;
    if nr < 0 || nc < 0 || nr >= 8 || nc >= 8 {
        NONE
    } else {
        match square_at(nr as u8, nc as u8) {
            Some(s) => s,
            None => NONE,
        }
    }
}

const fn table(dist: i8) -> [[u8; 4]; 32] {
    let mut t = [[NONE; 4]; 32];
    let mut sq = 0;
    while sq < 32 {
        let mut d = 0;
        while d < 4 {
            t[sq][d] = step(sq as u8, d, dist);
            d += 1;
        }
        sq += 1;
    }
    t
}

/// Adjacent square in each direction (or `NONE`).
const NEIGH: [[u8; 4]; 32] = table(1);
/// Landing square of a jump in each direction (or `NONE`).
const JUMP: [[u8; 4]; 32] = table(2);

/// Squares where each seat's men are crowned: Red on row 0, Black on row 7.
const CROWN_ROW: [u32; 2] = [0x0000_000F, 0xF000_0000];
/// Each seat's home row (its back rank).
const HOME_ROW: [u32; 2] = [0xF000_0000, 0x0000_000F];
/// The eight central squares (rows 3–4, columns 2–5).
const CENTRE: u32 = (0b0110 << 12) | (0b0110 << 16);

/// Directions each seat's men may move: Red up, Black down.
const MAN_DIRS: [[usize; 2]; 2] = [[0, 1], [2, 3]];
const KING_DIRS: [usize; 4] = [0, 1, 2, 3];

#[inline]
const fn bit(sq: u8) -> u32 {
    1 << sq
}

/// Zobrist keys: 4 piece kinds × 32 squares, then the side-to-move key.
const ZOBRIST: [u64; 129] = {
    let mut z = [0u64; 129];
    let mut state = 0x5EED_C0DE_1234_5678u64;
    let mut i = 0;
    while i < 129 {
        state = state.wrapping_add(0x9E37_79B9_7F4A_7C15);
        let mut x = state;
        x = (x ^ (x >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
        x = (x ^ (x >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
        z[i] = x ^ (x >> 31);
        i += 1;
    }
    z
};

/// A piece on the board.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub struct Piece {
    pub seat: Seat,
    pub king: bool,
}

/// A whole move: the path of squares the piece visits and what it captures.
///
/// Ordering (used for the canonical legal-move list) compares paths first.
#[derive(Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub struct CheckersMove {
    /// `path[0]` is the start square, then each landing square; unused
    /// entries are 0.
    path: [u8; MAX_PATH],
    len: u8,
    /// Captured squares, as a bitmask over squares 0–31.
    captured: u32,
}

impl std::fmt::Debug for CheckersMove {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        let sep = if self.is_capture() { "x" } else { "-" };
        let parts: Vec<String> = self.path().iter().map(|s| s.to_string()).collect();
        write!(f, "{}", parts.join(sep))
    }
}

impl CheckersMove {
    fn simple(from: u8, to: u8) -> Self {
        let mut path = [0; MAX_PATH];
        path[0] = from;
        path[1] = to;
        Self { path, len: 2, captured: 0 }
    }

    /// Start square.
    pub fn from(&self) -> u8 {
        self.path[0]
    }

    /// Final square. A len-0 dummy (see the AI on a finished game) reports
    /// square 0 instead of underflowing.
    pub fn to(&self) -> u8 {
        self.path[self.len.saturating_sub(1) as usize]
    }

    /// Start square, then every square the piece lands on (one per jump).
    pub fn path(&self) -> &[u8] {
        &self.path[..self.len as usize]
    }

    pub fn is_capture(&self) -> bool {
        self.captured != 0
    }

    /// Captured squares as a bitmask (bit `n` = square `n`).
    pub fn captured_mask(&self) -> u32 {
        self.captured
    }

    /// Captured squares in the order they are jumped.
    pub fn captured_squares(&self) -> Vec<u8> {
        if !self.is_capture() {
            return Vec::new();
        }
        self.path()
            .windows(2)
            .map(|w| {
                let d = (0..4)
                    .find(|&d| JUMP[w[0] as usize][d] == w[1])
                    .expect("path is a chain of jumps");
                NEIGH[w[0] as usize][d]
            })
            .collect()
    }
}

/// Piece placement, as bitmasks over the 32 dark squares.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
struct Board {
    men: [u32; 2],
    kings: [u32; 2],
}

impl Board {
    const INITIAL: Board = Board { men: [0xFFF0_0000, 0x0000_0FFF], kings: [0, 0] };

    #[inline]
    fn own(&self, seat: usize) -> u32 {
        self.men[seat] | self.kings[seat]
    }

    #[inline]
    fn occupied(&self) -> u32 {
        self.own(0) | self.own(1)
    }

    fn hash(&self, to_move: Seat) -> u64 {
        let mut h = if to_move == 1 { ZOBRIST[128] } else { 0 };
        for (kind, mut b) in
            [self.men[0], self.kings[0], self.men[1], self.kings[1]].into_iter().enumerate()
        {
            while b != 0 {
                let sq = b.trailing_zeros() as usize;
                b &= b - 1;
                h ^= ZOBRIST[kind * 32 + sq];
            }
        }
        h
    }

    /// Appends every legal move for `seat` (unsorted). Captures, if any,
    /// replace all other moves. Returns whether the moves are captures.
    fn gen_moves(&self, seat: usize, out: &mut Vec<CheckersMove>) -> bool {
        let start = out.len();
        let opp = self.own(1 - seat);
        let mut pieces = self.own(seat);
        while pieces != 0 {
            let sq = pieces.trailing_zeros() as u8;
            pieces &= pieces - 1;
            let king = self.kings[seat] & bit(sq) != 0;
            let mut path = [0u8; MAX_PATH];
            path[0] = sq;
            // The moving piece leaves its square, so a king may pass through it.
            let occ = self.occupied() & !bit(sq);
            self.jumps(seat, king, opp, occ, &mut path, 1, 0, out);
        }
        if out.len() > start {
            return true;
        }
        let empty = !self.occupied();
        let mut pieces = self.own(seat);
        while pieces != 0 {
            let sq = pieces.trailing_zeros() as u8;
            pieces &= pieces - 1;
            let dirs: &[usize] =
                if self.kings[seat] & bit(sq) != 0 { &KING_DIRS } else { &MAN_DIRS[seat] };
            for &d in dirs {
                let to = NEIGH[sq as usize][d];
                if to != NONE && empty & bit(to) != 0 {
                    out.push(CheckersMove::simple(sq, to));
                }
            }
        }
        false
    }

    /// Extends a capture path from `path[len-1]` depth-first, emitting each
    /// maximal sequence.
    #[allow(clippy::too_many_arguments)]
    fn jumps(
        &self,
        seat: usize,
        king: bool,
        opp: u32,
        occ: u32,
        path: &mut [u8; MAX_PATH],
        len: usize,
        captured: u32,
        out: &mut Vec<CheckersMove>,
    ) {
        let cur = path[len - 1] as usize;
        let dirs: &[usize] = if king { &KING_DIRS } else { &MAN_DIRS[seat] };
        let mut extended = false;
        for &d in dirs {
            let mid = NEIGH[cur][d];
            let land = JUMP[cur][d];
            if land == NONE
                || opp & bit(mid) == 0
                || captured & bit(mid) != 0
                || occ & bit(land) != 0
            {
                continue;
            }
            extended = true;
            path[len] = land;
            let cap = captured | bit(mid);
            if !king && CROWN_ROW[seat] & bit(land) != 0 {
                // Crowning ends the move.
                out.push(CheckersMove { path: *path, len: (len + 1) as u8, captured: cap });
            } else {
                self.jumps(seat, king, opp, occ, path, len + 1, cap, out);
            }
            path[len] = 0;
        }
        if !extended && len > 1 {
            out.push(CheckersMove { path: *path, len: len as u8, captured });
        }
    }

    /// Plays `mv` for `seat`. Returns true if it was irreversible (a capture or a man move).
    fn apply(&mut self, seat: usize, mv: &CheckersMove) -> bool {
        let (from, to) = (bit(mv.from()), bit(mv.to()));
        let was_king = self.kings[seat] & from != 0;
        self.men[seat] &= !from;
        self.kings[seat] &= !from;
        let o = 1 - seat;
        self.men[o] &= !mv.captured;
        self.kings[o] &= !mv.captured;
        if was_king || CROWN_ROW[seat] & to != 0 {
            self.kings[seat] |= to;
        } else {
            self.men[seat] |= to;
        }
        !was_king || mv.is_capture()
    }
}

/// A Checkers game: the position plus what the draw rules need.
#[derive(Clone, Debug, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
pub struct Checkers {
    board: Board,
    to_move: Seat,
    /// Plies since the last capture or man move.
    quiet_plies: u16,
    /// Hashes of positions since the last irreversible move, current last.
    history: Vec<u64>,
    outcome: Outcome,
}

impl Default for Checkers {
    fn default() -> Self {
        Self::new()
    }
}

impl Checkers {
    /// The standard starting position, Red to move.
    pub fn new() -> Self {
        Self::from_board(Board::INITIAL, 0)
    }

    /// A custom position (for tests, tutorials and puzzles). Pieces of one
    /// seat may not share a square with the other's; men on their crowning
    /// row are made kings.
    pub fn from_pieces(squares: &[Option<Piece>; 32], to_move: Seat) -> Self {
        let mut b = Board { men: [0; 2], kings: [0; 2] };
        for (sq, p) in squares.iter().enumerate() {
            if let Some(p) = p {
                let s = p.seat as usize;
                if p.king || CROWN_ROW[s] & bit(sq as u8) != 0 {
                    b.kings[s] |= bit(sq as u8);
                } else {
                    b.men[s] |= bit(sq as u8);
                }
            }
        }
        Self::from_board(b, to_move)
    }

    fn from_board(board: Board, to_move: Seat) -> Self {
        let mut g = Self {
            board,
            to_move,
            quiet_plies: 0,
            history: vec![board.hash(to_move)],
            outcome: Outcome::Ongoing,
        };
        g.outcome = g.compute_outcome();
        g
    }

    /// The piece on dark square `sq` (0–31), or `None` out of range.
    pub fn piece(&self, sq: u8) -> Option<Piece> {
        if sq >= 32 {
            return None;
        }
        let b = bit(sq);
        (0..2u8).find_map(|s| {
            if self.board.men[s as usize] & b != 0 {
                Some(Piece { seat: s, king: false })
            } else if self.board.kings[s as usize] & b != 0 {
                Some(Piece { seat: s, king: true })
            } else {
                None
            }
        })
    }

    /// Every dark square, index = square number.
    pub fn squares(&self) -> [Option<Piece>; 32] {
        std::array::from_fn(|sq| self.piece(sq as u8))
    }

    /// Number of men and kings `seat` has left.
    pub fn piece_count(&self, seat: Seat) -> (u32, u32) {
        (self.board.men[seat as usize].count_ones(), self.board.kings[seat as usize].count_ones())
    }

    /// Plies since the last capture or man move; the game is drawn at
    /// [`QUIET_PLY_LIMIT`].
    pub fn quiet_plies(&self) -> u16 {
        self.quiet_plies
    }

    /// True if the side to move must capture.
    pub fn must_capture(&self) -> bool {
        let mut moves = Vec::new();
        self.legal_moves(&mut moves);
        moves.first().is_some_and(|m| m.is_capture())
    }

    /// Legal moves whose path starts with `prefix`. A UI can build a move tap
    /// by tap: after tapping the piece and then each landing square, exactly
    /// one move remains (or none if the tap was wrong). An empty prefix
    /// returns every legal move.
    pub fn moves_with_prefix(&self, prefix: &[u8]) -> Vec<CheckersMove> {
        let mut moves = Vec::new();
        self.legal_moves(&mut moves);
        moves.retain(|m| m.path().starts_with(prefix));
        moves
    }

    /// Squares of pieces that have a legal move (to highlight what can move).
    pub fn movable_squares(&self) -> Vec<u8> {
        let mut squares: Vec<u8> = self.moves_with_prefix(&[]).iter().map(|m| m.from()).collect();
        squares.dedup();
        squares
    }

    /// True if `mv` (legal here) crowns a man.
    pub fn crowns(&self, mv: &CheckersMove) -> bool {
        let s = self.to_move as usize;
        self.board.men[s] & bit(mv.from()) != 0 && CROWN_ROW[s] & bit(mv.to()) != 0
    }

    fn compute_outcome(&self) -> Outcome {
        let mut moves = Vec::new();
        self.board.gen_moves(self.to_move as usize, &mut moves);
        if moves.is_empty() {
            return Outcome::Won(1 - self.to_move);
        }
        if self.quiet_plies >= QUIET_PLY_LIMIT {
            return Outcome::Draw;
        }
        let current = *self.history.last().expect("history holds the current position");
        if self.history.iter().filter(|&&h| h == current).count() >= 3 {
            return Outcome::Draw;
        }
        Outcome::Ongoing
    }
}

impl Rules for Checkers {
    type Move = CheckersMove;

    fn seats(&self) -> u8 {
        2
    }

    fn to_move(&self) -> Seat {
        self.to_move
    }

    /// Sorted, so a move's index is a stable code (see the module docs).
    fn legal_moves(&self, out: &mut Vec<CheckersMove>) {
        if self.outcome.is_over() {
            return;
        }
        let start = out.len();
        self.board.gen_moves(self.to_move as usize, out);
        out[start..].sort_unstable();
    }

    fn apply(&mut self, mv: CheckersMove) {
        let irreversible = self.board.apply(self.to_move as usize, &mv);
        self.to_move = 1 - self.to_move;
        if irreversible {
            self.quiet_plies = 0;
            self.history.clear();
        } else {
            self.quiet_plies += 1;
        }
        self.history.push(self.board.hash(self.to_move));
        self.outcome = self.compute_outcome();
    }

    fn outcome(&self) -> Outcome {
        self.outcome
    }

    /// Index of `mv` in the sorted legal-move list, or `u32::MAX` if it isn't legal.
    fn legal_move_codes(&self, out: &mut Vec<u32>) {
        // Codes are indices into the sorted legal-move list (see encode_move),
        // so enumeration is the encoding: no per-move regeneration.
        let mut moves = Vec::new();
        self.legal_moves(&mut moves);
        out.extend(0..moves.len() as u32);
    }

    fn move_squares(&self, mv: CheckersMove) -> Vec<u8> {
        mv.path[..mv.len as usize].to_vec()
    }

    fn encode_move(&self, mv: CheckersMove) -> u32 {
        let mut moves = Vec::new();
        self.legal_moves(&mut moves);
        moves.iter().position(|&m| m == mv).map_or(u32::MAX, |i| i as u32)
    }

    fn decode_move(&self, code: u32) -> Option<CheckersMove> {
        let mut moves = Vec::new();
        self.legal_moves(&mut moves);
        moves.get(code as usize).copied()
    }
}

// ---------------------------------------------------------------------------
// Search
// ---------------------------------------------------------------------------

#[derive(Clone, Copy, Debug)]
struct Pos {
    board: Board,
    side: usize,
    quiet: u16,
    hash: u64,
}

impl Pos {
    fn play(&self, mv: &CheckersMove) -> Pos {
        let mut board = self.board;
        let irreversible = board.apply(self.side, mv);
        let side = 1 - self.side;
        Pos {
            board,
            side,
            quiet: if irreversible { 0 } else { self.quiet + 1 },
            hash: board.hash(side as Seat),
        }
    }
}

const MAN: i32 = 100;
const KING: i32 = 160;
/// Bonus for a man by how many rows it has advanced (0–6).
const ADVANCE: [i32; 7] = [0, 1, 2, 4, 6, 9, 13];

/// Squares whose row is even (rows 0, 2, 4, 6).
const EVEN_ROWS: u32 = 0x0F0F_0F0F;
const ODD_ROWS: u32 = !EVEN_ROWS;
/// Squares at index 0 / 3 within their row.
const ROW_START: u32 = 0x1111_1111;
const ROW_END: u32 = 0x8888_8888;

/// Number of non-capturing steps available to pieces `p` towards the top of
/// the board (`up`) or the bottom, onto `empty`.
#[inline]
fn steps(p: u32, empty: u32, up: bool) -> u32 {
    let (e, o) = (p & EVEN_ROWS, p & ODD_ROWS);
    if up {
        ((e >> 4) & empty).count_ones()
            + (((e & !ROW_END) >> 3) & empty).count_ones()
            + (((o & !ROW_START) >> 5) & empty).count_ones()
            + ((o >> 4) & empty).count_ones()
    } else {
        ((e << 4) & empty).count_ones()
            + (((e & !ROW_END) << 5) & empty).count_ones()
            + (((o & !ROW_START) << 3) & empty).count_ones()
            + ((o << 4) & empty).count_ones()
    }
}

fn side_score(b: &Board, s: usize, endgame: bool) -> i32 {
    let men = b.men[s];
    let kings = b.kings[s];
    let mut score = MAN * men.count_ones() as i32 + KING * kings.count_ones() as i32;
    let mut m = men;
    while m != 0 {
        let sq = m.trailing_zeros() as u8;
        m &= m - 1;
        let row = sq / 4;
        let advanced = if s == 0 { 7 - row } else { row };
        score += ADVANCE[advanced as usize];
    }
    if !endgame {
        // Keeping the back rank stops the opponent crowning.
        score += 8 * (men & HOME_ROW[s]).count_ones() as i32;
    }
    score += 5 * ((men | kings) & CENTRE).count_ones() as i32;
    // Mobility.
    let empty = !b.occupied();
    let up = s == 0;
    let mobility = steps(men, empty, up) + steps(kings, empty, true) + steps(kings, empty, false);
    score + 2 * mobility as i32
}

/// Static score from the point of view of the side to move.
fn evaluate(p: &Pos) -> i32 {
    let b = &p.board;
    let me = p.side;
    let opp = 1 - me;
    let total = b.occupied().count_ones() as i32;
    let endgame = total <= 10;
    let mut score = side_score(b, me, endgame) - side_score(b, opp, endgame);
    let material =
        |s: usize| MAN * b.men[s].count_ones() as i32 + KING * b.kings[s].count_ones() as i32;
    let diff = material(me) - material(opp);
    // When ahead, trade pieces; the fewer pieces left, the bigger the lead.
    score += diff * (24 - total) / 48;
    if endgame && diff != 0 {
        // The stronger side's kings close in on the opponent's pieces.
        let (strong, weak) = if diff > 0 { (me, opp) } else { (opp, me) };
        let mut dist = 0;
        let mut k = b.kings[strong];
        while k != 0 {
            let (r, c) = square_coords(k.trailing_zeros() as u8);
            k &= k - 1;
            let mut best = 8;
            let mut w = b.own(weak);
            while w != 0 {
                let (wr, wc) = square_coords(w.trailing_zeros() as u8);
                w &= w - 1;
                best = best.min(r.abs_diff(wr).max(c.abs_diff(wc)) as i32);
            }
            dist += best;
        }
        score += if diff > 0 { -3 * dist } else { 3 * dist };
    }
    score
}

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

/// Moves at a node, best first: the cached best move, then bigger captures,
/// then crowning moves, then by the history heuristic.
fn order(
    moves: &mut [CheckersMove],
    board: &Board,
    side: usize,
    first: Option<(u8, u8)>,
    history: &[[u32; 32]; 32],
) {
    moves.sort_unstable_by_key(|m| {
        let key: i64 = if Some((m.from(), m.to())) == first {
            i64::MAX
        } else {
            let crown = board.men[side] & bit(m.from()) != 0 && CROWN_ROW[side] & bit(m.to()) != 0;
            ((m.captured.count_ones() as i64) << 40)
                + ((crown as i64) << 36)
                + history[m.from() as usize][m.to() as usize] as i64
        };
        std::cmp::Reverse(key)
    });
}

struct Searcher {
    budget: NodeBudget,
    /// Best move per position, stored as (from, to).
    tt: TransTable<u64, (u8, u8)>,
    history: Box<[[u32; 32]; 32]>,
    /// Hashes of the game's earlier positions (since its last irreversible
    /// move) and of the positions on the current search path.
    path: Vec<u64>,
    buffers: Vec<Vec<CheckersMove>>,
}

impl Searcher {
    fn new(budget: u64, log2_tt: u32, game_history: &[u64]) -> Self {
        Self {
            budget: NodeBudget::new(budget),
            tt: TransTable::new(log2_tt),
            history: Box::new([[0; 32]; 32]),
            path: game_history.to_vec(),
            buffers: Vec::new(),
        }
    }

    fn negamax(&mut self, p: &Pos, depth: u8, ply: u32, mut alpha: i32, beta: i32) -> i32 {
        if !self.budget.tick() {
            return 0;
        }
        if p.quiet >= QUIET_PLY_LIMIT {
            return 0;
        }
        // A repeated position counts as a draw inside the search.
        if p.quiet > 0 && self.path.iter().rev().take(p.quiet as usize).any(|&h| h == p.hash) {
            return 0;
        }
        let mut moves = self.buffers.pop().unwrap_or_default();
        moves.clear();
        let captures = p.board.gen_moves(p.side, &mut moves);
        if moves.is_empty() {
            self.buffers.push(moves);
            return -(WIN - ply as i32);
        }
        // Quiescence: at the horizon, keep searching while captures are forced.
        if depth == 0 && !captures {
            self.buffers.push(moves);
            return evaluate(p);
        }
        let idx = p.hash;
        let mut tt_move = None;
        if let Some(e) = self.tt.probe(p.hash, idx) {
            tt_move = e.best;
            if e.depth >= depth {
                let s = from_tt(e.score, ply);
                let cut = match e.bound {
                    Bound::Exact => true,
                    Bound::Lower => s >= beta,
                    Bound::Upper => s <= alpha,
                    Bound::None => false,
                };
                if cut {
                    self.buffers.push(moves);
                    return s;
                }
            }
        }
        if moves.len() > 1 {
            order(&mut moves, &p.board, p.side, tt_move, &self.history);
        }
        let alpha_orig = alpha;
        let mut best = -WIN - 1;
        let mut best_move = None;
        self.path.push(p.hash);
        for mv in moves.iter() {
            let child = p.play(mv);
            let score = -self.negamax(&child, depth.saturating_sub(1), ply + 1, -beta, -alpha);
            if self.budget.exhausted() {
                break;
            }
            if score > best {
                best = score;
                best_move = Some((mv.from(), mv.to()));
            }
            if best > alpha {
                alpha = best;
            }
            if alpha >= beta {
                if !mv.is_capture() {
                    self.history[mv.from() as usize][mv.to() as usize] += (depth as u32).pow(2);
                }
                break;
            }
        }
        self.path.pop();
        self.buffers.push(moves);
        if self.budget.exhausted() {
            return 0;
        }
        let bound = if best <= alpha_orig {
            Bound::Upper
        } else if best >= beta {
            Bound::Lower
        } else {
            Bound::Exact
        };
        self.tt.store(p.hash, idx, depth, bound, to_tt(best, ply), best_move);
        best
    }

    /// Scores root moves; see `four_in_a_row::Searcher::root`.
    fn root(
        &mut self,
        p: &Pos,
        moves: &[CheckersMove],
        depth: u8,
        full_window: bool,
    ) -> Vec<(CheckersMove, i32)> {
        let mut alpha = -WIN - 1;
        let mut scored = Vec::with_capacity(moves.len());
        self.path.push(p.hash);
        for mv in moves {
            let child = p.play(mv);
            let a = if full_window { -WIN - 1 } else { alpha };
            let score = -self.negamax(&child, depth - 1, 1, -WIN - 1, -a);
            if self.budget.exhausted() {
                break;
            }
            alpha = alpha.max(score);
            scored.push((*mv, score));
        }
        self.path.pop();
        scored
    }
}

impl Checkers {
    fn search_pos(&self) -> Pos {
        Pos {
            board: self.board,
            side: self.to_move as usize,
            quiet: self.quiet_plies,
            hash: *self.history.last().expect("current position"),
        }
    }

    /// Earlier positions that a repetition could return to.
    fn earlier_positions(&self) -> &[u64] {
        &self.history[..self.history.len() - 1]
    }

    fn choose_easy(&self, legal: &[CheckersMove], rng: &mut GameRng) -> CheckersMove {
        if legal[0].is_capture() && rng.random_bool(0.5) {
            let most = legal.iter().map(|m| m.captured.count_ones()).max().unwrap_or(0);
            let biggest: Vec<_> =
                legal.iter().copied().filter(|m| m.captured.count_ones() == most).collect();
            return pick(rng, &biggest);
        }
        pick(rng, legal)
    }

    fn choose_medium(&self, legal: &[CheckersMove], rng: &mut GameRng) -> CheckersMove {
        self.choose_medium_with_budget(legal, 2_000_000, rng)
    }

    /// Medium's choice with an explicit node budget (tests use smaller ones).
    /// Falls back to a random legal move if the budget dies before any root
    /// move scores, instead of panicking.
    pub fn choose_medium_with_budget(
        &self,
        legal: &[CheckersMove],
        budget: u64,
        rng: &mut GameRng,
    ) -> CheckersMove {
        let mut s = Searcher::new(budget, 14, self.earlier_positions());
        let scored = s.root(&self.search_pos(), legal, MEDIUM_DEPTH, true);
        let Some(best) = scored.iter().map(|&(_, s)| s).max() else {
            return pick(rng, legal);
        };
        let margin = if is_decisive(best) { 0 } else { 25 };
        let good: Vec<_> =
            scored.iter().filter(|&&(_, s)| s >= best - margin).map(|&(m, _)| m).collect();
        pick(rng, &good)
    }

    /// Hard's choice with an explicit node budget (benchmarks and tests use smaller ones).
    pub fn choose_hard_with_budget(&self, budget: u64, rng: &mut GameRng) -> CheckersMove {
        let mut moves = Vec::new();
        self.legal_moves(&mut moves);
        assert!(!moves.is_empty(), "choose_move called on a finished game");
        if moves.len() == 1 {
            return moves[0];
        }
        // Random order breaks ties between equal moves differently each game.
        moves.shuffle(rng);
        let p = self.search_pos();
        let mut s = Searcher::new(budget, 20, self.earlier_positions());
        let mut best = moves[0];
        for depth in 1..=60 {
            let scored = s.root(&p, &moves, depth, false);
            let Some(&first) = scored.first() else { break };
            let (mv, score) =
                scored.iter().copied().fold(first, |acc, x| if x.1 > acc.1 { x } else { acc });
            best = mv;
            if s.budget.exhausted() || is_decisive(score) {
                break;
            }
            moves.retain(|&m| m != mv);
            moves.insert(0, mv);
        }
        best
    }
}

impl AiPlayer for Checkers {
    fn choose_move(&self, difficulty: Difficulty, rng: &mut GameRng) -> CheckersMove {
        let mut legal = Vec::new();
        self.legal_moves(&mut legal);
        if legal.is_empty() {
            // Finished game: no move exists; return a harmless dummy instead
            // of panicking (Session never asks on a finished game).
            return CheckersMove { path: [0; MAX_PATH], len: 0, captured: 0 };
        }
        if legal.len() == 1 {
            return legal[0];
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
    use crate::ai::testing::match_score;
    use crate::rng::seeded;
    use crate::session::{PlayError, SeatKind, Session};
    use proptest::prelude::*;

    const RED: Seat = 0;
    const BLACK: Seat = 1;

    fn sq(row: u8, col: u8) -> u8 {
        square_at(row, col).unwrap_or_else(|| panic!("({row},{col}) is not a dark square"))
    }

    /// A position from `(row, col, seat, king)` entries.
    fn position(pieces: &[(u8, u8, Seat, bool)], to_move: Seat) -> Checkers {
        let mut squares = [None; 32];
        for &(r, c, seat, king) in pieces {
            squares[sq(r, c) as usize] = Some(Piece { seat, king });
        }
        Checkers::from_pieces(&squares, to_move)
    }

    fn legal(g: &Checkers) -> Vec<CheckersMove> {
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        moves
    }

    fn paths(g: &Checkers) -> Vec<Vec<u8>> {
        legal(g).iter().map(|m| m.path().to_vec()).collect()
    }

    fn mv(g: &Checkers, path: &[u8]) -> CheckersMove {
        *legal(g)
            .iter()
            .find(|m| m.path() == path)
            .unwrap_or_else(|| panic!("{path:?} is not legal"))
    }

    fn hard(g: &Checkers, rng: &mut GameRng) -> CheckersMove {
        let budget = if cfg!(debug_assertions) { HARD_NODE_BUDGET / 100 } else { HARD_NODE_BUDGET };
        g.choose_hard_with_budget(budget, rng)
    }
    fn medium(g: &Checkers, rng: &mut GameRng) -> CheckersMove {
        g.choose_move(Difficulty::Medium, rng)
    }
    fn easy(g: &Checkers, rng: &mut GameRng) -> CheckersMove {
        g.choose_move(Difficulty::Easy, rng)
    }

    fn assert_valid(g: &Checkers) {
        let b = &g.board;
        let all = [b.men[0], b.kings[0], b.men[1], b.kings[1]];
        for i in 0..4 {
            for j in i + 1..4 {
                assert_eq!(all[i] & all[j], 0, "two pieces on one square");
            }
        }
        for s in 0..2 {
            assert_eq!(b.men[s] & CROWN_ROW[s], 0, "uncrowned man on its crowning row");
            assert!(b.own(s).count_ones() <= 12);
        }
        assert!(g.quiet_plies < QUIET_PLY_LIMIT || g.outcome().is_over());
        assert_eq!(*g.history.last().unwrap(), b.hash(g.to_move));
    }

    #[test]
    fn out_of_range_piece_queries_do_not_panic() {
        let g = Checkers::new();
        assert_eq!(g.piece(32), None);
        assert_eq!(g.piece(u8::MAX), None);
        // The len-0 dummy an AI returns on a finished game must be safe
        // to inspect (its `to()` used to underflow).
        let dummy = CheckersMove { path: [0; MAX_PATH], len: 0, captured: 0 };
        assert!(dummy.path().is_empty());
        assert_eq!(dummy.to(), 0);
    }

    #[test]
    fn square_numbering_round_trips() {
        for s in 0..32 {
            let (r, c) = square_coords(s);
            assert_eq!((r + c) % 2, 1, "square {s} must be dark");
            assert_eq!(square_at(r, c), Some(s));
        }
        assert_eq!(square_coords(0), (0, 1));
        assert_eq!(square_coords(4), (1, 0));
        assert_eq!(square_coords(31), (7, 6));
        assert_eq!(square_at(0, 0), None);
        assert_eq!(square_at(8, 1), None);
    }

    #[test]
    fn starting_position() {
        let g = Checkers::new();
        assert_eq!(g.to_move(), RED);
        assert_eq!(g.piece_count(RED), (12, 0));
        assert_eq!(g.piece_count(BLACK), (12, 0));
        for s in 0..12 {
            assert_eq!(g.piece(s), Some(Piece { seat: BLACK, king: false }));
            assert_eq!(g.piece(s + 20), Some(Piece { seat: RED, king: false }));
        }
        for s in 12..20 {
            assert_eq!(g.piece(s), None);
        }
        // Red has 7 opening moves, all from row 5 to row 4.
        let moves = legal(&g);
        assert_eq!(moves.len(), 7);
        assert!(
            moves.iter().all(|m| square_coords(m.from()).0 == 5 && square_coords(m.to()).0 == 4)
        );
        assert!(!g.must_capture());
        assert_eq!(g.movable_squares(), vec![20, 21, 22, 23]);
    }

    #[test]
    fn men_move_forward_only_and_kings_one_square_any_way() {
        let g = position(&[(4, 3, RED, false), (0, 7, BLACK, false)], RED);
        let mut ps = paths(&g);
        ps.sort();
        assert_eq!(ps, vec![vec![sq(4, 3), sq(3, 2)], vec![sq(4, 3), sq(3, 4)]]);

        let g = position(&[(4, 3, BLACK, false), (7, 0, RED, false)], BLACK);
        let tos: Vec<_> = legal(&g).iter().map(|m| square_coords(m.to())).collect();
        assert_eq!(tos.len(), 2);
        assert!(tos.iter().all(|&(r, _)| r == 5), "Black men move down");

        // A king moves one square in all four directions, never further.
        let g = position(&[(4, 3, RED, true), (0, 7, BLACK, false)], RED);
        let mut tos: Vec<_> = legal(&g).iter().map(|m| square_coords(m.to())).collect();
        tos.sort();
        assert_eq!(tos, vec![(3, 2), (3, 4), (5, 2), (5, 4)]);
    }

    #[test]
    fn captures_are_compulsory() {
        // Red man at (5,2) can jump (4,3); Red's other man could make a quiet move.
        let g = position(
            &[(5, 2, RED, false), (5, 6, RED, false), (4, 3, BLACK, false), (0, 1, BLACK, false)],
            RED,
        );
        assert!(g.must_capture());
        assert_eq!(paths(&g), vec![vec![sq(5, 2), sq(3, 4)]]);
        let quiet = CheckersMove::simple(sq(5, 6), sq(4, 5));
        assert!(!g.is_legal(quiet));
        let m = mv(&g, &[sq(5, 2), sq(3, 4)]);
        assert_eq!(m.captured_squares(), vec![sq(4, 3)]);
    }

    /// PARITY §4 BUG: a player could leave a multi-jump chain. A move is the
    /// whole chain, so the partial jump is simply not legal.
    #[test]
    fn multi_jumps_must_be_completed() {
        let g = position(
            &[(6, 1, RED, false), (5, 2, BLACK, false), (3, 4, BLACK, false), (0, 7, BLACK, false)],
            RED,
        );
        assert_eq!(paths(&g), vec![vec![sq(6, 1), sq(4, 3), sq(2, 5)]]);
        let full = legal(&g)[0];
        assert_eq!(full.captured_squares(), vec![sq(5, 2), sq(3, 4)]);
        let mut partial = CheckersMove::simple(sq(6, 1), sq(4, 3));
        partial.captured = bit(sq(5, 2));
        assert!(!g.is_legal(partial), "stopping after the first jump is illegal");
        // Tap-by-tap selection only offers the continuation.
        assert_eq!(g.moves_with_prefix(&[sq(6, 1), sq(4, 3)]), vec![full]);
        assert!(g.moves_with_prefix(&[sq(0, 7)]).is_empty(), "can't switch to another piece");
        let mut after = g.clone();
        after.apply(full);
        assert_eq!(after.piece(sq(2, 5)), Some(Piece { seat: RED, king: false }));
        assert_eq!(after.piece(sq(5, 2)), None);
        assert_eq!(after.piece(sq(3, 4)), None);
        assert_eq!(after.to_move(), BLACK, "the turn passes only after the whole chain");
    }

    /// PARITY §4 BUG: the AI didn't continue its own multi-jumps.
    #[test]
    fn ai_completes_its_multi_jumps() {
        let g = position(
            &[(1, 2, BLACK, false), (2, 3, RED, false), (4, 5, RED, false), (7, 0, RED, false)],
            BLACK,
        );
        assert_eq!(paths(&g), vec![vec![sq(1, 2), sq(3, 4), sq(5, 6)]]);
        for d in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
            let m = g.choose_move(d, &mut seeded(1));
            assert_eq!(m.path(), &[sq(1, 2), sq(3, 4), sq(5, 6)], "{d:?}");
            assert_eq!(m.captured_squares().len(), 2);
        }
    }

    #[test]
    fn any_capture_may_be_chosen_not_only_the_longest() {
        let g = position(
            &[(5, 2, RED, false), (4, 1, BLACK, false), (4, 3, BLACK, false), (2, 5, BLACK, false)],
            RED,
        );
        let mut ps = paths(&g);
        ps.sort();
        assert_eq!(ps, vec![vec![sq(5, 2), sq(3, 0)], vec![sq(5, 2), sq(3, 4), sq(1, 6)]]);
    }

    #[test]
    fn crowning_ends_the_move() {
        // After jumping onto row 0 the new king could jump (1,6), but the move ends.
        let g = position(
            &[(2, 3, RED, false), (1, 4, BLACK, false), (1, 6, BLACK, false), (7, 6, RED, false)],
            RED,
        );
        let m = mv(&g, &[sq(2, 3), sq(0, 5)]);
        assert_eq!(paths(&g), vec![vec![sq(2, 3), sq(0, 5)]]);
        assert!(g.crowns(&m));
        let mut after = g.clone();
        after.apply(m);
        assert_eq!(after.piece(sq(0, 5)), Some(Piece { seat: RED, king: true }));
        assert_eq!(after.to_move(), BLACK);
        // A quiet move onto the far row crowns too.
        let g = position(&[(1, 2, RED, false), (7, 6, BLACK, false)], RED);
        let m = mv(&g, &[sq(1, 2), sq(0, 1)]);
        let mut after = g.clone();
        after.apply(m);
        assert_eq!(after.piece(sq(0, 1)), Some(Piece { seat: RED, king: true }));
    }

    #[test]
    fn kings_capture_backwards_and_men_do_not() {
        let king = position(&[(3, 2, RED, true), (4, 3, BLACK, false), (0, 7, BLACK, false)], RED);
        assert_eq!(paths(&king), vec![vec![sq(3, 2), sq(5, 4)]]);
        let man = position(&[(3, 2, RED, false), (4, 3, BLACK, false), (0, 7, BLACK, false)], RED);
        assert!(!man.must_capture());
    }

    #[test]
    fn a_king_can_not_jump_the_same_piece_twice() {
        // A king at (4,1) can jump a full square loop (4,1)→(2,3)→(4,5)→(6,3)→(4,1)
        // in either direction; each man is taken once and the loop stops there.
        let g = position(
            &[
                (4, 1, RED, true),
                (3, 2, BLACK, false),
                (3, 4, BLACK, false),
                (5, 2, BLACK, false),
                (5, 4, BLACK, false),
            ],
            RED,
        );
        for m in legal(&g) {
            assert_eq!(m.captured.count_ones() as usize, m.path().len() - 1);
            let caps = m.captured_squares();
            let mut dedup = caps.clone();
            dedup.sort();
            dedup.dedup();
            assert_eq!(dedup.len(), caps.len());
        }
        // The full loop takes all four and comes back to the start, both ways round.
        let loops =
            legal(&g).iter().filter(|m| m.captured.count_ones() == 4 && m.to() == m.from()).count();
        assert_eq!(loops, 2);
    }

    #[test]
    fn losing_all_pieces_or_all_moves_loses() {
        let mut g = position(&[(5, 2, RED, false), (4, 3, BLACK, false)], RED);
        g.apply(mv(&g, &[sq(5, 2), sq(3, 4)]));
        assert_eq!(g.outcome(), Outcome::Won(RED));
        assert!(legal(&g).is_empty());

        // Black's only man is blocked by Red's back row and can't jump off the board.
        let g = position(&[(6, 1, BLACK, false), (7, 0, RED, false), (7, 2, RED, false)], BLACK);
        assert_eq!(g.outcome(), Outcome::Won(RED));
    }

    #[test]
    fn forty_quiet_moves_each_is_a_draw() {
        let mut g = position(
            &[(0, 1, RED, true), (7, 6, BLACK, true), (3, 0, RED, false), (4, 7, BLACK, false)],
            RED,
        );
        // Pretend 79 quiet plies have passed (no capture, no man move).
        g.quiet_plies = QUIET_PLY_LIMIT - 1;
        let king_move = mv(&g, &[sq(0, 1), sq(1, 2)]);
        let mut drawn = g.clone();
        drawn.apply(king_move);
        assert_eq!(drawn.outcome(), Outcome::Draw);
        // A man move resets the count instead.
        let man_move = mv(&g, &[sq(3, 0), sq(2, 1)]);
        let mut reset = g.clone();
        reset.apply(man_move);
        assert_eq!(reset.outcome(), Outcome::Ongoing);
        assert_eq!(reset.quiet_plies(), 0);
        // King moves count up.
        let mut g = g.clone();
        g.quiet_plies = 0;
        g.apply(king_move);
        assert_eq!(g.quiet_plies(), 1);
    }

    #[test]
    fn threefold_repetition_is_a_draw() {
        let mut g = position(&[(0, 1, RED, true), (7, 6, BLACK, true)], RED);
        let shuffle = [
            [sq(0, 1), sq(1, 2)],
            [sq(7, 6), sq(6, 5)],
            [sq(1, 2), sq(0, 1)],
            [sq(6, 5), sq(7, 6)],
        ];
        for i in 0..8 {
            assert_eq!(g.outcome(), Outcome::Ongoing, "ply {i}");
            let m = mv(&g, &shuffle[i % 4]);
            g.apply(m);
        }
        // The start position has now occurred three times.
        assert_eq!(g.outcome(), Outcome::Draw);
    }

    /// PARITY §4 BUG: a human could move the AI's pieces during its turn.
    #[test]
    fn humans_can_not_move_for_the_ai() {
        let mut s =
            Session::new(Checkers::new(), vec![SeatKind::Human, SeatKind::Ai(Difficulty::Easy)], 4);
        let red = mv(s.state(), &[sq(5, 2), sq(4, 3)]);
        s.play_human(red).unwrap();
        // Black (the AI) to move: a human can't play any Black move.
        let black = legal(s.state())[0];
        assert_eq!(s.play_human(black), Err(PlayError::NotYourTurn));
        s.play_ai().unwrap();
        // And on the human's turn, Black's pieces can't be moved.
        let mut moves = Vec::new();
        s.state().board.gen_moves(BLACK as usize, &mut moves);
        assert_eq!(s.play_human(moves[0]), Err(PlayError::IllegalMove));
    }

    #[test]
    fn ai_can_play_red_and_move_first() {
        let mut s =
            Session::new(Checkers::new(), vec![SeatKind::Ai(Difficulty::Hard), SeatKind::Human], 4);
        assert!(s.ai_to_move());
        s.play_ai().unwrap();
        assert_eq!(s.to_move(), BLACK);
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = position(
            &[(5, 2, RED, false), (4, 1, BLACK, false), (4, 3, BLACK, false), (2, 5, BLACK, false)],
            RED,
        );
        let moves = legal(&g);
        for (i, &m) in moves.iter().enumerate() {
            assert_eq!(g.encode_move(m), i as u32);
            assert_eq!(g.decode_move(i as u32), Some(m));
        }
        assert_eq!(g.decode_move(moves.len() as u32), None);
        assert_eq!(g.encode_move(CheckersMove::simple(0, 4)), u32::MAX);
    }

    #[test]
    fn medium_falls_back_when_budget_exhausted() {
        // With a zero/tiny budget the first root move may never score; Medium must
        // fall back to a legal move instead of panicking on an empty scored list.
        let g = Checkers::new();
        let mut legal = Vec::new();
        g.legal_moves(&mut legal);
        assert!(legal.len() > 1);
        let m = g.choose_medium_with_budget(&legal, 0, &mut seeded(3));
        assert!(legal.contains(&m), "fallback move must be legal");
    }

    #[test]
    fn medium_and_hard_do_not_hang_a_piece() {
        // Moving to (4,3) or (4,5) lets Black's (3,4) man jump into the square
        // Red just left; (4,1) and (4,7) are safe.
        let g = position(
            &[(5, 2, RED, false), (5, 6, RED, false), (3, 4, BLACK, false), (0, 1, BLACK, false)],
            RED,
        );
        for d in [Difficulty::Medium, Difficulty::Hard] {
            for seed in 0..5 {
                let m = g.choose_move(d, &mut seeded(seed));
                let mut after = g.clone();
                after.apply(m);
                assert!(!after.must_capture(), "{d:?} hung a piece with {m:?}");
            }
        }
    }

    #[test]
    fn hard_beats_easy() {
        let (w, d, l) = match_score(&Checkers::new(), &hard, &easy, 20, 1000);
        assert!(w >= 18, "Hard vs Easy: {w} wins, {d} draws, {l} losses");
    }

    #[test]
    fn hard_is_at_least_as_strong_as_medium() {
        let (w, d, l) = match_score(&Checkers::new(), &hard, &medium, 20, 1000);
        assert!(w > l + 3, "Hard vs Medium: {w} wins, {d} draws, {l} losses");
    }

    #[test]
    fn medium_beats_easy() {
        let (w, d, l) = match_score(&Checkers::new(), &medium, &easy, 20, 1000);
        assert!(w >= 15, "Medium vs Easy: {w} wins, {d} draws, {l} losses");
    }

    fn random_game(choices: &[usize]) -> (Checkers, Vec<CheckersMove>) {
        let mut g = Checkers::new();
        let mut log = Vec::new();
        for &c in choices {
            if g.outcome().is_over() {
                break;
            }
            let moves = legal(&g);
            let m = moves[c % moves.len()];
            g.apply(m);
            log.push(m);
        }
        (g, log)
    }

    proptest! {
        #![proptest_config(ProptestConfig::with_cases(64))]

        #[test]
        fn random_playouts_stay_valid(choices in proptest::collection::vec(0usize..64, 1..400)) {
            let mut g = Checkers::new();
            let mut log = Vec::new();
            for &c in &choices {
                if g.outcome().is_over() {
                    break;
                }
                let moves = legal(&g);
                prop_assert!(!moves.is_empty());
                // Sorted and either all captures or none.
                prop_assert!(moves.windows(2).all(|w| w[0] < w[1]));
                prop_assert!(moves.iter().all(|m| m.is_capture() == moves[0].is_capture()));
                let m = moves[c % moves.len()];
                let code = g.encode_move(m);
                prop_assert_eq!(g.decode_move(code), Some(m));
                let before = g.clone();
                g.apply(m);
                log.push(m);
                assert_valid(&g);
                let o = 1 - before.to_move as usize;
                prop_assert_eq!(
                    before.board.own(o).count_ones() - g.board.own(o).count_ones(),
                    m.captured.count_ones()
                );
            }
            let mut replay = Checkers::new();
            for &m in &log {
                prop_assert!(replay.is_legal(m));
                replay.apply(m);
            }
            prop_assert_eq!(replay, g);
        }

        #[test]
        fn random_playouts_finish(seed in 0u64..10_000) {
            // Random games always end (the draw rules guarantee it).
            let mut rng = seeded(seed);
            let mut g = Checkers::new();
            let mut plies = 0;
            while !g.outcome().is_over() {
                let moves = legal(&g);
                g.apply(pick(&mut rng, &moves));
                plies += 1;
                prop_assert!(plies < 5000);
            }
        }

        #[test]
        fn ai_never_plays_an_illegal_move(choices in proptest::collection::vec(0usize..64, 0..80), seed in 0u64..1000) {
            let (g, _) = random_game(&choices);
            prop_assume!(!g.outcome().is_over());
            let mut rng = seeded(seed);
            for m in [easy(&g, &mut rng), medium(&g, &mut rng), g.choose_hard_with_budget(5_000, &mut rng)] {
                prop_assert!(g.is_legal(m));
            }
        }
    }
}
