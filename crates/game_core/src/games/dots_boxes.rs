//! Dots & Boxes. See PARITY.md §7.
//!
//! **Rules**
//! - A grid of `rows × cols` boxes (3–6 each, default 4×4), so
//!   `(rows + 1) × (cols + 1)` dots. Two seats; seat 0 moves first.
//! - A move draws one undrawn line between two neighbouring dots.
//! - Completing a box (drawing its fourth side) claims it. A move can complete
//!   one or two boxes; either way the same seat moves again ([`Rules::to_move`]
//!   doesn't change). A move that completes nothing passes the turn.
//! - When every box is claimed, the seat with more boxes wins; equal is a draw.
//!
//! **Line numbering (move codes)** — a move's `u32` code is its line index:
//! - Horizontal lines first: the line on dot row `r` (0 = top, `0..=rows`)
//!   from column `c` to `c + 1` (`0..cols`) is `r * cols + c`.
//! - Then vertical lines: the line in box row `r` (`0..rows`) on dot column `c`
//!   (`0..=cols`, 0 = left edge) is `H + r * (cols + 1) + c`, where
//!   `H = (rows + 1) * cols` is the number of horizontal lines.
//! - Box `(r, c)` has index `r * cols + c`; its sides are top `r*cols + c`,
//!   bottom `(r+1)*cols + c`, left `H + r*(cols+1) + c` and right that plus 1.
//!
//! [`DotsBoxes::horizontal_line`], [`DotsBoxes::vertical_line`],
//! [`DotsBoxes::line_dots`] and [`DotsBoxes::box_lines`] do these conversions.
//!
//! **AI**
//! - Easy: a random line.
//! - Medium: takes any box it can; otherwise draws a line that doesn't give a
//!   box a third side; when every line does, gives away as few boxes as it can.
//! - Hard: plays the endgame properly. It searches the game exactly once the
//!   number of safe lines (lines that don't give away a box) is small, which
//!   covers the fight over the long-chain parity, and the whole loony endgame:
//!   it counts chains and loops, opens the cheapest ones, and keeps control by
//!   double-dealing (declining the last two boxes of a chain or the last four
//!   of a loop) when that wins more. The search is bounded by
//!   [`HARD_NODE_BUDGET`]; earlier in the game it plays random safe lines.

use crate::ai::{Bound, NodeBudget, TransTable, pick};
use crate::rng::GameRng;
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};
use rand::seq::SliceRandom;

pub const MIN_SIZE: u8 = 3;
pub const MAX_SIZE: u8 = 6;
pub const DEFAULT_SIZE: u8 = 4;

/// Node budget for Hard's exact search: at most about 0.2 s on an
/// Apple-silicon desktop in release builds (see `benches/board_dots_boxes.rs`),
/// leaving room for slower phones under PLAN.md §8's 1 s.
pub const HARD_NODE_BUDGET: u64 = 1_000_000;
/// Hard only tries an exact search when at most this many safe lines remain;
/// with more, the search can't finish within the budget anyway.
pub const HARD_SAFE_LINE_LIMIT: usize = 22;

const NONE: u8 = u8::MAX;
const MAX_BOXES: usize = (MAX_SIZE as usize) * (MAX_SIZE as usize);
const MAX_LINES: usize = 2 * (MAX_SIZE as usize) * (MAX_SIZE as usize + 1);

/// Why a board size was rejected.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct InvalidSize;

/// A Dots & Boxes game.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub struct DotsBoxes {
    rows: u8,
    cols: u8,
    /// Lines drawn by each seat (bit = line index). Serialised as decimal
    /// strings: JSON numbers cannot hold u128.
    #[serde(serialize_with = "ser_u128_pair", deserialize_with = "de_u128_pair")]
    lines: [u128; 2],
    /// Boxes claimed by each seat (bit = box index).
    boxes: [u64; 2],
    /// Boxes completed by the most recent move.
    last_completed: u64,
    to_move: Seat,
}

impl Default for DotsBoxes {
    fn default() -> Self {
        Self::new(DEFAULT_SIZE, DEFAULT_SIZE).expect("default size is valid")
    }
}

impl DotsBoxes {
    /// A new game with `rows × cols` boxes (each 3–6).
    pub fn new(rows: u8, cols: u8) -> Result<Self, InvalidSize> {
        if !(MIN_SIZE..=MAX_SIZE).contains(&rows) || !(MIN_SIZE..=MAX_SIZE).contains(&cols) {
            return Err(InvalidSize);
        }
        Ok(Self { rows, cols, lines: [0; 2], boxes: [0; 2], last_completed: 0, to_move: 0 })
    }

    pub fn rows(&self) -> u8 {
        self.rows
    }

    pub fn cols(&self) -> u8 {
        self.cols
    }

    /// Number of horizontal lines (`H` in the module docs).
    fn h_count(&self) -> u16 {
        (self.rows as u16 + 1) * self.cols as u16
    }

    pub fn line_count(&self) -> u16 {
        self.h_count() + self.rows as u16 * (self.cols as u16 + 1)
    }

    pub fn box_count(&self) -> u8 {
        self.rows * self.cols
    }

    /// Index of the horizontal line on dot row `row` (0..=rows) between dot
    /// columns `col` and `col + 1` (col 0..cols).
    pub fn horizontal_line(&self, row: u8, col: u8) -> Option<u16> {
        (row <= self.rows && col < self.cols).then(|| row as u16 * self.cols as u16 + col as u16)
    }

    /// Index of the vertical line in box row `row` (0..rows) on dot column
    /// `col` (0..=cols).
    pub fn vertical_line(&self, row: u8, col: u8) -> Option<u16> {
        (row < self.rows && col <= self.cols)
            .then(|| self.h_count() + row as u16 * (self.cols as u16 + 1) + col as u16)
    }

    /// The two dots a line joins, as `(dot_row, dot_col)` pairs.
    pub fn line_dots(&self, line: u16) -> Option<((u8, u8), (u8, u8))> {
        if line >= self.line_count() {
            return None;
        }
        let h = self.h_count();
        Some(if line < h {
            let (r, c) = ((line / self.cols as u16) as u8, (line % self.cols as u16) as u8);
            ((r, c), (r, c + 1))
        } else {
            let v = line - h;
            let w = self.cols as u16 + 1;
            let (r, c) = ((v / w) as u8, (v % w) as u8);
            ((r, c), (r + 1, c))
        })
    }

    /// The four sides of box `b`: top, bottom, left, right.
    pub fn box_lines(&self, b: u8) -> [u16; 4] {
        let (r, c) = (b / self.cols, b % self.cols);
        let top = r as u16 * self.cols as u16 + c as u16;
        let bottom = top + self.cols as u16;
        let left = self.h_count() + r as u16 * (self.cols as u16 + 1) + c as u16;
        [top, bottom, left, left + 1]
    }

    /// The boxes on either side of a line (one of them is `None` on the edge).
    pub fn line_boxes(&self, line: u16) -> [Option<u8>; 2] {
        let h = self.h_count();
        let (rows, cols) = (self.rows as u16, self.cols as u16);
        if line < h {
            let (r, c) = (line / cols, line % cols);
            let above = (r > 0).then(|| ((r - 1) * cols + c) as u8);
            let below = (r < rows).then(|| (r * cols + c) as u8);
            [above, below]
        } else {
            let v = line - h;
            let (r, c) = (v / (cols + 1), v % (cols + 1));
            let left = (c > 0).then(|| (r * cols + c - 1) as u8);
            let right = (c < cols).then(|| (r * cols + c) as u8);
            [left, right]
        }
    }

    fn drawn(&self) -> u128 {
        self.lines[0] | self.lines[1]
    }

    fn all_lines(&self) -> u128 {
        let n = self.line_count();
        if n == 128 { u128::MAX } else { (1u128 << n) - 1 }
    }

    fn box_mask(&self, b: u8) -> u128 {
        self.box_lines(b).iter().fold(0, |m, &l| m | 1 << l)
    }

    /// Who drew `line`, if anyone.
    pub fn line_owner(&self, line: u16) -> Option<Seat> {
        if line >= 128 {
            return None;
        }
        (0..2u8).find(|&s| self.lines[s as usize] & (1 << line) != 0)
    }

    pub fn is_drawn(&self, line: u16) -> bool {
        line < 128 && self.drawn() & (1 << line) != 0
    }

    /// Who claimed box `b`, if anyone.
    pub fn box_owner(&self, b: u8) -> Option<Seat> {
        if b >= 64 {
            return None;
        }
        (0..2u8).find(|&s| self.boxes[s as usize] & (1 << b) != 0)
    }

    /// Number of drawn sides of box `b` (0–4; 0 for an out-of-range box).
    pub fn sides_drawn(&self, b: u8) -> u8 {
        if b >= self.box_count() {
            return 0;
        }
        (self.box_mask(b) & self.drawn()).count_ones() as u8
    }

    /// Boxes claimed by `seat` (0 for an out-of-range seat).
    pub fn score(&self, seat: Seat) -> u8 {
        if seat > 1 {
            return 0;
        }
        self.boxes[seat as usize].count_ones() as u8
    }

    pub fn scores(&self) -> [u8; 2] {
        [self.score(0), self.score(1)]
    }

    /// Boxes completed by the most recent move (empty if it completed none),
    /// for animating the claim.
    pub fn last_completed_boxes(&self) -> Vec<u8> {
        (0..self.box_count()).filter(|&b| self.last_completed & (1 << b) != 0).collect()
    }

    /// Plays `lines` in order from a new `rows × cols` game. `None` if the
    /// size or any move is invalid.
    pub fn from_moves(rows: u8, cols: u8, lines: &[u16]) -> Option<Self> {
        let mut g = Self::new(rows, cols).ok()?;
        for &l in lines {
            if !g.is_legal(l) {
                return None;
            }
            g.apply(l);
        }
        Some(g)
    }
}

impl Rules for DotsBoxes {
    /// A line index (see the module docs).
    type Move = u16;

    fn seats(&self) -> u8 {
        2
    }

    fn to_move(&self) -> Seat {
        self.to_move
    }

    fn legal_moves(&self, out: &mut Vec<u16>) {
        let free = self.all_lines() & !self.drawn();
        out.extend((0..self.line_count()).filter(|&l| free & (1 << l) != 0));
    }

    fn apply(&mut self, line: u16) {
        if line >= self.line_count() {
            return;
        }
        debug_assert!(self.is_legal(line), "line {line} is not free");
        let seat = self.to_move as usize;
        self.lines[seat] |= 1 << line;
        let drawn = self.drawn();
        self.last_completed = 0;
        for b in self.line_boxes(line).into_iter().flatten() {
            let m = self.box_mask(b);
            if drawn & m == m {
                self.boxes[seat] |= 1 << b;
                self.last_completed |= 1 << b;
            }
        }
        if self.last_completed == 0 {
            self.to_move = 1 - self.to_move;
        }
    }

    fn outcome(&self) -> Outcome {
        let [a, b] = self.scores();
        if a + b < self.box_count() {
            Outcome::Ongoing
        } else if a > b {
            Outcome::Won(0)
        } else if b > a {
            Outcome::Won(1)
        } else {
            Outcome::Draw
        }
    }

    fn is_legal(&self, line: u16) -> bool {
        line < self.line_count() && self.drawn() & (1 << line) == 0
    }

    fn move_squares(&self, mv: Self::Move) -> Vec<u8> {
        vec![mv as u8]
    }

    fn encode_move(&self, line: u16) -> u32 {
        line as u32
    }

    fn decode_move(&self, code: u32) -> Option<u16> {
        (code < self.line_count() as u32).then_some(code as u16)
    }
}

// ---------------------------------------------------------------------------
// AI
//
// Terms (from "strings and coins"): a box's *degree* is its number of
// undrawn sides. A box of degree 1 can be taken. A *safe* line gives no box a
// third side. Boxes of degree 2 form *chains* (ending at the edge or at a box
// of degree 3–4) and *loops*. Once no safe line is left, every move opens a
// chain or loop for the opponent (a *loony* endgame).
// ---------------------------------------------------------------------------

/// Board geometry as lookup tables.
struct Geo {
    lines: usize,
    boxes: usize,
    all: u128,
    box_mask: [u128; MAX_BOXES],
    line_boxes: [[u8; 2]; MAX_LINES],
}

impl Geo {
    fn new(g: &DotsBoxes) -> Self {
        let mut geo = Geo {
            lines: g.line_count() as usize,
            boxes: g.box_count() as usize,
            all: g.all_lines(),
            box_mask: [0; MAX_BOXES],
            line_boxes: [[NONE; 2]; MAX_LINES],
        };
        for b in 0..geo.boxes {
            geo.box_mask[b] = g.box_mask(b as u8);
        }
        for l in 0..geo.lines {
            let [a, b] = g.line_boxes(l as u16);
            geo.line_boxes[l] = [a.unwrap_or(NONE), b.unwrap_or(NONE)];
        }
        geo
    }

    #[inline]
    fn degrees(&self, drawn: u128) -> [u8; MAX_BOXES] {
        let mut d = [0u8; MAX_BOXES];
        for (b, deg) in d.iter_mut().enumerate().take(self.boxes) {
            *deg = (self.box_mask[b] & !drawn).count_ones() as u8;
        }
        d
    }

    /// The box across `line` from box `b` (or `NONE` at the edge).
    #[inline]
    fn across(&self, line: usize, b: usize) -> u8 {
        let [x, y] = self.line_boxes[line];
        if x as usize == b { y } else { x }
    }

    /// Undrawn sides of box `b` other than `except`, lowest first.
    #[inline]
    fn other_free_side(&self, drawn: u128, b: usize, except: usize) -> usize {
        (self.box_mask[b] & !drawn & !(1u128 << except)).trailing_zeros() as usize
    }

    /// Number of boxes `line` completes when drawn on top of `drawn`.
    #[inline]
    fn completes(&self, drawn: u128, line: usize) -> i32 {
        let after = drawn | 1 << line;
        self.line_boxes[line]
            .iter()
            .filter(|&&b| {
                b != NONE && after & self.box_mask[b as usize] == self.box_mask[b as usize]
            })
            .count() as i32
    }

    /// Lines that give no box a third side.
    fn safe_lines(&self, drawn: u128, deg: &[u8; MAX_BOXES]) -> u128 {
        let mut unsafe_lines = 0u128;
        for b in 0..self.boxes {
            if deg[b] <= 2 {
                unsafe_lines |= self.box_mask[b];
            }
        }
        self.all & !drawn & !unsafe_lines
    }

    /// How many boxes the opponent takes by greedily capturing after `line`.
    fn giveaway(&self, drawn: u128, line: usize) -> i32 {
        let mut d = drawn | 1 << line;
        let mut taken = self.completes(drawn, line);
        loop {
            let deg = self.degrees(d);
            let Some(b) = (0..self.boxes).find(|&b| deg[b] == 1) else { break };
            let l = (self.box_mask[b] & !d).trailing_zeros() as usize;
            taken += self.completes(d, l);
            d |= 1 << l;
        }
        taken
    }
}

fn bits(mut m: u128) -> impl Iterator<Item = usize> {
    std::iter::from_fn(move || {
        (m != 0).then(|| {
            let i = m.trailing_zeros() as usize;
            m &= m - 1;
            i
        })
    })
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Phase {
    /// A box can be taken.
    Capture,
    /// Safe lines remain.
    Safe,
    /// Every line opens a chain or loop.
    Loony,
}

/// Exact search of the rest of the game. Scores are the boxes the side to
/// move will still get minus the opponent's.
struct Solver<'a> {
    geo: &'a Geo,
    budget: NodeBudget,
    tt: TransTable<u128, u8>,
}

#[inline]
fn tt_index(d: u128) -> u64 {
    ((d as u64) ^ ((d >> 64) as u64).rotate_left(29)).wrapping_mul(0x9E37_79B9_7F4A_7C15) >> 16
}

impl Solver<'_> {
    /// The moves worth searching here (a much smaller set than every line,
    /// using standard results: an ordinary free box is always worth taking,
    /// and only the end of a chain or loop is a real decision).
    fn candidates(&self, drawn: u128, out: &mut Vec<u8>) -> Phase {
        let geo = self.geo;
        let deg = geo.degrees(drawn);
        // Capturable boxes.
        let mut decision: Option<(usize, usize)> = None;
        for b in 0..geo.boxes {
            if deg[b] != 1 {
                continue;
            }
            let l = (geo.box_mask[b] & !drawn).trailing_zeros() as usize;
            let n = geo.across(l, b);
            if n == NONE || deg[n as usize] != 2 {
                out.push(l as u8);
                return Phase::Capture;
            }
            // `n` continues the chain through its other side `m` to `e`.
            let n = n as usize;
            let m = geo.other_free_side(drawn, n, l);
            let e = geo.across(m, n);
            let at_end = if e == NONE {
                true
            } else {
                let e = e as usize;
                match deg[e] {
                    3 | 4 => true,
                    // Last four boxes of an opened loop: b-n-e-f with f takeable too.
                    2 => {
                        let k = geo.other_free_side(drawn, e, m);
                        let f = geo.across(k, e);
                        f != NONE && f as usize != n && deg[f as usize] == 1
                    }
                    _ => false,
                }
            };
            if !at_end {
                out.push(l as u8);
                return Phase::Capture;
            }
            decision.get_or_insert((l, m));
        }
        if let Some((take, decline)) = decision {
            // Take the box, or decline the last two (double-deal) to keep control.
            out.push(take as u8);
            out.push(decline as u8);
            return Phase::Capture;
        }
        let safe = geo.safe_lines(drawn, &deg);
        if safe != 0 {
            out.extend(bits(safe).map(|l| l as u8));
            return Phase::Safe;
        }
        // Loony: one opening per chain or loop. Lines of a chain are joined
        // through its degree-2 boxes (union-find over lines).
        let mut parent: [u8; MAX_LINES] = std::array::from_fn(|i| i as u8);
        fn find(p: &mut [u8; MAX_LINES], mut x: usize) -> usize {
            while p[x] as usize != x {
                p[x] = p[p[x] as usize];
                x = p[x] as usize;
            }
            x
        }
        for b in 0..geo.boxes {
            if deg[b] == 2 {
                let free = geo.box_mask[b] & !drawn;
                let a = free.trailing_zeros() as usize;
                let c = 127 - free.leading_zeros() as usize;
                let (ra, rc) = (find(&mut parent, a), find(&mut parent, c));
                parent[ra] = rc as u8;
            }
        }
        // Per component, prefer a line between two of its boxes: for a chain
        // of two that is the middle line (the "hard-hearted handout", which
        // leaves no chance to double-deal).
        let mut chosen = [NONE; MAX_LINES];
        let mut interior = [false; MAX_LINES];
        for l in bits(geo.all & !drawn) {
            let r = find(&mut parent, l);
            let [x, y] = geo.line_boxes[l];
            let inner = x != NONE && y != NONE && deg[x as usize] == 2 && deg[y as usize] == 2;
            if chosen[r] == NONE || (inner && !interior[r]) {
                chosen[r] = l as u8;
                interior[r] = inner;
            }
        }
        out.extend(chosen.iter().copied().filter(|&l| l != NONE));
        Phase::Loony
    }

    fn negamax(&mut self, drawn: u128, mut alpha: i32, beta: i32) -> i32 {
        if !self.budget.tick() {
            return 0;
        }
        if drawn == self.geo.all {
            return 0;
        }
        let idx = tt_index(drawn);
        if let Some(e) = self.tt.probe(drawn, idx) {
            let s = e.score;
            match e.bound {
                Bound::Exact => return s,
                Bound::Lower if s >= beta => return s,
                Bound::Upper if s <= alpha => return s,
                _ => {}
            }
        }
        let mut moves = Vec::with_capacity(8);
        self.candidates(drawn, &mut moves);
        let alpha_orig = alpha;
        let mut best = i32::MIN;
        for &l in &moves {
            let score = self.score_move(drawn, l as usize, alpha, beta);
            if self.budget.exhausted() {
                return 0;
            }
            best = best.max(score);
            alpha = alpha.max(best);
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
        self.tt.store(drawn, idx, 0, bound, best, None);
        best
    }

    /// Value of drawing `line` for the side to move, within (alpha, beta).
    #[inline]
    fn score_move(&mut self, drawn: u128, line: usize, alpha: i32, beta: i32) -> i32 {
        let k = self.geo.completes(drawn, line);
        let next = drawn | 1 << line;
        if k > 0 {
            // Same player moves again.
            k + self.negamax(next, alpha - k, beta - k)
        } else {
            -self.negamax(next, -beta, -alpha)
        }
    }
}

impl DotsBoxes {
    fn choose_medium(&self, rng: &mut GameRng) -> u16 {
        let geo = Geo::new(self);
        let drawn = self.drawn();
        let deg = geo.degrees(drawn);
        let takes: Vec<u16> = (0..geo.boxes)
            .filter(|&b| deg[b] == 1)
            .map(|b| (geo.box_mask[b] & !drawn).trailing_zeros() as u16)
            .collect();
        if !takes.is_empty() {
            return pick(rng, &takes);
        }
        let safe: Vec<u16> = bits(geo.safe_lines(drawn, &deg)).map(|l| l as u16).collect();
        if !safe.is_empty() {
            return pick(rng, &safe);
        }
        self.smallest_giveaway(&geo, rng)
    }

    /// The line that hands the opponent the fewest boxes (random among ties).
    fn smallest_giveaway(&self, geo: &Geo, rng: &mut GameRng) -> u16 {
        let drawn = self.drawn();
        let scored: Vec<(u16, i32)> =
            bits(geo.all & !drawn).map(|l| (l as u16, geo.giveaway(drawn, l))).collect();
        let least = scored.iter().map(|&(_, g)| g).min().expect("a free line");
        let best: Vec<u16> = scored.iter().filter(|&&(_, g)| g == least).map(|&(l, _)| l).collect();
        pick(rng, &best)
    }

    /// Hard's choice with an explicit node budget (benchmarks and tests use smaller ones).
    pub fn choose_hard_with_budget(&self, budget: u64, rng: &mut GameRng) -> u16 {
        let geo = Geo::new(self);
        let drawn = self.drawn();
        let mut solver =
            Solver { geo: &geo, budget: NodeBudget::new(budget), tt: TransTable::new(18) };
        let mut moves = Vec::new();
        let phase = solver.candidates(drawn, &mut moves);
        if moves.len() == 1 {
            return moves[0] as u16;
        }
        if phase == Phase::Safe && moves.len() > HARD_SAFE_LINE_LIMIT {
            return pick(rng, &moves) as u16;
        }
        moves.shuffle(rng);
        let mut best = None;
        let mut alpha = -(MAX_BOXES as i32) - 1;
        for &l in &moves {
            let score = solver.score_move(drawn, l as usize, alpha, MAX_BOXES as i32 + 1);
            if solver.budget.exhausted() {
                best = None;
                break;
            }
            if score > alpha {
                alpha = score;
                best = Some(l);
            }
        }
        match (best, phase) {
            (Some(l), _) => l as u16,
            // The search didn't finish: fall back to simple rules.
            (None, Phase::Safe) => pick(rng, &moves) as u16,
            (None, Phase::Capture) => {
                moves.iter().copied().min_by_key(|&l| -geo.completes(drawn, l as usize)).unwrap()
                    as u16
            }
            (None, Phase::Loony) => self.smallest_giveaway(&geo, rng),
        }
    }
}

impl AiPlayer for DotsBoxes {
    fn choose_move(&self, difficulty: Difficulty, rng: &mut GameRng) -> u16 {
        let mut legal = Vec::new();
        self.legal_moves(&mut legal);
        if legal.is_empty() {
            return 0; // finished game: harmless dummy, see checkers
        }
        match difficulty {
            Difficulty::Easy => pick(rng, &legal),
            Difficulty::Medium => self.choose_medium(rng),
            Difficulty::Hard => self.choose_hard_with_budget(HARD_NODE_BUDGET, rng),
        }
    }
}

/// Serialises a `[u128; 2]` as two decimal strings (JSON-safe).
fn ser_u128_pair<S: serde::Serializer>(v: &[u128; 2], s: S) -> Result<S::Ok, S::Error> {
    use serde::ser::SerializeSeq;
    let mut seq = s.serialize_seq(Some(2))?;
    for x in v {
        seq.serialize_element(&x.to_string())?;
    }
    seq.end()
}

/// Parses the decimal-string pair written by [`ser_u128_pair`].
fn de_u128_pair<'de, D: serde::Deserializer<'de>>(d: D) -> Result<[u128; 2], D::Error> {
    let v = <Vec<String> as serde::Deserialize>::deserialize(d)?;
    let mut out = [0u128; 2];
    for (i, text) in v.into_iter().enumerate().take(2) {
        out[i] = text.parse().map_err(serde::de::Error::custom)?;
    }
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ai::testing::match_score;
    use crate::rng::seeded;
    use crate::session::{SeatKind, Session};
    use proptest::prelude::*;

    fn hard(g: &DotsBoxes, rng: &mut GameRng) -> u16 {
        let budget = if cfg!(debug_assertions) { HARD_NODE_BUDGET / 10 } else { HARD_NODE_BUDGET };
        g.choose_hard_with_budget(budget, rng)
    }
    fn medium(g: &DotsBoxes, rng: &mut GameRng) -> u16 {
        g.choose_move(Difficulty::Medium, rng)
    }
    fn easy(g: &DotsBoxes, rng: &mut GameRng) -> u16 {
        g.choose_move(Difficulty::Easy, rng)
    }

    /// A position where every line except `undrawn` has been drawn. Boxes
    /// already complete go to seat 0 then seat 1 alternately.
    fn position(rows: u8, cols: u8, undrawn: &[u16], to_move: Seat) -> DotsBoxes {
        let mut g = DotsBoxes::new(rows, cols).unwrap();
        let free: u128 = undrawn.iter().fold(0, |m, &l| m | 1 << l);
        g.lines[0] = g.all_lines() & !free;
        let mut seat = 0;
        for b in 0..g.box_count() {
            if g.box_mask(b) & free == 0 {
                g.boxes[seat] |= 1 << b;
                seat = 1 - seat;
            }
        }
        g.to_move = to_move;
        g
    }

    fn assert_valid(g: &DotsBoxes) {
        assert_eq!(g.lines[0] & g.lines[1], 0);
        assert_eq!(g.drawn() & !g.all_lines(), 0);
        assert_eq!(g.boxes[0] & g.boxes[1], 0);
        for b in 0..g.box_count() {
            assert_eq!(g.box_owner(b).is_some(), g.sides_drawn(b) == 4, "box {b}");
        }
    }

    #[test]
    fn out_of_range_getters_do_not_panic() {
        let g = DotsBoxes::default();
        assert_eq!(g.score(2), 0);
        assert_eq!(g.sides_drawn(255), 0);
        assert_eq!(g.box_owner(255), None);
    }

    #[test]
    fn apply_with_out_of_range_line_is_noop_not_panic() {
        let mut g = DotsBoxes::default();
        let before = g;
        // 40 == line_count() on the default board; 128+ overflows the u128 shift.
        for line in [g.line_count(), 127, 128, u16::MAX] {
            g.apply(line);
            assert_eq!(g, before, "line {line}");
        }
    }

    #[test]
    fn sizes_are_three_to_six() {
        assert!(DotsBoxes::new(2, 4).is_err());
        assert!(DotsBoxes::new(4, 7).is_err());
        for r in 3..=6 {
            for c in 3..=6 {
                let g = DotsBoxes::new(r, c).unwrap();
                assert_eq!(g.line_count(), (r as u16 + 1) * c as u16 + r as u16 * (c as u16 + 1));
                assert_eq!(g.box_count(), r * c);
            }
        }
        let g = DotsBoxes::default();
        assert_eq!((g.rows(), g.cols(), g.line_count()), (4, 4, 40));
        assert_eq!(g.to_move(), 0);
    }

    #[test]
    fn line_numbering_matches_the_docs() {
        let g = DotsBoxes::new(3, 4).unwrap();
        // H = 4 * 4 = 16 horizontal lines.
        assert_eq!(g.horizontal_line(0, 0), Some(0));
        assert_eq!(g.horizontal_line(3, 3), Some(15));
        assert_eq!(g.horizontal_line(4, 0), None);
        assert_eq!(g.vertical_line(0, 0), Some(16));
        assert_eq!(g.vertical_line(2, 4), Some(30));
        assert_eq!(g.vertical_line(3, 0), None);
        assert_eq!(g.line_dots(0), Some(((0, 0), (0, 1))));
        assert_eq!(g.line_dots(16), Some(((0, 0), (1, 0))));
        assert_eq!(g.line_dots(31), None);
        // Box (1,2) = index 6: top 6, bottom 10, left 16 + 5 + 2 = 23, right 24.
        assert_eq!(g.box_lines(6), [6, 10, 23, 24]);
        for b in 0..g.box_count() {
            for l in g.box_lines(b) {
                assert!(g.line_boxes(l).contains(&Some(b)));
            }
        }
        // Every line borders one or two boxes.
        for l in 0..g.line_count() {
            let n = g.line_boxes(l).iter().flatten().count();
            assert!(n == 1 || n == 2);
        }
    }

    #[test]
    fn completing_a_box_gives_another_move() {
        let mut g = DotsBoxes::new(3, 3).unwrap();
        let [top, bottom, left, right] = g.box_lines(0);
        g.apply(top);
        assert_eq!(g.to_move(), 1);
        g.apply(bottom);
        g.apply(left);
        assert_eq!(g.to_move(), 1);
        assert!(g.last_completed_boxes().is_empty());
        g.apply(right);
        assert_eq!(g.box_owner(0), Some(1));
        assert_eq!(g.scores(), [0, 1]);
        assert_eq!(g.last_completed_boxes(), vec![0]);
        assert_eq!(g.to_move(), 1, "completing a box keeps the turn");
        assert_eq!(g.line_owner(right), Some(1));
        assert_eq!(g.line_owner(top), Some(0));
        // The next line completes nothing and passes the turn.
        g.apply(g.horizontal_line(3, 2).unwrap());
        assert_eq!(g.to_move(), 0);
        assert!(g.last_completed_boxes().is_empty());
    }

    #[test]
    fn one_line_can_complete_two_boxes() {
        let g = DotsBoxes::new(3, 3).unwrap();
        let shared = g.box_lines(0)[3];
        let mut lines: Vec<u16> =
            g.box_lines(0).into_iter().chain(g.box_lines(1)).filter(|&l| l != shared).collect();
        lines.dedup();
        let mut g = g;
        for l in lines {
            g.apply(l);
        }
        let mover = g.to_move();
        g.apply(shared);
        assert_eq!(g.last_completed_boxes(), vec![0, 1]);
        assert_eq!(g.score(mover), 2);
        assert_eq!(g.to_move(), mover);
    }

    #[test]
    fn most_boxes_wins_and_equal_is_a_draw() {
        // Play random games on the default board until both a win and a draw show up.
        let (mut wins, mut draws) = (0, 0);
        for seed in 0..200 {
            let mut rng = seeded(seed);
            let mut g = DotsBoxes::default();
            while !g.outcome().is_over() {
                let mut moves = Vec::new();
                g.legal_moves(&mut moves);
                g.apply(pick(&mut rng, &moves));
            }
            let [a, b] = g.scores();
            assert_eq!(a + b, 16);
            match g.outcome() {
                Outcome::Won(s) => {
                    assert!(g.score(s) > g.score(1 - s));
                    wins += 1;
                }
                Outcome::Draw => {
                    assert_eq!(a, b);
                    draws += 1;
                }
                Outcome::Ongoing => unreachable!(),
                Outcome::Lost(_) => unreachable!("Dots & Boxes has no solo loss outcome"),
            }
            let mut moves = Vec::new();
            g.legal_moves(&mut moves);
            assert!(moves.is_empty());
        }
        assert!(wins > 0 && draws > 0);
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = DotsBoxes::new(6, 6).unwrap();
        assert_eq!(g.line_count(), 84);
        for l in 0..84 {
            assert_eq!(g.decode_move(g.encode_move(l)), Some(l));
        }
        assert_eq!(g.decode_move(84), None);
        let mut g = g;
        g.apply(5);
        assert!(!g.is_legal(5));
    }

    #[test]
    fn medium_takes_free_boxes_and_avoids_third_sides() {
        let mut g = DotsBoxes::new(3, 3).unwrap();
        let [top, bottom, left, right] = g.box_lines(4);
        for l in [top, bottom, left] {
            g.apply(l);
        }
        // Box 4 has three sides: Medium takes it.
        for seed in 0..10 {
            assert_eq!(g.choose_move(Difficulty::Medium, &mut seeded(seed)), right);
        }
        // On an almost empty board Medium never draws a third side.
        let mut g = DotsBoxes::new(3, 3).unwrap();
        g.apply(top);
        g.apply(bottom);
        for seed in 0..30 {
            let l = g.choose_move(Difficulty::Medium, &mut seeded(seed));
            let mut next = g;
            next.apply(l);
            assert!((0..9).all(|b| next.sides_drawn(b) <= 2), "line {l} gave a box a third side");
        }
    }

    /// Two 3-chains on a 3×3 board (rows 0 and 1); row 2 is already taken.
    fn two_chains() -> DotsBoxes {
        let g = DotsBoxes::new(3, 3).unwrap();
        let undrawn: Vec<u16> =
            (0..2).flat_map(|r| (0..=3).map(move |c| g.vertical_line(r, c).unwrap())).collect();
        position(3, 3, &undrawn, 0)
    }

    #[test]
    fn hard_double_deals_to_keep_control() {
        let mut g = two_chains();
        let before = g.scores();
        // Seat 0 opens the top chain at the left edge.
        g.apply(g.vertical_line(0, 0).unwrap());
        assert_eq!(g.to_move(), 1);
        // Hard (seat 1) takes one box, then declines the last two by drawing
        // the far edge, so seat 0 must open the other chain afterwards.
        let mut rng = seeded(1);
        let mut last = 0;
        while g.to_move() == 1 {
            last = g.choose_move(Difficulty::Hard, &mut rng);
            g.apply(last);
        }
        assert_eq!(g.score(1) - before[1], 1);
        assert_eq!(last, g.vertical_line(0, 3).unwrap(), "the double-dealing move");
        // Play it out with Medium as seat 0: Hard ends with 4 of the 6 chain boxes.
        while !g.outcome().is_over() {
            let d = if g.to_move() == 1 { Difficulty::Hard } else { Difficulty::Medium };
            let l = g.choose_move(d, &mut rng);
            g.apply(l);
        }
        assert_eq!(g.score(1) - before[1], 4);
        assert_eq!(g.score(0) - before[0], 2);
    }

    #[test]
    fn medium_does_not_double_deal() {
        let mut g = two_chains();
        let before = g.scores();
        g.apply(g.vertical_line(0, 0).unwrap());
        let mut rng = seeded(1);
        while !g.outcome().is_over() {
            let l = g.choose_move(Difficulty::Medium, &mut rng);
            g.apply(l);
        }
        // Medium takes the whole first chain and then has to give away the second.
        assert_eq!(g.score(1) - before[1], 3);
    }

    #[test]
    fn hard_opens_a_short_chain_in_the_middle() {
        // A 3-chain on row 0 and a 2-chain bending through boxes (2,0) and (1,0):
        // its lines are v(2,0), h(2,0) (the middle) and v(1,0). Opening the
        // 2-chain in the middle (a "hard-hearted handout") is the only winning move.
        let g = DotsBoxes::new(3, 3).unwrap();
        let mut undrawn: Vec<u16> = (0..=3).map(|c| g.vertical_line(0, c).unwrap()).collect();
        let middle = g.horizontal_line(2, 0).unwrap();
        undrawn.extend([g.vertical_line(2, 0).unwrap(), middle, g.vertical_line(1, 0).unwrap()]);
        let g = position(3, 3, &undrawn, 0);
        assert_eq!(g.scores(), [2, 2]);
        for seed in 0..5 {
            assert_eq!(g.choose_move(Difficulty::Hard, &mut seeded(seed)), middle);
        }
        // Hard against Hard from here: the opener wins 5 to 4.
        let mut g2 = g;
        let mut rng = seeded(3);
        while !g2.outcome().is_over() {
            let l = g2.choose_move(Difficulty::Hard, &mut rng);
            g2.apply(l);
        }
        assert_eq!(g2.scores(), [5, 4], "the opener wins with perfect play");
    }

    #[test]
    fn ai_can_move_first() {
        let mut s = Session::new(
            DotsBoxes::default(),
            vec![SeatKind::Ai(Difficulty::Hard), SeatKind::Human],
            2,
        );
        assert!(s.ai_to_move());
        s.play_ai().unwrap();
        assert_eq!(s.to_move(), 1);
    }

    #[test]
    fn hard_beats_easy() {
        let (w, d, l) = match_score(&DotsBoxes::default(), &hard, &easy, 20, 40);
        assert!(w >= 18, "Hard vs Easy: {w} wins, {d} draws, {l} losses");
    }

    #[test]
    fn hard_beats_medium() {
        let (w, d, l) = match_score(&DotsBoxes::default(), &hard, &medium, 20, 40);
        assert!(w >= 12 && w > 2 * l, "Hard vs Medium: {w} wins, {d} draws, {l} losses");
    }

    #[test]
    fn hard_beats_medium_on_other_sizes() {
        for (r, c) in [(3, 3), (3, 5), (5, 5)] {
            let start = DotsBoxes::new(r, c).unwrap();
            let (w, d, l) = match_score(&start, &hard, &medium, 10, start.line_count() as usize);
            assert!(w > l, "{r}x{c} Hard vs Medium: {w} wins, {d} draws, {l} losses");
        }
    }

    #[test]
    fn medium_beats_easy() {
        let (w, d, l) = match_score(&DotsBoxes::default(), &medium, &easy, 20, 40);
        assert!(w >= 16, "Medium vs Easy: {w} wins, {d} draws, {l} losses");
    }

    proptest! {
        #![proptest_config(ProptestConfig::with_cases(100))]

        #[test]
        fn random_playouts_stay_valid(rows in 3u8..=6, cols in 3u8..=6, choices in proptest::collection::vec(0usize..100, 84)) {
            let mut g = DotsBoxes::new(rows, cols).unwrap();
            let mut log = Vec::new();
            for &c in &choices {
                if g.outcome().is_over() {
                    break;
                }
                let mut moves = Vec::new();
                g.legal_moves(&mut moves);
                let l = moves[c % moves.len()];
                prop_assert_eq!(g.decode_move(g.encode_move(l)), Some(l));
                let before = g;
                g.apply(l);
                log.push(l);
                assert_valid(&g);
                let gained = g.score(before.to_move) - before.score(before.to_move);
                prop_assert_eq!(gained as usize, g.last_completed_boxes().len());
                prop_assert!(gained <= 2);
                prop_assert_eq!(g.to_move() == before.to_move, gained > 0);
            }
            // Every line drawn ends the game.
            prop_assert_eq!(log.len(), g.line_count() as usize);
            prop_assert!(g.outcome().is_over());
            prop_assert_eq!(DotsBoxes::from_moves(rows, cols, &log), Some(g));
        }

        #[test]
        fn ai_never_plays_an_illegal_move(rows in 3u8..=6, cols in 3u8..=6, prefix in proptest::collection::vec(0usize..100, 0..80), seed in 0u64..1000) {
            let mut g = DotsBoxes::new(rows, cols).unwrap();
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
            for l in [easy(&g, &mut rng), medium(&g, &mut rng), g.choose_hard_with_budget(20_000, &mut rng)] {
                prop_assert!(g.is_legal(l));
            }
        }
    }
}
