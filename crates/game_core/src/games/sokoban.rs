//! Sokoban: push every box onto a goal square.
//!
//! A 1-seat `Rules` game, so it plugs into the
//! turn-game VM pattern. Session undo is the deadlock escape: a box
//! pushed into a corner can never be recovered by play, but the move can
//! simply be taken back — there is deliberately **no `Lost` outcome** and
//! no deadlock detection.
//!
//! # Board and moves
//! Boards are at most [`MAX_W`] × [`MAX_H`]; the cell index is
//! `row * MAX_W + col` (stride [`MAX_W`], only `rows * cols` cells used —
//! every shipped level is 8 wide). A move is one step in a direction:
//! `0 = Up, 1 = Right, 2 = Down, 3 = Left` ([`DIR_UP`] … [`DIR_LEFT`],
//! Tile2048 numbering). Stepping into a box pushes it one cell in the same
//! direction when the far cell is in bounds, not a wall and box-free;
//! boxes cannot chain-push and cannot be pulled. Surplus goals are
//! allowed: the game is won when every *box* sits on a goal.
//!
//! # Presets and replay
//! Six embedded preset layouts (2 per difficulty level 0/1/2 = Easy/
//! Medium/Hard) are picked at construction by one SplitMix64 step from
//! the seed. Randomness is consumed only at construction
//! ([`Sokoban::new`] / [`Rules::fresh_state`]) — play consumes none — so a
//! position plus its move log rebuilds byte-for-byte under undo/restart.
//! Every preset is BFS-verified solvable in the tests below, and the
//! tests also play back the spec's named solutions move by move.

use crate::rng::derive_seed;
use crate::rules::{Outcome, Rules, Seat};

/// Maximum board width in cells (every shipped level is this wide).
pub const MAX_W: u8 = 8;
/// Maximum board height in cells.
pub const MAX_H: u8 = 7;
/// Board cells at maximum size (`MAX_W * MAX_H`); state grids are this long
/// so the game stays `Copy` even though shipped boards are shorter.
pub const CELLS: usize = MAX_W as usize * MAX_H as usize;

/// Direction codes (the whole move type): 0 = Up.
pub const DIR_UP: u8 = 0;
/// Direction code: 1 = Right.
pub const DIR_RIGHT: u8 = 1;
/// Direction code: 2 = Down.
pub const DIR_DOWN: u8 = 2;
/// Direction code: 3 = Left.
pub const DIR_LEFT: u8 = 3;

/// Seed used by `Default`, so tests and tools can build a game bare.
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

// ---------------------------------------------------------------------------
// Embedded presets. Legend: '#' wall, ' ' floor, '.' goal, '$' box,
// '*' box on goal, '@' player, '+' player on goal (the two composites
// '*' and '+' are unused in shipped sets but the parser accepts them).
// Rows may vary 5–7 tall; every row is exactly 8 chars. Solutions
// (direction codes) are played back in the tests:
// `named_solutions_win_each_preset`, with `every_preset_solvable_by_bfs`
// bounding the optimum by BFS.
// ---------------------------------------------------------------------------

/// Easy-0 (solution R,R,R — push the box right onto the goal).
const EASY_0: &[&str] = &["########", "#      #", "# @ $ .#", "#      #", "########"];
/// Easy-1 (mirror; solution L,L,L).
const EASY_1: &[&str] = &["########", "#      #", "#. $ @ #", "#      #", "########"];
/// Medium-0 (solution U,R,D, U,R,R,D — push each box down onto its goal).
const MEDIUM_0: &[&str] = &["########", "#      #", "# @$ $ #", "#  . . #", "#      #", "########"];
/// Medium-1 (mirror; solution U,L,L,D, U,L,L,D — see the deviation note in
/// `named_solutions_win_each_preset`: the spec's printed solution drops
/// one L, but this preset places the player one column further from the
/// first box than that line assumes).
const MEDIUM_1: &[&str] = &["########", "#      #", "# $ $ @#", "# . .  #", "#      #", "########"];
/// Hard-0 (solution R,R,R, D,R,D,L,L — box 1 right to the top-right
/// goal; box 2 down, around its right side, then left onto the bottom
/// goal row; three goals for two boxes).
const HARD_0: &[&str] =
    &["########", "#      #", "# @ $ .#", "#    $ #", "#  .  .#", "#      #", "########"];
/// Hard-1 (vertical flip of Hard-0; solution R,R,R, U,R,U,L,L).
const HARD_1: &[&str] =
    &["########", "#      #", "#  .  .#", "#    $ #", "# @ $ .#", "#      #", "########"];

/// Preset layouts by level (0 = Easy, 1 = Medium, 2 = Hard), 2 each.
const LEVELS: [&[&[&str]]; 3] = [&[EASY_0, EASY_1], &[MEDIUM_0, MEDIUM_1], &[HARD_0, HARD_1]];

/// Next SplitMix64 output, advancing `rng_state` (the same step and
/// finaliser as Pig's dice and `crate::rng::derive_seed`).
fn next_u64(rng_state: &mut u64) -> u64 {
    *rng_state = rng_state.wrapping_add(0x9E37_79B9_7F4A_7C15);
    let mut z = *rng_state;
    z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    z ^ (z >> 31)
}

/// Parses one preset (or a white-box staged board in tests) into a game.
/// Cells past `rows * cols` stay empty in the fixed-size grids.
fn parse_preset(rows: &[&str], level: u8, puzzle: u8, rng_state: u64) -> Sokoban {
    debug_assert!((1..=MAX_H).contains(&(rows.len() as u8)), "a board has at most MAX_H rows");
    let mut walls = [false; CELLS];
    let mut goals = [false; CELLS];
    let mut boxes = [false; CELLS];
    let mut player = 0u8;
    let mut players = 0u32;
    for (r, line) in rows.iter().enumerate() {
        debug_assert_eq!(line.len(), MAX_W as usize, "preset rows are 8 chars: {line:?}");
        for (c, ch) in line.bytes().enumerate() {
            let cell = r * MAX_W as usize + c;
            match ch {
                b'#' => walls[cell] = true,
                b'.' => goals[cell] = true,
                b'$' => boxes[cell] = true,
                b'*' => {
                    boxes[cell] = true;
                    goals[cell] = true;
                }
                b'@' => {
                    player = cell as u8;
                    players += 1;
                }
                b'+' => {
                    player = cell as u8;
                    players += 1;
                    goals[cell] = true;
                }
                b' ' => {}
                other => {
                    debug_assert!(false, "unknown Sokoban preset char {:?}", other as char);
                }
            }
        }
    }
    debug_assert_eq!(players, 1, "a board has exactly one player");
    Sokoban {
        walls,
        goals,
        boxes,
        player,
        rows: rows.len() as u8,
        cols: MAX_W,
        moves: 0,
        pushes: 0,
        level: level.min(2),
        puzzle,
        rng_state,
    }
}

/// Sokoban position: wall/goal/box grids, the player cell, and counters.
/// Cells are `row * MAX_W + col`; only the first `rows * cols` entries of
/// each grid are ever set.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub struct Sokoban {
    /// Wall cells, row-major over the `MAX_W × MAX_H` grid.
    walls: [bool; CELLS],
    /// Goal cells, row-major over the `MAX_W × MAX_H` grid.
    goals: [bool; CELLS],
    /// Box cells, row-major over the `MAX_W × MAX_H` grid.
    boxes: [bool; CELLS],
    /// The player's cell (`row * MAX_W + col`).
    player: u8,
    /// Board height in cells (5–7 shipped).
    rows: u8,
    /// Board width in cells (always [`MAX_W`] shipped).
    cols: u8,
    /// Successful steps applied via `apply` (walks and pushes alike).
    moves: u16,
    /// Successful box pushes via `apply` (a subset of `moves`).
    pushes: u16,
    /// Difficulty level: 0 = Easy, 1 = Medium, 2 = Hard.
    level: u8,
    /// Index of the chosen preset within its level (for `fresh_state`).
    puzzle: u8,
    /// SplitMix64 state, advanced once at construction to pick the preset.
    rng_state: u64,
}

impl Default for Sokoban {
    fn default() -> Self {
        Self::new(DEFAULT_SEED, 1)
    }
}

impl Sokoban {
    /// New game on the preset picked from `seed` by one SplitMix64 step
    /// within `level`'s preset list (`level` clamped to ≤ 2). The FFI
    /// always passes `options.level.unwrap_or(1)`; Medium is the sane
    /// default for tests (`Default` deals Medium from [`DEFAULT_SEED`]).
    pub fn new(seed: u64, level: u8) -> Self {
        let level = level.min(2);
        let mut rng_state = seed;
        let presets = LEVELS[level as usize];
        let idx = (next_u64(&mut rng_state) % presets.len() as u64) as u8;
        Self::from_preset(level, idx, rng_state)
    }

    /// Builds the game for one preset directly (construction/tests).
    fn from_preset(level: u8, puzzle: u8, rng_state: u64) -> Self {
        let level = level.min(2);
        let presets = LEVELS[level as usize];
        let puzzle = puzzle.min(presets.len() as u8 - 1);
        parse_preset(presets[puzzle as usize], level, puzzle, rng_state)
    }

    /// Board height in cells.
    pub fn rows(&self) -> u8 {
        self.rows
    }

    /// Board width in cells.
    pub fn cols(&self) -> u8 {
        self.cols
    }

    /// Whether `cell` (`row * MAX_W + col`) is a wall. Cells outside the
    /// board read as floor here; callers only query within `rows * cols`.
    pub fn is_wall(&self, cell: u8) -> bool {
        self.walls.get(cell as usize).copied().unwrap_or(false)
    }

    /// Whether `cell` is a goal square.
    pub fn is_goal(&self, cell: u8) -> bool {
        self.goals.get(cell as usize).copied().unwrap_or(false)
    }

    /// Whether `cell` currently holds a box.
    pub fn has_box(&self, cell: u8) -> bool {
        self.boxes.get(cell as usize).copied().unwrap_or(false)
    }

    /// The player's cell (`row * MAX_W + col`).
    pub fn player(&self) -> u8 {
        self.player
    }

    /// Box cells in ascending (row-major) order.
    pub fn box_cells(&self) -> Vec<u8> {
        (0..self.rows * self.cols).filter(|&cell| self.boxes[cell as usize]).collect()
    }

    /// How many boxes currently sit on a goal square.
    pub fn boxes_on_goals(&self) -> u8 {
        (0..self.rows * self.cols)
            .filter(|&cell| self.boxes[cell as usize] && self.goals[cell as usize])
            .count() as u8
    }

    /// How many boxes are in play (tracked by scanning the grid).
    pub fn box_count(&self) -> u8 {
        (0..self.rows * self.cols).filter(|&cell| self.boxes[cell as usize]).count() as u8
    }

    /// Successful steps this game.
    pub fn moves(&self) -> u16 {
        self.moves
    }

    /// Successful box pushes this game.
    pub fn pushes(&self) -> u16 {
        self.pushes
    }

    /// Difficulty level (0 = Easy, 1 = Medium, 2 = Hard).
    pub fn level(&self) -> u8 {
        self.level
    }

    /// Index of the chosen preset within its level.
    pub fn puzzle_index(&self) -> u8 {
        self.puzzle
    }

    /// Current SplitMix64 state (preset choice happens only at
    /// construction/restart, so play consumes no RNG).
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }

    /// The cell one step from `cell` in `dir`, or `None` when that step
    /// leaves the board (or `dir` is out of range).
    fn neighbour(&self, cell: u8, dir: u8) -> Option<u8> {
        let stride = MAX_W as i32;
        let (row, col) = (i32::from(cell) / stride, i32::from(cell) % stride);
        let (dr, dc) = match dir {
            DIR_UP => (-1, 0),
            DIR_RIGHT => (0, 1),
            DIR_DOWN => (1, 0),
            DIR_LEFT => (0, -1),
            _ => return None,
        };
        let (nr, nc) = (row + dr, col + dc);
        if nr < 0 || nr >= i32::from(self.rows) || nc < 0 || nc >= i32::from(self.cols) {
            return None;
        }
        Some((nr * stride + nc) as u8)
    }

    /// Whether the player can step in `dir` (0 = Up, 1 = Right, 2 = Down,
    /// 3 = Left): the target cell is in bounds and not a wall, and either
    /// empty or holds a box whose far cell is in bounds, not a wall and
    /// box-free (no chain pushes). This is the geometric check;
    /// [`Rules::is_legal`] additionally rejects every move once won.
    pub fn can_step(&self, dir: u8) -> bool {
        let Some(target) = self.neighbour(self.player, dir) else {
            return false;
        };
        if self.is_wall(target) {
            return false;
        }
        if self.has_box(target) {
            match self.neighbour(target, dir) {
                Some(far) => !self.is_wall(far) && !self.has_box(far),
                None => false,
            }
        } else {
            true
        }
    }
}

impl Rules for Sokoban {
    type Move = u8;

    fn seats(&self) -> u8 {
        1
    }

    fn to_move(&self) -> Seat {
        0
    }

    fn legal_moves(&self, out: &mut Vec<u8>) {
        if self.outcome().is_over() {
            return;
        }
        out.extend((0..=3u8).filter(|&dir| self.can_step(dir)));
    }

    fn apply(&mut self, mv: u8) {
        if self.outcome().is_over() || !self.can_step(mv) {
            return;
        }
        debug_assert!(self.is_legal(mv), "illegal Sokoban step {mv} in {self:?}");
        let target = self.neighbour(self.player, mv).expect("can_step checked the target");
        if self.has_box(target) {
            let far = self.neighbour(target, mv).expect("can_step checked the far cell");
            self.boxes[target as usize] = false;
            self.boxes[far as usize] = true;
            self.pushes = self.pushes.saturating_add(1);
        }
        self.player = target;
        self.moves = self.moves.saturating_add(1);
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // Each restart deals the level's other preset (never the current
        // one), deriving the pick from the restart count.
        for attempt in 0..1000u64 {
            let candidate = Sokoban::new(
                derive_seed(seed, games_started.wrapping_mul(1000).wrapping_add(attempt)),
                self.level,
            );
            if candidate.puzzle != self.puzzle {
                return candidate;
            }
        }
        Sokoban::new(derive_seed(seed, games_started), self.level)
    }

    fn outcome(&self) -> Outcome {
        // No Lost: deadlocks are escaped with session Undo (see the
        // module docs). Surplus goals are fine — every *box* must be home.
        let boxes = self.box_count();
        if boxes > 0 && self.boxes_on_goals() == boxes { Outcome::Won(0) } else { Outcome::Ongoing }
    }

    fn is_legal(&self, mv: u8) -> bool {
        mv <= DIR_LEFT && !self.outcome().is_over() && self.can_step(mv)
    }

    fn encode_move(&self, mv: u8) -> u32 {
        u32::from(mv)
    }

    fn decode_move(&self, code: u32) -> Option<u8> {
        if code <= 3 { Some(code as u8) } else { None }
    }

    fn move_squares(&self, mv: u8) -> Vec<u8> {
        if !self.is_legal(mv) {
            return Vec::new();
        }
        match self.neighbour(self.player, mv) {
            Some(to) => vec![self.player, to],
            None => Vec::new(),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::rules::{Outcome, Rules};
    use std::collections::{HashSet, VecDeque};

    /// The game for one preset, bypassing the seed pick.
    fn preset_game(level: u8, puzzle: u8) -> Sokoban {
        Sokoban::from_preset(level, puzzle, 0)
    }

    /// A white-box staged board (no border walls unless the rows say so).
    fn staged(rows: &[&str]) -> Sokoban {
        parse_preset(rows, 0, 0, 0)
    }

    fn legal(g: &Sokoban) -> Vec<u8> {
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        moves
    }

    /// Goal-square count, scanned through the public accessor.
    fn goal_count(g: &Sokoban) -> u8 {
        (0..g.rows() * g.cols()).filter(|&cell| g.is_goal(cell)).count() as u8
    }

    /// Applies direction codes, asserting each step is legal first.
    fn play(g: &mut Sokoban, dirs: &[u8]) {
        for &dir in dirs {
            assert!(g.is_legal(dir), "step {dir} should be legal in {g:?}");
            g.apply(dir);
        }
    }

    #[test]
    fn preset_parsing_counts_walls_goals_boxes_player() {
        for level in 0..3u8 {
            assert_eq!(LEVELS[level as usize].len(), 2, "2 presets per level");
            for puzzle in 0..2u8 {
                let rows = LEVELS[level as usize][puzzle as usize];
                assert!(
                    (5..=7).contains(&rows.len()),
                    "shipped boards are 5–7 rows (level {level} puzzle {puzzle})"
                );
                let (mut want_walls, mut want_goals, mut want_boxes, mut want_players) =
                    (0u32, 0u32, 0u32, 0u32);
                for line in rows.iter() {
                    assert_eq!(line.len(), MAX_W as usize, "preset rows are 8 chars: {line:?}");
                    for ch in line.bytes() {
                        match ch {
                            b'#' => want_walls += 1,
                            b'.' => {
                                want_goals += 1;
                            }
                            b'$' => want_boxes += 1,
                            b'*' => {
                                want_goals += 1;
                                want_boxes += 1;
                            }
                            b'@' => want_players += 1,
                            b'+' => {
                                want_goals += 1;
                                want_players += 1;
                            }
                            b' ' => {}
                            other => panic!("unexpected preset char {:?}", other as char),
                        }
                    }
                }
                let g = preset_game(level, puzzle);
                assert_eq!(g.level(), level);
                assert_eq!(g.puzzle_index(), puzzle);
                assert_eq!(g.rows() as usize, rows.len());
                assert_eq!(g.cols(), MAX_W);
                assert_eq!(want_players, 1, "exactly one player (level {level} puzzle {puzzle})");
                assert_eq!(
                    (0..g.rows() * g.cols()).filter(|&cell| g.is_wall(cell)).count() as u32,
                    want_walls,
                    "wall count (level {level} puzzle {puzzle})"
                );
                assert_eq!(goal_count(&g) as u32, want_goals, "goal count");
                assert_eq!(g.box_count() as u32, want_boxes, "box count");
                assert!(
                    g.box_count() <= goal_count(&g),
                    "no preset ships more boxes than goals (surplus goals allowed)"
                );
                let player = g.player();
                assert!(!g.is_wall(player), "player is not on a wall");
                assert!(!g.has_box(player), "player is not on a box");
                assert_eq!(g.boxes_on_goals(), 0, "no preset starts with a box home");
                assert_eq!(g.outcome(), Outcome::Ongoing, "no preset starts won");
                assert_eq!(g.moves(), 0);
                assert_eq!(g.pushes(), 0);
                assert_eq!(g.seats(), 1);
                assert_eq!(g.to_move(), 0);
            }
        }
    }

    /// BFS over `(player, boxes)` states using legal moves; returns the
    /// shortest solution length in single steps.
    fn bfs_distance(start: &Sokoban) -> Option<u32> {
        fn key(g: &Sokoban) -> (u8, Vec<u8>) {
            (g.player(), g.box_cells())
        }
        let mut seen: HashSet<(u8, Vec<u8>)> = HashSet::from([key(start)]);
        let mut queue: VecDeque<(Sokoban, u32)> = VecDeque::from([(*start, 0)]);
        while let Some((g, dist)) = queue.pop_front() {
            if g.outcome() == Outcome::Won(0) {
                return Some(dist);
            }
            for mv in legal(&g) {
                let mut next = g;
                next.apply(mv);
                if seen.insert(key(&next)) {
                    queue.push_back((next, dist + 1));
                }
            }
        }
        None
    }

    #[test]
    fn every_preset_solvable_by_bfs() {
        // Spec bounds on single steps, by level: Easy ≤4, Medium ≤14,
        // Hard ≤18.
        let bounds = [4u32, 14, 18];
        for level in 0..3u8 {
            for puzzle in 0..2u8 {
                let g = preset_game(level, puzzle);
                let dist = bfs_distance(&g).unwrap_or_else(|| {
                    panic!("preset level {level} puzzle {puzzle} must be solvable")
                });
                assert!(
                    dist <= bounds[level as usize],
                    "preset level {level} puzzle {puzzle}: BFS optimum {dist} exceeds spec bound {}",
                    bounds[level as usize]
                );
                assert!(dist > 0, "no preset starts won");
            }
        }
    }

    #[test]
    fn named_solutions_win_each_preset() {
        const D: u8 = DIR_DOWN;
        const L: u8 = DIR_LEFT;
        const R: u8 = DIR_RIGHT;
        const U: u8 = DIR_UP;
        // Transcribed from the spec's §4 solution lines.
        //
        // Deviation (Medium-1 only): the spec prints `U,L,D, U,L,L,D`, but
        // that line pushes nothing on the shipped preset — the player
        // starts at column 6, two steps left of the first box's column,
        // so the first push needs `U,L,L,D`. The preset above is kept
        // verbatim; the solution below is the BFS-verified line
        // `U,L,L,D, U,L,L,D` (8 steps), which is what the guard asserts.
        let cases: [(u8, u8, &[u8]); 6] = [
            (0, 0, &[R, R, R]),
            (0, 1, &[L, L, L]),
            (1, 0, &[U, R, D, U, R, R, D]),
            (1, 1, &[U, L, L, D, U, L, L, D]),
            (2, 0, &[R, R, R, D, R, D, L, L]),
            (2, 1, &[R, R, R, U, R, U, L, L]),
        ];
        for (level, puzzle, solution) in cases {
            let mut g = preset_game(level, puzzle);
            play(&mut g, solution);
            assert_eq!(
                g.outcome(),
                Outcome::Won(0),
                "level {level} puzzle {puzzle} solution must win"
            );
            assert_eq!(g.boxes_on_goals(), g.box_count(), "every box home");
            assert_eq!(g.moves(), solution.len() as u16, "step count");
        }
    }

    #[test]
    fn walk_into_wall_or_off_grid_is_illegal() {
        // Into a border wall: Easy-0's player starts at column 2, walks
        // left once to column 1, then the border wall at column 0 blocks
        // the next step.
        let mut g = preset_game(0, 0);
        play(&mut g, &[DIR_LEFT]);
        assert_eq!(g.player(), 2 * MAX_W + 1);
        assert!(!g.can_step(DIR_LEFT));
        assert!(!g.is_legal(DIR_LEFT));
        assert!(!legal(&g).contains(&DIR_LEFT));
        assert!(g.move_squares(DIR_LEFT).is_empty(), "no squares for an illegal move");
        let before = g;
        g.apply(DIR_LEFT);
        assert_eq!(g, before, "applying an illegal walk changes nothing");

        // Off the grid: a wall-free staging board, player walks to the
        // left edge and cannot step past it (or off the top after that).
        let mut g = staged(&["        ", " @      ", "        "]);
        play(&mut g, &[DIR_LEFT]);
        assert_eq!(g.player(), MAX_W + 0, "player reached column 0");
        assert!(!g.can_step(DIR_LEFT), "column −1 is off-grid");
        assert!(!g.is_legal(DIR_LEFT));
        let before = g;
        g.apply(DIR_LEFT);
        assert_eq!(g, before);
        play(&mut g, &[DIR_UP]);
        assert!(!g.is_legal(DIR_UP), "row −1 is off-grid");
        assert!(!g.is_legal(4), "direction codes above 3 are never legal");
    }

    #[test]
    fn push_into_wall_box_or_edge_is_illegal() {
        // Box against a wall: push it right until it rests against the
        // border; the next push's far cell is the wall itself.
        let mut g = staged(&["########", "# @ $  #", "#      #", "########"]);
        play(&mut g, &[DIR_RIGHT, DIR_RIGHT, DIR_RIGHT]);
        assert_eq!(g.box_cells(), vec![MAX_W + 6], "box rests against the right wall");
        assert!(!g.can_step(DIR_RIGHT));
        assert!(!g.is_legal(DIR_RIGHT));
        let before = g;
        g.apply(DIR_RIGHT);
        assert_eq!(g, before, "pushing into a wall changes nothing");

        // Two adjacent boxes: no chain pushes — the far cell holds the
        // second box.
        let g = staged(&["########", "# @$$  #", "#      #", "########"]);
        assert!(g.has_box(MAX_W + 3) && g.has_box(MAX_W + 4));
        assert!(!g.can_step(DIR_RIGHT), "the far cell is occupied by the second box");
        assert!(!g.is_legal(DIR_RIGHT));
        assert!(!legal(&g).contains(&DIR_RIGHT));

        // Box at the board edge with no wall: the far cell is off-grid.
        let mut g = staged(&["        ", "     @ $", "        "]);
        play(&mut g, &[DIR_RIGHT]);
        assert_eq!(g.player(), MAX_W + 6, "player stands left of the edge box");
        assert!(!g.can_step(DIR_RIGHT), "the far cell is past the last column");
        assert!(!g.is_legal(DIR_RIGHT));
        let before = g;
        g.apply(DIR_RIGHT);
        assert_eq!(g, before);
    }

    #[test]
    fn push_moves_box_and_player_and_counts_push_not_walk() {
        // Easy-0: player at (2,2), box at (2,4), goal at (2,6).
        let mut g = preset_game(0, 0);
        let start = g.player();
        assert_eq!(g.move_squares(DIR_RIGHT), vec![start, start + 1]);
        // First step is a walk into the empty cell beside the box.
        g.apply(DIR_RIGHT);
        assert_eq!(g.player(), start + 1);
        assert_eq!(g.moves(), 1);
        assert_eq!(g.pushes(), 0, "a walk is not a push");
        assert_eq!(g.box_cells(), vec![start + 2], "the box stayed put");
        // Second step pushes: box and player both advance, pushes += 1.
        g.apply(DIR_RIGHT);
        assert_eq!(g.player(), start + 2);
        assert_eq!(g.box_cells(), vec![start + 3]);
        assert_eq!(g.moves(), 2);
        assert_eq!(g.pushes(), 1);
        assert_eq!(g.box_count(), 1, "pushing relocates a box, never creates one");
    }

    #[test]
    fn box_on_goal_tracking() {
        // Medium-0: push box 1 down onto its goal (0 → 1), then push it
        // off the far side (1 → 0). The second box keeps the game ongoing
        // throughout, so both moves stay legal.
        let mut g = preset_game(1, 0);
        assert_eq!(g.boxes_on_goals(), 0);
        play(&mut g, &[DIR_UP, DIR_RIGHT]);
        assert_eq!(g.boxes_on_goals(), 0, "walking around the box changes nothing");
        g.apply(DIR_DOWN);
        assert_eq!(g.boxes_on_goals(), 1, "pushing onto the goal increments");
        assert_eq!(g.outcome(), Outcome::Ongoing, "one box is still out");
        g.apply(DIR_DOWN);
        assert_eq!(g.boxes_on_goals(), 0, "pushing off the goal decrements");
        assert_eq!(g.pushes(), 2);
        assert_eq!(g.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn win_exactly_when_all_boxes_on_goals() {
        // Easy-0: one push short of the goal is still ongoing; the push
        // onto the goal wins at once and freezes the board.
        let mut g = preset_game(0, 0);
        play(&mut g, &[DIR_RIGHT, DIR_RIGHT]);
        assert_eq!(g.boxes_on_goals(), 0);
        assert_eq!(g.outcome(), Outcome::Ongoing, "box at column 5 is not home yet");
        g.apply(DIR_RIGHT);
        assert_eq!(g.boxes_on_goals(), 1);
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert!(legal(&g).is_empty(), "no moves once won");
        for dir in 0..=3u8 {
            assert!(!g.is_legal(dir), "dir {dir} must be illegal once won");
        }
        let before = g;
        g.apply(DIR_LEFT);
        assert_eq!(g, before, "applying a move after the win is a no-op");

        // Surplus goals (Hard-0: 2 boxes, 3 goals): win with every box
        // home and the far goal still empty — never Lost, never Draw.
        let mut g = preset_game(2, 0);
        assert_eq!(g.box_count(), 2);
        assert_eq!(goal_count(&g), 3);
        play(
            &mut g,
            &[DIR_RIGHT, DIR_RIGHT, DIR_RIGHT, DIR_DOWN, DIR_RIGHT, DIR_DOWN, DIR_LEFT, DIR_LEFT],
        );
        assert_eq!(g.outcome(), Outcome::Won(0), "all boxes home wins despite the empty goal");
        assert_eq!(g.boxes_on_goals(), 2);
        assert_eq!(g.box_cells(), vec![2 * MAX_W + 6, 4 * MAX_W + 3]);
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = preset_game(1, 0);
        for dir in [DIR_UP, DIR_RIGHT, DIR_DOWN, DIR_LEFT] {
            assert_eq!(g.decode_move(g.encode_move(dir)), Some(dir));
        }
        assert_eq!(g.decode_move(4), None);
        assert_eq!(g.decode_move(u32::MAX), None);
        assert!(!g.is_legal(4), "codes above 3 are never legal");
    }

    #[test]
    fn fresh_state_same_level_other_puzzle() {
        for level in 0..3u8 {
            let g = preset_game(level, 0);
            for games_started in 1..20u64 {
                let fresh = g.fresh_state(12345, games_started);
                assert_eq!(fresh.level(), level, "restart keeps the level");
                assert_ne!(
                    fresh.puzzle_index(),
                    g.puzzle_index(),
                    "restart must deal the other preset (games_started {games_started})"
                );
                assert_eq!(fresh.moves(), 0);
                assert_eq!(fresh.pushes(), 0);
                assert_eq!(fresh.outcome(), Outcome::Ongoing);
            }
            // Same parameters, same restart: deterministic.
            let first = g.fresh_state(999, 3);
            let second = g.fresh_state(999, 3);
            assert_eq!(first, second);
        }
    }

    #[test]
    fn constructor_deterministic_per_seed() {
        for level in 0..3u8 {
            for seed in [0u64, 1, 42, DEFAULT_SEED, u64::MAX] {
                assert_eq!(
                    Sokoban::new(seed, level),
                    Sokoban::new(seed, level),
                    "same seed and level, same game"
                );
                let g = Sokoban::new(seed, level);
                assert_eq!(g.level(), level);
                assert!(g.puzzle_index() < 2, "preset index within the level's list");
                assert_eq!(g.moves(), 0);
                assert_eq!(g.pushes(), 0);
                // Exactly one SplitMix64 step is consumed at construction.
                assert_eq!(g.rng_state(), seed.wrapping_add(0x9E37_79B9_7F4A_7C15));
            }
        }
        // Over many seeds both presets of a level are reachable, and the
        // pick depends only on the level-clamped preset list.
        for level in 0..3u8 {
            let seen: HashSet<u8> =
                (0..50u64).map(|s| Sokoban::new(s, level).puzzle_index()).collect();
            assert_eq!(
                seen,
                HashSet::from([0, 1]),
                "level {level} deals both presets over seeds 0..50"
            );
        }
        // Level is clamped to ≤ 2 before picking.
        assert_eq!(Sokoban::new(7, 99), Sokoban::new(7, 2));
        assert_eq!(Sokoban::new(7, 99).level(), 2);
        assert_eq!(Sokoban::default(), Sokoban::new(DEFAULT_SEED, 1));
    }
}
