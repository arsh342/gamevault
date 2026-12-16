//! Quoridor: race your pawn to the far side, or wall your opponent out.
//!
//! **Board & seats** — 9×9 cells, rows and columns 0-based, row 0 at the
//! top. Seat 0 starts at the bottom centre `(8, 4)` and wins by reaching
//! any cell of row 0. Seat 1 starts at the top centre `(0, 4)` and wins by
//! reaching any cell of row 8. Seat 0 moves first. Each seat has
//! [`WALLS_PER_PLAYER`] (10) walls.
//!
//! **Move encoding (`u16`, its `u32` code is the same number)**
//! - Pawn move: the destination cell `row * 9 + col` (0–80).
//! - Wall move: `128 + anchor * 2 + orient`, where `anchor` is a groove
//!   intersection `anchor_row * 8 + anchor_col` (rows/columns 0–7) and
//!   `orient` is 0 for horizontal, 1 for vertical. Codes 81–127 and codes
//!   above 255 are never moves (see [`Quoridor::wall_move`] /
//!   [`Quoridor::pawn_move`]).
//!
//! **Walls** — a horizontal wall at anchor `(r, c)` lies in the groove
//! below row `r`, spanning columns `c` and `c + 1`; it blocks vertical
//! steps between rows `r`/`r + 1` in those two columns. A vertical wall
//! at `(r, c)` lies in the groove right of column `c`, spanning rows `r`
//! and `r + 1`; it blocks horizontal steps between columns `c`/`c + 1` in
//! those two rows. A wall is illegal when it duplicates or overlaps an
//! existing wall, crosses the perpendicular wall at the same anchor, the
//! mover has no walls left, or — the one invariant — it would leave
//! either pawn with no wall-respecting path to its goal row (a BFS over
//! the 81 cells, ignoring pawn occupancy since pawns move). Walls meeting
//! end-to-end or in a T (sharing only a groove endpoint) are legal.
//!
//! **Pawn steps** — one orthogonal step if no wall intervenes and the
//! cell is not occupied. Face-to-face with the opponent (adjacent, no
//! wall between), the pawn may jump straight over them when the cell
//! beyond is in board and unwalled; when the straight jump is blocked by
//! a wall or the board edge, it may instead step diagonally to a cell
//! beside the opponent. There are no other diagonal moves.
//!
//! **Board view (for the FFI layer)** — `pawns: Vec<u8>` (2 cells),
//! `walls: Vec<u16>` of *board* wall codes `anchor * 2 + orient` (0–127,
//! no `WALL_OFFSET`; see [`Quoridor::walls`]), `walls_left: Vec<u8>` by
//! seat, and `last_wall: i16` holding the last placed board wall code or
//! −1. Move codes in the view's `legal_moves` are the full move codes
//! above (walls offset by 128).
//!
//! **AI** — every level takes an immediate winning pawn move.
//! - Easy: a uniformly random legal move.
//! - Medium: greedy 1-ply — the move whose resulting position minimises
//!   (own BFS distance − opponent BFS distance), random among near-best
//!   moves so it stays beatable.
//! - Hard: depth-2 minimax (my candidate moves, then the opponent's best
//!   reply) over all pawn moves plus the walls that can matter in two
//!   plies — those blocking an edge of the opponent's shortest path or
//!   near the opponent's pawn (jump blocks included) — scored by the same
//!   BFS-distance evaluation, with a small penalty for spending a wall.

use crate::ai::{WIN, pick};
use crate::rng::GameRng;
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};

pub const SIZE: usize = 9;
pub const CELLS: usize = SIZE * SIZE;
/// Groove anchors per dimension (between the 9×9 cells).
pub const GROOVE_SIZE: usize = SIZE - 1;
pub const GROOVES: usize = GROOVE_SIZE * GROOVE_SIZE;
pub const WALLS_PER_PLAYER: u8 = 10;
/// Move-code offset distinguishing wall moves from pawn destinations.
pub const WALL_OFFSET: u16 = 128;
pub const HORIZONTAL: u16 = 0;
pub const VERTICAL: u16 = 1;

const UNREACHED: u8 = u8::MAX;
/// (row, col) steps: up, down, left, right.
const DIRECTIONS: [(i32, i32); 4] = [(-1, 0), (1, 0), (0, -1), (0, 1)];

#[inline]
const fn in_board(row: i32, col: i32) -> bool {
    row >= 0 && col >= 0 && row < SIZE as i32 && col < SIZE as i32
}

#[inline]
const fn anchor_in_range(row: i32, col: i32) -> bool {
    row >= 0 && col >= 0 && row < GROOVE_SIZE as i32 && col < GROOVE_SIZE as i32
}

#[inline]
fn anchor_index(row: u8, col: u8) -> usize {
    row as usize * GROOVE_SIZE + col as usize
}

/// A Quoridor position. Walls are stored as two boolean grids indexed by
/// anchor (`row * 8 + col`); ownership is irrelevant once placed, so only
/// the per-seat remaining counts are kept.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub struct Quoridor {
    pawns: [u8; 2],
    h_walls: [bool; GROOVES],
    v_walls: [bool; GROOVES],
    walls_remaining: [u8; 2],
    to_move: Seat,
    /// Board wall code (`anchor * 2 + orient`) of the last wall, or −1.
    last_wall: i16,
    /// Destination cell of the last pawn move, or −1.
    last_pawn: i16,
    move_count: u16,
}

impl Default for Quoridor {
    fn default() -> Self {
        Self::new()
    }
}

impl Quoridor {
    /// The initial position: seat 0 at `(8, 4)`, seat 1 at `(0, 4)`.
    pub fn new() -> Self {
        Self {
            pawns: [Self::cell_index(8, 4), Self::cell_index(0, 4)],
            h_walls: [false; GROOVES],
            v_walls: [false; GROOVES],
            walls_remaining: [WALLS_PER_PLAYER; 2],
            to_move: 0,
            last_wall: -1,
            last_pawn: -1,
            move_count: 0,
        }
    }

    /// Plays `moves` in order from the initial position. `None` if any
    /// move is illegal (including playing after the game has ended).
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

    /// Cell index of `(row, col)`: `row * 9 + col`.
    #[must_use]
    pub const fn cell_index(row: u8, col: u8) -> u8 {
        row * SIZE as u8 + col
    }

    /// Row (0-based from the top) of a cell index.
    #[must_use]
    pub const fn row_of(cell: u8) -> u8 {
        cell / SIZE as u8
    }

    /// Column (0-based from the left) of a cell index.
    #[must_use]
    pub const fn col_of(cell: u8) -> u8 {
        cell % SIZE as u8
    }

    /// Goal row for `seat`: seat 0 races to row 0, seat 1 to row 8.
    #[must_use]
    pub const fn goal_row(seat: Seat) -> u8 {
        if seat == 1 { (SIZE - 1) as u8 } else { 0 }
    }

    /// Move code for stepping a pawn to `cell` (the cell itself, 0–80).
    #[must_use]
    pub const fn pawn_move(cell: u8) -> u16 {
        cell as u16
    }

    /// Board wall code for the wall at anchor `(anchor_row, anchor_col)`:
    /// `anchor * 2 + orient`. This is the `BoardView.walls` encoding and
    /// the [`Quoridor::last_wall`] encoding — without [`WALL_OFFSET`].
    #[must_use]
    pub const fn wall_code(anchor_row: u8, anchor_col: u8, vertical: bool) -> u16 {
        (anchor_row as u16 * GROOVE_SIZE as u16 + anchor_col as u16) * 2
            + if vertical { VERTICAL } else { HORIZONTAL }
    }

    /// Move code placing the wall at anchor `(anchor_row, anchor_col)`.
    #[must_use]
    pub const fn wall_move(anchor_row: u8, anchor_col: u8, vertical: bool) -> u16 {
        WALL_OFFSET + Self::wall_code(anchor_row, anchor_col, vertical)
    }

    /// True when `code` is shaped like a wall move (128–255). Legality in
    /// the current position is a separate question ([`Rules::is_legal`]).
    #[must_use]
    pub const fn is_wall_move(code: u16) -> bool {
        code >= WALL_OFFSET
    }

    /// The pawn cell of `seat` (0 for an out-of-range seat).
    pub fn pawn(&self, seat: Seat) -> u8 {
        match seat {
            0 => self.pawns[0],
            1 => self.pawns[1],
            _ => 0,
        }
    }

    /// Both pawn cells by seat: `[seat 0, seat 1]`.
    pub fn pawns(&self) -> [u8; 2] {
        self.pawns
    }

    /// The seat whose pawn sits on `cell`, if any.
    pub fn seat_at(&self, cell: u8) -> Option<Seat> {
        if self.pawns[0] == cell {
            Some(0)
        } else if self.pawns[1] == cell {
            Some(1)
        } else {
            None
        }
    }

    /// Walls `seat` has left to place (0 for an out-of-range seat).
    pub fn walls_left(&self, seat: Seat) -> u8 {
        match seat {
            0 => self.walls_remaining[0],
            1 => self.walls_remaining[1],
            _ => 0,
        }
    }

    /// Walls left by seat: `[seat 0, seat 1]` — the `BoardView.walls_left`.
    pub fn walls_left_by_seat(&self) -> [u8; 2] {
        self.walls_remaining
    }

    /// Whether the wall at anchor `(anchor_row, anchor_col)` is placed.
    /// `vertical` selects the vertical grid. Out-of-range anchors: false.
    pub fn has_wall(&self, anchor_row: u8, anchor_col: u8, vertical: bool) -> bool {
        if anchor_row as usize >= GROOVE_SIZE || anchor_col as usize >= GROOVE_SIZE {
            return false;
        }
        let idx = anchor_index(anchor_row, anchor_col);
        if vertical { self.v_walls[idx] } else { self.h_walls[idx] }
    }

    /// All placed walls as board codes (`anchor * 2 + orient`, 0–127),
    /// in increasing code order — the `BoardView.walls` list.
    pub fn walls(&self) -> Vec<u16> {
        let mut out = Vec::new();
        for idx in 0..GROOVES {
            if self.h_walls[idx] {
                out.push(idx as u16 * 2 + HORIZONTAL);
            }
            if self.v_walls[idx] {
                out.push(idx as u16 * 2 + VERTICAL);
            }
        }
        out
    }

    /// Board wall code of the most recently placed wall, or −1 if the
    /// last move was a pawn move (or no move has been played).
    pub fn last_wall(&self) -> i16 {
        self.last_wall
    }

    /// Destination cell of the most recent pawn move, or `None` if the
    /// last move was a wall (or no move has been played).
    pub fn last_pawn_move(&self) -> Option<u8> {
        (self.last_pawn >= 0).then(|| self.last_pawn as u8)
    }

    /// Number of moves played.
    pub fn move_count(&self) -> u16 {
        self.move_count
    }

    fn h_wall(&self, row: i32, col: i32) -> bool {
        anchor_in_range(row, col) && self.h_walls[anchor_index(row as u8, col as u8)]
    }

    fn v_wall(&self, row: i32, col: i32) -> bool {
        anchor_in_range(row, col) && self.v_walls[anchor_index(row as u8, col as u8)]
    }

    /// Whether a wall blocks the step between two orthogonally adjacent
    /// in-board cells `(row, col)` → `(nrow, ncol)`.
    fn wall_between(&self, row: i32, col: i32, nrow: i32, ncol: i32) -> bool {
        match (nrow - row, ncol - col) {
            (1, 0) => self.h_wall(row, col) || self.h_wall(row, col - 1),
            (-1, 0) => self.h_wall(nrow, col) || self.h_wall(nrow, col - 1),
            (0, 1) => self.v_wall(row, col) || self.v_wall(row - 1, col),
            (0, -1) => self.v_wall(row, ncol) || self.v_wall(row - 1, ncol),
            _ => false,
        }
    }

    fn set_wall(&mut self, anchor_row: u8, anchor_col: u8, vertical: bool) {
        let idx = anchor_index(anchor_row, anchor_col);
        if vertical {
            self.v_walls[idx] = true;
        } else {
            self.h_walls[idx] = true;
        }
    }

    /// BFS distances from `start` over wall-respecting orthogonal steps,
    /// ignoring pawn occupancy. `UNREACHED` marks unreachable cells.
    fn distances_from(&self, start: u8) -> [u8; CELLS] {
        let mut dist = [UNREACHED; CELLS];
        let mut queue = [0u8; CELLS];
        let (mut head, mut tail) = (0usize, 0usize);
        dist[start as usize] = 0;
        queue[tail] = start;
        tail += 1;
        while head < tail {
            let cell = queue[head];
            head += 1;
            let (row, col) = (Self::row_of(cell) as i32, Self::col_of(cell) as i32);
            let d = dist[cell as usize];
            for &(dr, dc) in &DIRECTIONS {
                let (nr, nc) = (row + dr, col + dc);
                if !in_board(nr, nc) || self.wall_between(row, col, nr, nc) {
                    continue;
                }
                let next = Self::cell_index(nr as u8, nc as u8);
                if dist[next as usize] == UNREACHED {
                    dist[next as usize] = d + 1;
                    queue[tail] = next;
                    tail += 1;
                }
            }
        }
        dist
    }

    /// BFS distances to `seat`'s goal row (multi-source from the row),
    /// ignoring pawn occupancy. `UNREACHED` marks unreachable cells.
    fn distances_to_goal(&self, seat: Seat) -> [u8; CELLS] {
        let goal = Self::goal_row(seat);
        let mut dist = [UNREACHED; CELLS];
        let mut queue = [0u8; CELLS];
        let mut tail = 0usize;
        for col in 0..SIZE as u8 {
            let cell = Self::cell_index(goal, col);
            dist[cell as usize] = 0;
            queue[tail] = cell;
            tail += 1;
        }
        let mut head = 0usize;
        while head < tail {
            let cell = queue[head];
            head += 1;
            let (row, col) = (Self::row_of(cell) as i32, Self::col_of(cell) as i32);
            let d = dist[cell as usize];
            for &(dr, dc) in &DIRECTIONS {
                let (nr, nc) = (row + dr, col + dc);
                if !in_board(nr, nc) || self.wall_between(row, col, nr, nc) {
                    continue;
                }
                let next = Self::cell_index(nr as u8, nc as u8);
                if dist[next as usize] == UNREACHED {
                    dist[next as usize] = d + 1;
                    queue[tail] = next;
                    tail += 1;
                }
            }
        }
        dist
    }

    /// Shortest wall-respecting distance from `seat`'s pawn to its goal
    /// row, ignoring the other pawn. `None` when no path exists (never in
    /// legal play: wall placement forbids sealing a pawn in).
    pub fn path_distance(&self, seat: Seat) -> Option<u8> {
        if seat > 1 {
            return None;
        }
        let dist = self.distances_from(self.pawns[seat as usize]);
        let goal = Self::goal_row(seat);
        (0..SIZE as u8)
            .map(|col| dist[Self::cell_index(goal, col) as usize])
            .filter(|&d| d != UNREACHED)
            .min()
    }

    /// One shortest path for `seat`'s pawn (start cell first, goal-row
    /// cell last), following BFS distances in up/down/left/right order.
    /// Empty when no path exists or `seat` is out of range.
    pub fn shortest_path(&self, seat: Seat) -> Vec<u8> {
        if seat > 1 {
            return Vec::new();
        }
        let to_goal = self.distances_to_goal(seat);
        let mut cur = self.pawns[seat as usize];
        if to_goal[cur as usize] == UNREACHED {
            return Vec::new();
        }
        let mut path = vec![cur];
        while Self::row_of(cur) != Self::goal_row(seat) {
            let d = to_goal[cur as usize];
            if d == 0 || d == UNREACHED {
                break;
            }
            let (row, col) = (Self::row_of(cur) as i32, Self::col_of(cur) as i32);
            let mut stepped = false;
            for &(dr, dc) in &DIRECTIONS {
                let (nr, nc) = (row + dr, col + dc);
                if !in_board(nr, nc) || self.wall_between(row, col, nr, nc) {
                    continue;
                }
                let next = Self::cell_index(nr as u8, nc as u8);
                if to_goal[next as usize] == d - 1 {
                    cur = next;
                    path.push(cur);
                    stepped = true;
                    break;
                }
            }
            if !stepped {
                return Vec::new();
            }
        }
        path
    }

    fn has_path(&self, seat: Seat) -> bool {
        self.path_distance(seat).is_some()
    }

    /// Every pawn move code available to `seat` (independent of turn):
    /// plain steps, plus face-to-face jump / diagonal-sidestep moves.
    fn pawn_moves_for(&self, seat: Seat) -> Vec<u16> {
        if seat > 1 {
            return Vec::new();
        }
        let from = self.pawns[seat as usize];
        let opp = self.pawns[(1 - seat) as usize];
        let (row, col) = (Self::row_of(from) as i32, Self::col_of(from) as i32);
        let (orow, ocol) = (Self::row_of(opp) as i32, Self::col_of(opp) as i32);
        let mut out = Vec::new();
        for &(dr, dc) in &DIRECTIONS {
            let (nr, nc) = (row + dr, col + dc);
            if !in_board(nr, nc) || self.wall_between(row, col, nr, nc) {
                continue;
            }
            if nr != orow || nc != ocol {
                out.push(Self::pawn_move(Self::cell_index(nr as u8, nc as u8)));
                continue;
            }
            // Face-to-face: jump straight over the opponent if possible…
            let (jr, jc) = (nr + dr, nc + dc);
            if in_board(jr, jc) && !self.wall_between(nr, nc, jr, jc) {
                out.push(Self::pawn_move(Self::cell_index(jr as u8, jc as u8)));
            } else {
                // …otherwise step diagonally beside the opponent.
                let perps: [(i32, i32); 2] =
                    if dr != 0 { [(0, -1), (0, 1)] } else { [(-1, 0), (1, 0)] };
                for &(pr, pc) in &perps {
                    let (sr, sc) = (nr + pr, nc + pc);
                    if in_board(sr, sc) && !self.wall_between(nr, nc, sr, sc) {
                        out.push(Self::pawn_move(Self::cell_index(sr as u8, sc as u8)));
                    }
                }
            }
        }
        out
    }

    /// Whether the seat to move may place the wall at this anchor:
    /// in range, walls left, no duplicate/overlap/crossing, and both
    /// pawns keep a BFS path to their goal rows afterwards.
    fn can_place_wall(&self, anchor_row: u8, anchor_col: u8, vertical: bool) -> bool {
        if self.outcome().is_over()
            || anchor_row as usize >= GROOVE_SIZE
            || anchor_col as usize >= GROOVE_SIZE
            || self.walls_remaining[self.to_move as usize] == 0
        {
            return false;
        }
        let idx = anchor_index(anchor_row, anchor_col);
        if vertical {
            // Duplicate, crossing the horizontal wall here, or sharing a
            // segment with the vertical walls directly above/below.
            if self.v_walls[idx] || self.h_walls[idx] {
                return false;
            }
            if anchor_row > 0 && self.v_walls[idx - GROOVE_SIZE] {
                return false;
            }
            if anchor_row + 1 < GROOVE_SIZE as u8 && self.v_walls[idx + GROOVE_SIZE] {
                return false;
            }
        } else {
            if self.h_walls[idx] || self.v_walls[idx] {
                return false;
            }
            if anchor_col > 0 && self.h_walls[idx - 1] {
                return false;
            }
            if anchor_col + 1 < GROOVE_SIZE as u8 && self.h_walls[idx + 1] {
                return false;
            }
        }
        let mut next = *self;
        next.set_wall(anchor_row, anchor_col, vertical);
        next.has_path(0) && next.has_path(1)
    }

    /// Decodes a move code: `Some(Ok(cell))` for a pawn move,
    /// `Some(Err((anchor_row, anchor_col, vertical)))` for a wall move,
    /// and `None` for codes that are neither (81–127).
    fn decode_move_parts(code: u16) -> Option<Result<u8, (u8, u8, bool)>> {
        if (code as usize) < CELLS {
            Some(Ok(code as u8))
        } else if code >= WALL_OFFSET {
            // Every code in 128..=255 is a wall: board code = code − 128
            // runs 0..128, so the anchor always fits the 8×8 groove grid.
            let wall = code - WALL_OFFSET;
            let anchor = (wall / 2) as u8;
            Some(Err((
                anchor / GROOVE_SIZE as u8,
                anchor % GROOVE_SIZE as u8,
                wall % 2 == VERTICAL,
            )))
        } else {
            None
        }
    }
}

impl Rules for Quoridor {
    type Move = u16;

    fn seats(&self) -> u8 {
        2
    }

    fn to_move(&self) -> Seat {
        self.to_move
    }

    fn legal_moves(&self, out: &mut Vec<u16>) {
        if self.outcome().is_over() {
            return;
        }
        out.extend(self.pawn_moves_for(self.to_move));
        if self.walls_remaining[self.to_move as usize] > 0 {
            for anchor_row in 0..GROOVE_SIZE as u8 {
                for anchor_col in 0..GROOVE_SIZE as u8 {
                    for vertical in [false, true] {
                        if self.can_place_wall(anchor_row, anchor_col, vertical) {
                            out.push(Self::wall_move(anchor_row, anchor_col, vertical));
                        }
                    }
                }
            }
        }
    }

    fn apply(&mut self, mv: u16) {
        debug_assert!(self.is_legal(mv), "illegal Quoridor move {mv} on {self:?}");
        if !self.is_legal(mv) {
            return;
        }
        let mover = self.to_move;
        match Self::decode_move_parts(mv) {
            Some(Ok(dest)) => {
                self.pawns[mover as usize] = dest;
                self.last_pawn = dest as i16;
                self.last_wall = -1;
            }
            Some(Err((anchor_row, anchor_col, vertical))) => {
                self.set_wall(anchor_row, anchor_col, vertical);
                self.walls_remaining[mover as usize] -= 1;
                self.last_wall = Self::wall_code(anchor_row, anchor_col, vertical) as i16;
                self.last_pawn = -1;
            }
            None => return,
        }
        self.move_count += 1;
        self.to_move = 1 - mover;
    }

    fn outcome(&self) -> Outcome {
        if Self::row_of(self.pawns[0]) == Self::goal_row(0) {
            Outcome::Won(0)
        } else if Self::row_of(self.pawns[1]) == Self::goal_row(1) {
            Outcome::Won(1)
        } else {
            Outcome::Ongoing
        }
    }

    fn is_legal(&self, mv: u16) -> bool {
        if self.outcome().is_over() {
            return false;
        }
        match Self::decode_move_parts(mv) {
            Some(Ok(_)) => self.pawn_moves_for(self.to_move).contains(&mv),
            Some(Err((anchor_row, anchor_col, vertical))) => {
                self.can_place_wall(anchor_row, anchor_col, vertical)
            }
            None => false,
        }
    }

    fn move_squares(&self, mv: u16) -> Vec<u8> {
        match Self::decode_move_parts(mv) {
            // Pawn move: from-cell then destination cell.
            Some(Ok(dest)) => vec![self.pawns[self.to_move as usize], dest],
            // Wall move: the board wall code (anchor * 2 + orient).
            Some(Err((anchor_row, anchor_col, vertical))) => {
                vec![Self::wall_code(anchor_row, anchor_col, vertical) as u8]
            }
            None => Vec::new(),
        }
    }

    fn encode_move(&self, mv: u16) -> u32 {
        mv as u32
    }

    fn decode_move(&self, code: u32) -> Option<u16> {
        if (code as usize) < CELLS {
            Some(code as u16)
        } else if (WALL_OFFSET as u32..WALL_OFFSET as u32 + (GROOVES * 2) as u32).contains(&code) {
            Some(code as u16)
        } else {
            None
        }
    }
}

/// Static score of `state` from `seat`'s point of view: terminal results
/// dominate; otherwise the BFS-distance difference (opponent minus own,
/// ×100) and a small term for walls still in hand (×3 per wall).
fn evaluate_for(state: &Quoridor, seat: Seat) -> i32 {
    let opp = 1 - seat;
    match state.outcome() {
        Outcome::Won(winner) => {
            if winner == seat {
                WIN
            } else {
                -WIN
            }
        }
        Outcome::Draw => 0,
        Outcome::Lost(_) | Outcome::Ongoing => {
            let my_dist = state.path_distance(seat).unwrap_or(u8::MAX) as i32;
            let opp_dist = state.path_distance(opp).unwrap_or(u8::MAX) as i32;
            let wall_diff = state.walls_remaining[seat as usize] as i32
                - state.walls_remaining[opp as usize] as i32;
            (opp_dist - my_dist) * 100 + wall_diff * 3
        }
    }
}

/// A pawn move that reaches the goal row this turn, if one exists.
fn winning_pawn_move(game: &Quoridor) -> Option<u16> {
    let goal = Quoridor::goal_row(game.to_move());
    game.pawn_moves_for(game.to_move()).into_iter().find(|&mv| Quoridor::row_of(mv as u8) == goal)
}

/// Marks (in board-code space, 0–127) every legal-shaped wall covering
/// the step between two orthogonally adjacent cells.
fn mark_walls_covering_edge(
    relevant: &mut [bool; GROOVES * 2],
    r1: i32,
    c1: i32,
    r2: i32,
    c2: i32,
) {
    if r1 != r2 {
        // Vertical step: horizontal walls on the shared row boundary.
        // (Column 8 has no anchor to its right; column 0 none to its left.)
        let br = r1.min(r2) as u8;
        if c1 < GROOVE_SIZE as i32 {
            relevant[anchor_index(br, c1 as u8) * 2] = true;
        }
        if c1 > 0 {
            relevant[anchor_index(br, (c1 - 1) as u8) * 2] = true;
        }
    } else {
        // Horizontal step: vertical walls on the shared column boundary.
        // (Row 8 has no anchor below it; row 0 none above it.)
        let bc = c1.min(c2) as u8;
        if r1 < GROOVE_SIZE as i32 {
            relevant[anchor_index(r1 as u8, bc) * 2 + 1] = true;
        }
        if r1 > 0 {
            relevant[anchor_index((r1 - 1) as u8, bc) * 2 + 1] = true;
        }
    }
}

/// Moves worth searching at a node for Hard's depth-2 search: every pawn
/// move, plus walls that block an edge of the *opponent's* shortest path
/// or lie near the opponent's pawn (which covers blocking its steps and
/// the jump/diagonal escapes around it). All returned walls are fully
/// legal (including the both-pawns-have-a-path invariant).
fn search_candidates(game: &Quoridor) -> Vec<u16> {
    let mover = game.to_move();
    let opp = 1 - mover;
    let mut out = game.pawn_moves_for(mover);
    if game.walls_remaining[mover as usize] == 0 {
        return out;
    }
    let mut relevant = [false; GROOVES * 2];
    let opp_cell = game.pawns[opp as usize];
    let (orow, ocol) = (Quoridor::row_of(opp_cell), Quoridor::col_of(opp_cell));
    // Walls near the opponent's pawn.
    let r_lo = orow.saturating_sub(2);
    let r_hi = (orow + 1).min(GROOVE_SIZE as u8 - 1);
    let c_lo = ocol.saturating_sub(2);
    let c_hi = (ocol + 1).min(GROOVE_SIZE as u8 - 1);
    for ar in r_lo..=r_hi {
        for ac in c_lo..=c_hi {
            let idx = anchor_index(ar, ac);
            relevant[idx * 2] = true;
            relevant[idx * 2 + 1] = true;
        }
    }
    // Walls covering an edge on some shortest path of the opponent.
    let from_opp = game.distances_from(opp_cell);
    let to_goal = game.distances_to_goal(opp);
    let total = to_goal[opp_cell as usize];
    if total != UNREACHED {
        for cell in 0..CELLS as u8 {
            let d_from = from_opp[cell as usize];
            if d_from == UNREACHED {
                continue;
            }
            let (row, col) = (Quoridor::row_of(cell) as i32, Quoridor::col_of(cell) as i32);
            for &(dr, dc) in &DIRECTIONS {
                let (nr, nc) = (row + dr, col + dc);
                if !in_board(nr, nc) || game.wall_between(row, col, nr, nc) {
                    continue;
                }
                let next = Quoridor::cell_index(nr as u8, nc as u8);
                let d_to = to_goal[next as usize];
                if d_to != UNREACHED && d_from as u16 + 1 + d_to as u16 == total as u16 {
                    mark_walls_covering_edge(&mut relevant, row, col, nr, nc);
                }
            }
        }
    }
    for (code, &marked) in relevant.iter().enumerate() {
        if !marked {
            continue;
        }
        let wall = code as u16;
        let anchor = (wall / 2) as u8;
        let (ar, ac, vertical) =
            (anchor / GROOVE_SIZE as u8, anchor % GROOVE_SIZE as u8, wall % 2 == 1);
        if game.can_place_wall(ar, ac, vertical) {
            out.push(Quoridor::wall_move(ar, ac, vertical));
        }
    }
    out
}

/// Picks a move for the seat to move, or `None` when the game is over.
/// See the module docs for how each difficulty plays.
pub fn choose_move(game: &Quoridor, difficulty: Difficulty, rng: &mut GameRng) -> Option<u16> {
    if game.outcome().is_over() {
        return None;
    }
    let mut legal = Vec::new();
    game.legal_moves(&mut legal);
    if legal.is_empty() {
        return None;
    }
    if let Some(win) = winning_pawn_move(game) {
        return Some(win);
    }
    match difficulty {
        Difficulty::Easy => Some(pick(rng, &legal)),
        Difficulty::Medium => {
            let seat = game.to_move();
            let mut scored: Vec<(u16, i32)> = Vec::with_capacity(legal.len());
            for mv in legal {
                let mut next = *game;
                next.apply(mv);
                scored.push((mv, evaluate_for(&next, seat)));
            }
            let best = scored.iter().map(|&(_, s)| s).max()?;
            // Near-best moves are all fair game, which keeps Medium beatable.
            let good: Vec<u16> =
                scored.iter().filter(|&&(_, s)| s >= best - 10).map(|&(mv, _)| mv).collect();
            Some(pick(rng, &good))
        }
        Difficulty::Hard => {
            let seat = game.to_move();
            let mut candidates = search_candidates(game);
            if candidates.is_empty() {
                candidates = legal;
            }
            let mut best_score = i32::MIN;
            let mut best: Vec<u16> = Vec::new();
            for mv in candidates {
                let mut next = *game;
                next.apply(mv);
                let score = if matches!(next.outcome(), Outcome::Won(w) if w == seat) {
                    WIN
                } else {
                    let replies = search_candidates(&next);
                    if replies.is_empty() {
                        evaluate_for(&next, seat)
                    } else {
                        // The opponent minimises our score with its reply.
                        let mut worst = i32::MAX;
                        for reply in replies {
                            let mut after = next;
                            after.apply(reply);
                            worst = worst.min(evaluate_for(&after, seat));
                            if worst == -WIN {
                                break;
                            }
                        }
                        worst
                    }
                };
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

impl AiPlayer for Quoridor {
    fn choose_move(&self, difficulty: Difficulty, rng: &mut GameRng) -> u16 {
        choose_move(self, difficulty, rng).unwrap_or(0) // finished game: harmless dummy, see checkers
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::rng::seeded;
    use crate::session::{SeatKind, Session};

    fn cell(row: u8, col: u8) -> u8 {
        Quoridor::cell_index(row, col)
    }

    /// Builds a position directly: pawns, placed walls as
    /// `(anchor_row, anchor_col, vertical)`, walls left by seat, and the
    /// seat to move. `last_wall` reflects the last listed wall.
    fn crafted(
        pawn0: u8,
        pawn1: u8,
        walls: &[(u8, u8, bool)],
        walls_left: [u8; 2],
        to_move: Seat,
    ) -> Quoridor {
        let mut g = Quoridor::new();
        g.pawns = [pawn0, pawn1];
        for &(r, c, vertical) in walls {
            g.set_wall(r, c, vertical);
        }
        g.walls_remaining = walls_left;
        g.to_move = to_move;
        g.last_wall = walls
            .last()
            .map(|&(r, c, vertical)| Quoridor::wall_code(r, c, vertical) as i16)
            .unwrap_or(-1);
        g.last_pawn = -1;
        g.move_count = walls.len() as u16;
        g
    }

    fn legal(g: &Quoridor) -> Vec<u16> {
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        moves
    }

    fn pawn_moves(g: &Quoridor) -> Vec<u16> {
        legal(g).into_iter().filter(|&mv| !Quoridor::is_wall_move(mv)).collect()
    }

    #[test]
    fn initial_position() {
        let g = Quoridor::new();
        assert_eq!(g.seats(), 2);
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.pawns(), [cell(8, 4), cell(0, 4)]);
        assert_eq!(g.pawn(0), 76);
        assert_eq!(g.pawn(1), 4);
        assert_eq!(g.walls_left_by_seat(), [10, 10]);
        assert_eq!(g.walls_left(0), 10);
        assert_eq!(g.walls_left(1), 10);
        assert!(g.walls().is_empty());
        assert_eq!(g.last_wall(), -1);
        assert_eq!(g.last_pawn_move(), None);
        assert_eq!(g.move_count(), 0);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert_eq!(g.path_distance(0), Some(8));
        assert_eq!(g.path_distance(1), Some(8));
        // Seat 0 steps up/left/right from the bottom edge (no step down).
        assert_eq!(
            pawn_moves(&g),
            vec![
                Quoridor::pawn_move(cell(7, 4)),
                Quoridor::pawn_move(cell(8, 3)),
                Quoridor::pawn_move(cell(8, 5)),
            ]
        );
        // Every one of the 128 groove walls is legal on an empty board.
        assert_eq!(legal(&g).len(), 3 + 128);
    }

    #[test]
    fn pawn_step_blocked_by_wall_and_wall_apply() {
        // Horizontal wall (3, 4) blocks the step between rows 3/4 in
        // columns 4 and 5, so seat 0 at (4, 4) cannot step up.
        let g = crafted(cell(4, 4), cell(0, 4), &[(3, 4, false)], [10, 10], 0);
        let moves = pawn_moves(&g);
        assert!(!moves.contains(&Quoridor::pawn_move(cell(3, 4))), "up is walled: {moves:?}");
        assert!(moves.contains(&Quoridor::pawn_move(cell(5, 4))), "down: {moves:?}");
        assert!(moves.contains(&Quoridor::pawn_move(cell(4, 3))), "left: {moves:?}");
        assert!(moves.contains(&Quoridor::pawn_move(cell(4, 5))), "right: {moves:?}");

        let mut g = Quoridor::new();
        let wall = Quoridor::wall_move(3, 3, false);
        assert_eq!(wall, 182);
        assert!(g.is_legal(wall));
        g.apply(wall);
        assert_eq!(g.walls(), vec![Quoridor::wall_code(3, 3, false)]);
        assert!(g.has_wall(3, 3, false));
        assert!(!g.has_wall(3, 3, true));
        assert_eq!(g.last_wall(), Quoridor::wall_code(3, 3, false) as i16);
        assert_eq!(g.last_pawn_move(), None);
        assert_eq!(g.walls_left(0), 9);
        assert_eq!(g.walls_left(1), 10);
        assert_eq!(g.to_move(), 1);
        assert_eq!(g.move_count(), 1);
        assert_eq!(g.pawns(), [cell(8, 4), cell(0, 4)], "a wall move moves no pawn");
    }

    #[test]
    fn wall_overlap_crossing_and_touching() {
        // Existing horizontal wall (3, 3): spans columns 3–4 below row 3.
        let g = crafted(cell(4, 4), cell(0, 4), &[(3, 3, false)], [10, 10], 0);
        for mv in [
            Quoridor::wall_move(3, 3, false), // duplicate
            Quoridor::wall_move(3, 3, true),  // crossing at the same anchor
            Quoridor::wall_move(3, 2, false), // overlaps the right segment
            Quoridor::wall_move(3, 4, false), // overlaps the left segment
        ] {
            assert!(!g.is_legal(mv), "wall move {mv} must be illegal");
        }
        // End-to-end along the groove and T-junctions only share an endpoint.
        for mv in [
            Quoridor::wall_move(3, 5, false),
            Quoridor::wall_move(2, 3, true),
            Quoridor::wall_move(4, 3, true),
        ] {
            assert!(g.is_legal(mv), "wall move {mv} must be legal");
        }

        // Existing vertical wall (3, 3): spans rows 3–4 right of column 3.
        let g = crafted(cell(4, 4), cell(0, 4), &[(3, 3, true)], [10, 10], 0);
        assert!(!g.is_legal(Quoridor::wall_move(2, 3, true)), "overlaps above");
        assert!(!g.is_legal(Quoridor::wall_move(4, 3, true)), "overlaps below");
        assert!(g.is_legal(Quoridor::wall_move(1, 3, true)), "end-to-end is legal");
    }

    #[test]
    fn wall_must_leave_both_pawns_a_path() {
        // A barrier between rows 4/5 covering columns 0–5, zigzagging to
        // the right edge so the column-8 gap is a dead end: V(4, 7) blocks
        // entry to column 8 at rows 4–5 and H(5, 7) blocks its exit down
        // from (5, 8). Only the H(4, 6) wall would close the last crossing
        // (columns 6–7).
        let g = crafted(
            cell(8, 4),
            cell(0, 4),
            &[(4, 0, false), (4, 2, false), (4, 4, false), (4, 7, true), (5, 7, false)],
            [10, 10],
            0,
        );
        // Detour length: right 2 to column 6, then up 8 = 10 steps.
        assert_eq!(g.path_distance(0), Some(10));
        assert_eq!(g.path_distance(1), Some(10));
        let closing = Quoridor::wall_move(4, 6, false);
        assert!(!g.is_legal(closing), "closing the barrier seals both pawns in");
        assert!(!legal(&g).contains(&closing));
        assert!(g.is_legal(Quoridor::wall_move(0, 0, false)), "an unrelated wall keeps paths open");
    }

    #[test]
    fn face_to_face_jump_and_diagonals() {
        // Seat 0 (4, 4) faces seat 1 (3, 4) directly above, nothing between.
        let g = crafted(cell(4, 4), cell(3, 4), &[], [10, 10], 0);
        let moves = pawn_moves(&g);
        assert!(moves.contains(&Quoridor::pawn_move(cell(2, 4))), "straight jump: {moves:?}");
        assert!(!moves.contains(&Quoridor::pawn_move(cell(3, 4))), "cannot land on the opponent");
        assert!(
            !moves.contains(&Quoridor::pawn_move(cell(3, 3))),
            "no diagonal when the jump is open"
        );
        assert!(
            !moves.contains(&Quoridor::pawn_move(cell(3, 5))),
            "no diagonal when the jump is open"
        );
        assert!(moves.contains(&Quoridor::pawn_move(cell(4, 3))));
        assert!(moves.contains(&Quoridor::pawn_move(cell(4, 5))));
        assert!(moves.contains(&Quoridor::pawn_move(cell(5, 4))));

        // A wall behind the opponent (H(2, 3) covers columns 3–4 between
        // rows 2/3) blocks the jump: only the diagonals beside the
        // opponent remain.
        let g = crafted(cell(4, 4), cell(3, 4), &[(2, 3, false)], [10, 10], 0);
        let moves = pawn_moves(&g);
        assert!(!moves.contains(&Quoridor::pawn_move(cell(2, 4))), "jump is walled: {moves:?}");
        assert!(moves.contains(&Quoridor::pawn_move(cell(3, 3))), "diagonal left: {moves:?}");
        assert!(moves.contains(&Quoridor::pawn_move(cell(3, 5))), "diagonal right: {moves:?}");
        assert!(!moves.contains(&Quoridor::pawn_move(cell(3, 4))));

        // A wall *between* the pawns (H(3, 4) covers columns 4–5 between
        // rows 3/4): no step, jump or diagonal that way at all.
        let g = crafted(cell(4, 4), cell(3, 4), &[(3, 4, false)], [10, 10], 0);
        let moves = pawn_moves(&g);
        assert!(!moves.contains(&Quoridor::pawn_move(cell(3, 4))), "walled: {moves:?}");
        assert!(!moves.contains(&Quoridor::pawn_move(cell(2, 4))), "walled: {moves:?}");
        assert!(
            !moves.contains(&Quoridor::pawn_move(cell(3, 3))),
            "no contact, no diagonal: {moves:?}"
        );
        assert!(
            !moves.contains(&Quoridor::pawn_move(cell(3, 5))),
            "no contact, no diagonal: {moves:?}"
        );

        // Opponent against the board edge: seat 1 at (0, 4), seat 0 below
        // it at (1, 4). No cell beyond, so both diagonals are offered.
        let g = crafted(cell(1, 4), cell(0, 4), &[], [10, 10], 0);
        let moves = pawn_moves(&g);
        assert!(moves.contains(&Quoridor::pawn_move(cell(0, 3))), "diagonal left: {moves:?}");
        assert!(moves.contains(&Quoridor::pawn_move(cell(0, 5))), "diagonal right: {moves:?}");
        assert!(!moves.contains(&Quoridor::pawn_move(cell(0, 4))), "occupied: {moves:?}");
    }

    #[test]
    fn reaching_the_goal_row_wins_for_either_seat() {
        let mut g = crafted(cell(1, 4), cell(7, 0), &[], [10, 10], 0);
        let win = Quoridor::pawn_move(cell(0, 4));
        assert!(g.is_legal(win));
        g.apply(win);
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert_eq!(g.pawn(0), cell(0, 4));
        assert_eq!(g.last_pawn_move(), Some(cell(0, 4)));
        assert!(legal(&g).is_empty(), "no moves after the win");

        let mut g = crafted(cell(8, 0), cell(7, 4), &[], [10, 10], 1);
        let win = Quoridor::pawn_move(cell(8, 4));
        assert!(g.is_legal(win));
        g.apply(win);
        assert_eq!(g.outcome(), Outcome::Won(1));
        assert_eq!(g.pawn(1), cell(8, 4));
        assert!(legal(&g).is_empty());
    }

    #[test]
    fn walls_run_out() {
        let g = crafted(cell(8, 4), cell(0, 4), &[], [0, 10], 0);
        let moves = legal(&g);
        assert!(!moves.iter().any(|&mv| Quoridor::is_wall_move(mv)), "no walls left: {moves:?}");
        assert!(!moves.is_empty(), "pawn moves remain");
        assert!(!g.is_legal(Quoridor::wall_move(0, 0, false)));

        let mut g = crafted(cell(8, 4), cell(0, 4), &[], [1, 10], 0);
        let wall = Quoridor::wall_move(0, 0, false);
        assert!(g.is_legal(wall));
        g.apply(wall);
        assert_eq!(g.walls_left(0), 0);
        assert_eq!(g.to_move(), 1);
    }

    #[test]
    fn path_distance_takes_the_detour() {
        // Walls (3, 2) + (3, 4) block columns 2–5 between rows 3/4.
        // From (4, 4) the short way round is via column 6: 2 right, then
        // 4 up to row 0 = 6 steps (via column 1 would be 7).
        let g = crafted(cell(4, 4), cell(0, 0), &[(3, 2, false), (3, 4, false)], [10, 10], 0);
        assert_eq!(g.path_distance(0), Some(6));
        let path = g.shortest_path(0);
        assert_eq!(path.len(), 7);
        assert_eq!(path.first(), Some(&cell(4, 4)));
        assert_eq!(Quoridor::row_of(*path.last().expect("a goal cell")), 0);
        for pair in path.windows(2) {
            let (a, b) = (pair[0], pair[1]);
            let step = (Quoridor::row_of(a) as i32 - Quoridor::row_of(b) as i32).abs()
                + (Quoridor::col_of(a) as i32 - Quoridor::col_of(b) as i32).abs();
            assert_eq!(step, 1, "path steps orthogonally: {path:?}");
        }
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = Quoridor::new();
        for mv in [
            Quoridor::pawn_move(0),
            Quoridor::pawn_move(4),
            Quoridor::pawn_move(80),
            Quoridor::wall_move(0, 0, false),
            Quoridor::wall_move(3, 4, true),
            Quoridor::wall_move(7, 7, true),
        ] {
            assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv), "move {mv}");
        }
        assert_eq!(Quoridor::wall_move(0, 0, false), 128);
        assert_eq!(Quoridor::wall_move(7, 7, true), 255);
        assert_eq!(Quoridor::wall_move(3, 4, true), 185);
        assert_eq!(g.decode_move(81), None);
        assert_eq!(g.decode_move(127), None);
        assert_eq!(g.decode_move(256), None);
        assert_eq!(g.decode_move(u32::MAX), None);
        // Every legal move code decodes back to that move.
        let moves = legal(&g);
        let mut codes = Vec::new();
        g.legal_move_codes(&mut codes);
        assert_eq!(codes.len(), moves.len());
        for &mv in &moves {
            assert!(codes.contains(&(mv as u32)), "code for {mv}");
        }
        // move_squares: pawn = [from, to]; wall = board wall code.
        assert_eq!(g.move_squares(Quoridor::pawn_move(cell(7, 4))), vec![cell(8, 4), cell(7, 4)]);
        assert_eq!(
            g.move_squares(Quoridor::wall_move(3, 4, true)),
            vec![Quoridor::wall_code(3, 4, true) as u8]
        );
        // from_moves replays a legal sequence and rejects an illegal one.
        let seq = [
            Quoridor::pawn_move(cell(7, 4)),
            Quoridor::pawn_move(cell(1, 4)),
            Quoridor::wall_move(4, 4, true),
        ];
        let played = Quoridor::from_moves(&seq).expect("the sequence is legal");
        assert_eq!(played.pawns(), [cell(7, 4), cell(1, 4)]);
        assert_eq!(played.walls(), vec![Quoridor::wall_code(4, 4, true)]);
        assert_eq!(played.to_move(), 1);
        let mut bad = seq.to_vec();
        bad.push(seq[2]); // same wall again, now seat 1's turn
        assert_eq!(Quoridor::from_moves(&bad), None);
    }

    #[test]
    fn ai_takes_an_immediate_win_at_every_level() {
        // Seat 0 to move one step from its goal row.
        let g = crafted(cell(1, 4), cell(7, 0), &[], [10, 10], 0);
        for d in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
            for seed in 0..5 {
                assert_eq!(
                    choose_move(&g, d, &mut seeded(seed)),
                    Some(Quoridor::pawn_move(cell(0, 4))),
                    "{d:?}"
                );
            }
        }
        // Seat 1 likewise, moving second in a crafted position.
        let g = crafted(cell(8, 0), cell(7, 4), &[], [10, 10], 1);
        for d in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
            assert_eq!(
                choose_move(&g, d, &mut seeded(3)),
                Some(Quoridor::pawn_move(cell(8, 4))),
                "{d:?}"
            );
        }
    }

    #[test]
    fn hard_blocks_an_immediate_opponent_win_with_a_wall() {
        // Seat 1 at (7, 4) is one step from row 8; seat 0's pawn sits on
        // (8, 4) face-to-face below it. Any seat-0 move that does not wall
        // off the (7, 4)-(8, 4) edge lets seat 1 jump/diagonal onto row 8
        // and win next turn — the depth-2 search must wall instead, with
        // one of the two horizontal walls covering that edge.
        let g = crafted(cell(8, 4), cell(7, 4), &[], [10, 10], 0);
        let blocking = [Quoridor::wall_move(7, 3, false), Quoridor::wall_move(7, 4, false)];
        for seed in 0..5 {
            let mv = choose_move(&g, Difficulty::Hard, &mut seeded(seed)).expect("a move");
            assert!(blocking.contains(&mv), "Hard must block the edge, chose {mv}");
        }
    }

    #[test]
    fn ai_moves_are_legal_and_paths_always_open() {
        // Fixed-length playouts (not a termination claim): every AI move
        // at every level is legal, and the wall invariant — both pawns
        // always keep a path — survives every move.
        let mut g = Quoridor::new();
        let mut rng = seeded(46);
        for step in 0..80 {
            if g.outcome().is_over() {
                break;
            }
            let d = [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard][step as usize % 3];
            let mv = choose_move(&g, d, &mut rng).expect("a move while ongoing");
            assert!(g.is_legal(mv), "{d:?} chose illegal {mv} in {g:?}");
            g.apply(mv);
            assert!(g.path_distance(0).is_some(), "seat 0 sealed in: {g:?}");
            assert!(g.path_distance(1).is_some(), "seat 1 sealed in: {g:?}");
            assert_eq!(g.walls_left(0) + g.walls_left(1), 20 - g.walls().len() as u8);
        }
    }

    #[test]
    fn hard_opening_move_is_legal_for_many_seeds() {
        let g = Quoridor::new();
        for seed in 0..10u64 {
            for d in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
                let mv = choose_move(&g, d, &mut seeded(seed)).expect("an opening move");
                assert!(g.is_legal(mv), "{d:?} seed {seed} chose illegal {mv}");
            }
        }
    }

    #[test]
    fn session_ai_moves_for_either_seat() {
        // AI as seat 1 replies to a human pawn move.
        let mut s = Session::new(
            Quoridor::new(),
            vec![SeatKind::Human, SeatKind::Ai(Difficulty::Hard)],
            42,
        );
        s.play_human(Quoridor::pawn_move(cell(7, 4))).unwrap();
        assert!(s.ai_to_move());
        let mut pre = Vec::new();
        s.state().legal_moves(&mut pre);
        let reply = s.play_ai().expect("AI replies");
        assert!(pre.contains(&reply), "AI reply {reply} was not legal");
        assert_eq!(s.to_move(), 0);
        assert!(s.can_undo());
        s.undo().unwrap();
        assert_eq!(s.state().pawns(), [cell(8, 4), cell(0, 4)]);
        assert_eq!(s.to_move(), 0);

        // AI moving first as seat 0.
        let mut s =
            Session::new(Quoridor::new(), vec![SeatKind::Ai(Difficulty::Easy), SeatKind::Human], 7);
        assert!(s.ai_to_move());
        let mut opening = Vec::new();
        s.state().legal_moves(&mut opening);
        let mv = s.play_ai().expect("AI opens");
        assert!(opening.contains(&mv), "opening move {mv} was not legal");
        assert_eq!(s.to_move(), 1);
        assert!(!s.ai_to_move());
    }
}
