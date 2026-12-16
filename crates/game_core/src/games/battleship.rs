//! Battleship (Sea Battle): hide a five-ship fleet on a 10×10 board, take
//! turns firing, and sink the opposing fleet first.
//!
//! # Rules
//! - Two seats; seat 0 places first and fires first. Each seat hides the same
//!   five-ship fleet: Carrier (5), Battleship (4), Cruiser (3), Submarine (3),
//!   Destroyer (2) — 17 cells total. Ships are straight horizontal/vertical
//!   runs, in bounds, and may touch each other but never overlap (classic
//!   Hasbro placement).
//! - **Placement phase:** seats place one ship per move, seat 0 completing its
//!   whole fleet before seat 1 starts. Once both fleets are down the phase
//!   becomes firing with seat 0 to move.
//! - **Firing phase:** strict alternation — every shot, hit or miss, passes
//!   the turn (no bonus shot for a hit). A shot is a hit when it lands on an
//!   unhit ship cell; a ship is **sunk** when every cell of it has been hit.
//!   You win by sinking all five opposing ships.
//!
//! # Moves and replay
//! [`BattleshipMove::Fire`]`(cell)` encodes as its cell index (0–99, row-major
//! `row * 10 + col`). [`BattleshipMove::Place`] encodes in the offset range
//! 1000–1999: `1000 + (ship - 1) * 200 + anchor * 2 + vertical` (ship 1–5,
//! anchor 0–99, vertical 0/1). [`Rules::move_squares`] returns the fired cell,
//! or every cell the placed ship would occupy.
//!
//! Construction carries no randomness: both fleets start empty and are built
//! entirely from moves, so a position plus its move log rebuilds
//! byte-for-byte, and `fresh_state` simply resets to the empty placement
//! position. The AI's random placements live in `AiPlayer` (driven by the
//! session AI rng, GoFish precedent) and are recorded as ordinary moves.
//!
//! # Phases
//! [`Battleship::phase_code`] reports the candidate-view phase byte:
//! 0 = placing seat 0, 1 = placing seat 1, 2 = firing, 3 = over.
//!
//! # Hidden information
//! Both fleets live in the core state and in the device-wide board view
//! (wave-3 spec §C8, `tasks/wave7-candidates.md` Battleship). What a viewer
//! may *see* is a presentation choice: the VsAi UI masks the AI fleet and
//! renders only the human seat's shot record plus the public sunk-ship lists;
//! local pass-and-play uses a cover screen between turns. The AI itself
//! targets from the shooter's public record only (its own misses/hits and the
//! announced sunk ships) — never from the unhit opposing fleet. Online play
//! would need per-viewer redaction before wiring; it is out of scope.

use crate::rng::GameRng;
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};
use rand::RngExt;

/// Side of the square board.
pub const BOARD_SIZE: usize = 10;

/// Number of cells on the board (10×10).
pub const CELL_COUNT: usize = 100;

/// Number of ships in each fleet.
pub const SHIP_COUNT: usize = 5;

/// Ship lengths indexed by `ship - 1`: Carrier 5, Battleship 4, Cruiser 3,
/// Submarine 3, Destroyer 2.
pub const SHIP_LEN: [u8; SHIP_COUNT] = [5, 4, 3, 3, 2];

/// Ship names indexed by `ship - 1`.
pub const SHIP_NAMES: [&str; SHIP_COUNT] =
    ["Carrier", "Battleship", "Cruiser", "Submarine", "Destroyer"];

/// Flag OR-ed into a fleet cell byte when that ship cell has been hit: a hit
/// ship cell reads `ship | HIT_FLAG` (ship 1–5, so 129–133); unhit ship cells
/// read the ship id; water reads 0.
pub const HIT_FLAG: u8 = 128;

/// Phase byte: seat 0 is placing its fleet.
pub const PHASE_PLACING0: u8 = 0;
/// Phase byte: seat 1 is placing its fleet.
pub const PHASE_PLACING1: u8 = 1;
/// Phase byte: both fleets placed, seats are firing.
pub const PHASE_FIRING: u8 = 2;
/// Phase byte: the game is over.
pub const PHASE_OVER: u8 = 3;

/// Shot record: the cell has not been fired on yet.
pub const SHOT_UNFIRED: u8 = 0;
/// Shot record: fired and missed.
pub const SHOT_MISS: u8 = 1;
/// Shot record: fired and hit (including the cell that sank a ship).
pub const SHOT_HIT: u8 = 2;

/// Last-shot result: no shot yet (or the last move was a placement).
pub const RESULT_NONE: u8 = 0;
/// Last-shot result: miss.
pub const RESULT_MISS: u8 = 1;
/// Last-shot result: hit, ship still afloat.
pub const RESULT_HIT: u8 = 2;
/// Last-shot result: hit that sank a ship.
pub const RESULT_SUNK: u8 = 3;

/// Base of the placement move-code range (1000–1999).
pub const MOVE_PLACE_BASE: u32 = 1000;

/// A move in a game of Battleship. The moving seat is always the seat to
/// move; moves carry no seat of their own.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub enum BattleshipMove {
    /// Place `ship` (1–5) with its first cell at `anchor` (0–99), extending
    /// right when `vertical` is false and down when true. Legal only for an
    /// unplaced ship of the placing seat, fully in bounds, not overlapping an
    /// already placed ship.
    Place { ship: u8, anchor: u8, vertical: bool },
    /// Fire at `cell` (0–99) on the opponent's board. Legal only in the
    /// firing phase, on a cell the shooter has not fired on yet.
    Fire(u8),
}

/// The cells a placement would occupy, written into `out`; returns false
/// (with `out` cleared) when the ship id is invalid or the run leaves the
/// board. `anchor` is the ship's first cell.
fn placement_cells(ship: u8, anchor: u8, vertical: bool, out: &mut Vec<u8>) -> bool {
    let Some(len) = ship_len(ship) else {
        return false;
    };
    if anchor as usize >= CELL_COUNT {
        return false;
    }
    let row = anchor / BOARD_SIZE as u8;
    let col = anchor % BOARD_SIZE as u8;
    out.clear();
    for i in 0..len {
        let (r, c) = if vertical { (row + i, col) } else { (row, col + i) };
        if r as usize >= BOARD_SIZE || c as usize >= BOARD_SIZE {
            out.clear();
            return false;
        }
        out.push(r * BOARD_SIZE as u8 + c);
    }
    true
}

/// Length of `ship` (1–5), or `None` for an invalid ship id.
pub const fn ship_len(ship: u8) -> Option<u8> {
    match ship {
        1..=5 => Some(SHIP_LEN[(ship - 1) as usize]),
        _ => None,
    }
}

/// The board index of `(row, col)`: `row * 10 + col`. Callers pass in-bounds
/// coordinates (row/col 0–9).
pub const fn cell_index(row: u8, col: u8) -> u8 {
    row * BOARD_SIZE as u8 + col
}

fn row_col(cell: u8) -> (u8, u8) {
    (cell / BOARD_SIZE as u8, cell % BOARD_SIZE as u8)
}

/// A game of Battleship between two seats.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Battleship {
    /// Both fleets, 100 cells each: 0 water, 1–5 unhit ship id, ship id OR
    /// [`HIT_FLAG`] for a hit ship cell.
    fleets: [[u8; CELL_COUNT]; 2],
    /// Shot record per shooter, 100 cells each: [`SHOT_UNFIRED`],
    /// [`SHOT_MISS`], or [`SHOT_HIT`]. `shots[s]` is what seat `s` fired at
    /// the other seat.
    shots: [[u8; CELL_COUNT]; 2],
    /// Internal phase: who is still placing, or firing (over is derived from
    /// the fleets via [`Battleship::outcome`]).
    phase: Phase,
    to_move: Seat,
    /// Seat that fired the last shot: -1 = none yet.
    last_shooter: i8,
    /// Cell of the last shot: -1 = none yet.
    last_cell: i16,
    /// Outcome of the last shot: [`RESULT_NONE`] until the first shot.
    last_result: u8,
    /// Ship sunk by the last shot: 0 = none, else 1–5.
    last_sunk_ship: u8,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Phase {
    Placing(Seat),
    Firing,
}

impl Default for Battleship {
    fn default() -> Self {
        Self::new(0)
    }
}

impl Battleship {
    /// New game: both fleets empty, seat 0 to place first. `seed` is accepted
    /// for parity with the other seeded constructors (the FFI builds every
    /// game as `new(seed)`); Battleship has no construction randomness —
    /// fleets are built from placement moves and the AI's placement choices
    /// come from its own session rng.
    pub fn new(_seed: u64) -> Self {
        Self {
            fleets: [[0; CELL_COUNT]; 2],
            shots: [[0; CELL_COUNT]; 2],
            phase: Phase::Placing(0),
            to_move: 0,
            last_shooter: -1,
            last_cell: -1,
            last_result: RESULT_NONE,
            last_sunk_ship: 0,
        }
    }

    /// Fleet cells of `seat` (empty slice for a bad seat): 0 water, 1–5 ship
    /// id, ship id OR [`HIT_FLAG`] when hit.
    pub fn fleet(&self, seat: Seat) -> &[u8] {
        match seat {
            0 => &self.fleets[0],
            1 => &self.fleets[1],
            _ => &[],
        }
    }

    /// Shot record of `seat` (empty slice for a bad seat): what `seat` fired
    /// at the opponent — 0 unfired, 1 miss, 2 hit.
    pub fn shots(&self, seat: Seat) -> &[u8] {
        match seat {
            0 => &self.shots[0],
            1 => &self.shots[1],
            _ => &[],
        }
    }

    /// View phase byte: 0 placing seat 0, 1 placing seat 1, 2 firing, 3 over.
    pub fn phase_code(&self) -> u8 {
        match self.phase {
            Phase::Placing(0) => PHASE_PLACING0,
            Phase::Placing(1) => PHASE_PLACING1,
            Phase::Placing(_) => PHASE_FIRING,
            Phase::Firing => {
                if self.outcome().is_over() {
                    PHASE_OVER
                } else {
                    PHASE_FIRING
                }
            }
        }
    }

    /// Whether `ship` (1–5) is placed on `seat`'s fleet.
    pub fn is_placed(&self, seat: Seat, ship: u8) -> bool {
        if ship_len(ship).is_none() {
            return false;
        }
        self.fleet(seat).iter().any(|&cell| (cell & !HIT_FLAG) == ship)
    }

    /// Bitmask of `seat`'s placed ships: bit `ship - 1` set when placed.
    pub fn placed_mask(&self, seat: Seat) -> u8 {
        let mut mask = 0u8;
        for ship in 1..=SHIP_COUNT as u8 {
            if self.is_placed(seat, ship) {
                mask |= 1 << (ship - 1);
            }
        }
        mask
    }

    /// Ships of `seat` not yet placed, ascending.
    pub fn unplaced_ships(&self, seat: Seat) -> Vec<u8> {
        (1..=SHIP_COUNT as u8).filter(|&ship| !self.is_placed(seat, ship)).collect()
    }

    /// Placed cells of `ship` on `seat`'s fleet, ascending; empty when the
    /// ship is unplaced or the id is invalid.
    pub fn ship_cells(&self, seat: Seat, ship: u8) -> Vec<u8> {
        if ship_len(ship).is_none() {
            return Vec::new();
        }
        self.fleet(seat)
            .iter()
            .enumerate()
            .filter(|&(_, &cell)| (cell & !HIT_FLAG) == ship)
            .map(|(i, _)| i as u8)
            .collect()
    }

    /// Whether `ship` on `seat`'s fleet is sunk: placed, with every cell hit.
    pub fn is_sunk(&self, seat: Seat, ship: u8) -> bool {
        let Some(len) = ship_len(ship) else {
            return false;
        };
        let cells = self.ship_cells(seat, ship);
        cells.len() == len as usize
            && cells.iter().all(|&i| self.fleet(seat)[i as usize] & HIT_FLAG != 0)
    }

    /// Sunk ship ids of `seat`'s fleet, ascending (the ships `seat` has lost).
    pub fn sunk_ships(&self, seat: Seat) -> Vec<u8> {
        (1..=SHIP_COUNT as u8).filter(|&ship| self.is_sunk(seat, ship)).collect()
    }

    /// Seat that fired the last shot: -1 = none yet.
    pub fn last_shooter(&self) -> i8 {
        self.last_shooter
    }

    /// Cell of the last shot: -1 = none yet, else 0–99.
    pub fn last_cell(&self) -> i16 {
        self.last_cell
    }

    /// Outcome of the last shot: [`RESULT_NONE`]/[`RESULT_MISS`]/
    /// [`RESULT_HIT`]/[`RESULT_SUNK`].
    pub fn last_result(&self) -> u8 {
        self.last_result
    }

    /// Ship sunk by the last shot: 0 = none, else 1–5.
    pub fn last_sunk_ship(&self) -> u8 {
        self.last_sunk_ship
    }

    /// True when every ship of `seat`'s fleet is sunk.
    fn fleet_sunk(&self, seat: Seat) -> bool {
        (1..=SHIP_COUNT as u8).all(|ship| self.is_sunk(seat, ship))
    }

    /// Whether the placing seat may put `ship` at `anchor`/`vertical`:
    /// unplaced ship, run in bounds, no overlap with a placed ship of the
    /// same fleet (touching is allowed).
    fn can_place(&self, seat: Seat, ship: u8, anchor: u8, vertical: bool) -> bool {
        if self.phase != Phase::Placing(seat) || self.is_placed(seat, ship) {
            return false;
        }
        let mut cells = Vec::new();
        if !placement_cells(ship, anchor, vertical, &mut cells) {
            return false;
        }
        let fleet = self.fleet(seat);
        cells.iter().all(|&i| fleet[i as usize] == 0)
    }

    /// Legal moves for `seat`, ignoring whose turn it is (shared by
    /// `legal_moves` and the AI): every placement of every unplaced ship of
    /// the placing seat (ship, then anchor, then horizontal before vertical),
    /// or every unfired cell when firing. Empty when `seat` is not the
    /// placing seat, the game is over, or the seat is invalid.
    fn legal_moves_for(&self, seat: Seat, out: &mut Vec<BattleshipMove>) {
        if seat > 1 || self.outcome().is_over() {
            return;
        }
        match self.phase {
            Phase::Placing(placing) => {
                if seat != placing {
                    return;
                }
                for ship in self.unplaced_ships(seat) {
                    for anchor in 0..CELL_COUNT as u8 {
                        for vertical in [false, true] {
                            if self.can_place(seat, ship, anchor, vertical) {
                                out.push(BattleshipMove::Place { ship, anchor, vertical });
                            }
                        }
                    }
                }
            }
            Phase::Firing => {
                for cell in 0..CELL_COUNT as u8 {
                    if self.shots[seat as usize][cell as usize] == SHOT_UNFIRED {
                        out.push(BattleshipMove::Fire(cell));
                    }
                }
            }
        }
    }

    fn pass_turn(&mut self) {
        self.to_move = 1 - self.to_move;
    }

    /// What `shooter` publicly knows about the opposing fleet: misses, hits,
    /// cells of announced sunk ships (revealed when a ship sinks, the
    /// physical-game convention), the still-afloat hit cells, and the lengths
    /// of the ships still afloat. The AI targets from this record only —
    /// unhit opposing ship cells are never consulted.
    fn knowledge(&self, shooter: Seat) -> Knowledge {
        let defender = 1 - shooter;
        let mut k = Knowledge {
            miss: [false; CELL_COUNT],
            hit: [false; CELL_COUNT],
            sunk_cells: [false; CELL_COUNT],
            unsunk_hits: Vec::new(),
            remaining_lens: Vec::new(),
        };
        for cell in 0..CELL_COUNT {
            match self.shots[shooter as usize][cell] {
                SHOT_MISS => k.miss[cell] = true,
                SHOT_HIT => k.hit[cell] = true,
                _ => {}
            }
        }
        let sunk = self.sunk_ships(defender);
        for &ship in &sunk {
            for cell in self.ship_cells(defender, ship) {
                k.sunk_cells[cell as usize] = true;
            }
        }
        for cell in 0..CELL_COUNT {
            if k.hit[cell] && !k.sunk_cells[cell] {
                k.unsunk_hits.push(cell as u8);
            }
        }
        for ship in 1..=SHIP_COUNT as u8 {
            if !sunk.contains(&ship) {
                if let Some(len) = ship_len(ship) {
                    k.remaining_lens.push(len);
                }
            }
        }
        k
    }

    /// AI fleet placement: find a random completion of `seat`'s fleet from
    /// its already-placed ships (largest remaining ship first, random legal
    /// anchor/orientation per ship, restart on a dead end) and return the
    /// completion's first move. Returning a move from a *complete* valid
    /// fleet keeps every successive AI placement completable, so the AI can
    /// never paint itself into a corner mid-placement.
    fn ai_place_move(&self, seat: Seat, rng: &mut GameRng) -> BattleshipMove {
        let unplaced = self.unplaced_ships(seat);
        let mut order = unplaced.clone();
        order.sort_by(|&a, &b| {
            ship_len(b).unwrap_or(0).cmp(&ship_len(a).unwrap_or(0)).then(a.cmp(&b))
        });

        for _ in 0..64 {
            let mut occupied = [false; CELL_COUNT];
            for (i, &cell) in self.fleet(seat).iter().enumerate() {
                if cell != 0 {
                    occupied[i] = true;
                }
            }
            let mut completion: Vec<BattleshipMove> = Vec::new();
            let mut cells = Vec::new();
            let mut complete = true;
            for &ship in &order {
                let mut options: Vec<BattleshipMove> = Vec::new();
                for anchor in 0..CELL_COUNT as u8 {
                    for vertical in [false, true] {
                        if placement_cells(ship, anchor, vertical, &mut cells)
                            && cells.iter().all(|&i| !occupied[i as usize])
                        {
                            options.push(BattleshipMove::Place { ship, anchor, vertical });
                        }
                    }
                }
                if options.is_empty() {
                    complete = false;
                    break;
                }
                let mv = options[rng.random_range(0..options.len())];
                if let BattleshipMove::Place { ship, anchor, vertical } = mv {
                    placement_cells(ship, anchor, vertical, &mut cells);
                    for &i in &cells {
                        occupied[i as usize] = true;
                    }
                }
                completion.push(mv);
            }
            if complete {
                if let Some(&mv) = completion.first() {
                    return mv;
                }
            }
        }

        // Fallback for staged dead positions (unreachable from an empty
        // fleet): the first legal placement anywhere, else a dummy move the
        // session will reject rather than panic.
        let mut legal = Vec::new();
        self.legal_moves_for(seat, &mut legal);
        legal.into_iter().next().unwrap_or(BattleshipMove::Place {
            ship: unplaced.first().copied().unwrap_or(1),
            anchor: 0,
            vertical: false,
        })
    }

    /// Easy firing: hunt/target heuristic. With unsunk hits on record, fire a
    /// random unfired orthogonal neighbour of a random unsunk hit; otherwise
    /// hunt on the checkerboard parity every remaining ship (length ≥ 2)
    /// must touch, falling back to any unfired cell.
    fn easy_fire_move(&self, rng: &mut GameRng) -> BattleshipMove {
        let seat = self.to_move;
        let k = self.knowledge(seat);
        if !k.unsunk_hits.is_empty() {
            let hit = k.unsunk_hits[rng.random_range(0..k.unsunk_hits.len())];
            let (row, col) = row_col(hit);
            let mut targets: Vec<u8> = Vec::new();
            for (dr, dc) in [(0i16, -1i16), (0, 1), (-1, 0), (1, 0)] {
                let r = row as i16 + dr;
                let c = col as i16 + dc;
                if (0..BOARD_SIZE as i16).contains(&r) && (0..BOARD_SIZE as i16).contains(&c) {
                    let cell = cell_index(r as u8, c as u8);
                    if self.shots[seat as usize][cell as usize] == SHOT_UNFIRED
                        && !targets.contains(&cell)
                    {
                        targets.push(cell);
                    }
                }
            }
            if !targets.is_empty() {
                return BattleshipMove::Fire(targets[rng.random_range(0..targets.len())]);
            }
        }
        let mut parity: Vec<u8> = Vec::new();
        let mut any: Vec<u8> = Vec::new();
        for cell in 0..CELL_COUNT as u8 {
            if self.shots[seat as usize][cell as usize] == SHOT_UNFIRED {
                any.push(cell);
                let (r, c) = row_col(cell);
                if (r + c) % 2 == 0 {
                    parity.push(cell);
                }
            }
        }
        let pool = if parity.is_empty() { &any } else { &parity };
        if pool.is_empty() {
            BattleshipMove::Fire(0)
        } else {
            BattleshipMove::Fire(pool[rng.random_range(0..pool.len())])
        }
    }

    /// Density firing (Medium, and Hard when `hit_conditioned`): count every
    /// remaining-fleet placement consistent with the shooter's public record
    /// (no known miss, no sunk-ship cell) and fire the argmax cell, ties
    /// broken by `rng`. Hard additionally restricts the count to placements
    /// covering at least one unsunk hit whenever unsunk hits are on record,
    /// so it always pursues a damaged ship.
    fn density_fire_move(&self, hit_conditioned: bool, rng: &mut GameRng) -> BattleshipMove {
        let seat = self.to_move;
        let k = self.knowledge(seat);
        let target_mode = hit_conditioned && !k.unsunk_hits.is_empty();
        let mut counts = [0u32; CELL_COUNT];
        let mut cells: Vec<u8> = Vec::new();
        for &len in &k.remaining_lens {
            // `len` is a ship length (2–5); ship id is irrelevant to the count.
            let ship = match len {
                5 => 1,
                4 => 2,
                2 => 5,
                _ => 3,
            };
            for anchor in 0..CELL_COUNT as u8 {
                for vertical in [false, true] {
                    if !placement_cells(ship, anchor, vertical, &mut cells) {
                        continue;
                    }
                    let consistent =
                        cells.iter().all(|&i| !k.miss[i as usize] && !k.sunk_cells[i as usize]);
                    if !consistent {
                        continue;
                    }
                    if target_mode && !cells.iter().any(|&i| k.unsunk_hits_contains(i)) {
                        continue;
                    }
                    for &i in &cells {
                        if self.shots[seat as usize][i as usize] == SHOT_UNFIRED {
                            counts[i as usize] += 1;
                        }
                    }
                }
            }
        }
        let mut best = 0u32;
        let mut candidates: Vec<u8> = Vec::new();
        for cell in 0..CELL_COUNT as u8 {
            if self.shots[seat as usize][cell as usize] != SHOT_UNFIRED {
                continue;
            }
            let count = counts[cell as usize];
            if count > best {
                best = count;
                candidates.clear();
                candidates.push(cell);
            } else if count == best && best > 0 {
                candidates.push(cell);
            }
        }
        if candidates.is_empty() {
            // Staged record with no consistent placement: first unfired cell.
            for cell in 0..CELL_COUNT as u8 {
                if self.shots[seat as usize][cell as usize] == SHOT_UNFIRED {
                    return BattleshipMove::Fire(cell);
                }
            }
            BattleshipMove::Fire(0)
        } else {
            BattleshipMove::Fire(candidates[rng.random_range(0..candidates.len())])
        }
    }
}

/// The shooter's public targeting record (see [`Battleship::knowledge`]).
struct Knowledge {
    miss: [bool; CELL_COUNT],
    hit: [bool; CELL_COUNT],
    sunk_cells: [bool; CELL_COUNT],
    unsunk_hits: Vec<u8>,
    remaining_lens: Vec<u8>,
}

impl Knowledge {
    fn unsunk_hits_contains(&self, cell: u8) -> bool {
        let i = cell as usize;
        self.hit[i] && !self.sunk_cells[i]
    }
}

impl Rules for Battleship {
    type Move = BattleshipMove;

    fn seats(&self) -> u8 {
        2
    }

    fn to_move(&self) -> Seat {
        self.to_move
    }

    fn legal_moves(&self, out: &mut Vec<BattleshipMove>) {
        if self.outcome().is_over() {
            return;
        }
        self.legal_moves_for(self.to_move, out);
    }

    fn apply(&mut self, mv: BattleshipMove) {
        if self.outcome().is_over() || !self.is_legal(mv) {
            return;
        }
        debug_assert!(self.is_legal(mv), "illegal battleship move {mv:?} in {self:?}");
        match mv {
            BattleshipMove::Place { ship, anchor, vertical } => {
                let seat = self.to_move as usize;
                let mut cells = Vec::new();
                if !placement_cells(ship, anchor, vertical, &mut cells) {
                    return;
                }
                for i in cells {
                    self.fleets[seat][i as usize] = ship;
                }
                self.last_shooter = -1;
                self.last_cell = -1;
                self.last_result = RESULT_NONE;
                self.last_sunk_ship = 0;
                if self.unplaced_ships(self.to_move).is_empty() {
                    match self.to_move {
                        0 => {
                            self.phase = Phase::Placing(1);
                            self.to_move = 1;
                        }
                        _ => {
                            self.phase = Phase::Firing;
                            self.to_move = 0;
                        }
                    }
                }
            }
            BattleshipMove::Fire(cell) => {
                let shooter = self.to_move;
                let defender = 1 - shooter;
                let d = defender as usize;
                let s = shooter as usize;
                let target = self.fleets[d][cell as usize];
                let ship = target & !HIT_FLAG;
                let (result, sunk_ship) = if ship != 0 && target & HIT_FLAG == 0 {
                    self.fleets[d][cell as usize] = target | HIT_FLAG;
                    self.shots[s][cell as usize] = SHOT_HIT;
                    if self.is_sunk(defender, ship) { (RESULT_SUNK, ship) } else { (RESULT_HIT, 0) }
                } else {
                    self.shots[s][cell as usize] = SHOT_MISS;
                    (RESULT_MISS, 0)
                };
                self.last_shooter = shooter as i8;
                self.last_cell = cell as i16;
                self.last_result = result;
                self.last_sunk_ship = sunk_ship;
                if !self.fleet_sunk(defender) {
                    self.pass_turn();
                }
                // Game over: `to_move` stays with the shooter (meaningless
                // while over, and it names the winner for presenters).
            }
        }
    }

    fn fresh_state(&self, _seed: u64, _games_started: u64) -> Self {
        // No construction randomness to re-seed: a restart is simply the
        // empty placement position again (the AI re-places through its own
        // moves, freshly seeded by the session).
        Self::default()
    }

    fn outcome(&self) -> Outcome {
        if self.fleet_sunk(1) {
            Outcome::Won(0)
        } else if self.fleet_sunk(0) {
            Outcome::Won(1)
        } else {
            Outcome::Ongoing
        }
    }

    fn is_legal(&self, mv: BattleshipMove) -> bool {
        if self.outcome().is_over() {
            return false;
        }
        match mv {
            BattleshipMove::Place { ship, anchor, vertical } => {
                self.can_place(self.to_move, ship, anchor, vertical)
            }
            BattleshipMove::Fire(cell) => {
                self.phase == Phase::Firing
                    && (cell as usize) < CELL_COUNT
                    && self.shots[self.to_move as usize][cell as usize] == SHOT_UNFIRED
            }
        }
    }

    fn encode_move(&self, mv: BattleshipMove) -> u32 {
        match mv {
            BattleshipMove::Fire(cell) => cell as u32,
            BattleshipMove::Place { ship, anchor, vertical } => {
                MOVE_PLACE_BASE
                    + (ship.saturating_sub(1) as u32) * 200
                    + anchor as u32 * 2
                    + vertical as u32
            }
        }
    }

    fn decode_move(&self, code: u32) -> Option<BattleshipMove> {
        match code {
            0..=99 => Some(BattleshipMove::Fire(code as u8)),
            MOVE_PLACE_BASE..=1999 => {
                let v = code - MOVE_PLACE_BASE;
                Some(BattleshipMove::Place {
                    ship: (v / 200 + 1) as u8,
                    anchor: ((v % 200) / 2) as u8,
                    vertical: v % 2 == 1,
                })
            }
            _ => None,
        }
    }

    fn move_squares(&self, mv: BattleshipMove) -> Vec<u8> {
        match mv {
            BattleshipMove::Fire(cell) => vec![cell],
            BattleshipMove::Place { ship, anchor, vertical } => {
                let mut cells = Vec::new();
                if placement_cells(ship, anchor, vertical, &mut cells) { cells } else { Vec::new() }
            }
        }
    }
}

impl AiPlayer for Battleship {
    /// - Placement (every difficulty): a random fleet completion's first
    ///   move — the AI auto-places its whole fleet over successive
    ///   `choose_move` calls, always legally and always completable.
    /// - Easy firing: hunt/target — random neighbour of an unsunk hit,
    ///   otherwise a random checkerboard-parity cell.
    /// - Medium firing: probability-density targeting over all placements of
    ///   the remaining fleet consistent with the shooter's public record;
    ///   argmax cell, rng tie-break.
    /// - Hard firing: Medium plus hit-conditioned density — while unsunk
    ///   hits are on record, only placements covering such a hit are counted.
    ///
    /// Firing choices use only the shooter's public record (see
    /// [`Battleship::knowledge`]). A finished game returns the dummy
    /// `Fire(0)` (Session never asks there).
    fn choose_move(&self, difficulty: Difficulty, rng: &mut GameRng) -> BattleshipMove {
        if self.outcome().is_over() {
            return BattleshipMove::Fire(0);
        }
        match self.phase {
            Phase::Placing(_) => self.ai_place_move(self.to_move, rng),
            Phase::Firing => match difficulty {
                Difficulty::Easy => self.easy_fire_move(rng),
                Difficulty::Medium => self.density_fire_move(false, rng),
                Difficulty::Hard => self.density_fire_move(true, rng),
            },
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::rng::seeded;
    use crate::session::{SeatKind, Session};

    fn legal(g: &Battleship) -> Vec<BattleshipMove> {
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        moves
    }

    fn place(g: &mut Battleship, ship: u8, anchor: u8, vertical: bool) {
        let mv = BattleshipMove::Place { ship, anchor, vertical };
        assert!(g.is_legal(mv), "placement {mv:?} must be legal in {g:?}");
        g.apply(mv);
    }

    /// A canonical fleet along the top rows: Carrier row 0, Battleship row 1,
    /// Cruiser row 2, Submarine row 3, Destroyer row 4 (all horizontal from
    /// column 0; touching rows are legal).
    fn place_standard(g: &mut Battleship) {
        place(g, 1, 0, false);
        place(g, 2, 10, false);
        place(g, 3, 20, false);
        place(g, 4, 30, false);
        place(g, 5, 40, false);
    }

    /// Both seats placed canonically; seat 0 to fire.
    fn firing_game() -> Battleship {
        let mut g = Battleship::new(7);
        place_standard(&mut g);
        place_standard(&mut g);
        assert_eq!(g.phase_code(), PHASE_FIRING);
        assert_eq!(g.to_move(), 0);
        g
    }

    fn fire(g: &mut Battleship, cell: u8) {
        let mv = BattleshipMove::Fire(cell);
        assert!(g.is_legal(mv), "shot {cell} must be legal in {g:?}");
        g.apply(mv);
    }

    #[test]
    fn fresh_game_empty_fleets_placing_seat0() {
        let g = Battleship::new(42);
        assert_eq!(g.seats(), 2);
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.phase_code(), PHASE_PLACING0);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert_eq!(g.fleet(0).len(), CELL_COUNT);
        assert!(g.fleet(0).iter().all(|&c| c == 0));
        assert!(g.fleet(1).iter().all(|&c| c == 0));
        assert!(g.shots(0).iter().all(|&c| c == SHOT_UNFIRED));
        assert_eq!(g.placed_mask(0), 0);
        assert_eq!(g.placed_mask(1), 0);
        assert_eq!(g.unplaced_ships(0), vec![1, 2, 3, 4, 5]);
        assert_eq!(g.sunk_ships(0), Vec::<u8>::new());
        assert_eq!(g.last_shooter(), -1);
        assert_eq!(g.last_cell(), -1);
        assert_eq!(g.last_result(), RESULT_NONE);
        assert_eq!(g.last_sunk_ship(), 0);
        assert_eq!(Battleship::default(), Battleship::new(0));
        assert!(!legal(&g).is_empty(), "placements are offered");
        assert!(legal(&g).iter().all(|&mv| matches!(mv, BattleshipMove::Place { .. })));
    }

    #[test]
    fn placement_legality_overlap_bounds_and_phase_handover() {
        let mut g = Battleship::new(1);
        // Carrier across the top row.
        place(&mut g, 1, 0, false);
        assert_eq!(g.ship_cells(0, 1), vec![0, 1, 2, 3, 4]);
        assert!(g.is_placed(0, 1));
        // Re-placing a placed ship is illegal.
        assert!(!g.is_legal(BattleshipMove::Place { ship: 1, anchor: 50, vertical: false }));
        // Overlap with the carrier is illegal (cells 3–6 cross 3,4).
        assert!(!g.is_legal(BattleshipMove::Place { ship: 2, anchor: 3, vertical: false }));
        // Out of bounds: carrier-length runs off the right/bottom edges.
        let fresh = Battleship::new(1);
        assert!(!fresh.is_legal(BattleshipMove::Place { ship: 1, anchor: 6, vertical: false }));
        assert!(!fresh.is_legal(BattleshipMove::Place { ship: 1, anchor: 60, vertical: true }));
        assert!(!fresh.is_legal(BattleshipMove::Place { ship: 0, anchor: 0, vertical: false }));
        assert!(!fresh.is_legal(BattleshipMove::Place { ship: 6, anchor: 0, vertical: false }));
        assert!(!fresh.is_legal(BattleshipMove::Place { ship: 5, anchor: 100, vertical: false }));
        // Vertical carrier down column 0 fits exactly (rows 5–9).
        let mut v = Battleship::new(1);
        place(&mut v, 1, 50, true);
        assert_eq!(v.ship_cells(0, 1), vec![50, 60, 70, 80, 90]);
        // Touching ships are legal: battleship directly under the carrier.
        place(&mut g, 2, 10, false);
        place(&mut g, 3, 20, false);
        place(&mut g, 4, 30, false);
        assert_eq!(g.to_move(), 0, "still seat 0 until its fleet is complete");
        place(&mut g, 5, 40, false);
        assert_eq!(g.placed_mask(0), 0b11111);
        assert_eq!(g.phase_code(), PHASE_PLACING1);
        assert_eq!(g.to_move(), 1, "handed over to seat 1");
        // Seat 1 now places; firing is still illegal for everyone.
        assert!(!g.is_legal(BattleshipMove::Fire(0)));
        place_standard(&mut g);
        assert_eq!(g.phase_code(), PHASE_FIRING);
        assert_eq!(g.to_move(), 0, "seat 0 fires first");
        // Placement is closed once firing starts.
        assert!(!g.is_legal(BattleshipMove::Place { ship: 1, anchor: 55, vertical: false }));
    }

    #[test]
    fn firing_during_placement_illegal_and_apply_is_noop() {
        let mut g = Battleship::new(9);
        let before = g.clone();
        g.apply(BattleshipMove::Fire(0));
        assert_eq!(g, before, "firing while placing changes nothing");
        // Illegal placements are no-ops too.
        place(&mut g, 1, 0, false);
        let mid = g.clone();
        g.apply(BattleshipMove::Place { ship: 2, anchor: 3, vertical: false });
        assert_eq!(g, mid, "overlapping placement changes nothing");
        g.apply(BattleshipMove::Place { ship: 2, anchor: 7, vertical: false });
        assert_eq!(g, mid, "out-of-bounds placement changes nothing");
    }

    #[test]
    fn hit_miss_sunk_resolution_and_strict_alternation() {
        let mut g = firing_game();
        // Seat 0 misses at 99 (open water on seat 1's canonical fleet).
        fire(&mut g, 99);
        assert_eq!(g.shots(0)[99], SHOT_MISS);
        assert_eq!(g.last_shooter(), 0);
        assert_eq!(g.last_cell(), 99);
        assert_eq!(g.last_result(), RESULT_MISS);
        assert_eq!(g.last_sunk_ship(), 0);
        assert_eq!(g.to_move(), 1, "a miss passes the turn");
        // Seat 1 hits seat 0's carrier at cell 0.
        fire(&mut g, 0);
        assert_eq!(g.shots(1)[0], SHOT_HIT);
        assert_eq!(g.fleet(0)[0], 1 | HIT_FLAG);
        assert_eq!(g.last_shooter(), 1);
        assert_eq!(g.last_result(), RESULT_HIT);
        assert_eq!(g.last_sunk_ship(), 0);
        assert_eq!(g.to_move(), 0, "a hit also passes the turn (strict alternation)");
        assert!(!g.is_sunk(0, 1));
        // Seat 0 may not fire the same cell twice.
        assert!(!g.is_legal(BattleshipMove::Fire(99)));
        // Seat 1 finishes the carrier (cells 1–4), seat 0 wasting shots on
        // water between each pair of turns.
        for (hit_cell, miss_cell) in [(1u8, 98u8), (2, 97), (3, 96)] {
            fire(&mut g, miss_cell);
            fire(&mut g, hit_cell);
            assert_eq!(g.last_result(), RESULT_HIT);
            assert_eq!(g.to_move(), 0);
        }
        fire(&mut g, 95);
        fire(&mut g, 4);
        assert_eq!(g.last_result(), RESULT_SUNK);
        assert_eq!(g.last_sunk_ship(), 1);
        assert_eq!(g.last_shooter(), 1);
        assert!(g.is_sunk(0, 1));
        assert_eq!(g.sunk_ships(0), vec![1]);
        assert_eq!(g.sunk_ships(1), Vec::<u8>::new());
        assert_eq!(g.fleet(0)[4], 1 | HIT_FLAG);
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn win_when_fifth_ship_sinks_and_game_locks() {
        let mut g = firing_game();
        // Seat 0 fires every seat-1 ship cell, ship by ship; seat 1 fires
        // water cells of seat 0's board between turns.
        let targets: Vec<u8> = (1..=5u8).flat_map(|s| g.ship_cells(1, s)).collect();
        assert_eq!(targets.len(), 17);
        let water: Vec<u8> =
            g.fleet(0).iter().enumerate().filter(|&(_, &c)| c == 0).map(|(i, _)| i as u8).collect();
        assert!(water.len() >= targets.len() - 1);
        for (i, &cell) in targets.iter().enumerate() {
            fire(&mut g, cell);
            if i + 1 < targets.len() {
                assert_eq!(g.to_move(), 1, "shot {i} passes to seat 1");
                fire(&mut g, water[i]);
                assert_eq!(g.last_result(), RESULT_MISS);
            }
        }
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert_eq!(g.phase_code(), PHASE_OVER);
        assert_eq!(g.sunk_ships(1), vec![1, 2, 3, 4, 5]);
        assert_eq!(g.sunk_ships(0), Vec::<u8>::new());
        assert_eq!(g.last_result(), RESULT_SUNK);
        assert_eq!(g.last_sunk_ship(), 5, "the destroyer sank last");
        assert_eq!(g.last_shooter(), 0);
        assert!(legal(&g).is_empty());
        assert!(!g.is_legal(BattleshipMove::Fire(50)));
        let locked = g.clone();
        g.apply(BattleshipMove::Fire(50));
        assert_eq!(g, locked, "no move applies after the game ends");
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = Battleship::new(1);
        for cell in 0..100u8 {
            let mv = BattleshipMove::Fire(cell);
            assert_eq!(g.encode_move(mv), cell as u32);
            assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv));
            assert_eq!(g.move_squares(mv), vec![cell]);
        }
        for ship in 1..=5u8 {
            for anchor in [0u8, 7, 42, 99] {
                for vertical in [false, true] {
                    let mv = BattleshipMove::Place { ship, anchor, vertical };
                    let code = g.encode_move(mv);
                    assert!((1000..2000).contains(&code), "place code {code}");
                    assert_eq!(g.decode_move(code), Some(mv));
                }
            }
        }
        assert_eq!(
            g.encode_move(BattleshipMove::Place { ship: 1, anchor: 0, vertical: false }),
            1000
        );
        assert_eq!(
            g.encode_move(BattleshipMove::Place { ship: 5, anchor: 99, vertical: true }),
            1999
        );
        assert_eq!(g.decode_move(100), None);
        assert_eq!(g.decode_move(999), None);
        assert_eq!(g.decode_move(2000), None);
        assert_eq!(g.decode_move(u32::MAX), None);
        assert_eq!(
            g.move_squares(BattleshipMove::Place { ship: 1, anchor: 0, vertical: false }),
            vec![0, 1, 2, 3, 4]
        );
        assert_eq!(
            g.move_squares(BattleshipMove::Place { ship: 5, anchor: 40, vertical: true }),
            vec![40, 50]
        );
        assert!(
            g.move_squares(BattleshipMove::Place { ship: 1, anchor: 6, vertical: false })
                .is_empty()
        );
    }

    #[test]
    fn ai_placement_always_legal_and_completes_both_fleets() {
        for seed in 0..20u64 {
            for difficulty in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
                let mut g = Battleship::new(seed);
                let mut rng = seeded(seed.wrapping_add(1));
                let mut steps = 0;
                while g.phase_code() < PHASE_FIRING {
                    let mv = g.choose_move(difficulty, &mut rng);
                    assert!(g.is_legal(mv), "seed {seed} {difficulty:?} chose {mv:?}");
                    g.apply(mv);
                    steps += 1;
                    assert!(steps <= 10, "placement must finish in 10 moves");
                }
                assert_eq!(steps, 10, "five ships per seat");
                for seat in [0, 1] {
                    assert_eq!(g.placed_mask(seat), 0b11111);
                    let mut total = 0usize;
                    for ship in 1..=5u8 {
                        let cells = g.ship_cells(seat, ship);
                        assert_eq!(cells.len(), ship_len(ship).unwrap() as usize);
                        total += cells.len();
                        // Straight run: one row or one column, consecutive.
                        let rows: Vec<u8> = cells.iter().map(|&c| c / 10).collect();
                        let cols: Vec<u8> = cells.iter().map(|&c| c % 10).collect();
                        let straight = rows.iter().all(|&r| r == rows[0])
                            || cols.iter().all(|&c| c == cols[0]);
                        assert!(straight, "ship {ship} of seat {seat} is straight");
                    }
                    assert_eq!(total, 17);
                }
                assert_eq!(g.to_move(), 0);
            }
        }
    }

    #[test]
    fn ai_firing_always_legal_and_full_games_complete() {
        for seed in 0..10u64 {
            let mut g = firing_game();
            let mut rngs = [seeded(seed + 100), seeded(seed + 200)];
            let difficulties = [Difficulty::Easy, Difficulty::Hard];
            let mut shots = 0;
            while !g.outcome().is_over() {
                let seat = g.to_move() as usize;
                let mv = g.choose_move(difficulties[seat], &mut rngs[seat]);
                assert!(g.is_legal(mv), "seed {seed} chose {mv:?}");
                g.apply(mv);
                shots += 1;
                assert!(shots < 200, "a game ends within 199 shots");
            }
            assert!(matches!(g.outcome(), Outcome::Won(0) | Outcome::Won(1)));
            // The winner sank all five; the loser sank fewer (strict
            // alternation means the loser never fired after the final shot).
            let (s0, s1) = (g.sunk_ships(0).len(), g.sunk_ships(1).len());
            assert_eq!(
                (s0 == 5) as usize + (s1 == 5) as usize,
                1,
                "exactly one fleet fully sunk (s0={s0}, s1={s1})"
            );
        }
    }

    #[test]
    fn medium_density_fires_centre_on_empty_record() {
        // With no shots on record every placement is consistent, and the
        // density peak is the central 2×2 (every length-2..=5 run through a
        // centre cell counts equally there).
        let g = firing_game();
        for seed in 0..20u64 {
            let mv = g.choose_move(Difficulty::Medium, &mut seeded(seed));
            assert_eq!(
                mv,
                g.choose_move(Difficulty::Medium, &mut seeded(seed)),
                "deterministic per rng seed"
            );
            match mv {
                BattleshipMove::Fire(cell) => {
                    assert!([44u8, 45, 54, 55].contains(&cell), "seed {seed} fired {cell}");
                }
                other => panic!("expected a shot, got {other:?}"),
            }
        }
    }

    #[test]
    fn hard_targets_unsunk_hit_neighbours_easy_too() {
        // Seat 0 hits the middle of seat 1's cruiser (cells 20,21,22; hit 21),
        // seat 1 wastes a shot, then seat 0's targeting AIs must pursue the
        // damaged ship: every maximal-density / neighbour cell is orthogonal
        // to 21.
        let mut g = firing_game();
        fire(&mut g, 21);
        assert_eq!(g.last_result(), RESULT_HIT);
        fire(&mut g, 99);
        assert_eq!(g.to_move(), 0);
        for seed in 0..10u64 {
            for difficulty in [Difficulty::Easy, Difficulty::Hard] {
                let mv = g.choose_move(difficulty, &mut seeded(seed));
                match mv {
                    BattleshipMove::Fire(cell) => assert!(
                        [20u8, 22, 11, 31].contains(&cell),
                        "seed {seed} {difficulty:?} fired {cell}, not a neighbour of 21"
                    ),
                    other => panic!("expected a shot, got {other:?}"),
                }
            }
            // Medium stays legal (it may hunt instead of targeting).
            let mv = g.choose_move(Difficulty::Medium, &mut seeded(seed));
            assert!(g.is_legal(mv), "medium seed {seed} chose {mv:?}");
        }
    }

    #[test]
    fn hard_stops_targeting_once_ship_sinks() {
        // Sink seat 1's cruiser completely (shots at 20,21,22 interleaved
        // with seat-1 water shots), then Hard must no longer be confined to
        // the cruiser's neighbourhood: at minimum it stays legal and unfired.
        let mut g = firing_game();
        for (hit_cell, miss_cell) in [(20u8, 99u8), (21, 98)] {
            fire(&mut g, hit_cell);
            fire(&mut g, miss_cell);
        }
        fire(&mut g, 22);
        assert_eq!(g.last_result(), RESULT_SUNK);
        assert_eq!(g.last_sunk_ship(), 3);
        fire(&mut g, 97);
        assert_eq!(g.to_move(), 0);
        for seed in 0..10u64 {
            let mv = g.choose_move(Difficulty::Hard, &mut seeded(seed));
            assert!(g.is_legal(mv), "seed {seed} chose {mv:?}");
            if let BattleshipMove::Fire(cell) = mv {
                assert!(![20u8, 21, 22].contains(&cell), "never re-fires sunk cells");
            }
        }
    }

    #[test]
    fn replay_determinism_same_seed_same_log() {
        fn play_full_game(seed: u64) -> (Battleship, Vec<BattleshipMove>) {
            let mut g = Battleship::new(seed);
            let mut rng = seeded(seed.wrapping_add(7));
            let mut log = Vec::new();
            for _ in 0..500 {
                if g.outcome().is_over() {
                    break;
                }
                let mv = if g.phase_code() < PHASE_FIRING {
                    g.choose_move(Difficulty::Hard, &mut rng)
                } else {
                    // First legal shot each turn (deterministic filler).
                    legal(&g).into_iter().next().expect("ongoing game has a shot")
                };
                assert!(g.is_legal(mv), "generated move {mv:?}");
                log.push(mv);
                g.apply(mv);
            }
            (g, log)
        }

        let (first, log) = play_full_game(0xC0FFEE);
        assert!(first.outcome().is_over());
        assert!(!log.is_empty());
        let mut replay = Battleship::new(0xC0FFEE);
        for &mv in &log {
            assert!(replay.is_legal(mv));
            replay.apply(mv);
        }
        assert_eq!(first, replay, "seed + move log rebuilds the state");
    }

    #[test]
    fn fresh_state_resets_to_empty_placement() {
        let mut g = firing_game();
        fire(&mut g, 0);
        let fresh0 = g.fresh_state(42, 0);
        let fresh3 = g.fresh_state(42, 3);
        assert_eq!(fresh0, Battleship::new(0));
        assert_eq!(fresh3, Battleship::new(0), "no construction randomness to vary");
        assert_eq!(fresh0.phase_code(), PHASE_PLACING0);
        assert_eq!(fresh0.placed_mask(0), 0);
        assert_eq!(fresh0.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn session_vs_ai_ai_autoplaces_and_undo_rewinds_shots() {
        let mut s = Session::new(
            Battleship::new(3),
            vec![SeatKind::Human, SeatKind::Ai(Difficulty::Hard)],
            3,
        );
        // Human (seat 0) places a canonical fleet.
        for mv in [
            BattleshipMove::Place { ship: 1, anchor: 0, vertical: false },
            BattleshipMove::Place { ship: 2, anchor: 10, vertical: false },
            BattleshipMove::Place { ship: 3, anchor: 20, vertical: false },
            BattleshipMove::Place { ship: 4, anchor: 30, vertical: false },
            BattleshipMove::Place { ship: 5, anchor: 40, vertical: false },
        ] {
            s.play_human(mv).expect("human placement");
        }
        // The AI auto-places its whole fleet through play_ai.
        assert!(s.ai_to_move());
        let mut guard = 0;
        while s.ai_to_move() {
            s.play_ai().expect("ai placement move");
            guard += 1;
            assert!(guard <= 5);
        }
        assert_eq!(s.state().phase_code(), PHASE_FIRING);
        assert_eq!(s.state().placed_mask(1), 0b11111);
        assert_eq!(s.to_move(), 0);
        // Exchange one shot each, then undo: both shots rewind.
        s.play_human(BattleshipMove::Fire(99)).expect("human shot");
        s.play_ai().expect("ai shot");
        assert_eq!(s.state().shots(0)[99], SHOT_MISS);
        assert!(s.state().shots(1).iter().any(|&c| c != SHOT_UNFIRED));
        assert!(s.can_undo());
        s.undo().expect("undo");
        assert_eq!(s.state().shots(0)[99], SHOT_UNFIRED);
        assert!(s.state().shots(1).iter().all(|&c| c == SHOT_UNFIRED));
        assert_eq!(s.to_move(), 0);
        assert_eq!(s.state().phase_code(), PHASE_FIRING);
    }
}
