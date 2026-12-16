//! Tangram: fit the seven tans into a generated silhouette (exact cover).
//!
//! # Model
//! This is the tractable pixel model chosen in `tasks/wave6-specs.md` §11:
//! a 10×8 cell board, seven polyomino tans (staircase triangles etc.) whose
//! areas total 40 cells, and a target silhouette of exactly those 40 cells.
//! There is no 45° geometry and no floating-point tolerance anywhere. A
//! piece sits at an integer anchor with a rotation of 0–3 (90° steps) and a
//! flip bit. Pieces may overlap or leave the board freely during play; the
//! win check is strict.
//!
//! # Win
//! [`Tangram::is_exact_cover`] — the pieces' cells are pairwise disjoint
//! and their union is exactly the target set. (With 40 piece cells and a
//! 40-cell target, subset + disjoint implies union equality; the check
//! verifies union equality directly.)
//!
//! # Generation
//! Silhouettes are generated at construction by seeded random exact-cover
//! placement ([`generate`]), so every target is solvable by construction;
//! the stored game keeps only the target and the tray start, never the
//! solution placements.
//!
//! # Moves
//! `type Move = u16` packed codes (see [`TangramMove`]):
//! - generic ops `piece * 8 + action` for pieces 0–6, where action 0 =
//!   Rotate, 1 = Flip, and 2..=5 = Nudge in direction `action - 2`
//!   (0 = Up, 1 = Right, 2 = Down, 3 = Left) — codes 0..=55 structurally,
//!   with action values 6 and 7 (codes 54, 55) decoding but never legal;
//! - `PlaceAt = 100 + piece * 80 + cell` (piece 0–6, cell 0–79 row-major)
//!   — codes 100..=659.
//!
//! # Turns and replay
//! One seat (solo). All randomness is construction-time SplitMix64 inside
//! [`generate`]; play consumes none, so a position plus its move log
//! rebuilds byte-for-byte. No AI (solo).

use crate::rng::derive_seed;
use crate::rules::{Outcome, Rules, Seat};

/// Play-area width in cells.
pub const WIDTH: usize = 10;
/// Play-area height in cells.
pub const HEIGHT: usize = 8;
/// Total play-area cells (`WIDTH * HEIGHT`).
pub const CELL_COUNT: usize = WIDTH * HEIGHT;
/// Number of tans.
pub const PIECE_COUNT: usize = 7;
/// Cells in every target silhouette (= total piece area).
pub const TARGET_CELL_COUNT: usize = 40;
/// Smallest legal anchor coordinate on either axis.
pub const MIN_ANCHOR: i8 = -4;
/// Largest legal anchor coordinate on either axis.
pub const MAX_ANCHOR: i8 = 13;

/// Fixed seed [`Tangram::new`] deals from via [`Default`].
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

/// The seven tans as `(x, y)` cell offsets (y down), normalised so the
/// minimum x and y are both 0. Areas are 10, 10, 6, 3, 3, 4, 4 (= 40).
pub const PIECE_CELLS: [&[(i8, i8)]; 7] = [
    // 0, 1 — large triangles (rows 4-3-2-1).
    &[(0, 0), (1, 0), (2, 0), (3, 0), (0, 1), (1, 1), (2, 1), (0, 2), (1, 2), (0, 3)],
    &[(0, 0), (1, 0), (2, 0), (3, 0), (0, 1), (1, 1), (2, 1), (0, 2), (1, 2), (0, 3)],
    // 2 — medium triangle (rows 3-2-1).
    &[(0, 0), (1, 0), (2, 0), (0, 1), (1, 1), (0, 2)],
    // 3, 4 — small triangles (rows 2-1).
    &[(0, 0), (1, 0), (0, 1)],
    &[(0, 0), (1, 0), (0, 1)],
    // 5 — square.
    &[(0, 0), (1, 0), (0, 1), (1, 1)],
    // 6 — parallelogram.
    &[(1, 0), (2, 0), (0, 1), (1, 1)],
];

/// Nudge direction codes (the second payload of [`TangramMove::Nudge`]).
pub const DIR_UP: u8 = 0;
pub const DIR_RIGHT: u8 = 1;
pub const DIR_DOWN: u8 = 2;
pub const DIR_LEFT: u8 = 3;

/// A decoded Tangram move. The wire/FFI move is the packed `u16` code
/// ([`TangramMove::code`]); [`Rules::Move`] is `u16` so codes cross the FFI
/// boundary unchanged.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub enum TangramMove {
    /// Rotate clockwise by 90° (`rot = (rot + 1) % 4`). Payload: piece 0–6.
    Rotate(u8),
    /// Mirror the piece horizontally. Payload: piece 0–6.
    Flip(u8),
    /// Move the anchor one cell. Payloads: piece 0–6, direction 0–3
    /// ([`DIR_UP`] … [`DIR_LEFT`]).
    Nudge(u8, u8),
    /// Set the anchor to a play cell. Payloads: piece 0–6, cell 0–79
    /// row-major on the 10×8 board.
    PlaceAt(u8, u8),
}

impl TangramMove {
    /// The packed `u16` code for this move. Payloads are assumed in range
    /// (see [`TangramMove::from_code`] for the validating direction).
    pub fn code(self) -> u16 {
        match self {
            TangramMove::Rotate(piece) => u16::from(piece) * 8,
            TangramMove::Flip(piece) => u16::from(piece) * 8 + 1,
            TangramMove::Nudge(piece, dir) => u16::from(piece) * 8 + 2 + u16::from(dir),
            TangramMove::PlaceAt(piece, cell) => 100 + u16::from(piece) * 80 + u16::from(cell),
        }
    }

    /// Decodes a packed code, or `None` outside the documented ranges:
    /// generic codes `< 56` with action `< 6`, and `PlaceAt` codes
    /// `100..=659`. Codes 54 and 55 (piece 6, actions 6 and 7) are inside
    /// the structural `< 56` range but name no action, so they decode to
    /// `None` here while [`Rules::decode_move`] still reports them as
    /// structurally decodable `u16` codes (never legal in play).
    pub fn from_code(code: u16) -> Option<Self> {
        if code < 56 {
            let piece = (code / 8) as u8;
            match code % 8 {
                0 => Some(TangramMove::Rotate(piece)),
                1 => Some(TangramMove::Flip(piece)),
                action @ 2..=5 => Some(TangramMove::Nudge(piece, (action - 2) as u8)),
                _ => None,
            }
        } else if (100..=659).contains(&code) {
            let v = code - 100;
            Some(TangramMove::PlaceAt((v / 80) as u8, (v % 80) as u8))
        } else {
            None
        }
    }
}

/// One generated placement: anchor `(x, y)` plus rotation and flip, as fed
/// to [`cells_for`]. Generation returns these; the game discards them.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub struct Placement {
    pub x: i8,
    pub y: i8,
    pub rot: u8,
    pub flip: bool,
}

/// Next SplitMix64 output, advancing `rng_state` (the same step and
/// finaliser as Pig's dice and `crate::rng::derive_seed`).
fn next_u64(rng_state: &mut u64) -> u64 {
    *rng_state = rng_state.wrapping_add(0x9E37_79B9_7F4A_7C15);
    let mut z = *rng_state;
    z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    z ^ (z >> 31)
}

/// The cells of `piece` under `flip` then `rot` clockwise quarter-turns,
/// normalised so the minimum x and y are both 0 and sorted. Pure function.
/// An out-of-range piece yields no cells; `rot` is taken modulo 4.
pub fn cells_for(piece: u8, rot: u8, flip: bool) -> Vec<(i8, i8)> {
    let base = match PIECE_CELLS.get(piece as usize) {
        Some(base) => *base,
        None => return Vec::new(),
    };
    let mut cells: Vec<(i8, i8)> =
        base.iter().map(|&(x, y)| if flip { (-x, y) } else { (x, y) }).collect();
    for _ in 0..(rot % 4) {
        cells = cells.iter().map(|&(x, y)| (-y, x)).collect();
    }
    if cells.is_empty() {
        return cells;
    }
    let min_x = cells.iter().map(|c| c.0).min().unwrap_or(0);
    let min_y = cells.iter().map(|c| c.1).min().unwrap_or(0);
    let mut out: Vec<(i8, i8)> = cells.into_iter().map(|(x, y)| (x - min_x, y - min_y)).collect();
    out.sort_unstable();
    out
}

/// Anchor delta for a nudge direction ([`DIR_UP`] … [`DIR_LEFT`]).
fn nudge_delta(dir: u8) -> (i8, i8) {
    match dir {
        DIR_UP => (0, -1),
        DIR_RIGHT => (1, 0),
        DIR_DOWN => (0, 1),
        _ => (-1, 0),
    }
}

/// Whether any cell in `cells` is orthogonally adjacent to an occupied cell.
fn touches_union(cells: &[(i8, i8)], occupied: &[bool; CELL_COUNT]) -> bool {
    cells.iter().any(|&(x, y)| {
        [(x, y - 1), (x + 1, y), (x, y + 1), (x - 1, y)].iter().any(|&(nx, ny)| {
            nx >= 0
                && ny >= 0
                && nx < WIDTH as i8
                && ny < HEIGHT as i8
                && occupied[(ny as usize) * WIDTH + nx as usize]
        })
    })
}

/// One generation restart: place every piece (largest first) at a random
/// disjoint in-bounds anchor/rotation/flip, preferring adjacency to the
/// growing union on the first 50 attempts per piece. `None` if any piece
/// could not be placed within its 300 attempts.
fn try_generate(rng_state: &mut u64) -> Option<([bool; CELL_COUNT], [Placement; PIECE_COUNT])> {
    const ORDER: [u8; PIECE_COUNT] = [0, 1, 2, 5, 6, 3, 4];
    let mut occupied = [false; CELL_COUNT];
    let mut placements = [Placement { x: 0, y: 0, rot: 0, flip: false }; PIECE_COUNT];
    let mut placed_count = 0usize;
    for &piece in ORDER.iter() {
        let mut placed = false;
        for attempt in 1..=300u32 {
            let rot = (next_u64(rng_state) % 4) as u8;
            let flip = next_u64(rng_state) % 2 == 1;
            let ax = (next_u64(rng_state) % WIDTH as u64) as i8;
            let ay = (next_u64(rng_state) % HEIGHT as u64) as i8;
            let abs: Vec<(i8, i8)> =
                cells_for(piece, rot, flip).iter().map(|&(x, y)| (x + ax, y + ay)).collect();
            if abs.iter().any(|&(x, y)| x < 0 || y < 0 || x >= WIDTH as i8 || y >= HEIGHT as i8) {
                continue;
            }
            if abs.iter().any(|&(x, y)| occupied[(y as usize) * WIDTH + x as usize]) {
                continue;
            }
            if attempt <= 50 && placed_count > 0 && !touches_union(&abs, &occupied) {
                continue;
            }
            for &(x, y) in &abs {
                occupied[(y as usize) * WIDTH + x as usize] = true;
            }
            placements[piece as usize] = Placement { x: ax, y: ay, rot, flip };
            placed = true;
            placed_count += 1;
            break;
        }
        if !placed {
            return None;
        }
    }
    Some((occupied, placements))
}

/// Generates a solvable silhouette: places all seven pieces disjointly on
/// the 10×8 board and returns `(target cells, solution placements)`. The
/// RNG keeps advancing across restarts, so the result is a pure function
/// of the incoming state. Per the spec each restart places largest-first
/// with up to 300 attempts per piece (attempts 1–50 preferring adjacency
/// to the existing union); if 100 restarts all fail — astronomically
/// unlikely — generation keeps restarting rather than returning an
/// unsolvable board.
pub fn generate(rng_state: &mut u64) -> ([bool; CELL_COUNT], [Placement; PIECE_COUNT]) {
    for _ in 0..100 {
        if let Some(result) = try_generate(rng_state) {
            return result;
        }
    }
    loop {
        if let Some(result) = try_generate(rng_state) {
            return result;
        }
    }
}

/// A Tangram position: target silhouette, and each piece's anchor,
/// rotation and flip. Pieces start in the tray (anchor `(piece, 8)`).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Tangram {
    target: [bool; CELL_COUNT],
    anchors: [(i8, i8); PIECE_COUNT],
    rots: [u8; PIECE_COUNT],
    flips: [bool; PIECE_COUNT],
    moves: u16,
    /// SplitMix64 state, advanced only by generation at construction.
    rng_state: u64,
}

impl Default for Tangram {
    fn default() -> Self {
        Self::new(DEFAULT_SEED)
    }
}

impl Tangram {
    /// New game for `seed`: a generated target (40 cells), every piece in
    /// the tray at anchor `(piece as i8, 8)`, rotation 0, unflipped. Tray
    /// anchors overlap freely and sit below the play area (row 8), so the
    /// start can never be an exact cover.
    pub fn new(seed: u64) -> Self {
        let mut rng_state = seed;
        let (target, _solution) = generate(&mut rng_state);
        let mut anchors = [(0i8, 8i8); PIECE_COUNT];
        for (i, anchor) in anchors.iter_mut().enumerate() {
            *anchor = (i as i8, 8);
        }
        Self {
            target,
            anchors,
            rots: [0; PIECE_COUNT],
            flips: [false; PIECE_COUNT],
            moves: 0,
            rng_state,
        }
    }

    /// Play-area width in cells (10).
    pub fn width(&self) -> u8 {
        WIDTH as u8
    }

    /// Play-area height in cells (8).
    pub fn height(&self) -> u8 {
        HEIGHT as u8
    }

    /// The target silhouette, row-major over the 10×8 play area.
    pub fn target_cells(&self) -> [bool; CELL_COUNT] {
        self.target
    }

    /// Anchor of `piece` (the `(0, 8)` fallback for an out-of-range piece).
    pub fn piece_anchor(&self, piece: u8) -> (i8, i8) {
        self.anchors.get(piece as usize).copied().unwrap_or((0, 8))
    }

    /// Rotation (0–3 clockwise quarter-turns) of `piece`.
    pub fn piece_rot(&self, piece: u8) -> u8 {
        self.rots.get(piece as usize).copied().unwrap_or(0)
    }

    /// Whether `piece` is mirrored.
    pub fn piece_flip(&self, piece: u8) -> bool {
        self.flips.get(piece as usize).copied().unwrap_or(false)
    }

    /// Absolute cells of `piece` (anchor plus transformed offsets). Cells
    /// may fall outside the play area — tray pieces report row-8 cells,
    /// parked pieces may be partially off-board. Empty for piece ≥ 7.
    pub fn piece_cells(&self, piece: u8) -> Vec<(i8, i8)> {
        if piece as usize >= PIECE_COUNT {
            return Vec::new();
        }
        let (ax, ay) = self.anchors[piece as usize];
        cells_for(piece, self.rots[piece as usize], self.flips[piece as usize])
            .into_iter()
            .map(|(x, y)| (x + ax, y + ay))
            .collect()
    }

    fn cell_pos(cell: u8) -> (i8, i8) {
        ((cell % (WIDTH as u8)) as i8, (cell / (WIDTH as u8)) as i8)
    }

    /// Lowest piece id covering play `cell` (0–79 row-major), or −1 when
    /// no piece covers it (including out-of-range cells).
    pub fn cell_owner(&self, cell: u8) -> i8 {
        if cell as usize >= CELL_COUNT {
            return -1;
        }
        let pos = Self::cell_pos(cell);
        for piece in 0..PIECE_COUNT as u8 {
            if self.piece_cells(piece).contains(&pos) {
                return i8::try_from(piece).unwrap_or(-1);
            }
        }
        -1
    }

    /// Whether two or more pieces cover play `cell`.
    pub fn cell_overlap(&self, cell: u8) -> bool {
        if cell as usize >= CELL_COUNT {
            return false;
        }
        let pos = Self::cell_pos(cell);
        (0..PIECE_COUNT as u8).filter(|&piece| self.piece_cells(piece).contains(&pos)).count() >= 2
    }

    /// `(owner, overlap)` grids over the whole play area in one pass:
    /// `owner[i]` is the lowest piece id covering cell `i` (−1 for none),
    /// `overlap[i]` is whether ≥2 pieces cover it. Identical results to
    /// calling [`Self::cell_owner`]/[`Self::cell_overlap`] per cell, but
    /// rasterises each piece once instead of once per cell (the board
    /// view's per-snapshot path).
    pub fn owner_overlap_grids(&self) -> ([i8; CELL_COUNT], [bool; CELL_COUNT]) {
        let mut owner = [-1i8; CELL_COUNT];
        let mut counts = [0u8; CELL_COUNT];
        for piece in 0..PIECE_COUNT as u8 {
            for (x, y) in self.piece_cells(piece) {
                if x < 0 || y < 0 || x >= WIDTH as i8 || y >= HEIGHT as i8 {
                    continue;
                }
                let idx = y as usize * WIDTH + x as usize;
                if owner[idx] < 0 {
                    owner[idx] = piece as i8;
                }
                counts[idx] += 1;
            }
        }
        let overlap: [bool; CELL_COUNT] = std::array::from_fn(|i| counts[i] >= 2);
        (owner, overlap)
    }

    /// The win condition: every piece's cells lie inside the play area,
    /// the pieces are pairwise disjoint, and their union is exactly the
    /// target set.
    pub fn is_exact_cover(&self) -> bool {
        let mut counts = [0u8; CELL_COUNT];
        for piece in 0..PIECE_COUNT as u8 {
            for (x, y) in self.piece_cells(piece) {
                if x < 0 || y < 0 || x >= WIDTH as i8 || y >= HEIGHT as i8 {
                    return false;
                }
                let idx = (y as usize) * WIDTH + x as usize;
                counts[idx] += 1;
                if counts[idx] > 1 {
                    return false;
                }
            }
        }
        (0..CELL_COUNT).all(|i| counts[i] == u8::from(self.target[i]))
    }

    /// Adjustments applied this game.
    pub fn moves(&self) -> u16 {
        self.moves
    }

    /// Current SplitMix64 state (advanced only at construction; play
    /// consumes no randomness).
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }

    fn anchor_in_bounds(x: i8, y: i8) -> bool {
        (MIN_ANCHOR..=MAX_ANCHOR).contains(&x) && (MIN_ANCHOR..=MAX_ANCHOR).contains(&y)
    }
}

impl Rules for Tangram {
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
        for piece in 0..PIECE_COUNT as u8 {
            out.push(TangramMove::Rotate(piece).code());
            out.push(TangramMove::Flip(piece).code());
            let (x, y) = self.anchors[piece as usize];
            for dir in 0..4u8 {
                let (dx, dy) = nudge_delta(dir);
                if Self::anchor_in_bounds(x + dx, y + dy) {
                    out.push(TangramMove::Nudge(piece, dir).code());
                }
            }
        }
        for piece in 0..PIECE_COUNT as u8 {
            for cell in 0..CELL_COUNT as u8 {
                out.push(TangramMove::PlaceAt(piece, cell).code());
            }
        }
    }

    fn apply(&mut self, mv: u16) {
        if self.outcome().is_over() || !self.is_legal(mv) {
            return;
        }
        debug_assert!(self.is_legal(mv), "illegal tangram move {mv} in {self:?}");
        let Some(decoded) = TangramMove::from_code(mv) else {
            return;
        };
        match decoded {
            TangramMove::Rotate(piece) => {
                let slot = &mut self.rots[piece as usize];
                *slot = (*slot + 1) % 4;
            }
            TangramMove::Flip(piece) => {
                self.flips[piece as usize] = !self.flips[piece as usize];
            }
            TangramMove::Nudge(piece, dir) => {
                let (dx, dy) = nudge_delta(dir);
                let anchor = &mut self.anchors[piece as usize];
                *anchor = (anchor.0 + dx, anchor.1 + dy);
            }
            TangramMove::PlaceAt(piece, cell) => {
                self.anchors[piece as usize] =
                    ((cell % (WIDTH as u8)) as i8, (cell / (WIDTH as u8)) as i8);
            }
        }
        self.moves = self.moves.saturating_add(1);
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        if games_started == 0 {
            return Self::new(seed);
        }
        // Each restart deals a new silhouette (never the current target),
        // deriving the generation stream from the restart count.
        for attempt in 0..1000u64 {
            let candidate = Self::new(derive_seed(
                seed,
                games_started.wrapping_mul(1000).wrapping_add(attempt),
            ));
            if candidate.target != self.target {
                return candidate;
            }
        }
        Self::new(derive_seed(seed, games_started))
    }

    fn outcome(&self) -> Outcome {
        if self.is_exact_cover() { Outcome::Won(0) } else { Outcome::Ongoing }
    }

    fn is_legal(&self, mv: u16) -> bool {
        if self.outcome().is_over() {
            return false;
        }
        match TangramMove::from_code(mv) {
            Some(TangramMove::Rotate(_) | TangramMove::Flip(_)) => true,
            Some(TangramMove::Nudge(piece, dir)) => {
                let (x, y) = self.anchors[piece as usize];
                let (dx, dy) = nudge_delta(dir);
                Self::anchor_in_bounds(x + dx, y + dy)
            }
            Some(TangramMove::PlaceAt(_, _)) => true,
            None => false,
        }
    }

    fn encode_move(&self, mv: u16) -> u32 {
        u32::from(mv)
    }

    fn decode_move(&self, code: u32) -> Option<u16> {
        // Structural bound (NumberGuess precedent): codes 54/55 decode but
        // are never legal in play; legality is checked separately.
        if code < 56 || (100..=659).contains(&code) { Some(code as u16) } else { None }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const EXPECTED_AREAS: [usize; PIECE_COUNT] = [10, 10, 6, 3, 3, 4, 4];

    /// One clockwise quarter-turn plus renormalisation, for the involution
    /// assertions (independent of `cells_for`'s own loop).
    fn turn_once(cells: &[(i8, i8)]) -> Vec<(i8, i8)> {
        let mut out: Vec<(i8, i8)> = cells.iter().map(|&(x, y)| (-y, x)).collect();
        let min_x = out.iter().map(|c| c.0).min().unwrap_or(0);
        let min_y = out.iter().map(|c| c.1).min().unwrap_or(0);
        for c in &mut out {
            c.0 -= min_x;
            c.1 -= min_y;
        }
        out.sort_unstable();
        out
    }

    /// Mirror plus renormalisation, likewise.
    fn mirror_once(cells: &[(i8, i8)]) -> Vec<(i8, i8)> {
        let mut out: Vec<(i8, i8)> = cells.iter().map(|&(x, y)| (-x, y)).collect();
        let min_x = out.iter().map(|c| c.0).min().unwrap_or(0);
        let min_y = out.iter().map(|c| c.1).min().unwrap_or(0);
        for c in &mut out {
            c.0 -= min_x;
            c.1 -= min_y;
        }
        out.sort_unstable();
        out
    }

    /// A game staged directly at the generated solution for `seed`.
    fn staged_solution_game(seed: u64) -> (Tangram, [Placement; PIECE_COUNT]) {
        let mut rng = seed;
        let (_target, solution) = generate(&mut rng);
        let mut g = Tangram::new(seed);
        for (i, p) in solution.iter().enumerate() {
            g.anchors[i] = (p.x, p.y);
            g.rots[i] = p.rot;
            g.flips[i] = p.flip;
        }
        (g, solution)
    }

    #[test]
    fn piece_transforms_preserve_cell_counts() {
        for piece in 0..PIECE_COUNT as u8 {
            for rot in 0..4u8 {
                for flip in [false, true] {
                    let cells = cells_for(piece, rot, flip);
                    assert_eq!(
                        cells.len(),
                        EXPECTED_AREAS[piece as usize],
                        "piece {piece} rot {rot} flip {flip}"
                    );
                    assert_eq!(
                        cells.iter().map(|c| c.0).min(),
                        Some(0),
                        "normalised min x, piece {piece} rot {rot} flip {flip}"
                    );
                    assert_eq!(
                        cells.iter().map(|c| c.1).min(),
                        Some(0),
                        "normalised min y, piece {piece} rot {rot} flip {flip}"
                    );
                    assert!(
                        cells.windows(2).all(|w| w[0] < w[1]),
                        "cells sorted, piece {piece} rot {rot} flip {flip}"
                    );
                }
            }
            // Rotate ×4 = identity (four independent turns).
            let base = cells_for(piece, 0, false);
            let turned = turn_once(&turn_once(&turn_once(&turn_once(&base))));
            assert_eq!(turned, base, "piece {piece}: rotate×4 is identity");
            // cells_for's rot matches the independent single turn.
            assert_eq!(cells_for(piece, 1, false), turn_once(&base));
            // Flip ×2 = identity, and flip matches the independent mirror.
            assert_eq!(cells_for(piece, 0, true), mirror_once(&base));
            assert_eq!(mirror_once(&mirror_once(&base)), base);
        }
        assert_eq!(cells_for(7, 0, false), Vec::<(i8, i8)>::new());
    }

    #[test]
    fn generation_is_exact_cover_and_deterministic() {
        for seed in 0..50u64 {
            let mut rng = seed;
            let (target, placements) = generate(&mut rng);
            assert_eq!(
                target.iter().filter(|&&c| c).count(),
                TARGET_CELL_COUNT,
                "seed {seed}: target has exactly 40 cells"
            );
            let mut union = [false; CELL_COUNT];
            for (piece, p) in placements.iter().enumerate() {
                let cells = cells_for(piece as u8, p.rot, p.flip);
                assert_eq!(cells.len(), EXPECTED_AREAS[piece]);
                for (x, y) in cells {
                    let (ax, ay) = (x + p.x, y + p.y);
                    assert!(
                        (0..WIDTH as i8).contains(&ax) && (0..HEIGHT as i8).contains(&ay),
                        "seed {seed} piece {piece}: cell in bounds"
                    );
                    let idx = (ay as usize) * WIDTH + ax as usize;
                    assert!(!union[idx], "seed {seed} piece {piece}: disjoint");
                    union[idx] = true;
                }
            }
            assert_eq!(union, target, "seed {seed}: union == target");
            // Same-seed equality, and the constructor deals the same target.
            let mut rng2 = seed;
            let (target2, placements2) = generate(&mut rng2);
            assert_eq!(target2, target, "seed {seed}: deterministic target");
            assert_eq!(placements2, placements, "seed {seed}: deterministic placements");
            let g = Tangram::new(seed);
            assert_eq!(g.target_cells(), target, "seed {seed}: constructor target");
            assert_eq!(g.rng_state(), rng, "seed {seed}: constructor rng state");
            assert_eq!(g.width(), 10);
            assert_eq!(g.height(), 8);
        }
    }

    #[test]
    fn solution_placements_win_when_played() {
        for seed in [1u64, 7, 42, 1234] {
            let mut rng = seed;
            let (_target, solution) = generate(&mut rng);
            let mut g = Tangram::new(seed);
            let mut applied = 0u16;
            for (piece, p) in solution.iter().enumerate() {
                for _ in 0..p.rot {
                    let mv = TangramMove::Rotate(piece as u8).code();
                    assert!(g.is_legal(mv), "seed {seed}: rotate legal");
                    g.apply(mv);
                    applied += 1;
                }
                if p.flip {
                    let mv = TangramMove::Flip(piece as u8).code();
                    assert!(g.is_legal(mv), "seed {seed}: flip legal");
                    g.apply(mv);
                    applied += 1;
                }
                let cell = (p.y as u16) * (WIDTH as u16) + p.x as u16;
                let mv = TangramMove::PlaceAt(piece as u8, cell as u8).code();
                assert!(g.is_legal(mv), "seed {seed}: place legal");
                g.apply(mv);
                applied += 1;
            }
            assert_eq!(g.moves(), applied);
            assert!(g.is_exact_cover(), "seed {seed}");
            assert_eq!(g.outcome(), Outcome::Won(0), "seed {seed}");
            // Over: no further moves are legal or applied.
            let settled = g;
            g.apply(TangramMove::Rotate(0).code());
            assert_eq!(g, settled);
        }
    }

    #[test]
    fn tray_start_is_not_won_and_pieces_report_tray_row() {
        let g = Tangram::new(99);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert!(!g.is_exact_cover());
        assert_eq!(g.moves(), 0);
        for piece in 0..PIECE_COUNT as u8 {
            assert_eq!(g.piece_anchor(piece), (i8::try_from(piece).unwrap(), 8));
            assert_eq!(g.piece_rot(piece), 0);
            assert!(!g.piece_flip(piece));
            let cells = g.piece_cells(piece);
            assert_eq!(cells.len(), EXPECTED_AREAS[piece as usize]);
            assert!(cells.iter().all(|&(_, y)| y >= 8), "piece {piece} reports tray-row cells");
        }
        assert!(
            (0..CELL_COUNT as u8).all(|cell| g.cell_owner(cell) == -1),
            "no tray piece covers a play cell"
        );
        assert_eq!(Tangram::default(), Tangram::new(DEFAULT_SEED));
    }

    #[test]
    fn owner_overlap_grids_match_per_cell_queries() {
        // Tray start (nothing placed), a solved staging, and an overlapped
        // staging: the one-pass grids must agree with the per-cell queries
        // the board view used before.
        let (solved, _solution) = staged_solution_game(5);
        let mut overlapped = solved.clone();
        overlapped.anchors[4] = overlapped.anchors[3];
        overlapped.rots[4] = overlapped.rots[3];
        overlapped.flips[4] = overlapped.flips[3];
        for g in [Tangram::new(99), solved.clone(), overlapped] {
            let (owner, overlap) = g.owner_overlap_grids();
            for cell in 0..CELL_COUNT as u8 {
                assert_eq!(owner[cell as usize], g.cell_owner(cell), "owner cell {cell}");
                assert_eq!(overlap[cell as usize], g.cell_overlap(cell), "overlap cell {cell}");
            }
        }
    }

    #[test]
    fn overlap_prevents_win_even_when_union_matches() {
        let (mut g, _solution) = staged_solution_game(5);
        assert_eq!(g.outcome(), Outcome::Won(0), "staged solution wins");
        // Restage piece 4 exactly on top of piece 3 (same shape): the
        // union of covered target cells is unchanged in kind — still
        // subset-shaped — but the overlap (and the holes piece 4 left)
        // must prevent the win.
        g.anchors[4] = g.anchors[3];
        g.rots[4] = g.rots[3];
        g.flips[4] = g.flips[3];
        let covered =
            g.target_cells().iter().enumerate().any(|(i, &t)| t && g.cell_overlap(i as u8));
        assert!(covered, "the doubled piece overlaps on target cells");
        assert!(g.cell_overlap((g.anchors[3].1 as u8) * 10 + g.anchors[3].0 as u8));
        assert!(!g.is_exact_cover());
        assert_eq!(g.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn one_cell_outside_target_prevents_win() {
        let (mut g, _solution) = staged_solution_game(11);
        assert!(g.is_exact_cover());
        // Shift the parallelogram one cell right: whichever cells it now
        // occupies, it no longer fits the silhouette exactly.
        g.anchors[6].0 += 1;
        assert!(!g.is_exact_cover());
        assert_eq!(g.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn rotate_flip_nudge_bounds() {
        let mut g = Tangram::new(3);
        // Rotate ×4 restores 0; flip ×2 restores false.
        for _ in 0..4 {
            let mv = TangramMove::Rotate(0).code();
            assert!(g.is_legal(mv));
            g.apply(mv);
        }
        assert_eq!(g.piece_rot(0), 0);
        for _ in 0..2 {
            g.apply(TangramMove::Flip(0).code());
        }
        assert!(!g.piece_flip(0));
        assert_eq!(g.moves(), 6);
        // Nudge left from tray x=0 down to the −4 bound, then no further.
        for expected_x in [-1i8, -2, -3, -4] {
            let mv = TangramMove::Nudge(0, DIR_LEFT).code();
            assert!(g.is_legal(mv), "nudge to x={expected_x} legal");
            g.apply(mv);
            assert_eq!(g.piece_anchor(0), (expected_x, 8));
        }
        let mv = TangramMove::Nudge(0, DIR_LEFT).code();
        assert!(!g.is_legal(mv), "nudge past the −4 bound is illegal");
        let before = g;
        g.apply(mv);
        assert_eq!(g, before, "illegal nudge is a no-op (moves unchanged)");
        // Nudge up off the tray row onto the play area's last row.
        let mv = TangramMove::Nudge(0, DIR_UP).code();
        assert!(g.is_legal(mv));
        g.apply(mv);
        assert_eq!(g.piece_anchor(0), (-4, 7));
    }

    #[test]
    fn place_at_sets_anchor_to_cell() {
        let mut g = Tangram::new(8);
        let mv = TangramMove::PlaceAt(2, 37).code();
        assert_eq!(mv, 100 + 2 * 80 + 37);
        assert!(g.is_legal(mv));
        g.apply(mv);
        assert_eq!(g.piece_anchor(2), (7, 3));
        assert_eq!(g.moves(), 1);
        let cells = g.piece_cells(2);
        assert!(cells.contains(&(7, 3)));
        assert_eq!(g.cell_owner(73), -1, "cell 73 = (3, 7) is untouched");
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = Tangram::new(1);
        let valid = [
            TangramMove::Rotate(0),
            TangramMove::Rotate(6),
            TangramMove::Flip(3),
            TangramMove::Nudge(0, DIR_UP),
            TangramMove::Nudge(6, DIR_LEFT),
            TangramMove::PlaceAt(0, 0),
            TangramMove::PlaceAt(6, 79),
        ];
        for mv in valid {
            let code = mv.code();
            assert_eq!(g.encode_move(code), u32::from(code));
            assert_eq!(g.decode_move(u32::from(code)), Some(code));
            assert_eq!(TangramMove::from_code(code), Some(mv));
        }
        // Generic boundary: 53 is the last *legal* generic code (piece 6,
        // nudge Left); 54/55 decode structurally but are never legal.
        assert_eq!(g.decode_move(53), Some(53));
        assert!(g.is_legal(53));
        assert_eq!(g.decode_move(54), Some(54));
        assert_eq!(g.decode_move(55), Some(55));
        assert!(!g.is_legal(54));
        assert!(!g.is_legal(55));
        assert_eq!(TangramMove::from_code(55), None);
        // PlaceAt boundary and gaps.
        assert_eq!(g.decode_move(56), None);
        assert_eq!(g.decode_move(99), None);
        assert_eq!(g.decode_move(100), Some(100));
        assert_eq!(g.decode_move(659), Some(659));
        assert_eq!(g.decode_move(660), None);
        assert_eq!(g.decode_move(u32::MAX), None);
        assert_eq!(TangramMove::from_code(56), None);
        assert_eq!(TangramMove::from_code(660), None);
    }

    #[test]
    fn fresh_state_new_target() {
        let g = Tangram::new(21);
        assert_eq!(g.fresh_state(21, 0), Tangram::new(21));
        for games_started in 1..6u64 {
            let fresh = g.fresh_state(21, games_started);
            assert_ne!(
                fresh.target_cells(),
                g.target_cells(),
                "restart {games_started} deals a new target"
            );
            assert_eq!(fresh.moves(), 0);
            assert_eq!(fresh.outcome(), Outcome::Ongoing);
            assert_eq!(fresh.target_cells().iter().filter(|&&c| c).count(), TARGET_CELL_COUNT);
        }
    }

    #[test]
    fn replay_determinism() {
        let script = [
            TangramMove::Rotate(0).code(),
            TangramMove::PlaceAt(0, 0).code(),
            TangramMove::Flip(6).code(),
            TangramMove::Nudge(6, DIR_DOWN).code(),
            TangramMove::PlaceAt(3, 55).code(),
            TangramMove::Nudge(3, DIR_RIGHT).code(),
            TangramMove::Rotate(3).code(),
        ];
        let mut a = Tangram::new(77);
        let mut b = Tangram::new(77);
        assert_eq!(a, b);
        for &mv in &script {
            assert!(a.is_legal(mv));
            a.apply(mv);
            b.apply(mv);
            assert_eq!(a, b, "identical seed + moves, identical state");
        }
        assert_eq!(a.moves(), script.len() as u16);
        assert_eq!(a.rng_state(), Tangram::new(77).rng_state());
    }
}
