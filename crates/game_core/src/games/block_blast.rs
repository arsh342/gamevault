//! Block Blast! Place polyomino pieces on an 8×8 board; full rows and
//! columns clear. A solo (1-seat) [`Rules`] game, like Tile2048, so it plugs
//! into the turn-game VM pattern rather than the puzzle-session pattern.
//!
//! # Rules
//! - The tray holds three pieces at a time. Placing a piece stamps its cells
//!   with the shape id; a used tray slot reads [`USED_SHAPE`].
//! - The tray refills (three fresh pieces) only once all three slots are used.
//!   Deals are *fit-guaranteed*: if any shape in the pool fits the current
//!   board, the dealt tray contains at least one piece that fits now, so
//!   death never comes from an unplayable deal.
//! - After each placement, every completed row and column clears at once
//!   (a cell at a crossing clears once, but both lines score).
//! - The game ends when no remaining tray piece fits anywhere: `Lost(0)`.
//!   There is no win — score is the chase (Tile2048-style).
//!
//! # Scoring
//! - Placing a piece: +1 per cell ([`POINTS_PER_CELL`]).
//! - Clearing `k` lines in one placement: `k ×` [`LINE_SCORE`] plus a
//!   simultaneous-clear bonus of `k × (k − 1) ×` [`MULTI_LINE_BONUS`]
//!   (2 lines +10, 3 lines +30).
//! - Combo: consecutive placements that each clear at least one line build a
//!   streak; a clearing placement earns `streak_before ×` [`COMBO_BONUS`]
//!   (first clear +0, second in a row +10, …). A non-clearing placement
//!   resets the streak.
//!
//! # Moves
//! A placement move is a packed `u16`: `tray_slot × 100 + anchor`, where
//! `tray_slot` is 0–2 and `anchor` is the top-left cell (row-major index
//! 0–63) of the piece's *effective* bounding box (see orientations below).
//! Orienting a tray piece is also a move: [`ROTATE_BASE`] + slot rotates the
//! piece in its slot one quarter-turn, [`FLIP_BASE`] + slot mirrors it
//! horizontally. Orienting costs nothing but a turn in the move log (so
//! undo/replay treat it exactly like a placement) and changes no cells,
//! score or RNG. Encoding is the identity on these codes; decoding rejects
//! slot ≥ 3, anchor ≥ 64, and orientation codes outside the two ranges.
//!
//! # Randomness
//! Tray deals draw from a SplitMix64 generator whose state is carried inside
//! the game state (the Pig/Tile2048 pattern), so replaying the move log
//! (undo, online checks) reproduces every deal exactly. [`BlockBlast::new`]
//! deals from a fixed seed; [`Rules::fresh_state`] reseeds from the session
//! seed (game 0) or derives a fresh state from `seed`/`games_started` on
//! later restarts, like Tile2048.
//!
//! # Orientations
//! Each tray slot carries a rotation (0–3 quarter-turns) and a flip bit,
//! reset on every deal. The piece's effective cells are its base shape
//! mirrored (when flipped) then rotated — see [`shape_cells_for`]. Board
//! cells still stamp the *base* shape id, so a rotated piece keeps its
//! colour/score. The game is lost only when no remaining piece fits in
//! *any* orientation, so rotating a stuck piece can keep the game alive.
//!
//! # Board view (for the FFI/`BoardView` wiring)
//! `cells` (64 bytes, 0 = empty else shape id), `tray` (3 shape ids, 255 =
//! used slot), `tray_rot` (3 rotations 0–3), `tray_flip` (3 flip bits),
//! `score`, `lines` (total lines cleared), `last_cleared` (cell indices
//! cleared by the most recent placement, empty if none).

use crate::rng::derive_seed;
use crate::rules::{Outcome, Rules, Seat};

/// Board width and height (8×8).
pub const BOARD_SIZE: usize = 8;
/// Number of cells on the board (64).
pub const BOARD_CELLS: usize = BOARD_SIZE * BOARD_SIZE;
/// Pieces dealt per tray.
pub const TRAY_SIZE: usize = 3;
/// Tray sentinel for a used slot.
pub const USED_SHAPE: u8 = 255;
/// Number of piece shapes in [`SHAPES`].
pub const SHAPE_COUNT: usize = 21;

/// Score per cell of a placed piece.
pub const POINTS_PER_CELL: u32 = 1;
/// Score per cleared line.
pub const LINE_SCORE: u32 = 10;
/// Simultaneous-clear bonus unit: `k × (k − 1) × MULTI_LINE_BONUS`.
pub const MULTI_LINE_BONUS: u32 = 5;
/// Combo bonus unit: `streak_before × COMBO_BONUS` on a clearing placement.
pub const COMBO_BONUS: u32 = 10;

/// First orientation move code: `ROTATE_BASE + tray_slot` (300–302)
/// rotates the piece in that slot one quarter-turn.
pub const ROTATE_BASE: u16 = 300;
/// First flip move code: `FLIP_BASE + tray_slot` (310–312) mirrors the
/// piece in that slot horizontally (as currently oriented).
pub const FLIP_BASE: u16 = 310;

/// Fixed seed [`BlockBlast::new`] deals from, so a default-constructed game
/// is still a playable, deterministic board.
const DEFAULT_SEED: u64 = 0xB10C_0001;

/// Piece shapes as `(row, col)` cell offsets, normalised so the minimum row
/// and column are 0 (the anchor is the bounding box's top-left cell). A
/// shape's *id* is its index + 1 (1–21): board cells store `0` for empty,
/// so ids start at 1 and double as colours in the UI. Mirror this table
/// exactly in the Android screen (it renders tray pieces and ghost previews
/// from it).
pub const SHAPES: &[&[(u8, u8)]] = &[
    &[(0, 0)],                         // id 1: monomino
    &[(0, 0), (0, 1), (1, 0), (1, 1)], // id 2: 2×2 square
    &[
        (0, 0),
        (0, 1),
        (0, 2), //
        (1, 0),
        (1, 1),
        (1, 2), //
        (2, 0),
        (2, 1),
        (2, 2),
    ], // id 3: 3×3 square
    &[(0, 0), (0, 1)],                 // id 4: horizontal domino
    &[(0, 0), (1, 0)],                 // id 5: vertical domino
    &[(0, 0), (0, 1), (0, 2)],         // id 6: horizontal 3
    &[(0, 0), (1, 0), (2, 0)],         // id 7: vertical 3
    &[(0, 0), (0, 1), (0, 2), (0, 3)], // id 8: horizontal 4
    &[(0, 0), (1, 0), (2, 0), (3, 0)], // id 9: vertical 4
    &[(0, 0), (0, 1), (0, 2), (0, 3), (0, 4)], // id 10: horizontal 5
    &[(0, 0), (1, 0), (2, 0), (3, 0), (4, 0)], // id 11: vertical 5
    &[(0, 0), (1, 0), (1, 1)],         // id 12: L-tromino
    &[(0, 0), (0, 1), (1, 1)],         // id 13: L-tromino
    &[(0, 1), (1, 0), (1, 1)],         // id 14: L-tromino
    &[(0, 0), (0, 1), (1, 0)],         // id 15: L-tromino
    &[(0, 0), (0, 1), (0, 2), (1, 1)], // id 16: T-tetromino
    &[(0, 0), (1, 0), (2, 0), (2, 1)], // id 17: L-tetromino
    &[(0, 0), (0, 1), (0, 2), (1, 0)], // id 18: J-tetromino
    &[(0, 1), (1, 0), (1, 1), (1, 2), (2, 1)], // id 19: plus
    &[(0, 0), (0, 1), (0, 2), (1, 0), (1, 1), (1, 2)], // id 20: 2×3 rectangle
    &[(0, 0), (0, 1), (1, 0), (1, 1), (2, 0), (2, 1)], // id 21: 3×2 rectangle
];

/// One SplitMix64 step on the carried state (the finaliser constants mirror
/// `crate::rng::derive_seed`). Never sticks: the state advances by the
/// golden-gamma increment whatever the seed.
fn next_u64(state: &mut u64) -> u64 {
    *state = state.wrapping_add(0x9E37_79B9_7F4A_7C15);
    let mut z = *state;
    z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    z ^ (z >> 31)
}

/// Cell offsets of shape `id` (1–21), or an empty slice for an invalid id
/// (including 0 and [`USED_SHAPE`]), so callers never index out of bounds.
pub fn shape_offsets(id: u8) -> &'static [(u8, u8)] {
    if id == 0 {
        return &[];
    }
    SHAPES.get((id - 1) as usize).copied().unwrap_or(&[])
}

/// Number of cells in shape `id` (0 for an invalid id).
pub fn shape_size(id: u8) -> usize {
    shape_offsets(id).len()
}

/// Bounding-box `(height, width)` of shape `id`, in cells.
pub fn shape_dims(id: u8) -> (usize, usize) {
    let cells = shape_offsets(id);
    let height = cells.iter().map(|&(r, _)| r as usize + 1).max().unwrap_or(0);
    let width = cells.iter().map(|&(_, c)| c as usize + 1).max().unwrap_or(0);
    (height, width)
}

/// Effective `(row, col)` cells of shape `id` under `flip` then `rot`
/// quarter-turns, normalised so the minimum row and column are 0 and
/// sorted row-major. The turn maps `(r, c) -> (c, -r)` (the Tangram
/// `cells_for` convention with x = col, y = row); the flip maps
/// `(r, c) -> (r, -c)`. `rot` is taken modulo 4. An invalid id (including
/// [`USED_SHAPE`]) yields no cells. Mirror this exactly in the Android
/// screen, which renders tray pieces and ghost previews from it.
pub fn shape_cells_for(id: u8, rot: u8, flip: bool) -> Vec<(u8, u8)> {
    let mut cells: Vec<(i32, i32)> = shape_offsets(id)
        .iter()
        .map(|&(r, c)| (r as i32, if flip { -(c as i32) } else { c as i32 }))
        .collect();
    for _ in 0..(rot % 4) {
        cells = cells.iter().map(|&(r, c)| (c, -r)).collect();
    }
    if cells.is_empty() {
        return Vec::new();
    }
    let min_r = cells.iter().map(|c| c.0).min().unwrap_or(0);
    let min_c = cells.iter().map(|c| c.1).min().unwrap_or(0);
    let mut out: Vec<(u8, u8)> =
        cells.into_iter().map(|(r, c)| ((r - min_r) as u8, (c - min_c) as u8)).collect();
    out.sort_unstable();
    out
}

/// Block Blast position: board, tray, score, combo streak, deal RNG state,
/// and the cells cleared by the most recent placement (for UI animation).
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct BlockBlast {
    /// 64 cells, row-major. 0 = empty, otherwise the shape id (1–21) of the
    /// piece that stamped the cell.
    cells: [u8; BOARD_CELLS],
    /// Shape ids (1–21); [`USED_SHAPE`] once placed this round.
    tray: [u8; TRAY_SIZE],
    /// Quarter-turns (0–3) applied to each tray piece; reset on every deal
    /// and on placement of that slot.
    tray_rot: [u8; TRAY_SIZE],
    /// Horizontal-flip bit per tray piece; reset alongside `tray_rot`.
    tray_flip: [bool; TRAY_SIZE],
    score: u32,
    lines: u32,
    /// Consecutive placements that each cleared at least one line.
    combo: u32,
    /// Cells cleared by the last placement, row-major; empty if it cleared
    /// nothing (or at game start).
    last_cleared: Vec<u8>,
    /// SplitMix64 state for tray deals; advanced on every deal, never
    /// reseeded mid-game.
    rng_state: u64,
}

impl Default for BlockBlast {
    fn default() -> Self {
        Self::new()
    }
}

impl BlockBlast {
    /// A playable opening position dealt from a fixed seed (empty board,
    /// full tray). Use [`Rules::fresh_state`] for a seeded game; the
    /// session/FFI layer seeds the first game that way too.
    pub fn new() -> Self {
        Self::with_rng_state(DEFAULT_SEED)
    }

    /// New game whose deals start from `seed`.
    pub fn with_seed(seed: u64) -> Self {
        Self::with_rng_state(seed)
    }

    /// Builds a position from explicit parts (saved games, tests, imported
    /// boards). `cells`/`tray` use the board-view encoding (0 = empty in
    /// `cells`; [`USED_SHAPE`] in `tray`). `rng_state` is taken as-is so
    /// deals stay deterministic; the combo streak starts at 0 and no cells
    /// count as just-cleared.
    pub fn from_parts(
        cells: [u8; BOARD_CELLS],
        tray: [u8; TRAY_SIZE],
        score: u32,
        lines: u32,
        rng_state: u64,
    ) -> Self {
        Self {
            cells,
            tray,
            tray_rot: [0; TRAY_SIZE],
            tray_flip: [false; TRAY_SIZE],
            score,
            lines,
            combo: 0,
            last_cleared: Vec::new(),
            rng_state,
        }
    }

    fn with_rng_state(rng_state: u64) -> Self {
        let mut g = Self {
            cells: [0; BOARD_CELLS],
            tray: [USED_SHAPE; TRAY_SIZE],
            tray_rot: [0; TRAY_SIZE],
            tray_flip: [false; TRAY_SIZE],
            score: 0,
            lines: 0,
            combo: 0,
            last_cleared: Vec::new(),
            rng_state,
        };
        g.deal_tray();
        g
    }

    /// Board cells, row-major (0 = empty, otherwise the shape id).
    pub fn cells(&self) -> &[u8; BOARD_CELLS] {
        &self.cells
    }

    /// Tray shape ids; [`USED_SHAPE`] for a slot already placed this round.
    pub fn tray(&self) -> &[u8; TRAY_SIZE] {
        &self.tray
    }

    /// Quarter-turns (0–3) per tray slot, as exposed in the board view.
    pub fn tray_rot(&self) -> &[u8; TRAY_SIZE] {
        &self.tray_rot
    }

    /// Horizontal-flip bit per tray slot, as exposed in the board view.
    pub fn tray_flip(&self) -> &[bool; TRAY_SIZE] {
        &self.tray_flip
    }

    /// Effective `(row, col)` cells of the piece in `slot` under its current
    /// rotation/flip; empty for an out-of-range or used slot.
    pub fn slot_offsets(&self, slot: usize) -> Vec<(u8, u8)> {
        if slot >= TRAY_SIZE || self.tray[slot] == USED_SHAPE {
            return Vec::new();
        }
        shape_cells_for(self.tray[slot], self.tray_rot[slot], self.tray_flip[slot])
    }

    pub fn score(&self) -> u32 {
        self.score
    }

    /// Total rows + columns cleared so far.
    pub fn lines(&self) -> u32 {
        self.lines
    }

    /// Current combo streak: consecutive clearing placements.
    pub fn combo(&self) -> u32 {
        self.combo
    }

    /// Cell indices cleared by the most recent placement (row-major).
    pub fn last_cleared(&self) -> &[u8] {
        &self.last_cleared
    }

    /// Deal RNG state, exposed for deterministic-replay checks.
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }

    /// True once no tray piece fits in any orientation (the game is lost).
    pub fn is_over(&self) -> bool {
        self.outcome().is_over()
    }

    fn random_shape(&mut self) -> u8 {
        1 + (next_u64(&mut self.rng_state) % SHAPE_COUNT as u64) as u8
    }

    /// Deals three fresh pieces. Fit-guaranteed: retries random trays until
    /// one contains a piece that fits the current board; if the board fits
    /// nothing at all the last random tray stands (the game is over anyway).
    /// Bounded retries keep the deal deterministic and cheap; the fallback
    /// forces a fitting piece into slot 0 when one exists.
    fn deal_tray(&mut self) {
        // A fresh tray is dealt unrotated/unflipped, whichever path below
        // picks the candidate.
        self.tray_rot = [0; TRAY_SIZE];
        self.tray_flip = [false; TRAY_SIZE];
        let mut candidate = [USED_SHAPE; TRAY_SIZE];
        for _ in 0..32 {
            candidate = [self.random_shape(), self.random_shape(), self.random_shape()];
            if candidate.iter().any(|&s| self.shape_fits_anywhere(s)) {
                self.tray = candidate;
                return;
            }
        }
        // Rare fallback: put a fitting shape first if the board admits one.
        let fitting: Vec<u8> =
            (1..=SHAPE_COUNT as u8).filter(|&s| self.shape_fits_anywhere(s)).collect();
        if !fitting.is_empty() {
            let pick = (next_u64(&mut self.rng_state) % fitting.len() as u64) as usize;
            candidate[0] = fitting[pick];
        }
        self.tray = candidate;
    }

    /// Board indices the piece in `slot` would occupy at `anchor`
    /// (row-major 0–63), in its current rotation/flip, or empty if the
    /// placement leaves the board.
    fn piece_cells_at(&self, slot: usize, anchor: usize) -> Vec<u8> {
        let offsets = self.slot_offsets(slot);
        let (ar, ac) = (anchor / BOARD_SIZE, anchor % BOARD_SIZE);
        let mut out = Vec::with_capacity(offsets.len());
        for &(dr, dc) in &offsets {
            let (r, c) = (ar + dr as usize, ac + dc as usize);
            if r >= BOARD_SIZE || c >= BOARD_SIZE {
                return Vec::new();
            }
            out.push((r * BOARD_SIZE + c) as u8);
        }
        out
    }

    /// True if shape `shape` can be placed at anchor `(ar, ac)`: every cell
    /// inside the board and currently empty.
    fn fits_at(&self, shape: u8, ar: usize, ac: usize) -> bool {
        if shape == USED_SHAPE || shape == 0 || shape as usize > SHAPE_COUNT {
            return false;
        }
        shape_offsets(shape).iter().all(|&(dr, dc)| {
            let (r, c) = (ar + dr as usize, ac + dc as usize);
            r < BOARD_SIZE && c < BOARD_SIZE && self.cells[r * BOARD_SIZE + c] == 0
        })
    }

    fn shape_fits_anywhere(&self, shape: u8) -> bool {
        (0..BOARD_CELLS).any(|a| self.fits_at(shape, a / BOARD_SIZE, a % BOARD_SIZE))
    }

    /// True if the given cell offsets can be placed at anchor `(ar, ac)`:
    /// every cell inside the board and currently empty.
    fn fits_at_cells(&self, offsets: &[(u8, u8)], ar: usize, ac: usize) -> bool {
        !offsets.is_empty()
            && offsets.iter().all(|&(dr, dc)| {
                let (r, c) = (ar + dr as usize, ac + dc as usize);
                r < BOARD_SIZE && c < BOARD_SIZE && self.cells[r * BOARD_SIZE + c] == 0
            })
    }

    fn offsets_fit_anywhere(&self, offsets: &[(u8, u8)]) -> bool {
        (0..BOARD_CELLS).any(|a| self.fits_at_cells(offsets, a / BOARD_SIZE, a % BOARD_SIZE))
    }

    fn fits(&self, slot: usize, anchor: usize) -> bool {
        let offsets = self.slot_offsets(slot);
        self.fits_at_cells(&offsets, anchor / BOARD_SIZE, anchor % BOARD_SIZE)
    }

    /// The game continues while some remaining piece fits in *some*
    /// orientation: a piece stuck as-oriented may still fit rotated or
    /// flipped, and orienting it is a legal move.
    fn any_piece_fits(&self) -> bool {
        self.tray.iter().filter(|&&s| s != USED_SHAPE).any(|&s| {
            (0..4u8).any(|rot| {
                [false, true]
                    .iter()
                    .any(|&flip| self.offsets_fit_anywhere(&shape_cells_for(s, rot, flip)))
            })
        })
    }
}

impl Rules for BlockBlast {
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
        for slot in 0..TRAY_SIZE {
            if self.tray[slot] == USED_SHAPE {
                continue;
            }
            for anchor in 0..BOARD_CELLS {
                if self.fits(slot, anchor) {
                    out.push((slot * 100 + anchor) as u16);
                }
            }
            // Orienting is always offered for a live slot (even when the
            // piece is symmetric or fits nowhere as-oriented): placement
            // legality, not orientation, decides what can be played next.
            out.push(ROTATE_BASE + slot as u16);
            out.push(FLIP_BASE + slot as u16);
        }
    }

    fn apply(&mut self, mv: u16) {
        if self.outcome().is_over() {
            return;
        }
        if mv >= ROTATE_BASE && mv < ROTATE_BASE + TRAY_SIZE as u16 {
            let slot = (mv - ROTATE_BASE) as usize;
            if self.tray[slot] != USED_SHAPE {
                self.tray_rot[slot] = (self.tray_rot[slot] + 1) % 4;
            }
            return;
        }
        if mv >= FLIP_BASE && mv < FLIP_BASE + TRAY_SIZE as u16 {
            let slot = (mv - FLIP_BASE) as usize;
            if self.tray[slot] != USED_SHAPE {
                // Mirror the *current* effective shape. With effective =
                // R^rot ∘ F^flip (base), F ∘ R^rot ∘ F^flip equals
                // R^(-rot) ∘ F^(flip+1), hence rot -> -rot, flip -> !flip.
                self.tray_rot[slot] = (4 - self.tray_rot[slot]) % 4;
                self.tray_flip[slot] = !self.tray_flip[slot];
            }
            return;
        }
        let (slot, anchor) = ((mv / 100) as usize, (mv % 100) as usize);
        if slot >= TRAY_SIZE || anchor >= BOARD_CELLS || !self.fits(slot, anchor) {
            return; // illegal placements change nothing (and consume no RNG)
        }
        debug_assert!(self.is_legal(mv));
        let shape = self.tray[slot];
        let placed = self.piece_cells_at(slot, anchor);
        debug_assert!(!placed.is_empty());
        for &cell in &placed {
            self.cells[cell as usize] = shape;
        }
        self.tray[slot] = USED_SHAPE;
        self.tray_rot[slot] = 0;
        self.tray_flip[slot] = false;
        self.score = self.score.saturating_add(shape_size(shape) as u32 * POINTS_PER_CELL);

        // Clear every completed row/column at once.
        let mut clear = [false; BOARD_CELLS];
        let mut cleared_lines: u32 = 0;
        for r in 0..BOARD_SIZE {
            if (0..BOARD_SIZE).all(|c| self.cells[r * BOARD_SIZE + c] != 0) {
                cleared_lines += 1;
                for c in 0..BOARD_SIZE {
                    clear[r * BOARD_SIZE + c] = true;
                }
            }
        }
        for c in 0..BOARD_SIZE {
            if (0..BOARD_SIZE).all(|r| self.cells[r * BOARD_SIZE + c] != 0) {
                cleared_lines += 1;
                for r in 0..BOARD_SIZE {
                    clear[r * BOARD_SIZE + c] = true;
                }
            }
        }
        self.last_cleared = (0..BOARD_CELLS).filter(|&i| clear[i]).map(|i| i as u8).collect();
        if cleared_lines > 0 {
            for (i, &hit) in clear.iter().enumerate() {
                if hit {
                    self.cells[i] = 0;
                }
            }
            self.lines = self.lines.saturating_add(cleared_lines);
            let multi = cleared_lines * cleared_lines.saturating_sub(1) * MULTI_LINE_BONUS;
            let combo_bonus = self.combo * COMBO_BONUS;
            self.combo = self.combo.saturating_add(1);
            self.score = self
                .score
                .saturating_add(cleared_lines * LINE_SCORE)
                .saturating_add(multi)
                .saturating_add(combo_bonus);
        } else {
            self.combo = 0;
        }

        if self.tray.iter().all(|&s| s == USED_SHAPE) {
            self.deal_tray();
        }
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // Game 0 deals straight from the session seed; later restarts mix
        // in the game counter (as Tile2048 does) so restarting deals a new
        // tray instead of replaying the opener.
        let rng_state = if games_started == 0 { seed } else { derive_seed(seed, games_started) };
        Self::with_rng_state(rng_state)
    }

    fn outcome(&self) -> Outcome {
        if self.any_piece_fits() { Outcome::Ongoing } else { Outcome::Lost(0) }
    }

    fn is_legal(&self, mv: u16) -> bool {
        if self.outcome().is_over() {
            return false;
        }
        if mv >= ROTATE_BASE && mv < ROTATE_BASE + TRAY_SIZE as u16 {
            return self.tray[(mv - ROTATE_BASE) as usize] != USED_SHAPE;
        }
        if mv >= FLIP_BASE && mv < FLIP_BASE + TRAY_SIZE as u16 {
            return self.tray[(mv - FLIP_BASE) as usize] != USED_SHAPE;
        }
        let (slot, anchor) = ((mv / 100) as usize, (mv % 100) as usize);
        slot < TRAY_SIZE && anchor < BOARD_CELLS && self.fits(slot, anchor)
    }

    fn encode_move(&self, mv: u16) -> u32 {
        u32::from(mv)
    }

    fn decode_move(&self, code: u32) -> Option<u16> {
        let rotate = ROTATE_BASE as u32;
        let flip = FLIP_BASE as u32;
        if (rotate..rotate + TRAY_SIZE as u32).contains(&code)
            || (flip..flip + TRAY_SIZE as u32).contains(&code)
        {
            return Some(code as u16);
        }
        let (slot, anchor) = (code / 100, code % 100);
        if slot < TRAY_SIZE as u32 && anchor < BOARD_CELLS as u32 {
            Some(code as u16)
        } else {
            None
        }
    }

    fn move_squares(&self, mv: u16) -> Vec<u8> {
        // Orientation moves touch no board cells (FLIP_BASE > ROTATE_BASE).
        if mv >= ROTATE_BASE {
            return Vec::new();
        }
        let (slot, anchor) = ((mv / 100) as usize, (mv % 100) as usize);
        if slot >= TRAY_SIZE || anchor >= BOARD_CELLS || self.tray[slot] == USED_SHAPE {
            return Vec::new();
        }
        // For a legal move every cell is on the board; `piece_cells_at`
        // returns empty for an off-board placement, which callers treat as
        // "no preview".
        self.piece_cells_at(slot, anchor)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::rules::{Outcome, Rules};

    /// Board with the given row-major cells filled (id 1 occupancy — only
    /// emptiness matters to the rules).
    fn board_with(filled: &[usize]) -> [u8; BOARD_CELLS] {
        let mut cells = [0u8; BOARD_CELLS];
        for &i in filled {
            cells[i] = 1;
        }
        cells
    }

    fn row(r: usize) -> Vec<usize> {
        (0..BOARD_SIZE).map(|c| r * BOARD_SIZE + c).collect()
    }

    fn legal_count(g: &BlockBlast) -> usize {
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        moves.len()
    }

    #[test]
    fn shape_table_is_well_formed() {
        assert_eq!(SHAPES.len(), SHAPE_COUNT);
        for (index, cells) in SHAPES.iter().enumerate() {
            let id = index + 1;
            assert!(!cells.is_empty(), "shape {id} must have cells");
            let min_r = cells.iter().map(|&(r, _)| r).min().unwrap();
            let min_c = cells.iter().map(|&(_, c)| c).min().unwrap();
            assert_eq!((min_r, min_c), (0, 0), "shape {id} must be normalised");
            let mut seen = std::collections::HashSet::new();
            for &cell in cells.iter() {
                assert!(seen.insert(cell), "shape {id} repeats a cell");
            }
            let (h, w) = shape_dims(id as u8);
            assert!(h <= BOARD_SIZE && w <= BOARD_SIZE, "shape {id} fits the board");
        }
        assert_eq!(shape_offsets(0).len(), 0, "0 is empty, never a shape");
        assert_eq!(shape_offsets(USED_SHAPE).len(), 0);
        assert_eq!(shape_size(1), 1, "id 1 is the monomino");
        assert_eq!(shape_size(2), 4, "id 2 is the 2×2 square");
    }

    #[test]
    fn opening_position_is_empty_with_a_full_tray() {
        for g in [BlockBlast::new(), BlockBlast::default(), BlockBlast::with_seed(7)] {
            assert_eq!(g.seats(), 1);
            assert_eq!(g.to_move(), 0);
            assert!(g.cells.iter().all(|&v| v == 0));
            assert!(g.tray.iter().all(|&s| (1..=SHAPE_COUNT as u8).contains(&s)));
            assert_eq!(g.score(), 0);
            assert_eq!(g.lines(), 0);
            assert_eq!(g.combo(), 0);
            assert!(g.last_cleared().is_empty());
            assert_eq!(g.outcome(), Outcome::Ongoing);
            assert!(legal_count(&g) > 0, "an empty board always has placements");
        }
        assert_eq!(BlockBlast::new(), BlockBlast::default());
        assert_eq!(BlockBlast::with_seed(42), BlockBlast::with_seed(42));
    }

    #[test]
    fn placement_stamps_cells_scores_and_uses_the_slot() {
        // 2×2 square (id 2) at anchor (1,1) = cell 9; other slots free so
        // no refill follows.
        let mut g = BlockBlast::from_parts([0; BOARD_CELLS], [2, 1, 1], 0, 0, 5);
        assert!(g.is_legal(9));
        g.apply(9);
        assert_eq!([g.cells[9], g.cells[10], g.cells[17], g.cells[18]], [2, 2, 2, 2]);
        assert_eq!(g.tray[0], USED_SHAPE);
        assert_eq!(g.score(), 4, "one point per placed cell");
        assert!(g.last_cleared().is_empty());
        assert_eq!(g.rng_state(), 5, "no deal happened, so no RNG was consumed");
        assert_eq!(g.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn completing_a_row_clears_it_and_scores_the_line() {
        // Bottom row filled except cols 0–1; horizontal domino (id 4) at
        // anchor (7,0) = cell 56 completes it. Tray empties -> refill.
        let filled: Vec<usize> = row(7).into_iter().filter(|&i| i >= 58).collect();
        let mut g =
            BlockBlast::from_parts(board_with(&filled), [4, USED_SHAPE, USED_SHAPE], 0, 0, 11);
        assert!(g.is_legal(56));
        g.apply(56);
        assert_eq!(g.lines(), 1);
        assert_eq!(g.score(), 2 + LINE_SCORE, "2 cells + 1 line, no combo yet");
        assert_eq!(g.last_cleared(), &(56u8..64).collect::<Vec<u8>>()[..]);
        assert!(row(7).iter().all(|&i| g.cells[i] == 0), "the row is empty again");
        assert!(g.tray.iter().all(|&s| s != USED_SHAPE), "empty tray refilled");
        assert_eq!(g.combo(), 1);
        assert_eq!(g.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn completing_row_and_column_scores_both_with_multi_bonus() {
        // Row 7 and column 3 filled except their crossing (7,3) = cell 59;
        // the monomino (id 1) there completes both lines at once.
        let mut filled: Vec<usize> = row(7).into_iter().filter(|&i| i != 59).collect();
        filled.extend((0..BOARD_SIZE).map(|r| r * BOARD_SIZE + 3).filter(|&i| i != 59));
        let mut g =
            BlockBlast::from_parts(board_with(&filled), [1, USED_SHAPE, USED_SHAPE], 0, 0, 13);
        assert!(g.is_legal(59));
        g.apply(59);
        assert_eq!(g.lines(), 2);
        // 1 cell + 2 lines (20) + multi bonus 2×1×5 (10) = 31.
        assert_eq!(g.score(), 31);
        assert_eq!(g.last_cleared().len(), 15, "8 row cells + 7 column cells");
        assert!(g.last_cleared().contains(&59));
        assert!(g.cells.iter().all(|&v| v == 0), "both lines cleared");
    }

    #[test]
    fn back_to_back_clears_earn_combo_and_a_miss_resets_it() {
        // Rows 6 and 7 filled except cols 0–1; two horizontal dominoes clear
        // them back to back, then a monomino on the empty board resets.
        let mut filled: Vec<usize> = Vec::new();
        for r in [6usize, 7] {
            filled.extend(row(r).into_iter().filter(|&i| i % BOARD_SIZE >= 2));
        }
        let mut g = BlockBlast::from_parts(board_with(&filled), [4, 4, 1], 0, 0, 17);
        g.apply(56); // slot 0: row 7 clear. +2 cells +10 line.
        assert_eq!(g.score(), 12);
        assert_eq!(g.combo(), 1);
        g.apply(100 + 48); // slot 1: row 6 clear. +2 +10 +10 combo bonus.
        assert_eq!(g.score(), 34);
        assert_eq!(g.combo(), 2);
        assert_eq!(g.lines(), 2);
        g.apply(200); // slot 2: monomino, no clear.
        assert_eq!(g.combo(), 0, "a non-clearing placement resets the streak");
        assert_eq!(g.score(), 35);
        assert!(g.tray.iter().all(|&s| s != USED_SHAPE), "tray refilled after slot 2");
    }

    #[test]
    fn refill_deals_at_least_one_fitting_piece() {
        // Only cells (0,0) and (0,1) are free: just the monomino (id 1) and
        // the horizontal domino (id 4) fit. Every deal must offer one.
        let mut cells = [1u8; BOARD_CELLS];
        cells[0] = 0;
        cells[1] = 0;
        for seed in 0..50u64 {
            let mut g = BlockBlast::from_parts(cells, [USED_SHAPE; TRAY_SIZE], 0, 0, seed);
            g.deal_tray();
            assert_eq!(g.outcome(), Outcome::Ongoing, "seed {seed} must stay playable");
            assert!(legal_count(&g) > 0, "seed {seed}");
            assert!(
                g.tray.iter().any(|&s| s == 1 || s == 4),
                "seed {seed}: dealt tray {:?} must contain a fitting piece",
                g.tray
            );
        }
    }

    #[test]
    fn death_when_no_tray_piece_fits() {
        // One free cell; the only remaining piece needs two in a row.
        let mut cells = [1u8; BOARD_CELLS];
        cells[0] = 0;
        let mut g = BlockBlast::from_parts(cells, [4, USED_SHAPE, USED_SHAPE], 40, 3, 19);
        assert_eq!(g.outcome(), Outcome::Lost(0));
        assert!(g.is_over());
        assert_eq!(legal_count(&g), 0);
        assert!(!g.is_legal(0));
        let settled = g.clone();
        g.apply(0);
        assert_eq!(g, settled, "applying after death is a no-op");
    }

    #[test]
    fn illegal_placements_change_nothing_and_spend_no_rng() {
        // Used slot.
        let mut g = BlockBlast::from_parts([0; BOARD_CELLS], [1, USED_SHAPE, 1], 0, 0, 23);
        let before = g.clone();
        assert!(!g.is_legal(100)); // slot 1 is used
        g.apply(100);
        assert_eq!(g, before);

        // Off the right edge: horizontal 5 (id 10) anchored at column 5.
        let mut g = BlockBlast::from_parts([0; BOARD_CELLS], [10, 1, 1], 0, 0, 23);
        let before = g.clone();
        assert!(!g.is_legal(5));
        g.apply(5);
        assert_eq!(g, before);

        // Onto an occupied cell: monomino onto a filled cell.
        let mut g = BlockBlast::from_parts(board_with(&[9]), [1, 1, 1], 0, 0, 23);
        let before = g.clone();
        assert!(!g.is_legal(9));
        g.apply(9);
        assert_eq!(g, before);
    }

    #[test]
    fn move_codes_round_trip_and_validate() {
        let g = BlockBlast::new();
        for code in [0u32, 1, 63, 100, 163, 200, 263] {
            assert_eq!(g.decode_move(code), Some(code as u16), "code {code}");
            assert_eq!(g.encode_move(code as u16), code);
        }
        // Orientation codes: Rotate(slot) = 300+slot, FlipH(slot) = 310+slot.
        for code in [300u32, 301, 302, 310, 311, 312] {
            assert_eq!(g.decode_move(code), Some(code as u16), "code {code}");
            assert_eq!(g.encode_move(code as u16), code);
        }
        // Anchor >= 64, slot >= 3, gaps between/after the orientation
        // ranges, and absurd codes never decode.
        for code in [64u32, 99, 164, 199, 264, 299, 303, 309, 313, 320, u32::MAX] {
            assert_eq!(g.decode_move(code), None, "code {code}");
        }
        assert!(!g.is_legal(264), "slot 2 anchor 64 is not a move");
        assert!(!g.is_legal(303), "there is no rotate slot 3");
        assert!(!g.is_legal(313), "there is no flip slot 3");
    }

    #[test]
    fn move_squares_reports_the_stamped_cells() {
        let g = BlockBlast::from_parts([0; BOARD_CELLS], [4, 1, 1], 0, 0, 29);
        assert_eq!(g.move_squares(56), vec![56u8, 57]);
        assert_eq!(g.move_squares(100), vec![0u8], "slot 1 monomino at anchor 0");
        assert!(g.move_squares(300).is_empty(), "no slot 3");
        let used = BlockBlast::from_parts([0; BOARD_CELLS], [USED_SHAPE, 1, 1], 0, 0, 29);
        assert!(used.move_squares(0).is_empty(), "a used slot previews nothing");
    }

    #[test]
    fn fixed_seed_replays_exactly() {
        fn play_first_legal(g: &mut BlockBlast) {
            for _ in 0..300 {
                if g.is_over() {
                    break;
                }
                let mut moves = Vec::new();
                g.legal_moves(&mut moves);
                let Some(&mv) = moves.first() else { break };
                g.apply(mv);
            }
        }
        let mut a = BlockBlast::with_seed(42);
        play_first_legal(&mut a);
        let mut b = BlockBlast::with_seed(42);
        play_first_legal(&mut b);
        assert_eq!(a, b, "identical seed + moves, identical state (incl. RNG)");
        assert!(a.score() > 0, "the scripted game must have placed pieces");
    }

    #[test]
    fn restart_reseeds_instead_of_replaying_the_opener() {
        let g = BlockBlast::new();
        assert_eq!(g.fresh_state(5, 0), BlockBlast::with_seed(5));
        assert_ne!(
            g.fresh_state(5, 1).rng_state(),
            g.fresh_state(5, 0).rng_state(),
            "later restarts derive a new deal sequence"
        );
        assert_eq!(g.fresh_state(9, 2), g.fresh_state(9, 2), "restart is deterministic");
        let fresh = g.fresh_state(9, 2);
        assert_eq!(fresh.score(), 0);
        assert!(fresh.cells.iter().all(|&v| v == 0));
        assert_eq!(fresh.outcome(), Outcome::Ongoing);
    }

    /// Normalises signed cells so the minimum row/column are 0, sorted.
    fn normalise(cells: Vec<(i32, i32)>) -> Vec<(u8, u8)> {
        if cells.is_empty() {
            return Vec::new();
        }
        let min_r = cells.iter().map(|c| c.0).min().unwrap();
        let min_c = cells.iter().map(|c| c.1).min().unwrap();
        let mut out: Vec<(u8, u8)> =
            cells.into_iter().map(|(r, c)| ((r - min_r) as u8, (c - min_c) as u8)).collect();
        out.sort_unstable();
        out
    }

    /// Naive reference transforms of a piece's *current* effective cells:
    /// rotate maps `(r, c) -> (c, -r)`, flip maps `(r, c) -> (r, -c)`.
    fn naive_rotate(cells: &[(u8, u8)]) -> Vec<(u8, u8)> {
        normalise(cells.iter().map(|&(r, c)| (c as i32, -(r as i32))).collect())
    }

    fn naive_flip(cells: &[(u8, u8)]) -> Vec<(u8, u8)> {
        normalise(cells.iter().map(|&(r, c)| (r as i32, -(c as i32))).collect())
    }

    #[test]
    fn rotate_flip_moves_transform_the_effective_shape() {
        // Deterministic pseudo-random Rotate/Flip sequences per shape id:
        // after each move the effective cells must equal the naive
        // transform of the cells before it. This pins the flip state
        // transition (rot -> -rot) against the geometric definition.
        for id in 1..=SHAPE_COUNT as u8 {
            let mut g =
                BlockBlast::from_parts([0; BOARD_CELLS], [id, USED_SHAPE, USED_SHAPE], 0, 0, 31);
            let mut state = 0x1234_5678u32 ^ u32::from(id);
            for _ in 0..40 {
                state = state.wrapping_mul(1_664_525).wrapping_add(1_013_904_223);
                let before = g.slot_offsets(0);
                if state % 2 == 0 {
                    assert!(g.is_legal(ROTATE_BASE), "shape {id}: rotate legal");
                    g.apply(ROTATE_BASE);
                    assert_eq!(g.slot_offsets(0), naive_rotate(&before), "shape {id}: rotate");
                } else {
                    assert!(g.is_legal(FLIP_BASE), "shape {id}: flip legal");
                    g.apply(FLIP_BASE);
                    assert_eq!(g.slot_offsets(0), naive_flip(&before), "shape {id}: flip");
                }
                assert_eq!(g.tray[0], id, "shape {id}: base id survives orienting");
            }
            assert_eq!(
                g.slot_offsets(0),
                shape_cells_for(id, g.tray_rot[0], g.tray_flip[0]),
                "shape {id}: state and cells_for agree"
            );
        }
    }

    #[test]
    fn rotate_four_times_and_flip_twice_are_identities() {
        // Id 17 (L-tetromino) is asymmetric under both transforms.
        let mut g = BlockBlast::from_parts([0; BOARD_CELLS], [17, 1, 1], 0, 0, 35);
        let base = g.slot_offsets(0);
        for _ in 0..4 {
            g.apply(ROTATE_BASE);
        }
        assert_eq!(g.slot_offsets(0), base, "rotate x4 is identity");
        assert_eq!(g.tray_rot[0], 0);
        g.apply(FLIP_BASE);
        g.apply(FLIP_BASE);
        assert_eq!(g.slot_offsets(0), base, "flip x2 is identity");
        assert!(!g.tray_flip[0]);
    }

    #[test]
    fn rotated_piece_places_with_rotated_cells_and_base_id() {
        // Horizontal domino (id 4) cannot anchor at column 7 (off-board);
        // rotated vertical it can, and stamps the base id 4.
        let mut g = BlockBlast::from_parts([0; BOARD_CELLS], [4, 1, 1], 0, 0, 37);
        assert!(!g.is_legal(7));
        g.apply(ROTATE_BASE);
        assert_eq!(g.tray_rot[0], 1);
        assert_eq!(g.slot_offsets(0), vec![(0, 0), (1, 0)]);
        assert!(g.is_legal(7));
        assert_eq!(g.move_squares(7), vec![7u8, 15]);
        g.apply(7);
        assert_eq!([g.cells[7], g.cells[15]], [4, 4]);
        assert_eq!(g.tray[0], USED_SHAPE);
        assert_eq!(g.tray_rot[0], 0, "placement resets the slot orientation");
        assert_eq!(g.score(), 2);
    }

    #[test]
    fn flipped_piece_places_where_the_original_cannot() {
        // L-tromino id 12 = [(0,0),(1,0),(1,1)]; the occupied (0,0) blocks
        // anchor 0. Mirrored it is [(0,1),(1,0),(1,1)], fitting anchor 0.
        let mut g = BlockBlast::from_parts(board_with(&[0]), [12, 1, 1], 0, 0, 41);
        assert!(!g.is_legal(0));
        g.apply(FLIP_BASE);
        assert_eq!(g.slot_offsets(0), vec![(0, 1), (1, 0), (1, 1)]);
        assert!(g.is_legal(0));
        g.apply(0);
        assert_eq!([g.cells[1], g.cells[8], g.cells[9]], [12, 12, 12]);
    }

    #[test]
    fn game_survives_when_only_a_rotation_fits() {
        // Only (0,0) and (1,0) are free: the horizontal domino (id 4) fits
        // nowhere as-oriented, but rotated vertical it fits.
        let mut cells = [1u8; BOARD_CELLS];
        cells[0] = 0;
        cells[8] = 0;
        let mut g = BlockBlast::from_parts(cells, [4, USED_SHAPE, USED_SHAPE], 0, 0, 43);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.contains(&ROTATE_BASE));
        assert!(moves.contains(&FLIP_BASE));
        assert!(!moves.iter().any(|&m| m < ROTATE_BASE), "no placement fits as-oriented");
        g.apply(ROTATE_BASE);
        assert!(g.is_legal(0));
    }

    #[test]
    fn orienting_used_slots_is_a_noop_and_live_orients_touch_nothing_else() {
        let mut g = BlockBlast::from_parts([0; BOARD_CELLS], [4, USED_SHAPE, 1], 10, 2, 47);
        let before = g.clone();
        g.apply(ROTATE_BASE + 1); // used slot
        g.apply(FLIP_BASE + 1); // used slot
        assert_eq!(g, before);
        assert!(!g.is_legal(ROTATE_BASE + 1));
        assert!(!g.is_legal(FLIP_BASE + 1));
        g.apply(ROTATE_BASE);
        g.apply(FLIP_BASE);
        assert_eq!(g.cells, before.cells);
        assert_eq!(g.tray, before.tray);
        assert_eq!(g.score(), before.score());
        assert_eq!(g.lines(), before.lines());
        assert_eq!(g.rng_state(), before.rng_state(), "orienting consumes no RNG");
        assert!(g.move_squares(ROTATE_BASE).is_empty(), "orienting previews no cells");
        assert!(g.move_squares(FLIP_BASE).is_empty());
    }

    #[test]
    fn session_undo_replays_orientation_moves() {
        use crate::session::{SeatKind, Session};
        let initial = BlockBlast::from_parts([0; BOARD_CELLS], [4, 1, 1], 0, 0, 53);
        let mut session = Session::new(initial.clone(), vec![SeatKind::Human], 53);
        session.play_human(ROTATE_BASE).expect("rotate is a legal move");
        let rotated = session.state().clone();
        session.play_human(7).expect("vertical domino at column 7 is legal");
        assert_eq!(session.state().tray[0], USED_SHAPE);
        session.undo().expect("undo the placement");
        assert_eq!(*session.state(), rotated, "undoing the placement keeps the rotation");
        session.undo().expect("undo the rotation");
        assert_eq!(*session.state(), initial, "undoing the rotation restores the deal");
    }
}
