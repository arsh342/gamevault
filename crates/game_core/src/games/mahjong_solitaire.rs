//! Mahjong Solitaire: remove pairs of identical *free* tiles from a
//! stacked layout until the board clears.
//!
//! # Rules
//! - One seat (solo, seat 0). A tile is **free** when nothing covers it
//!   and at least one of its left/right sides is open (see
//!   "Free-tile geometry" below).
//! - Move = tap a tile id (`0..144`). Tapping a free tile with nothing
//!   selected selects it; with a selection, the legal taps are its
//!   matching free mates (which complete the pair and remove both
//!   tiles) plus the selected tile itself (tapping it again deselects).
//!   Tapping anything else is illegal and a no-op.
//! - Clearing every tile wins ([`Outcome::Won(0)`]). If tiles remain
//!   but no two free tiles share a face, the game is lost
//!   ([`Outcome::Lost(0)`]) — the classic dead-board ending. There is
//!   no draw.
//!
//! # Tiles and faces
//! 144 tiles: 36 faces × 4 copies. A face byte packs suit and rank:
//!
//! | Faces | Suit | Rank |
//! |-------|------|------|
//! | 0–8   | dots (circles) | 1–9 (`face + 1`) |
//! | 9–17  | bamboo | 1–9 |
//! | 18–26 | characters | 1–9 |
//! | 27–30 | winds (East, South, West, North) | 1–4 |
//! | 31–33 | dragons (red, green, white) | 1–3 |
//! | 34    | flowers (all four interchangeable) | — |
//! | 35    | seasons (all four interchangeable) | — |
//!
//! Flowers/seasons collapse the classic "any flower matches any
//! flower" rule into single faces, which keeps pair matching a plain
//! face equality. See [`suit_of`], [`rank_of`], [`face_name`].
//!
//! # Layouts and free-tile geometry
//! Positions are `(x, y, z)` triples in **half-tile units**: a tile
//! occupies the 2×2 block `[x, x+2) × [y, y+2)`, so same-layer
//! neighbours step by 2 and an upper layer offset by 1 sits half a
//! tile over the tiles below. Three hand-shaped layouts are defined
//! by per-layer row-width tables ([`LAYOUT_COUNT`]): Turtle (the
//! default), Fortress, and Temple — each exactly 144 tiles over four
//! layers. A tile is free when it is not removed and:
//!
//! - **uncovered** — no remaining tile on a higher layer overlaps it
//!   in both axes (`|dx| < 2` and `|dy| < 2`), and
//! - **side-open** — no remaining tile on the same or a higher layer
//!   blocks its left edge (columns `x−2`/`x−1` with `|dy| < 2`), or
//!   none blocks its right edge (columns `x+1`/`x+2` with `|dy| < 2`).
//!   Tiles on lower layers are the platform beneath it and never
//!   block a side: counting the half-overlapping supports under a
//!   straddling tile would block it on both sides by the very tiles
//!   it covers, deadlocking every upper layer.
//!
//! Removed tiles neither cover nor block.
//!
//! # Generation (solvable by construction)
//! Faces are dealt by **reverse removal**: simulate solving the bare
//! layout — repeatedly pick two distinct currently-free tiles at
//! random and remove them — and only then assign faces, giving each
//! recorded removal pair one face from a shuffled deck of the 36
//! faces × 2 pairs each. Replaying the recorded pairs is legal at
//! every step (both tiles are free with exactly the earlier pairs
//! gone), so a solution exists by construction. A simulation that
//! dead-ends (fewer than two free tiles with tiles remaining) is
//! retried with the continuing RNG stream until one completes, so a
//! deal is never unsolvable (the Tangram precedent).
//!
//! Generation uses a SplitMix64 generator whose advanced state is
//! carried in the game state (§C4.2 pattern, like Flow/Hangman), so a
//! position plus its move log rebuilds byte-for-byte and undo is
//! free via session history replay. Play itself consumes no RNG.
//!
//! # FFI board shape
//! The board view flattens this state as: `xs`/`ys`/`zs` (144 bytes
//! each, positions in half-tile units), `faces` (144 face bytes),
//! `removed` (144 bools), `free` (144 core-computed bools so the UI
//! stays dumb), `selected` (`-1` for none, else the tile id) and
//! `layout` (0–2). The pairing solution is never in the view; hints
//! derive from `free` + `faces` UI-side. Move codes are tile ids.
//!
//! The UI renders faces from the byte alone with shape glyphs (no
//! Unicode mahjong tiles): dots ●, bamboo ▮, characters 萬, winds
//! as E/S/W/N letters, dragons ◆/▲/□, flowers ✿, seasons ❅.

use crate::rng::{GameRng, derive_seed};
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};

/// Tiles in a full game: 36 faces drawn four times each.
pub const TILE_COUNT: usize = 144;
/// Distinct tile faces (see the module table).
pub const FACE_COUNT: u8 = 36;
/// Removal pairs in a full game (144 tiles / 2).
pub const PAIR_COUNT: usize = TILE_COUNT / 2;
/// Hand-shaped layouts shipped (0 = Turtle, 1 = Fortress, 2 = Temple).
pub const LAYOUT_COUNT: u8 = 3;
/// Face byte of the (interchangeable) flowers.
pub const FACE_FLOWERS: u8 = 34;
/// Face byte of the (interchangeable) seasons.
pub const FACE_SEASONS: u8 = 35;

/// Fixed seed [`MahjongSolitaire::default`] deals from (Turtle), so a
/// default-constructed game is still playable and deterministic.
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

/// Layout grid footprint in tiles: 12 columns × 8 rows at layer 0.
const GRID_COLS: i16 = 12;
/// Rows per layer are listed in the layout tables below.
const GRID_ROWS: usize = 8;

/// Next SplitMix64 output, advancing `rng_state` (the same step and
/// finaliser as Pig's dice and `crate::rng::derive_seed`).
fn next_u64(rng_state: &mut u64) -> u64 {
    *rng_state = rng_state.wrapping_add(0x9E37_79B9_7F4A_7C15);
    let mut z = *rng_state;
    z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    z ^ (z >> 31)
}

// ---------------------------------------------------------------------
// Layout tables
//
// Each layout is four layers; a layer lists its row widths (in tiles,
// top row first) and the row it starts on. Rows are centred in the
// 12-wide grid in half-tile units and each higher layer is shifted
// right by one extra half-tile, so upper tiles straddle the tiles
// below (the classic stacked look). Row counts × widths sum to 144
// per layout — asserted in tests.
// ---------------------------------------------------------------------

struct LayerSpec {
    /// First row of this layer (layer-0 rows are 0–7).
    y_start: u8,
    /// Tiles per row, top to bottom.
    widths: &'static [u8],
}

/// Turtle (layout 0): a stepped oval pyramid — 88 + 44 + 8 + 4 tiles.
const TURTLE_LAYERS: &[LayerSpec] = &[
    LayerSpec { y_start: 0, widths: &[9, 11, 12, 12, 12, 12, 11, 9] },
    LayerSpec { y_start: 1, widths: &[6, 8, 8, 8, 8, 6] },
    LayerSpec { y_start: 3, widths: &[4, 4] },
    LayerSpec { y_start: 3, widths: &[2, 2] },
];

/// Fortress (layout 1): rectangular steps — 80 + 48 + 12 + 4 tiles.
const FORTRESS_LAYERS: &[LayerSpec] = &[
    LayerSpec { y_start: 0, widths: &[10, 10, 10, 10, 10, 10, 10, 10] },
    LayerSpec { y_start: 1, widths: &[8, 8, 8, 8, 8, 8] },
    LayerSpec { y_start: 3, widths: &[6, 6] },
    LayerSpec { y_start: 3, widths: &[2, 2] },
];

/// Temple (layout 2): a wider diamond — 84 + 48 + 8 + 4 tiles.
const TEMPLE_LAYERS: &[LayerSpec] = &[
    LayerSpec { y_start: 0, widths: &[8, 10, 12, 12, 12, 12, 10, 8] },
    LayerSpec { y_start: 1, widths: &[6, 8, 10, 10, 8, 6] },
    LayerSpec { y_start: 3, widths: &[4, 4] },
    LayerSpec { y_start: 3, widths: &[2, 2] },
];

const LAYOUTS: &[&[LayerSpec]] = &[TURTLE_LAYERS, FORTRESS_LAYERS, TEMPLE_LAYERS];

/// Half-tile right shift per layer (layer `z` shifts by `z`).
const LAYER_SHIFT: [i16; 4] = [0, 1, 2, 3];

/// All 144 positions of `layout` (clamped to [`LAYOUT_COUNT`]-1), as
/// `(x, y, z)` triples in half-tile units. Pure layout data — faces
/// are dealt separately by [`MahjongSolitaire::generate`].
pub fn turtle_positions(layout: u8) -> [(u8, u8, u8); TILE_COUNT] {
    let layers = LAYOUTS[layout.min(LAYOUT_COUNT - 1) as usize];
    let mut positions = [(0u8, 0u8, 0u8); TILE_COUNT];
    let mut idx = 0usize;
    for (z, layer) in layers.iter().enumerate() {
        let shift = LAYER_SHIFT[z];
        for (row, &width) in layer.widths.iter().enumerate() {
            // Centre the row: start at half of the slack, in half-units.
            let x0 = (GRID_COLS - i16::from(width)) + shift;
            let y = (layer.y_start as usize + row) * 2;
            assert!(layer.y_start as usize + row < GRID_ROWS, "layout row off the grid");
            for col in 0..width {
                if idx < TILE_COUNT {
                    positions[idx] = (((x0 + 2 * i16::from(col)) as u8), y as u8, z as u8);
                    idx += 1;
                }
            }
        }
    }
    debug_assert_eq!(idx, TILE_COUNT, "layout tables must total 144 tiles");
    positions
}

/// Suit of a face byte: 0 = dots, 1 = bamboo, 2 = characters,
/// 3 = winds, 4 = dragons, 5 = flowers, 6 = seasons. Out-of-range
/// faces return `u8::MAX`.
pub fn suit_of(face: u8) -> u8 {
    match face {
        0..=8 => 0,
        9..=17 => 1,
        18..=26 => 2,
        27..=30 => 3,
        31..=33 => 4,
        FACE_FLOWERS => 5,
        FACE_SEASONS => 6,
        _ => u8::MAX,
    }
}

/// Rank within the suit: 1–9 for suited faces, 1–4 for winds
/// (East…North), 1–3 for dragons (red, green, white), 0 for
/// flowers/seasons and out-of-range faces.
pub fn rank_of(face: u8) -> u8 {
    match face {
        0..=26 => face % 9 + 1,
        27..=30 => face - 26,
        31..=33 => face - 30,
        _ => 0,
    }
}

/// Human-readable face name ("Dot 3", "East wind", "Red dragon", …),
/// for UI content descriptions and tests. Out-of-range faces return
/// "Unknown tile".
pub fn face_name(face: u8) -> &'static str {
    const NAMES: [&str; FACE_COUNT as usize] = [
        "Dot 1",
        "Dot 2",
        "Dot 3",
        "Dot 4",
        "Dot 5",
        "Dot 6",
        "Dot 7",
        "Dot 8",
        "Dot 9",
        "Bamboo 1",
        "Bamboo 2",
        "Bamboo 3",
        "Bamboo 4",
        "Bamboo 5",
        "Bamboo 6",
        "Bamboo 7",
        "Bamboo 8",
        "Bamboo 9",
        "Character 1",
        "Character 2",
        "Character 3",
        "Character 4",
        "Character 5",
        "Character 6",
        "Character 7",
        "Character 8",
        "Character 9",
        "East wind",
        "South wind",
        "West wind",
        "North wind",
        "Red dragon",
        "Green dragon",
        "White dragon",
        "Flower",
        "Season",
    ];
    NAMES.get(face as usize).copied().unwrap_or("Unknown tile")
}

/// Whether tile `id` (at `(x, y, z)`) is free against `removed`:
/// uncovered by any remaining higher tile and open on at least one
/// side. `id` itself must not be removed; callers check that.
fn is_free_at(
    positions: &[(u8, u8, u8); TILE_COUNT],
    removed: &[bool; TILE_COUNT],
    id: u8,
) -> bool {
    let (x, y, z) = positions[id as usize];
    let mut left_blocked = false;
    let mut right_blocked = false;
    for (j, &(ox, oy, oz)) in positions.iter().enumerate() {
        if j == id as usize || removed[j] {
            continue;
        }
        let dx = i16::from(ox) - i16::from(x);
        let dy = i16::from(oy) - i16::from(y);
        if oz > z && dx.abs() < 2 && dy.abs() < 2 {
            // Covered: a higher tile overlapping in both axes.
            return false;
        }
        if oz >= z && dy.abs() < 2 {
            // Side neighbours live on the same or a higher layer, in
            // the flush or half-overlapping column beside this tile.
            // Lower tiles are the platform beneath this tile (the
            // half-overlapping supports a straddling tile rests on)
            // and never block a side.
            if dx == -2 || dx == -1 {
                left_blocked = true;
            } else if dx == 1 || dx == 2 {
                right_blocked = true;
            }
            if left_blocked && right_blocked {
                return false;
            }
        }
    }
    !left_blocked || !right_blocked
}

/// Mahjong Solitaire position: layout, faces and removal state.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct MahjongSolitaire {
    /// `(x, y, z)` per tile id, half-tile units (see module docs).
    positions: [(u8, u8, u8); TILE_COUNT],
    /// Face byte per tile id (0–35).
    faces: [u8; TILE_COUNT],
    /// Tiles already removed as part of a pair.
    removed: [bool; TILE_COUNT],
    /// Currently selected free tile awaiting its mate, if any.
    selected: Option<u8>,
    /// Layout index (0 = Turtle, 1 = Fortress, 2 = Temple).
    layout: u8,
    /// SplitMix64 state after generation at construction.
    rng_state: u64,
}

impl Default for MahjongSolitaire {
    fn default() -> Self {
        Self::new(DEFAULT_SEED, 0)
    }
}

impl MahjongSolitaire {
    /// New game on the `layout` board (0 = Turtle, 1 = Fortress,
    /// 2 = Temple; clamped) with faces dealt by reverse removal from
    /// `seed`.
    pub fn new(seed: u64, layout: u8) -> Self {
        let layout = layout.min(LAYOUT_COUNT - 1);
        let positions = turtle_positions(layout);
        let mut rng_state = seed;
        let faces = deal_faces(&positions, &mut rng_state);
        Self { positions, faces, removed: [false; TILE_COUNT], selected: None, layout, rng_state }
    }

    /// Builds a position from explicit parts (saved games, tests,
    /// imported boards). `rng_state` is taken as-is, so restarts via
    /// [`Rules::fresh_state`] stay deterministic.
    pub fn from_parts(
        positions: [(u8, u8, u8); TILE_COUNT],
        faces: [u8; TILE_COUNT],
        removed: [bool; TILE_COUNT],
        selected: Option<u8>,
        layout: u8,
        rng_state: u64,
    ) -> Self {
        Self {
            positions,
            faces,
            removed,
            selected,
            layout: layout.min(LAYOUT_COUNT - 1),
            rng_state,
        }
    }

    /// Pure generation: the positions, dealt faces and one known
    /// solution (removal pairs in solve order) for (`seed`, `layout`).
    /// [`Self::new`] deals the same faces; tests replay the pairs.
    pub fn generate(
        seed: u64,
        layout: u8,
    ) -> ([(u8, u8, u8); TILE_COUNT], [u8; TILE_COUNT], Vec<(u8, u8)>) {
        let layout = layout.min(LAYOUT_COUNT - 1);
        let positions = turtle_positions(layout);
        let mut rng_state = seed;
        let (faces, pairs) = deal_faces_with_solution(&positions, &mut rng_state);
        (positions, faces, pairs)
    }

    /// Tile positions `(x, y, z)` by tile id, in half-tile units.
    pub fn positions(&self) -> &[(u8, u8, u8); TILE_COUNT] {
        &self.positions
    }

    /// Face byte per tile id (0–35), by tile id.
    pub fn faces(&self) -> &[u8; TILE_COUNT] {
        &self.faces
    }

    /// Face byte of tile `id`; out-of-range ids return 0.
    pub fn face(&self, id: u8) -> u8 {
        self.faces.get(id as usize).copied().unwrap_or(0)
    }

    /// Whether tile `id` has been removed. Out-of-range ids count as
    /// removed (they are not on the board).
    pub fn is_removed(&self, id: u8) -> bool {
        self.removed.get(id as usize).copied().unwrap_or(true)
    }

    /// Removal flags by tile id.
    pub fn removed(&self) -> &[bool; TILE_COUNT] {
        &self.removed
    }

    /// Selected tile awaiting its mate, if any.
    pub fn selected(&self) -> Option<u8> {
        self.selected
    }

    /// Selected tile id for the board view: −1 for none, else the id.
    pub fn selected_id(&self) -> i16 {
        self.selected.map_or(-1, i16::from)
    }

    /// Layout index of this game (0 = Turtle, 1 = Fortress, 2 = Temple).
    pub fn layout(&self) -> u8 {
        self.layout
    }

    /// SplitMix64 state after generation (kept for deterministic replay).
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }

    /// Tiles still on the board.
    pub fn remaining_count(&self) -> u16 {
        self.removed.iter().filter(|&&r| !r).count() as u16
    }

    /// Pairs removed so far (`removed / 2`, 0–72).
    pub fn pairs_cleared(&self) -> u16 {
        self.removed.iter().filter(|&&r| r).count() as u16 / 2
    }

    /// Whether tile `id` is currently free (not removed, uncovered,
    /// and open on at least one side). Out-of-range ids are not free.
    pub fn is_free(&self, id: u8) -> bool {
        if id as usize >= TILE_COUNT || self.removed[id as usize] {
            return false;
        }
        is_free_at(&self.positions, &self.removed, id)
    }

    /// Every currently-free tile id, ascending.
    pub fn free_tiles(&self) -> Vec<u8> {
        (0..TILE_COUNT as u8).filter(|&id| self.is_free(id)).collect()
    }

    /// Core-computed free flags by tile id, for the board view (so
    /// the UI never reimplements the geometry).
    pub fn free_mask(&self) -> Vec<bool> {
        (0..TILE_COUNT)
            .map(|i| !self.removed[i] && is_free_at(&self.positions, &self.removed, i as u8))
            .collect()
    }

    /// Whether any two distinct free tiles share a face — i.e. the
    /// board still offers a move.
    pub fn has_free_pair(&self) -> bool {
        // Streaming form of the free-tile scan: same ascending order and
        // duplicate-face result as checking `free_tiles()`, but stops at
        // the first pair instead of materialising the whole free list.
        let mut seen = [false; FACE_COUNT as usize];
        for id in 0..TILE_COUNT as u8 {
            if !self.is_free(id) {
                continue;
            }
            let face = self.faces[id as usize] as usize;
            if face < seen.len() {
                if seen[face] {
                    return true;
                }
                seen[face] = true;
            }
        }
        false
    }

    /// Whether every tile has been removed.
    pub fn all_cleared(&self) -> bool {
        self.remaining_count() == 0
    }

    /// True once the game is won or lost.
    pub fn is_over(&self) -> bool {
        self.outcome().is_over()
    }
}

/// Reverse-removal face deal: simulate solving the bare layout by
/// repeatedly removing two random free tiles, then give each recorded
/// pair a face from a shuffled 36-faces × 2-pairs deck. Retries the
/// simulation when it dead-ends before clearing the board, keeping the
/// RNG stream advancing (the Tangram precedent) instead of ever
/// dealing an unsolvable board.
fn deal_faces_with_solution(
    positions: &[(u8, u8, u8); TILE_COUNT],
    rng_state: &mut u64,
) -> ([u8; TILE_COUNT], Vec<(u8, u8)>) {
    loop {
        let mut sim_removed = [false; TILE_COUNT];
        let mut pairs: Vec<(u8, u8)> = Vec::with_capacity(PAIR_COUNT);
        let mut complete = true;
        while pairs.len() < PAIR_COUNT {
            let free: Vec<u8> = (0..TILE_COUNT as u8)
                .filter(|&id| !sim_removed[id as usize] && is_free_at(positions, &sim_removed, id))
                .collect();
            if free.len() < 2 {
                complete = false;
                break;
            }
            let ia = (next_u64(rng_state) % free.len() as u64) as usize;
            let mut ib = (next_u64(rng_state) % free.len() as u64) as usize;
            if ib == ia {
                ib = (ib + 1) % free.len();
            }
            let (a, b) = (free[ia], free[ib]);
            pairs.push((a, b));
            sim_removed[a as usize] = true;
            sim_removed[b as usize] = true;
        }
        if complete {
            return (assign_faces(&pairs, rng_state), pairs);
        }
    }
}

/// Faces from the pair list, dealing each face to exactly two pairs
/// (four tiles) from a seeded shuffle.
fn assign_faces(pairs: &[(u8, u8)], rng_state: &mut u64) -> [u8; TILE_COUNT] {
    let mut deck: Vec<u8> = (0..FACE_COUNT).flat_map(|f| [f, f]).collect();
    for i in (1..deck.len()).rev() {
        let j = (next_u64(rng_state) % (i as u64 + 1)) as usize;
        deck.swap(i, j);
    }
    let mut faces = [0u8; TILE_COUNT];
    for (k, &(a, b)) in pairs.iter().enumerate() {
        let face = deck[k % deck.len()];
        faces[a as usize] = face;
        faces[b as usize] = face;
    }
    faces
}

/// [`deal_faces_with_solution`] without the solution (the deal).
fn deal_faces(positions: &[(u8, u8, u8); TILE_COUNT], rng_state: &mut u64) -> [u8; TILE_COUNT] {
    deal_faces_with_solution(positions, rng_state).0
}

impl Rules for MahjongSolitaire {
    type Move = u8;

    fn seats(&self) -> u8 {
        1
    }

    fn to_move(&self) -> Seat {
        0
    }

    fn legal_moves(&self, out: &mut Vec<u8>) {
        // One free-tile scan serves both the over-gate and the move list.
        // The gate is exactly `outcome()`'s: the game is over when every
        // tile is cleared (free list empty) or no two free tiles share a
        // face — both leave `has_pair` false below.
        let free = self.free_tiles();
        let mut seen = [false; FACE_COUNT as usize];
        let mut has_pair = false;
        for &id in &free {
            let face = self.faces[id as usize] as usize;
            if face < seen.len() {
                if seen[face] {
                    has_pair = true;
                    break;
                }
                seen[face] = true;
            }
        }
        if !has_pair {
            return;
        }
        match self.selected {
            // Nothing selected: any free tile may be tapped to select it.
            None => out.extend(free),
            // Selected: its free mates complete the pair; tapping the
            // selected tile itself again deselects.
            Some(sel) => {
                let face = self.faces[sel as usize];
                for id in free {
                    if id == sel || self.faces[id as usize] == face {
                        out.push(id);
                    }
                }
            }
        }
    }

    fn apply(&mut self, mv: u8) {
        if self.outcome().is_over() || !self.is_legal(mv) {
            return;
        }
        debug_assert!(self.is_legal(mv), "illegal mahjong tap {mv} in {self:?}");
        match self.selected {
            None => self.selected = Some(mv),
            Some(sel) if mv == sel => self.selected = None,
            Some(sel) => {
                // A legal tap with a selection is a matching free mate.
                self.removed[sel as usize] = true;
                self.removed[mv as usize] = true;
                self.selected = None;
            }
        }
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // Same layout, new deal (Flow/Hangman attempt-loop): never
        // replay the current faces.
        for attempt in 0..1000u64 {
            let candidate = MahjongSolitaire::new(
                derive_seed(seed, games_started.wrapping_mul(1000).wrapping_add(attempt)),
                self.layout,
            );
            if &candidate.faces != &self.faces {
                return candidate;
            }
        }
        MahjongSolitaire::new(derive_seed(seed, games_started), self.layout)
    }

    fn outcome(&self) -> Outcome {
        if self.all_cleared() {
            Outcome::Won(0)
        } else if self.has_free_pair() {
            Outcome::Ongoing
        } else {
            Outcome::Lost(0)
        }
    }

    fn is_legal(&self, mv: u8) -> bool {
        if self.outcome().is_over() || mv as usize >= TILE_COUNT || self.removed[mv as usize] {
            return false;
        }
        match self.selected {
            None => self.is_free(mv),
            Some(sel) => {
                mv == sel
                    || (self.faces[mv as usize] == self.faces[sel as usize] && self.is_free(mv))
            }
        }
    }

    fn encode_move(&self, mv: u8) -> u32 {
        u32::from(mv)
    }

    fn decode_move(&self, code: u32) -> Option<u8> {
        (code < TILE_COUNT as u32).then_some(code as u8)
    }
}

impl AiPlayer for MahjongSolitaire {
    // Solo game; there's no AI. Return a legal tap instead of a dummy
    // illegal move so an AI seat can never panic Session::play_ai
    // (the FFI layer rejects AI seats for this game regardless).
    fn choose_move(&self, _difficulty: Difficulty, _rng: &mut GameRng) -> u8 {
        let mut legal = Vec::new();
        self.legal_moves(&mut legal);
        legal.first().copied().unwrap_or(0)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn legal(g: &MahjongSolitaire) -> Vec<u8> {
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        moves
    }

    fn tap(g: &mut MahjongSolitaire, mv: u8) {
        assert!(g.is_legal(mv), "tap {mv} should be legal in {g:?}");
        g.apply(mv);
    }

    /// Crafted board: the listed tiles on-board, every other slot
    /// parked far away and pre-removed so it cannot cover or block.
    fn crafted(tiles: &[(u8, u8, u8)], faces: &[u8]) -> MahjongSolitaire {
        assert_eq!(tiles.len(), faces.len());
        let mut positions = [(200u8, 200u8, 0u8); TILE_COUNT];
        let mut face_arr = [0u8; TILE_COUNT];
        let mut removed = [true; TILE_COUNT];
        for (i, (&pos, &face)) in tiles.iter().zip(faces).enumerate() {
            positions[i] = pos;
            face_arr[i] = face;
            removed[i] = false;
        }
        MahjongSolitaire::from_parts(positions, face_arr, removed, None, 0, 0)
    }

    #[test]
    fn layouts_total_144_without_same_layer_overlap() {
        for layout in 0..LAYOUT_COUNT {
            let positions = turtle_positions(layout);
            let mut seen = std::collections::HashSet::new();
            for &(x, y, z) in &positions {
                assert!(seen.insert((x, y, z)), "layout {layout}: duplicate position");
                assert!(x < 28 && y < 20 && z < 4, "layout {layout}: ({x},{y},{z}) off-grid");
            }
            for a in 0..TILE_COUNT {
                for b in a + 1..TILE_COUNT {
                    let (ax, ay, az) = positions[a];
                    let (bx, by, bz) = positions[b];
                    if az == bz
                        && (i16::from(ax) - i16::from(bx)).abs() < 2
                        && (i16::from(ay) - i16::from(by)).abs() < 2
                    {
                        panic!("layout {layout}: same-layer overlap {a:?} {b:?}");
                    }
                }
            }
            // A fresh deal still offers moves (the recorded first pair).
            let g = MahjongSolitaire::new(7, layout);
            assert_eq!(g.remaining_count(), TILE_COUNT as u16);
            assert!(g.has_free_pair(), "layout {layout}: opening board must offer a pair");
        }
    }

    #[test]
    fn generation_deals_each_face_four_times() {
        for layout in 0..LAYOUT_COUNT {
            for seed in [0u64, 1, 42, 999, 12345] {
                let g = MahjongSolitaire::new(seed, layout);
                let mut counts = [0u8; FACE_COUNT as usize];
                for &face in g.faces() {
                    counts[face as usize] += 1;
                }
                assert!(
                    counts.iter().all(|&c| c == 4),
                    "layout {layout} seed {seed}: counts {counts:?}"
                );
            }
        }
    }

    #[test]
    fn generation_is_solvable_by_construction() {
        for layout in 0..LAYOUT_COUNT {
            for seed in [0u64, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 42, 999] {
                let (positions, faces, pairs) = MahjongSolitaire::generate(seed, layout);
                assert_eq!(pairs.len(), PAIR_COUNT);
                let mut g = MahjongSolitaire::new(seed, layout);
                assert_eq!(*g.positions(), positions, "generate/new positions agree");
                assert_eq!(*g.faces(), faces, "generate/new faces agree");
                for &(a, b) in &pairs {
                    assert_eq!(g.face(a), g.face(b), "pair ({a},{b}) shares a face");
                    tap(&mut g, a);
                    assert_eq!(g.selected(), Some(a));
                    tap(&mut g, b);
                    assert_eq!(g.selected(), None);
                    assert!(g.is_removed(a) && g.is_removed(b));
                }
                assert!(g.all_cleared());
                assert_eq!(g.outcome(), Outcome::Won(0));
                assert!(legal(&g).is_empty(), "no moves after clearing");
            }
        }
    }

    #[test]
    fn generation_is_deterministic_per_seed() {
        for layout in 0..LAYOUT_COUNT {
            assert_eq!(
                MahjongSolitaire::generate(42, layout),
                MahjongSolitaire::generate(42, layout)
            );
            let a = MahjongSolitaire::new(42, layout);
            let b = MahjongSolitaire::new(42, layout);
            assert_eq!(a, b);
            assert_eq!(a.rng_state(), b.rng_state());
        }
        // The seed is actually consumed (faces differ across seeds).
        let deals: Vec<[u8; TILE_COUNT]> =
            (0..4u64).map(|s| *MahjongSolitaire::new(s, 0).faces()).collect();
        assert!(deals.windows(2).any(|w| w[0] != w[1]));
    }

    #[test]
    fn free_rule_side_blocking() {
        // Three in a row on the base layer: ends are side-open, the
        // middle is blocked on both sides.
        let g = crafted(&[(0, 0, 0), (2, 0, 0), (4, 0, 0)], &[0, 1, 2]);
        assert!(g.is_free(0) && g.is_free(2), "end tiles have an open side");
        assert!(!g.is_free(1), "middle tile is boxed in");
        assert_eq!(g.free_tiles(), vec![0, 2]);
    }

    #[test]
    fn free_rule_covering_and_half_offsets() {
        // A tile half a step over covers both tiles beneath it.
        let g = crafted(&[(0, 0, 0), (2, 0, 0), (1, 0, 1)], &[0, 1, 2]);
        assert!(!g.is_free(0) && !g.is_free(1), "covered by the straddling tile");
        assert!(g.is_free(2), "the top tile itself is free");
        // Removing the cover frees the tiles below; the flanking
        // same-layer neighbours then leave the ends side-open.
        let mut removed = g.removed().clone();
        removed[2] = true;
        let mut g2 = g.clone();
        g2.removed = removed;
        assert!(g2.is_free(0) && g2.is_free(1), "uncovered ends are free");
    }

    #[test]
    fn removed_tiles_neither_cover_nor_block() {
        // Middle tile removed: the two ends face each other across a
        // gap, freeing the ends' inner sides.
        let mut g = crafted(&[(0, 0, 0), (2, 0, 0), (4, 0, 0)], &[0, 1, 0]);
        assert!(!g.is_free(1), "middle tile starts boxed in");
        let mut removed = g.removed().clone();
        removed[1] = true;
        g.removed = removed;
        assert!(g.is_free(0) && g.is_free(2), "ends are free across the gap");
        assert!(g.has_free_pair(), "the two face-0 ends pair up");
        assert_eq!(g.outcome(), Outcome::Ongoing);
        // A removed upper tile stops covering the tile beneath it.
        let mut g = crafted(&[(0, 0, 0), (0, 0, 1)], &[3, 4]);
        assert!(!g.is_free(0), "covered while the upper tile stands");
        let mut removed = g.removed().clone();
        removed[1] = true;
        g.removed = removed;
        assert!(g.is_free(0), "free once the cover is gone");
    }

    #[test]
    fn selection_completes_pair_and_deselects() {
        // Two matching pairs, all side-open on a base row of two pairs
        // separated by a gap: ids 0,1 share face 0; ids 2,3 share face 1.
        let mut g = crafted(&[(0, 0, 0), (2, 0, 0), (8, 0, 0), (10, 0, 0)], &[0, 0, 1, 1]);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert_eq!(legal(&g), vec![0, 1, 2, 3], "all four are free selects");

        tap(&mut g, 0);
        assert_eq!(g.selected(), Some(0));
        assert_eq!(legal(&g), vec![0, 1], "mates plus self (deselect)");

        // A non-matching free tile is not a legal tap and changes nothing.
        let before = g.clone();
        assert!(!g.is_legal(2));
        g.apply(2);
        assert_eq!(g, before);

        // Tapping the selection itself deselects.
        tap(&mut g, 0);
        assert_eq!(g.selected(), None);

        // `crafted` parks every unused slot pre-removed, and
        // `pairs_cleared` is `removed / 2`, so those parked slots
        // already count as cleared pairs; completing a real pair
        // adds exactly one.
        let parked_pairs = g.pairs_cleared();

        // Complete both pairs.
        tap(&mut g, 0);
        tap(&mut g, 1);
        assert!(g.is_removed(0) && g.is_removed(1));
        assert_eq!(g.pairs_cleared(), parked_pairs + 1);
        tap(&mut g, 2);
        tap(&mut g, 3);
        assert_eq!(g.outcome(), Outcome::Won(0));
    }

    #[test]
    fn dead_board_is_lost() {
        // Two free tiles, different faces: no pair can ever be taken.
        let mut g = crafted(&[(0, 0, 0), (2, 0, 0)], &[0, 1]);
        assert_eq!(g.outcome(), Outcome::Lost(0));
        assert!(g.is_over());
        assert!(legal(&g).is_empty());
        assert!(!g.is_legal(0));
        let before = g.clone();
        g.apply(0);
        assert_eq!(g, before);
    }

    #[test]
    fn illegal_taps_are_noops() {
        // 0 is covered by 3; 1 and 2 are mates on the open right side.
        let mut g = crafted(&[(0, 0, 0), (2, 0, 0), (4, 0, 0), (0, 0, 1)], &[5, 5, 9, 9]);
        assert!(!g.is_free(0), "covered tile");
        let before = g.clone();
        assert!(!g.is_legal(0), "covered tile cannot be tapped");
        assert!(!g.is_legal(200), "out-of-range id");
        g.apply(0);
        g.apply(200);
        assert_eq!(g, before);
        // The two face-5 mates: 1 is boxed by 0 (left) and 2 (right)?
        // 2 has an open right side; 1's left neighbour 0 remains, so
        // 1 is not free until an end goes — assert reality, then free it.
        assert!(!g.is_free(1));
        assert!(g.is_free(2));
        tap(&mut g, 2);
        assert_eq!(g.selected(), Some(2));
    }

    #[test]
    fn replay_from_move_log_matches() {
        // Session undo rebuilds by replaying taps; two games fed the
        // same taps must stay identical, selection included.
        let (_pos, _faces, pairs) = MahjongSolitaire::generate(99, 0);
        let (a, b) = pairs[0];
        let mut g1 = MahjongSolitaire::new(99, 0);
        let mut g2 = MahjongSolitaire::new(99, 0);
        for mv in [a, b] {
            g1.apply(mv);
            g2.apply(mv);
            assert_eq!(g1, g2, "identical seeds + taps stay identical at {mv}");
        }
        assert!(g1.is_removed(a) && g1.is_removed(b));
        assert_eq!(g1.pairs_cleared(), 1);
    }

    #[test]
    fn fresh_state_new_deal_same_layout() {
        let g = MahjongSolitaire::new(11, 2);
        let fresh = g.fresh_state(123, 3);
        assert_eq!(fresh.layout(), 2);
        assert_eq!(fresh.positions(), g.positions(), "same layout");
        assert_ne!(fresh.faces(), g.faces(), "a restart deals new faces");
        assert_eq!(fresh.selected(), None);
        assert!(fresh.removed().iter().all(|&r| !r));
        assert_eq!(fresh.outcome(), Outcome::Ongoing);
        // Deterministic for the same parameters.
        assert_eq!(fresh, g.fresh_state(123, 3));
    }

    #[test]
    fn face_bytes_decode_as_documented() {
        assert_eq!((suit_of(0), rank_of(0)), (0, 1));
        assert_eq!((suit_of(8), rank_of(8)), (0, 9));
        assert_eq!((suit_of(9), rank_of(9)), (1, 1));
        assert_eq!((suit_of(17), rank_of(17)), (1, 9));
        assert_eq!((suit_of(18), rank_of(18)), (2, 1));
        assert_eq!((suit_of(26), rank_of(26)), (2, 9));
        assert_eq!((suit_of(27), rank_of(27)), (3, 1));
        assert_eq!((suit_of(30), rank_of(30)), (3, 4));
        assert_eq!((suit_of(31), rank_of(31)), (4, 1));
        assert_eq!((suit_of(33), rank_of(33)), (4, 3));
        assert_eq!((suit_of(34), rank_of(34)), (5, 0));
        assert_eq!((suit_of(35), rank_of(35)), (6, 0));
        assert_eq!(suit_of(36), u8::MAX);
        assert_eq!(face_name(0), "Dot 1");
        assert_eq!(face_name(26), "Character 9");
        assert_eq!(face_name(27), "East wind");
        assert_eq!(face_name(31), "Red dragon");
        assert_eq!(face_name(34), "Flower");
        assert_eq!(face_name(35), "Season");
        assert_eq!(face_name(200), "Unknown tile");
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = MahjongSolitaire::new(1, 0);
        for id in 0..TILE_COUNT as u8 {
            assert_eq!(g.decode_move(g.encode_move(id)), Some(id));
        }
        assert_eq!(g.decode_move(TILE_COUNT as u32), None);
        assert_eq!(g.decode_move(u32::MAX), None);
    }

    #[test]
    fn default_is_turtle_layout_zero() {
        assert_eq!(MahjongSolitaire::default(), MahjongSolitaire::new(DEFAULT_SEED, 0));
        assert_eq!(MahjongSolitaire::default().layout(), 0);
        // Layout index clamps instead of panicking.
        assert_eq!(MahjongSolitaire::new(3, 99).layout(), LAYOUT_COUNT - 1);
    }
}
