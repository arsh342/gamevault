//! Nine Men's Morris (Mill) on the standard 24-point board.
//!
//! **Board:** three concentric squares joined at the side midpoints. Points
//! are numbered clockwise, square by square, starting at the outer square's
//! top-left corner:
//!
//! ```text
//! 0 ------- 1 ------- 2
//! |         |         |
//! |   8 --- 9 --- 10  |
//! |   |     |     |   |
//! |   |  16-17-18 |   |
//! 7 --- 15 - 23     19 - 11 - 3
//! |   |  22-21-20 |   |
//! |   |     |     |   |
//! |   14-- 13-- 12  |
//! |         |         |
//! 6 ------- 5 ------- 4
//! ```
//!
//! (The ASCII sketch is schematic; see [`COORDS`] for the exact placement of
//! every point on the 7×7 lattice: outer square insets 0, middle 1, inner 2.)
//! A *mill* is any three points in a row along a square side or a spoke
//! joining the midpoints — there are 16 ([`MILLS`]). Adjacent points along
//! those lines are [`ADJACENT`].
//!
//! **Phases** (per seat, derived from stones in hand / on the board):
//! - *Placing* ([`Phase::Placing`]): the seat still holds stones to place.
//!   Alternately place one stone on any empty point.
//! - *Moving* ([`Phase::Moving`]): no stones in hand, more than three on
//!   the board. Slide one stone to an adjacent empty point.
//! - *Flying* ([`Phase::Flying`]): no stones in hand, exactly three on the
//!   board. Slide one stone to any empty point.
//!
//! Forming a mill (by placing or sliding) sets the pending-capture
//! sub-state: the same seat must remove one opponent stone before the turn
//! passes. A stone in a mill is protected and cannot be removed, unless
//! every opponent stone is in a mill — then any may be removed. Forming two
//! mills at once still removes only one stone. Moving a stone out of a mill
//! and back in on a later turn forms it again and captures again.
//!
//! A seat loses when, once the placement phase is over for both seats
//! (both hands empty), it has fewer than three stones, or when it has no
//! legal move at the start of its turn (blockade — only possible in the
//! moving phase). There is no draw rule.
//!
//! **Move encoding:** [`Rules::encode_move`] (and
//! [`NineMensMorrisMove::encode`]) produce `u32` codes: `Place(p) = p`
//! (`0..24`), `Move(from, to) = 100 + from * 24 + to` (`100..676`),
//! `Capture(p) = 1000 + p` (`1000..1024`). Decoding rejects every other
//! code.
//!
//! **AI:** Easy plays a random legal move. Medium takes an immediate mill
//! (or the capture it earns), otherwise blocks an opponent two-in-a-row
//! (a mill one stone short), otherwise plays randomly. Hard is a 1-ply search
//! scoring the resulting position by material, completed mills, a pending
//! capture, two-in-a-row threats (the opponent's weighted double, so blocks
//! beat speculative threats), open lines, point centrality and mobility.

use crate::ai::pick;
use crate::rng::GameRng;
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};

/// Number of points on the board.
pub const POINTS: u8 = 24;
/// Stones each seat places over the game.
pub const STONES_PER_SEAT: u8 = 9;

const EMPTY: i8 = -1;

/// The 16 mills: four sides of each of the three squares, then the four
/// spokes through the side midpoints.
pub const MILLS: [[u8; 3]; 16] = [
    // Outer square.
    [0, 1, 2],
    [2, 3, 4],
    [4, 5, 6],
    [6, 7, 0],
    // Middle square.
    [8, 9, 10],
    [10, 11, 12],
    [12, 13, 14],
    [14, 15, 8],
    // Inner square.
    [16, 17, 18],
    [18, 19, 20],
    [20, 21, 22],
    [22, 23, 16],
    // Spokes (side-midpoint connectors).
    [1, 9, 17],
    [3, 11, 19],
    [5, 13, 21],
    [7, 15, 23],
];

/// `(row, col)` of every point on the 7×7 lattice (both `0..=6`), in point
/// order. The outer square spans rows/cols `0..=6`, the middle `1..=5` and
/// the inner `2..=4`; the side midpoints sit at row/col 3.
pub const COORDS: [(u8, u8); 24] = [
    (0, 0),
    (0, 3),
    (0, 6),
    (3, 6),
    (6, 6),
    (6, 3),
    (6, 0),
    (3, 0),
    (1, 1),
    (1, 3),
    (1, 5),
    (3, 5),
    (5, 5),
    (5, 3),
    (5, 1),
    (3, 1),
    (2, 2),
    (2, 3),
    (2, 4),
    (3, 4),
    (4, 4),
    (4, 3),
    (4, 2),
    (3, 2),
];

/// Points reachable by one slide from each point: consecutive points along
/// every mill line through it. Corners have two neighbours; outer and inner
/// side midpoints three (two along their square side plus the spoke); middle
/// side midpoints four (two along their square side plus the spoke both
/// ways, towards the outer and inner squares).
pub static ADJACENT: [&[u8]; 24] = [
    &[1, 7],
    &[0, 2, 9],
    &[1, 3],
    &[2, 4, 11],
    &[3, 5],
    &[4, 6, 13],
    &[5, 7],
    &[0, 6, 15],
    &[9, 15],
    &[1, 8, 10, 17],
    &[9, 11],
    &[3, 10, 12, 19],
    &[11, 13],
    &[5, 12, 14, 21],
    &[13, 15],
    &[7, 8, 14, 23],
    &[17, 23],
    &[9, 16, 18],
    &[17, 19],
    &[11, 18, 20],
    &[19, 21],
    &[13, 20, 22],
    &[21, 23],
    &[15, 16, 22],
];

/// Small centrality weights for evaluation: side midpoints (the spoke
/// points, which lie on three-way lines) outweigh corners slightly.
const POINT_WEIGHTS: [i32; 24] = [
    1, 2, 1, 2, 1, 2, 1, 2, //
    1, 2, 1, 2, 1, 2, 1, 2, //
    1, 2, 1, 2, 1, 2, 1, 2,
];

/// One action. A mill-forming place/slide is followed by a separate
/// [`NineMensMorrisMove::Capture`] from the same seat; the turn passes only
/// after the capture (or if no capture was earned).
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub enum NineMensMorrisMove {
    /// Place a stone from hand on empty point `p` (0–23). Code: `p`.
    Place(u8),
    /// Slide the stone at `from` to `to`. Code: `100 + from * 24 + to`.
    Move(u8, u8),
    /// Remove the opponent stone at `p`, earned by forming a mill.
    /// Code: `1000 + p`.
    Capture(u8),
}

impl NineMensMorrisMove {
    /// The `u32` code for this move (see the module docs). Position
    /// independent: out-of-range points simply produce out-of-range codes
    /// that [`NineMensMorrisMove::decode`] rejects.
    pub fn encode(self) -> u32 {
        match self {
            NineMensMorrisMove::Place(p) => p as u32,
            NineMensMorrisMove::Move(from, to) => 100 + from as u32 * 24 + to as u32,
            NineMensMorrisMove::Capture(p) => 1000 + p as u32,
        }
    }

    /// Decodes a code produced by [`NineMensMorrisMove::encode`]; `None`
    /// for codes outside the three ranges (legality in a position is a
    /// separate check).
    pub fn decode(code: u32) -> Option<Self> {
        match code {
            0..24 => Some(NineMensMorrisMove::Place(code as u8)),
            100..676 => {
                let v = code - 100;
                Some(NineMensMorrisMove::Move((v / 24) as u8, (v % 24) as u8))
            }
            1000..1024 => Some(NineMensMorrisMove::Capture((code - 1000) as u8)),
            _ => None,
        }
    }

    /// The point the move lands on (`Place`/`Move`) or removes the stone
    /// from (`Capture`).
    pub fn destination(self) -> u8 {
        match self {
            NineMensMorrisMove::Place(p) | NineMensMorrisMove::Capture(p) => p,
            NineMensMorrisMove::Move(_, to) => to,
        }
    }

    /// The point a sliding stone leaves, if this is a slide.
    pub fn source(self) -> Option<u8> {
        match self {
            NineMensMorrisMove::Move(from, _) => Some(from),
            _ => None,
        }
    }
}

/// Which kind of turn the seat to move is having (ignoring a pending
/// capture, which [`NineMensMorris::must_capture`] reports separately).
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub enum Phase {
    Placing,
    Moving,
    Flying,
}

impl Phase {
    /// The wire code used by the FFI board view: 0 placing, 1 moving,
    /// 2 flying.
    pub const fn code(self) -> u8 {
        match self {
            Phase::Placing => 0,
            Phase::Moving => 1,
            Phase::Flying => 2,
        }
    }
}

/// A Nine Men's Morris position. `board[i]` is `-1` for empty, otherwise
/// the seat (0 or 1) whose stone sits on point `i`. The position fully
/// determines the game — there is no randomness in the state.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub struct NineMensMorris {
    board: [i8; POINTS as usize],
    to_move: Seat,
    /// Stones not yet placed, per seat.
    hand: [u8; 2],
    /// A mill was just formed and this seat must capture before passing.
    pending_capture: bool,
    last_move: Option<NineMensMorrisMove>,
}

impl Default for NineMensMorris {
    fn default() -> Self {
        Self::new()
    }
}

impl NineMensMorris {
    /// The empty starting position: seat 0 to place first, nine stones
    /// in each hand.
    pub fn new() -> Self {
        Self {
            board: [EMPTY; POINTS as usize],
            to_move: 0,
            hand: [STONES_PER_SEAT; 2],
            pending_capture: false,
            last_move: None,
        }
    }

    /// Plays `moves` in order from the empty board. `None` if any move is
    /// illegal (including playing after the game has ended).
    pub fn from_moves(moves: &[NineMensMorrisMove]) -> Option<Self> {
        let mut g = Self::new();
        for &mv in moves {
            if !g.is_legal(mv) {
                return None;
            }
            g.apply(mv);
        }
        Some(g)
    }

    /// Builds a position from raw parts (tests, tutorials, puzzles):
    /// `board` entries must be `-1` (empty) or a seat, each seat's stones
    /// on the board plus in hand may not exceed nine, and a pending
    /// capture requires the opponent to have a stone to remove. Returns
    /// `None` when a part is out of range. The resulting position is not
    /// checked for reachability.
    pub fn from_position(
        board: [i8; POINTS as usize],
        to_move: Seat,
        hand: [u8; 2],
        pending_capture: bool,
    ) -> Option<Self> {
        if to_move > 1 || hand.iter().any(|&h| h > STONES_PER_SEAT) {
            return None;
        }
        if board.iter().any(|&c| !(-1..=1).contains(&c)) {
            return None;
        }
        for seat in 0..2u8 {
            let on_board = board.iter().filter(|&&c| c == seat as i8).count() as u8;
            if on_board + hand[seat as usize] > STONES_PER_SEAT {
                return None;
            }
        }
        if pending_capture && !board.contains(&((1 - to_move) as i8)) {
            return None;
        }
        Some(Self { board, to_move, hand, pending_capture, last_move: None })
    }

    /// All 24 points: `-1` for empty, otherwise the owning seat — the FFI
    /// board shape.
    pub fn points(&self) -> [i8; POINTS as usize] {
        self.board
    }

    /// Alias of [`NineMensMorris::points`] (the name other games use).
    pub fn cells(&self) -> [i8; POINTS as usize] {
        self.board
    }

    /// Seat owning the stone on `point`, or `None` if empty/out of range.
    pub fn point(&self, point: u8) -> Option<Seat> {
        match self.board.get(point as usize) {
            Some(&EMPTY) | None => None,
            Some(&seat) => Some(seat as Seat),
        }
    }

    /// Stones `seat` has on the board (0 for an out-of-range seat).
    pub fn stone_count(&self, seat: Seat) -> u8 {
        if seat > 1 {
            return 0;
        }
        self.board.iter().filter(|&&c| c == seat as i8).count() as u8
    }

    /// Stones `seat` still has to place (0 for an out-of-range seat).
    pub fn hand(&self, seat: Seat) -> u8 {
        if seat > 1 { 0 } else { self.hand[seat as usize] }
    }

    /// Unplaced stones per seat: `[seat 0, seat 1]`.
    pub fn hand_counts(&self) -> [u8; 2] {
        self.hand
    }

    /// The phase of the seat to move: placing while it holds stones,
    /// flying with exactly three on the board, otherwise moving.
    pub fn phase(&self) -> Phase {
        if self.hand[self.to_move as usize] > 0 {
            Phase::Placing
        } else if self.stone_count(self.to_move) == 3 {
            Phase::Flying
        } else {
            Phase::Moving
        }
    }

    /// [`NineMensMorris::phase`] as its wire code (0/1/2).
    pub fn phase_code(&self) -> u8 {
        self.phase().code()
    }

    /// True while the seat to move owes a capture for a just-formed mill
    /// and therefore stays to move.
    pub fn must_capture(&self) -> bool {
        self.pending_capture && !self.outcome().is_over()
    }

    /// True if the seat to move formed a mill and has not captured yet
    /// (the raw flag behind [`NineMensMorris::must_capture`]).
    pub fn pending_capture(&self) -> bool {
        self.pending_capture
    }

    /// The last move played, or `None` before the first.
    pub fn last_move(&self) -> Option<NineMensMorrisMove> {
        self.last_move
    }

    /// [`NineMensMorris::last_move`] as its `u32` code, narrowed to `u16`
    /// (every code fits: the largest is `Capture(23) = 1023`).
    pub fn last_move_code(&self) -> Option<u16> {
        self.last_move.map(|mv| mv.encode() as u16)
    }

    /// Whether the stone on `point` (if any) is part of a completed mill
    /// of its seat — for capture protection the stone is then safe while
    /// any choice exists.
    pub fn is_in_mill(&self, point: u8) -> bool {
        match self.point(point) {
            Some(seat) => mill_through(&self.board, point, seat),
            None => false,
        }
    }

    /// Opponent stones the seat to move may capture right now: every one
    /// not in a mill, or all of them when every opponent stone is in a
    /// mill. Empty unless a capture is pending.
    pub fn capturable_points(&self) -> Vec<u8> {
        if !self.pending_capture {
            return Vec::new();
        }
        let mut out = Vec::new();
        let mut captures = Vec::new();
        self.generate_for(self.to_move, true, &mut captures);
        for mv in captures {
            if let NineMensMorrisMove::Capture(p) = mv {
                if !out.contains(&p) {
                    out.push(p);
                }
            }
        }
        out
    }

    /// Appends moves for `seat` (assumed to move, with `pending` capture
    /// state) to `out`, ignoring whether the game is over.
    fn generate_for(&self, seat: Seat, pending: bool, out: &mut Vec<NineMensMorrisMove>) {
        if seat > 1 {
            return;
        }
        let me = seat as i8;
        if pending {
            let opp_stones: Vec<u8> =
                (0..POINTS).filter(|&p| self.board[p as usize] == 1 - me).collect();
            let any_unprotected =
                opp_stones.iter().any(|&p| !mill_through(&self.board, p, seat ^ 1));
            for &p in &opp_stones {
                if any_unprotected && mill_through(&self.board, p, seat ^ 1) {
                    continue;
                }
                out.push(NineMensMorrisMove::Capture(p));
            }
            return;
        }
        if self.hand[seat as usize] > 0 {
            for p in 0..POINTS {
                if self.board[p as usize] == EMPTY {
                    out.push(NineMensMorrisMove::Place(p));
                }
            }
            return;
        }
        let flying = self.stone_count(seat) == 3;
        for from in 0..POINTS {
            if self.board[from as usize] != me {
                continue;
            }
            if flying {
                for to in 0..POINTS {
                    if to != from && self.board[to as usize] == EMPTY {
                        out.push(NineMensMorrisMove::Move(from, to));
                    }
                }
            } else {
                for &to in ADJACENT[from as usize] {
                    if self.board[to as usize] == EMPTY {
                        out.push(NineMensMorrisMove::Move(from, to));
                    }
                }
            }
        }
    }

    /// Legal moves for `seat` if it were to move on this board (a pending
    /// capture only binds the actual seat to move).
    fn moves_for(&self, seat: Seat) -> Vec<NineMensMorrisMove> {
        let mut out = Vec::new();
        let pending = self.pending_capture && seat == self.to_move;
        self.generate_for(seat, pending, &mut out);
        out
    }

    /// Whether `seat` has any stone on the board.
    fn has_stone(&self, seat: Seat) -> bool {
        self.board.contains(&(seat as i8))
    }

    /// After a place/slide by `seat`, does the stone on `point` close a
    /// mill (and so earn a capture, if the opponent has a stone)?
    fn earned_capture(&self, seat: Seat, point: u8) -> bool {
        mill_through(&self.board, point, seat) && self.has_stone(1 - seat)
    }
}

/// Whether any mill through `point` is fully owned by `seat` on `board`.
fn mill_through(board: &[i8; POINTS as usize], point: u8, seat: Seat) -> bool {
    MILLS
        .iter()
        .filter(|line| line.contains(&point))
        .any(|line| line.iter().all(|&p| board[p as usize] == seat as i8))
}

/// Whether playing `mv` (assumed legal for `seat`) puts a stone of `seat`
/// on a point that completes a mill.
fn forms_mill(game: &NineMensMorris, seat: Seat, mv: NineMensMorrisMove) -> bool {
    let mut board = game.board;
    match mv {
        NineMensMorrisMove::Place(p) => board[p as usize] = seat as i8,
        NineMensMorrisMove::Move(from, to) => {
            board[from as usize] = EMPTY;
            board[to as usize] = seat as i8;
        }
        NineMensMorrisMove::Capture(_) => return false,
    }
    mill_through(&board, mv.destination(), seat)
}

impl Rules for NineMensMorris {
    type Move = NineMensMorrisMove;

    fn seats(&self) -> u8 {
        2
    }

    fn to_move(&self) -> Seat {
        self.to_move
    }

    fn legal_moves(&self, out: &mut Vec<NineMensMorrisMove>) {
        if self.outcome().is_over() {
            return;
        }
        self.generate_for(self.to_move, self.pending_capture, out);
    }

    fn apply(&mut self, mv: NineMensMorrisMove) {
        let mover = self.to_move;
        let opp = 1 - mover;
        debug_assert!(self.is_legal(mv), "illegal Morris move {mv:?} by seat {mover} on {self:?}");
        self.last_move = Some(mv);
        match mv {
            NineMensMorrisMove::Place(p) => {
                if p >= POINTS {
                    return;
                }
                self.board[p as usize] = mover as i8;
                self.hand[mover as usize] = self.hand[mover as usize].saturating_sub(1);
                if self.earned_capture(mover, p) {
                    self.pending_capture = true;
                } else {
                    self.pending_capture = false;
                    self.to_move = opp;
                }
            }
            NineMensMorrisMove::Move(from, to) => {
                if from >= POINTS || to >= POINTS {
                    return;
                }
                self.board[from as usize] = EMPTY;
                self.board[to as usize] = mover as i8;
                if self.earned_capture(mover, to) {
                    self.pending_capture = true;
                } else {
                    self.pending_capture = false;
                    self.to_move = opp;
                }
            }
            NineMensMorrisMove::Capture(p) => {
                if p >= POINTS {
                    return;
                }
                self.board[p as usize] = EMPTY;
                self.pending_capture = false;
                self.to_move = opp;
            }
        }
    }

    fn outcome(&self) -> Outcome {
        // Reduced below three stones once the placement phase is over for
        // both seats (while a hand remains, the stones can be replaced).
        if self.hand == [0, 0] {
            for seat in 0..2u8 {
                if self.stone_count(seat) < 3 {
                    return Outcome::Won(1 - seat);
                }
            }
        }
        // A pending capture must be resolved first; the capture itself
        // may then reduce the opponent (handled above on the next query).
        if self.pending_capture {
            return Outcome::Ongoing;
        }
        // Blockade: the seat to move has no legal move.
        let mut moves = Vec::new();
        self.generate_for(self.to_move, false, &mut moves);
        if moves.is_empty() { Outcome::Won(1 - self.to_move) } else { Outcome::Ongoing }
    }

    fn is_legal(&self, mv: NineMensMorrisMove) -> bool {
        if self.outcome().is_over() {
            return false;
        }
        let mover = self.to_move;
        match mv {
            NineMensMorrisMove::Place(p) => {
                !self.pending_capture
                    && self.hand[mover as usize] > 0
                    && p < POINTS
                    && self.board[p as usize] == EMPTY
            }
            NineMensMorrisMove::Move(from, to) => {
                !self.pending_capture
                    && self.hand[mover as usize] == 0
                    && from < POINTS
                    && to < POINTS
                    && self.board[from as usize] == mover as i8
                    && self.board[to as usize] == EMPTY
                    && (self.stone_count(mover) == 3 || ADJACENT[from as usize].contains(&to))
            }
            NineMensMorrisMove::Capture(p) => {
                self.pending_capture
                    && p < POINTS
                    && self.board[p as usize] == (1 - mover) as i8
                    && self.capturable_points().contains(&p)
            }
        }
    }

    fn move_squares(&self, mv: NineMensMorrisMove) -> Vec<u8> {
        match mv {
            NineMensMorrisMove::Place(p) => vec![p],
            NineMensMorrisMove::Move(from, to) => vec![from, to],
            NineMensMorrisMove::Capture(p) => vec![p],
        }
    }

    fn encode_move(&self, mv: NineMensMorrisMove) -> u32 {
        mv.encode()
    }

    fn decode_move(&self, code: u32) -> Option<NineMensMorrisMove> {
        NineMensMorrisMove::decode(code)
    }
}

impl AiPlayer for NineMensMorris {
    fn choose_move(&self, difficulty: Difficulty, rng: &mut GameRng) -> NineMensMorrisMove {
        choose_with(self, difficulty, rng).unwrap_or(NineMensMorrisMove::Place(0))
        // finished game: harmless dummy, see checkers
    }
}

/// Picks a move for the seat to move, or `None` if there are no legal
/// moves. Easy: uniformly random legal move. Medium: an immediate mill
/// (or the capture it earned — preferring a capture that breaks an
/// opponent threat), else a block of an opponent two-in-a-row, else
/// random. Hard: the move whose resulting position scores best
/// under [`evaluate_for`] (see the module docs).
pub fn choose_move(
    game: &NineMensMorris,
    difficulty: Difficulty,
    rng: &mut GameRng,
) -> Option<NineMensMorrisMove> {
    choose_with(game, difficulty, rng)
}

fn choose_with(
    game: &NineMensMorris,
    difficulty: Difficulty,
    rng: &mut GameRng,
) -> Option<NineMensMorrisMove> {
    let mut legal = Vec::new();
    game.legal_moves(&mut legal);
    if legal.is_empty() {
        return None;
    }
    match difficulty {
        Difficulty::Easy => Some(pick(rng, &legal)),
        Difficulty::Medium => choose_medium(game, &legal, rng),
        Difficulty::Hard => {
            let seat = game.to_move;
            let mut best_score = i32::MIN;
            let mut best: Vec<NineMensMorrisMove> = Vec::new();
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

fn choose_medium(
    game: &NineMensMorris,
    legal: &[NineMensMorrisMove],
    rng: &mut GameRng,
) -> Option<NineMensMorrisMove> {
    let seat = game.to_move;
    if game.pending_capture {
        // Any capture is legal; break the opponent's biggest threat.
        let best_score = legal.iter().map(|&mv| capture_score(game, mv)).max()?;
        let best: Vec<NineMensMorrisMove> =
            legal.iter().copied().filter(|&mv| capture_score(game, mv) == best_score).collect();
        return Some(pick(rng, &best));
    }
    // Take a mill now; the capture it earns comes next ply.
    let mills: Vec<NineMensMorrisMove> =
        legal.iter().copied().filter(|&mv| forms_mill(game, seat, mv)).collect();
    if !mills.is_empty() {
        return Some(pick(rng, &mills));
    }
    // Block an opponent two-in-a-row: play on the empty point of a line
    // holding exactly two opponent stones. In the placing (and flying)
    // phase that point completes the mill next turn; in the moving phase
    // no slide may complete it yet (the only stones that could slide in
    // sit in the line itself or are boxed out), but the opponent can
    // manoeuvre a stone next to the point, so block it regardless.
    let opp = 1 - seat;
    let mut threats: Vec<u8> = Vec::new();
    for line in MILLS {
        let opp_count = line.iter().filter(|&&p| game.board[p as usize] == opp as i8).count();
        if opp_count == 2 {
            for &p in &line {
                if game.board[p as usize] == EMPTY && !threats.contains(&p) {
                    threats.push(p);
                }
            }
        }
    }
    if !threats.is_empty() {
        let blocks: Vec<NineMensMorrisMove> =
            legal.iter().copied().filter(|&mv| threats.contains(&mv.destination())).collect();
        if !blocks.is_empty() {
            return Some(pick(rng, &blocks));
        }
    }
    Some(pick(rng, legal))
}

/// How good it is to remove the stone `mv` targets: breaking an opponent
/// mill or a two-in-a-row threat scores most, centrality least.
fn capture_score(game: &NineMensMorris, mv: NineMensMorrisMove) -> i32 {
    let NineMensMorrisMove::Capture(p) = mv else {
        return 0;
    };
    let opp = 1 - game.to_move;
    let mut score = POINT_WEIGHTS[p as usize];
    if mill_through(&game.board, p, opp) {
        score += 40;
    }
    for line in MILLS.iter().filter(|line| line.contains(&p)) {
        let opp_count = line.iter().filter(|&&q| game.board[q as usize] == opp as i8).count();
        let empty = line.iter().filter(|&&q| game.board[q as usize] == EMPTY).count();
        if opp_count == 2 && empty == 1 {
            score += 30;
        }
    }
    score as i32
}

/// Static score of `next` from `seat`'s point of view, after `seat` has
/// just moved: terminal results dominate, then material, completed mills,
/// an earned capture still to come, two-in-a-row threats (the opponent's
/// count double — a block is worth more than a speculative threat of your
/// own), open single-stone lines, centrality and mobility. The secondary
/// terms still apply to a terminal result (they are far too small to
/// outweigh the terminal bonus), so equally winning moves — e.g. captures
/// that all end the game — are ranked by them.
fn evaluate_for(next: &NineMensMorris, seat: Seat) -> i32 {
    let opp = 1 - seat;
    let diff = next.stone_count(seat) as i32 - next.stone_count(opp) as i32;
    let mut score = diff * 100;
    match next.outcome() {
        Outcome::Won(winner) => {
            let sign = if winner == seat { 1 } else { -1 };
            score += sign * 100_000;
        }
        Outcome::Draw => return diff * 10,
        Outcome::Lost(_) | Outcome::Ongoing => {}
    }
    score += (count_mills(next, seat) - count_mills(next, opp)) * 50;
    if next.pending_capture && next.to_move == seat {
        score += 75;
    }
    score += count_threats(next, seat) as i32 * 25;
    score -= count_threats(next, opp) as i32 * 50;
    score += (count_open_lines(next, seat) as i32 - count_open_lines(next, opp) as i32) * 2;
    let positional: i32 = next.board.iter().enumerate().fold(0, |acc, (i, &c)| {
        if c == seat as i8 {
            acc + POINT_WEIGHTS[i]
        } else if c == opp as i8 {
            acc - POINT_WEIGHTS[i]
        } else {
            acc
        }
    });
    score += positional * 3;
    let my_mobility = next.moves_for(seat).len().min(24) as i32;
    let opp_mobility = next.moves_for(opp).len().min(24) as i32;
    score + (my_mobility - opp_mobility) * 2
}

fn count_mills(game: &NineMensMorris, seat: Seat) -> i32 {
    MILLS.iter().filter(|line| line.iter().all(|&p| game.board[p as usize] == seat as i8)).count()
        as i32
}

/// Lines with exactly two stones of `seat` and the third point empty: a
/// mill is one move away.
fn count_threats(game: &NineMensMorris, seat: Seat) -> usize {
    MILLS
        .iter()
        .filter(|line| {
            line.iter().filter(|&&p| game.board[p as usize] == seat as i8).count() == 2
                && line.iter().any(|&p| game.board[p as usize] == EMPTY)
        })
        .count()
}

/// Lines holding only `seat` stones (one or two of them) and no opponent
/// stone: room to build.
fn count_open_lines(game: &NineMensMorris, seat: Seat) -> usize {
    let opp = (1 - seat) as i8;
    MILLS
        .iter()
        .filter(|line| {
            line.iter().any(|&p| game.board[p as usize] == seat as i8)
                && !line.iter().any(|&p| game.board[p as usize] == opp)
        })
        .count()
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::rng::seeded;
    use crate::session::{SeatKind, Session};

    fn legal(g: &NineMensMorris) -> Vec<NineMensMorrisMove> {
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        moves
    }

    /// A position from `(point, seat)` stones, with the given hand sizes
    /// and pending-capture flag.
    fn crafted(
        stones: &[(u8, Seat)],
        to_move: Seat,
        hand: [u8; 2],
        pending_capture: bool,
    ) -> NineMensMorris {
        let mut board = [EMPTY; POINTS as usize];
        for &(p, seat) in stones {
            assert_eq!(board[p as usize], EMPTY, "point {p} listed twice");
            board[p as usize] = seat as i8;
        }
        NineMensMorris { board, to_move, hand, pending_capture, last_move: None }
    }

    fn play(g: &mut NineMensMorris, moves: &[NineMensMorrisMove]) {
        for &mv in moves {
            assert!(g.is_legal(mv), "move {mv:?} should be legal on {g:?}");
            g.apply(mv);
        }
    }

    use NineMensMorrisMove::{Capture, Move, Place};

    #[test]
    fn placement_alternates_between_seats() {
        let mut g = NineMensMorris::new();
        assert_eq!(g.seats(), 2);
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.phase(), Phase::Placing);
        assert_eq!(g.phase_code(), 0);
        assert_eq!(g.hand_counts(), [9, 9]);
        assert_eq!(g.stone_count(0), 0);
        assert_eq!(legal(&g).len(), 24);
        assert!(legal(&g).iter().all(|&mv| matches!(mv, Place(_))));

        g.apply(Place(0));
        assert_eq!(g.point(0), Some(0));
        assert_eq!(g.hand_counts(), [8, 9]);
        assert_eq!(g.to_move(), 1);
        assert!(!g.is_legal(Place(0)), "occupied point");
        assert!(!g.is_legal(Move(0, 1)), "no sliding while placing");
        assert!(!g.is_legal(Capture(0)), "no capture without a mill");

        g.apply(Place(8));
        assert_eq!(g.point(8), Some(1));
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.last_move_code(), Some(8));
        assert_eq!(legal(&g).len(), 22);
    }

    #[test]
    fn every_one_of_the_sixteen_mills_is_detected() {
        // Each point lies on exactly two mills, and a crafted board with
        // the line filled by seat 0 reports every point of it in a mill.
        for p in 0..POINTS {
            let on = MILLS.iter().filter(|line| line.contains(&p)).count();
            assert_eq!(on, 2, "point {p} must lie on exactly two mills");
        }
        for line in MILLS {
            let filler: Vec<u8> = (0..POINTS).filter(|p| !line.contains(p)).take(2).collect();
            let mut stones: Vec<(u8, Seat)> = line.iter().map(|&p| (p, 0)).collect();
            stones.extend(filler.iter().map(|&p| (p, 1)));
            // Hand sizes keep board + hand at nine per seat.
            let g = crafted(&stones, 0, [6, 7], false);
            for &p in &line {
                assert!(g.is_in_mill(p), "line {line:?} point {p} not in a mill");
            }
            assert!(!g.is_in_mill(filler[0]), "two loose stones are not a mill");
        }
        // Spot-checks on the three families.
        let outer = crafted(&[(0, 0), (1, 0), (2, 0), (20, 1)], 1, [6, 8], false);
        assert!(outer.is_in_mill(1));
        let spoke = crafted(&[(1, 1), (9, 1), (17, 1), (0, 0)], 0, [8, 6], false);
        assert!(spoke.is_in_mill(9));
        let inner = crafted(&[(22, 0), (23, 0), (16, 0), (4, 1)], 1, [6, 8], false);
        assert!(inner.is_in_mill(23));
    }

    #[test]
    fn forming_a_mill_enters_pending_capture_and_capture_ends_it() {
        let mut g = NineMensMorris::new();
        play(&mut g, &[Place(0), Place(8), Place(1), Place(10), Place(2)]);
        // Seat 0 closed the outer top side: it must capture, still to move.
        assert!(g.must_capture());
        assert!(g.pending_capture());
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.phase(), Phase::Placing, "pending capture keeps the phase");
        assert!(g.is_legal(Capture(8)));
        assert!(g.is_legal(Capture(10)));
        assert!(!g.is_legal(Capture(0)), "cannot capture own stone");
        assert!(!g.is_legal(Place(3)), "must capture before placing more");
        assert_eq!(
            legal(&g),
            vec![Capture(8), Capture(10)],
            "only captures are legal while pending"
        );

        g.apply(Capture(8));
        assert_eq!(g.point(8), None);
        assert_eq!(g.stone_count(1), 1);
        assert!(!g.must_capture());
        assert_eq!(g.to_move(), 1);
        // Seat 1 is down to one stone on the board but still holds stones
        // in hand, so no loss during the placement phase.
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert_eq!(g.hand(1), 7);
    }

    #[test]
    fn mill_stones_are_protected_unless_all_are_in_mills() {
        // Seat 1 has a full mill (0-1-2) plus a loose stone at 20; only the
        // loose stone may be taken.
        let g = crafted(&[(0, 1), (1, 1), (2, 1), (20, 1), (12, 0)], 0, [6, 5], true);
        assert_eq!(legal(&g), vec![Capture(20)]);
        assert!(!g.is_legal(Capture(0)), "mill stones are protected");
        assert!(!g.is_legal(Capture(1)));
        assert!(!g.is_legal(Capture(2)));
        assert_eq!(g.capturable_points(), vec![20]);

        // When every opponent stone is in a mill, any of them may be taken.
        let g = crafted(&[(0, 1), (1, 1), (2, 1), (12, 0)], 0, [6, 6], true);
        assert_eq!(legal(&g), vec![Capture(0), Capture(1), Capture(2)]);
        assert!(g.is_legal(Capture(1)));
    }

    #[test]
    fn moving_phase_slides_only_to_adjacent_empty_points() {
        // Neither side has a mill; four stones each, nobody flies.
        let mut g = crafted(
            &[(0, 0), (4, 0), (12, 0), (22, 0), (2, 1), (6, 1), (10, 1), (18, 1)],
            0,
            [0, 0],
            false,
        );
        assert_eq!(g.phase(), Phase::Moving);
        assert_eq!(g.phase_code(), 1);
        assert!(g.is_legal(Move(0, 1)), "along the outer top side");
        assert!(g.is_legal(Move(0, 7)), "along the outer left side");
        assert!(g.is_legal(Move(4, 5)));
        assert!(!g.is_legal(Move(0, 9)), "9 is empty but not adjacent to 0");
        assert!(!g.is_legal(Move(0, 2)), "occupied by the opponent");
        assert!(!g.is_legal(Move(2, 1)), "not our stone");
        assert!(!g.is_legal(Place(1)), "no stones left to place");
        assert_eq!(g.move_squares(Move(0, 1)), vec![0, 1]);

        g.apply(Move(0, 1));
        assert_eq!(g.point(0), None);
        assert_eq!(g.point(1), Some(0));
        assert_eq!(g.to_move(), 1);

        // A stone whose neighbours are all taken cannot move at all.
        let blocked = crafted(
            &[(0, 0), (4, 0), (12, 0), (22, 0), (1, 1), (7, 1), (10, 1), (18, 1)],
            0,
            [0, 0],
            false,
        );
        assert!(!blocked.is_legal(Move(0, 1)));
        assert!(!blocked.is_legal(Move(0, 7)));
        assert!(
            legal(&blocked).iter().all(|&mv| mv.source() != Some(0)),
            "the cornered stone has no move"
        );
    }

    #[test]
    fn exactly_three_stones_flies_to_any_empty_point() {
        let mut g = crafted(
            &[(0, 0), (12, 0), (22, 0), (2, 1), (6, 1), (10, 1), (18, 1)],
            0,
            [0, 0],
            false,
        );
        assert_eq!(g.phase(), Phase::Flying);
        assert_eq!(g.phase_code(), 2);
        assert!(g.is_legal(Move(0, 9)), "flying ignores adjacency");
        assert!(g.is_legal(Move(12, 23)));
        assert!(g.is_legal(Move(22, 17)));
        assert!(!g.is_legal(Move(0, 2)), "still cannot land on an occupied point");
        assert!(!g.is_legal(Move(0, 0)), "must actually move");

        g.apply(Move(0, 9));
        assert_eq!(g.point(9), Some(0));
        assert_eq!(g.point(0), None);
        assert_eq!(g.to_move(), 1);
        // Seat 1 has four stones: still moving, not flying.
        assert_eq!(g.phase(), Phase::Moving);

        // Three stones on the board but stones still in hand is placing,
        // not flying.
        let placing = crafted(
            &[(0, 0), (12, 0), (22, 0), (2, 1), (6, 1), (10, 1), (18, 1)],
            0,
            [2, 0],
            false,
        );
        assert_eq!(placing.phase(), Phase::Placing);
        assert!(placing.is_legal(Place(9)));
        assert!(!placing.is_legal(Move(0, 9)));
    }

    #[test]
    fn losing_the_third_to_last_stone_loses_after_placement() {
        // Seat 0 slides 3 -> 2 to close the 0-1-2 mill, then captures one
        // of seat 1's three stones, leaving it with two.
        let mut g =
            crafted(&[(0, 0), (1, 0), (3, 0), (22, 0), (8, 1), (14, 1), (20, 1)], 0, [0, 0], false);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        play(&mut g, &[Move(3, 2)]);
        assert!(g.must_capture(), "closing the mill earns a capture");
        assert!(g.is_legal(Capture(8)));
        play(&mut g, &[Capture(20)]);
        assert_eq!(g.stone_count(1), 2);
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert!(legal(&g).is_empty(), "no moves after the win");
        assert!(!g.is_legal(Place(9)));
        assert!(!g.is_legal(Capture(8)));
    }

    #[test]
    fn a_player_with_no_legal_move_is_blockaded() {
        // Seat 1's four outer corners are boxed in by seat 0's side
        // midpoints; with four stones seat 1 cannot fly out.
        let stones = [(0, 1), (2, 1), (4, 1), (6, 1), (1, 0), (3, 0), (5, 0), (7, 0)];
        let blocked = crafted(&stones, 1, [0, 0], false);
        assert_eq!(blocked.phase(), Phase::Moving);
        assert_eq!(blocked.outcome(), Outcome::Won(0));
        assert!(legal(&blocked).is_empty());

        // Same board with seat 0 to move is live: 1 can slide to 9.
        let live = crafted(&stones, 0, [0, 0], false);
        assert_eq!(live.outcome(), Outcome::Ongoing);
        assert!(live.is_legal(Move(1, 9)));
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = NineMensMorris::new();
        let cases = [
            (Place(0), 0u32),
            (Place(23), 23),
            (Move(0, 1), 101),
            (Move(1, 9), 100 + 24 + 9),
            (Move(23, 0), 100 + 23 * 24),
            (Capture(0), 1000),
            (Capture(23), 1023),
        ];
        for (mv, code) in cases {
            assert_eq!(g.encode_move(mv), code, "{mv:?}");
            assert_eq!(mv.encode(), code, "{mv:?}");
            assert_eq!(g.decode_move(code), Some(mv), "{code}");
            assert_eq!(NineMensMorrisMove::decode(code), Some(mv), "{code}");
        }
        for bad in [24u32, 99, 676, 999, 1024, u32::MAX] {
            assert_eq!(g.decode_move(bad), None, "{bad} must not decode");
            assert_eq!(NineMensMorrisMove::decode(bad), None, "{bad}");
        }
        assert_eq!(Move(3, 2).source(), Some(3));
        assert_eq!(Move(3, 2).destination(), 2);
        assert_eq!(Place(5).destination(), 5);
        assert_eq!(Capture(5).destination(), 5);
        assert_eq!(Capture(5).source(), None);
    }

    #[test]
    fn from_position_validates_its_parts() {
        let mut board = [EMPTY; POINTS as usize];
        board[0] = 0;
        board[1] = 3;
        assert_eq!(NineMensMorris::from_position(board, 0, [8, 9], false), None);
        board[1] = 0;
        assert!(NineMensMorris::from_position(board, 0, [7, 9], false).is_some());
        // Ten stones for one seat (board + hand) is impossible.
        assert_eq!(NineMensMorris::from_position(board, 0, [8, 9], false), None);
        assert_eq!(NineMensMorris::from_position([EMPTY; 24], 2, [9, 9], false), None);
        assert_eq!(NineMensMorris::from_position([EMPTY; 24], 0, [10, 9], false), None);
        // A pending capture with nothing to capture is impossible.
        assert_eq!(NineMensMorris::from_position([EMPTY; 24], 0, [9, 9], true), None);
    }

    #[test]
    fn adjacency_matches_mill_lines_and_coords_are_on_the_squares() {
        // Neighbours are exactly the consecutive pairs along mill lines.
        let mut expected: [Vec<u8>; 24] = std::array::from_fn(|_| Vec::new());
        for line in MILLS {
            expected[line[0] as usize].push(line[1]);
            expected[line[1] as usize].push(line[0]);
            expected[line[1] as usize].push(line[2]);
            expected[line[2] as usize].push(line[1]);
        }
        for p in 0..POINTS {
            let mut got = ADJACENT[p as usize].to_vec();
            got.sort_unstable();
            let mut want = expected[p as usize].clone();
            want.sort_unstable();
            assert_eq!(got, want, "neighbours of {p}");
            let (row, col) = COORDS[p as usize];
            assert!(row <= 6 && col <= 6, "point {p} off the 7x7 lattice");
        }
        // Corners of the three squares and a spoke midpoint.
        assert_eq!(COORDS[0], (0, 0));
        assert_eq!(COORDS[2], (0, 6));
        assert_eq!(COORDS[8], (1, 1));
        assert_eq!(COORDS[20], (4, 4));
        assert_eq!(COORDS[17], (2, 3));
    }

    #[test]
    fn medium_and_hard_take_the_mill_then_the_capture() {
        // The only mill-closing move is 3 -> 2; every seed must find it.
        let g =
            crafted(&[(0, 0), (1, 0), (3, 0), (22, 0), (8, 1), (14, 1), (20, 1)], 0, [0, 0], false);
        for d in [Difficulty::Medium, Difficulty::Hard] {
            for seed in 0..5 {
                assert_eq!(choose_move(&g, d, &mut seeded(seed)), Some(Move(3, 2)), "{d:?}");
            }
        }
        // Placing phase: the only mill is completed by placing at 2.
        let placing =
            crafted(&[(0, 0), (1, 0), (16, 0), (12, 1), (20, 1), (7, 1)], 0, [6, 6], false);
        for d in [Difficulty::Medium, Difficulty::Hard] {
            for seed in 0..5 {
                assert_eq!(choose_move(&placing, d, &mut seeded(seed)), Some(Place(2)), "{d:?}");
            }
        }
        // After the mill the same AI must spend its capture. 8 and 14 are
        // the pair forming seat 1's 14-15-8 threat, so Medium (and Hard's
        // evaluation) prefer breaking it over taking the loose stone at 20.
        let mut pending = g.clone();
        pending.apply(Move(3, 2));
        assert!(pending.must_capture());
        for d in [Difficulty::Medium, Difficulty::Hard] {
            for seed in 0..5 {
                let mv = choose_move(&pending, d, &mut seeded(seed)).expect("a capture");
                assert!(
                    mv == Capture(8) || mv == Capture(14),
                    "{d:?} captured {mv:?}, expected a threat-breaking capture"
                );
            }
        }
    }

    #[test]
    fn medium_and_hard_block_an_opponent_mill() {
        // Seat 1 threatens 0-1-2 (playable only at 2); seat 0 must play
        // there instead of looking elsewhere. In the placing phase any
        // stone can simply be placed at 2.
        let placing =
            crafted(&[(12, 0), (20, 0), (7, 0), (0, 1), (1, 1), (18, 1)], 0, [6, 6], false);
        for d in [Difficulty::Medium, Difficulty::Hard] {
            for seed in 0..5 {
                assert_eq!(
                    choose_move(&placing, d, &mut seeded(seed)),
                    Some(Place(2)),
                    "{d:?} must block at 2"
                );
            }
        }
        // Moving phase: seat 1 threatens 0-1-2 and seat 0's only slide
        // onto 2 is 3 -> 2 (the stone at 1 is seat 1's own).
        let moving = crafted(
            &[(3, 0), (12, 0), (20, 0), (22, 0), (0, 1), (1, 1), (18, 1), (14, 1)],
            0,
            [0, 0],
            false,
        );
        for d in [Difficulty::Medium, Difficulty::Hard] {
            for seed in 0..5 {
                assert_eq!(
                    choose_move(&moving, d, &mut seeded(seed)),
                    Some(Move(3, 2)),
                    "{d:?} must slide to block at 2"
                );
            }
        }
    }

    #[test]
    fn ai_returns_legal_moves_at_every_level() {
        let positions = [
            NineMensMorris::new(),
            crafted(
                &[(0, 0), (4, 0), (12, 0), (22, 0), (2, 1), (6, 1), (10, 1), (18, 1)],
                0,
                [0, 0],
                false,
            ),
            crafted(
                &[(0, 0), (12, 0), (22, 0), (2, 1), (6, 1), (10, 1), (18, 1)],
                0,
                [0, 0],
                false,
            ),
            crafted(&[(0, 0), (1, 0), (3, 0), (22, 0), (8, 1), (14, 1), (20, 1)], 0, [0, 0], true),
        ];
        for g in &positions {
            for d in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
                let mut rng = seeded(99);
                let mv = choose_move(g, d, &mut rng).expect("a move exists");
                assert!(g.is_legal(mv), "{d:?} chose illegal {mv:?} on {g:?}");
                // The trait form agrees, and on a finished game it is a
                // harmless dummy rather than a panic.
                assert!(g.is_legal(g.choose_move(d, &mut rng)));
            }
        }
        // A long AI-vs-AI stretch never produces an illegal move,
        // including the extra ply a capture takes.
        let mut g = NineMensMorris::new();
        let mut rng = seeded(7);
        for step in 0..80 {
            if g.outcome().is_over() {
                break;
            }
            let d = [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard][step % 3];
            let mv = g.choose_move(d, &mut rng);
            assert!(g.is_legal(mv), "step {step}: {d:?} chose illegal {mv:?} on {g:?}");
            g.apply(mv);
        }
    }

    #[test]
    fn session_ai_spends_a_second_ply_on_its_capture() {
        // Seat 1 (AI) has just closed a mill: the session must ask it again
        // for the capture, whose only legal target is the loose stone (20)
        // because seat 0's other stones form a protected mill.
        let g =
            crafted(&[(0, 0), (1, 0), (2, 0), (20, 0), (8, 1), (14, 1), (22, 1)], 1, [5, 5], true);
        let mut s = Session::new(g, vec![SeatKind::Human, SeatKind::Ai(Difficulty::Hard)], 42);
        assert!(s.ai_to_move(), "pending capture is still the AI's turn");
        assert_eq!(s.play_ai(), Some(Capture(20)));
        assert_eq!(s.state().point(20), None);
        assert_eq!(s.to_move(), 0);
        assert!(!s.ai_to_move());
    }

    #[test]
    fn session_ai_moves_first_when_it_plays_seat_zero() {
        let mut s = Session::new(
            NineMensMorris::new(),
            vec![SeatKind::Ai(Difficulty::Medium), SeatKind::Human],
            42,
        );
        assert!(s.ai_to_move());
        let mv = s.play_ai().expect("AI opens");
        assert!(matches!(mv, Place(_)));
        assert_eq!(s.state().to_move(), 1);
        assert!(!s.ai_to_move());
    }
}
