//! Backgammon for two seats.
//!
//! # Board and direction
//! Points are numbered `0..24` in one fixed direction around the board:
//! - Seat 0 owns points with a positive count. Its checkers move toward
//!   decreasing point numbers (23 -> ... -> 0) and bear off past point 0.
//! - Seat 1 owns points with a negative count. Its checkers move toward
//!   increasing point numbers (0 -> ... -> 23) and bear off past point 23.
//!
//! Point 0 is therefore seat 0's 1-point and point 23 is its 24-point;
//! seat 1's home board is points 18..24 and seat 0's is points 0..6.
//! The standard starting position is:
//! seat 0: two on 23, five on 12, three on 7, five on 5;
//! seat 1 (mirrored): two on 0, five on 11, three on 16, five on 18.
//! Each seat starts with a pip count of 167.
//!
//! # Moves and dice
//! [`BackgammonMove::Roll`] (code 0) is the explicit first move of a turn.
//! It draws two dice from the SplitMix64 state carried in the game (the
//! same state-carried RNG pattern as Pig), so replaying a move log from the
//! initial position reproduces the same dice. Doubles grant four moves of
//! the rolled value. Each checker move consumes exactly one die.
//!
//! A checker move is [`BackgammonMove::Checker`]. Its code is
//! `(from + 1) * 32 + (to + 1)`, where `from` is a point `0..24` or
//! [`BAR`] (24) and `to` is a point `0..24` or [`OFF`] (24, borne off).
//! Landing on a single opponent checker (a blot) sends it to the bar.
//! A point with two or more opponent checkers is blocked. Checkers on the
//! bar must enter before any other checker moves: seat 0 enters on point
//! `24 - die`, seat 1 on point `die - 1`.
//!
//! Bearing off is legal only when all of the seat's checkers are in its
//! home board. An exact roll bears off from the point at that distance;
//! a higher roll may bear off from a point only when no own checker sits
//! on a higher home-board point (for seat 0, a point with a larger index;
//! for seat 1, a point with a smaller index). When a bear-off move can be
//! played with more than one remaining die (an exact die and a higher
//! die, or two higher dice), the smallest sufficient die is consumed —
//! the move code does not name the die, so this is the canonical choice
//! both the UI and the AI agree on.
//!
//! # Turn flow
//! If a roll offers no legal checker move, the turn passes inside the
//! roll itself. After a checker move, if no die remains or no remaining
//! die can move a checker, the rest of the turn is forfeited and the turn
//! passes. Passing is never a move in the log. The game has no doubling
//! cube; the first seat to bear off all 15 checkers wins.
//!
//! The standard "use your roll" rule is enforced move by move: a checker
//! move is legal only when it starts a sequence that uses as many of the
//! remaining dice as any legal sequence (all of them, whenever possible);
//! when the dice cannot all be used and exactly two different dice remain,
//! only moves using the higher die are legal (when one exists). With
//! doubles this means playing as many of the four numbers as possible.

use crate::ai::pick;
use crate::rng::{GameRng, derive_seed};
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};

/// Number of points on the board.
pub const POINTS: u8 = 24;
/// `from` value for a checker entering from the bar.
pub const BAR: u8 = 24;
/// `to` value for a checker borne off the board.
pub const OFF: u8 = 24;
/// Checkers per seat.
pub const CHECKERS_PER_SEAT: u8 = 15;
/// Fixed seed for [`Backgammon::new`]: games constructed without an explicit
/// seed (tests, defaults) still get a deterministic dice stream.
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

/// One Backgammon move: rolling the dice, or moving one checker.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub enum BackgammonMove {
    /// Roll two dice (four moves on doubles). Only legal at the start of a
    /// turn, when no dice are pending. Code 0.
    Roll,
    /// Move one checker. `from` is a point `0..24` or [`BAR`]; `to` is a
    /// point `0..24` or [`OFF`].
    Checker { from: u8, to: u8 },
}

impl BackgammonMove {
    /// The roll move (see [`BackgammonMove::Roll`]).
    pub const fn roll_now() -> Self {
        Self::Roll
    }

    /// A checker move from `from` (point or [`BAR`]) to `to` (point or [`OFF`]).
    pub const fn checker(from: u8, to: u8) -> Self {
        Self::Checker { from, to }
    }

    pub const fn is_roll(self) -> bool {
        matches!(self, Self::Roll)
    }

    /// Source point of a checker move, or `None` for a roll.
    pub const fn from_square(self) -> Option<u8> {
        match self {
            Self::Roll => None,
            Self::Checker { from, .. } => Some(from),
        }
    }

    /// Destination point of a checker move (`None` for a roll, [`OFF`] when
    /// borne off), or `None` for a roll.
    pub const fn to_square(self) -> Option<u8> {
        match self {
            Self::Roll => None,
            Self::Checker { to, .. } => Some(to),
        }
    }

    /// The move code: 0 for a roll, `(from + 1) * 32 + (to + 1)` otherwise.
    pub const fn code(self) -> u32 {
        match self {
            Self::Roll => 0,
            Self::Checker { from, to } => (from as u32 + 1) * 32 + (to as u32 + 1),
        }
    }
}

/// A Backgammon position. The state-carried `rng_state` makes dice rolls
/// replayable from the move log, as in Pig.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub struct Backgammon {
    /// Signed checker counts per point: `+n` seat 0, `-n` seat 1, 0 empty.
    points: [i8; 24],
    /// Checkers on the bar, by seat.
    bar: [u8; 2],
    /// Checkers borne off, by seat.
    borne_off: [u8; 2],
    /// Remaining dice moves this turn (at most four, on doubles).
    dice: [u8; 4],
    dice_len: u8,
    /// SplitMix64 state for rolling; advanced on every roll.
    rng_state: u64,
    to_move: Seat,
    /// Code of the most recent checker move, for highlighting. Rolls leave
    /// it unchanged; `None` before the first checker move.
    last_move: Option<u16>,
}

impl Default for Backgammon {
    fn default() -> Self {
        Self::new()
    }
}

impl Backgammon {
    /// New game with the fixed [`DEFAULT_SEED`] dice stream.
    pub fn new() -> Self {
        Self::with_seed(DEFAULT_SEED)
    }

    /// New game (2 seats) whose dice stream starts from `seed`.
    pub fn with_seed(seed: u64) -> Self {
        let mut points = [0i8; 24];
        // Seat 0 (positive): 2 on 23, 5 on 12, 3 on 7, 5 on 5.
        points[23] = 2;
        points[12] = 5;
        points[7] = 3;
        points[5] = 5;
        // Seat 1 (negative), mirrored (point i <-> 23 - i).
        points[0] = -2;
        points[11] = -5;
        points[16] = -3;
        points[18] = -5;
        Self {
            points,
            bar: [0, 0],
            borne_off: [0, 0],
            dice: [0; 4],
            dice_len: 0,
            rng_state: seed,
            to_move: 0,
            last_move: None,
        }
    }

    /// New game for `n_seats` players. Backgammon is a two-player game, so
    /// this asserts `n_seats == 2` and otherwise behaves like [`Backgammon::new`].
    pub fn new_with_seats(n_seats: u8) -> Self {
        assert_eq!(n_seats, 2, "backgammon needs exactly 2 players");
        Self::new()
    }

    /// Signed checker counts for all 24 points, index = point.
    pub fn points(&self) -> [i8; 24] {
        self.points
    }

    /// Signed checker count on one point (0 for an out-of-range point).
    pub fn point(&self, point: u8) -> i8 {
        if point < POINTS { self.points[point as usize] } else { 0 }
    }

    /// Checkers on the bar by seat: `[seat 0, seat 1]`.
    pub fn bar(&self) -> [u8; 2] {
        self.bar
    }

    /// Checkers borne off by seat: `[seat 0, seat 1]`.
    pub fn borne_off(&self) -> [u8; 2] {
        self.borne_off
    }

    /// Checkers borne off by one seat.
    pub fn borne_off_count(&self, seat: Seat) -> u8 {
        self.borne_off[seat as usize]
    }

    /// Remaining dice moves this turn, in rolled order. Empty between turns.
    pub fn dice(&self) -> &[u8] {
        &self.dice[..self.dice_len as usize]
    }

    /// True while rolled dice are waiting to be played.
    pub fn roll_pending(&self) -> bool {
        self.dice_len > 0 && !self.outcome().is_over()
    }

    /// Current dice RNG state (the state the next roll advances from).
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }

    /// Code of the most recent checker move, or `None` before the first.
    pub fn last_move(&self) -> Option<u16> {
        self.last_move
    }

    /// Total checkers belonging to `seat` (points + bar + borne off).
    pub fn checker_count(&self, seat: Seat) -> u8 {
        self.bar[seat as usize]
            + self.borne_off[seat as usize]
            + self.points.iter().enumerate().map(|(i, _)| own_on(&self.points, seat, i)).sum::<u8>()
    }

    /// Pip count of `seat`: checkers to bear off, bar checkers counting 25.
    /// Both seats start at 167.
    pub fn pip_count(&self, seat: Seat) -> u16 {
        let mut pips = self.bar[seat as usize] as u32 * 25;
        for (i, _) in self.points.iter().enumerate() {
            let distance = if seat == 0 { i as u32 + 1 } else { 24 - i as u32 };
            pips += own_on(&self.points, seat, i) as u32 * distance;
        }
        pips as u16
    }

    /// Next SplitMix64 output, as in Pig (same finaliser as
    /// `crate::rng::derive_seed`).
    fn next_u64(&mut self) -> u64 {
        self.rng_state = self.rng_state.wrapping_add(0x9E37_79B9_7F4A_7C15);
        let mut z = self.rng_state;
        z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
        z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
        z ^ (z >> 31)
    }

    fn next_die(&mut self) -> u8 {
        1 + (self.next_u64() % 6) as u8
    }

    fn pass_turn(&mut self) {
        self.dice = [0; 4];
        self.dice_len = 0;
        self.to_move = 1 - self.to_move;
    }

    fn has_checker_move(&self, seat: Seat) -> bool {
        !checker_moves(&self.points, &self.bar, seat, self.dice()).is_empty()
    }

    /// The die a checker move consumes, without removing it: the exact
    /// distance for a point-to-point move, and for a bear-off the exact
    /// die if present otherwise the smallest sufficient die.
    fn die_for_move(&self, seat: Seat, mv: BackgammonMove) -> Option<u8> {
        let BackgammonMove::Checker { from, to } = mv else {
            return None;
        };
        let remaining = self.dice();
        if from == BAR {
            if to >= POINTS {
                return None;
            }
            // The die is the entry distance; recover it from the target.
            let die = if seat == 0 { 24 - to } else { to + 1 };
            if (1..=6).contains(&die) && remaining.contains(&die) { Some(die) } else { None }
        } else if to == OFF {
            let distance = distance_of(seat, from);
            if remaining.contains(&distance) {
                Some(distance)
            } else {
                remaining.iter().copied().filter(|&d| d >= distance).min()
            }
        } else {
            let die = from.abs_diff(to);
            if (1..=6).contains(&die) && remaining.contains(&die) { Some(die) } else { None }
        }
    }

    fn take_die(&mut self, die: u8) -> bool {
        let len = self.dice_len as usize;
        let Some(pos) = self.dice[..len].iter().position(|&d| d == die) else {
            return false;
        };
        for i in pos..len - 1 {
            self.dice[i] = self.dice[i + 1];
        }
        self.dice_len -= 1;
        self.dice[self.dice_len as usize] = 0;
        true
    }

    /// Whether `mv` could be played by spending die `die` (one of the
    /// remaining dice). A bear-off may spend any remaining die that
    /// `can_bear_off` allows; other moves spend their exact distance.
    fn move_can_consume(&self, seat: Seat, mv: BackgammonMove, die: u8) -> bool {
        let BackgammonMove::Checker { from, to } = mv else {
            return false;
        };
        if !self.dice().contains(&die) {
            return false;
        }
        if from == BAR {
            to < POINTS && if seat == 0 { 24 - to } else { to + 1 } == die
        } else if to == OFF {
            from < POINTS && can_bear_off(&self.points, seat, from, die)
        } else {
            from < POINTS && to < POINTS && from.abs_diff(to) == die
        }
    }

    /// Most checker moves `seat` can still make from this position with
    /// the pending dice, searching raw (unfiltered) moves. Uses
    /// `apply_raw`, so no legality re-check (and no recursion into the
    /// filter itself) happens inside the search.
    fn max_moves_from_here(&self, seat: Seat) -> u8 {
        if self.outcome().is_over() || self.dice_len == 0 {
            return 0;
        }
        let moves = checker_moves(&self.points, &self.bar, seat, self.dice());
        let cap = self.dice_len;
        let mut best = 0u8;
        for mv in moves {
            let mut next = *self;
            next.apply_raw(mv);
            let total = 1 + if next.outcome().is_over() || next.to_move != seat {
                0
            } else {
                next.max_moves_from_here(seat)
            };
            best = best.max(total);
            if best >= cap {
                break;
            }
        }
        best
    }

    /// Every legal checker move for the seat to move under the standard
    /// "use your roll" rule (see the module docs): only moves that start
    /// a longest possible sequence of the remaining dice, further
    /// restricted to the higher die when two different dice remain but
    /// cannot both be used.
    fn legal_checker_moves(&self) -> Vec<BackgammonMove> {
        let seat = self.to_move;
        let raw = checker_moves(&self.points, &self.bar, seat, self.dice());
        if self.dice_len < 2 || raw.len() <= 1 {
            return raw;
        }
        let mut totals = Vec::with_capacity(raw.len());
        for &mv in &raw {
            let mut next = *self;
            next.apply_raw(mv);
            let follow = if next.outcome().is_over() || next.to_move != seat {
                0
            } else {
                next.max_moves_from_here(seat)
            };
            totals.push(1 + follow);
        }
        let max = *totals.iter().max().expect("raw moves are non-empty here");
        let mut out: Vec<BackgammonMove> = raw
            .iter()
            .copied()
            .zip(totals.iter())
            .filter(|&(_, t)| *t == max)
            .map(|(mv, _)| mv)
            .collect();
        if max < self.dice_len && self.dice_len == 2 {
            let dice = self.dice();
            if dice[0] != dice[1] {
                let higher = dice[0].max(dice[1]);
                let with_higher: Vec<BackgammonMove> = out
                    .iter()
                    .copied()
                    .filter(|&mv| self.move_can_consume(seat, mv, higher))
                    .collect();
                if !with_higher.is_empty() {
                    out = with_higher;
                }
            }
        }
        out
    }

    /// Plays `mv` without a legality check (the caller has checked it, or
    /// generated it as a raw checker move). Split out so the longest-
    /// sequence search in `legal_checker_moves` does not re-enter
    /// `is_legal` (and thus the filter) for every simulated move.
    fn apply_raw(&mut self, mv: BackgammonMove) {
        if self.outcome().is_over() {
            return;
        }
        match mv {
            BackgammonMove::Roll => {
                if self.dice_len != 0 {
                    return;
                }
                let d1 = self.next_die();
                let d2 = self.next_die();
                if d1 == d2 {
                    self.dice = [d1, d1, d1, d1];
                    self.dice_len = 4;
                } else {
                    self.dice = [d1, d2, 0, 0];
                    self.dice_len = 2;
                }
                // A roll that cannot move anything passes at once.
                if !self.has_checker_move(self.to_move) {
                    self.pass_turn();
                }
            }
            BackgammonMove::Checker { from, to } => {
                let mover = self.to_move;
                if from != BAR && from >= POINTS {
                    return;
                }
                if to != OFF && to >= POINTS {
                    return;
                }
                let Some(die) = self.die_for_move(mover, mv) else {
                    return;
                };
                let s = sign(mover);
                if from == BAR {
                    if self.bar[mover as usize] == 0 {
                        return;
                    }
                    self.bar[mover as usize] -= 1;
                } else if from < POINTS {
                    if own_on(&self.points, mover, from as usize) == 0 {
                        return;
                    }
                    self.points[from as usize] -= s;
                } else {
                    return;
                }
                if to == OFF {
                    self.borne_off[mover as usize] += 1;
                } else if to < POINTS {
                    let opp = 1 - mover;
                    if self.points[to as usize] == -s {
                        // Hit a blot: it goes to the bar.
                        self.points[to as usize] = s;
                        self.bar[opp as usize] += 1;
                    } else {
                        self.points[to as usize] += s;
                    }
                } else {
                    return;
                }
                debug_assert!(self.take_die(die), "die {die} for {mv:?} must remain");
                self.last_move = Some(mv.code() as u16);

                if self.borne_off[mover as usize] >= CHECKERS_PER_SEAT {
                    // Game won: `to_move` stays on the winner and no dice
                    // remain to play.
                    self.dice = [0; 4];
                    self.dice_len = 0;
                    return;
                }
                if self.dice_len == 0 || !self.has_checker_move(mover) {
                    self.pass_turn();
                }
            }
        }
    }
}

/// Sign of a seat's checkers on the points array.
fn sign(seat: Seat) -> i8 {
    if seat == 0 { 1 } else { -1 }
}

/// `seat`'s checker count on point `idx`.
fn own_on(points: &[i8; 24], seat: Seat, idx: usize) -> u8 {
    let v = points[idx];
    if seat == 0 { v.max(0) as u8 } else { (-v).max(0) as u8 }
}

/// The opponent of `seat`'s checker count on point `idx`.
fn opp_on(points: &[i8; 24], seat: Seat, idx: usize) -> u8 {
    own_on(points, 1 - seat, idx)
}

/// Distance from point `from` to bearing off for `seat`.
fn distance_of(seat: Seat, from: u8) -> u8 {
    if seat == 0 { from + 1 } else { 24 - from }
}

/// Point a bar checker of `seat` enters on with rolled `die`.
fn entry_point(seat: Seat, die: u8) -> u8 {
    if seat == 0 { 24 - die } else { die - 1 }
}

/// True when every checker of `seat` is in its home board (and none on
/// the bar), the precondition for bearing off.
fn all_in_home(points: &[i8; 24], bar: &[u8; 2], seat: Seat) -> bool {
    if bar[seat as usize] > 0 {
        return false;
    }
    if seat == 0 {
        (6..24).all(|i| own_on(points, seat, i) == 0)
    } else {
        (0..18).all(|i| own_on(points, seat, i) == 0)
    }
}

/// True when `die` may bear a checker off `from`: the roll is exact, or
/// higher than the distance and no own checker occupies a higher
/// home-board point.
fn can_bear_off(points: &[i8; 24], seat: Seat, from: u8, die: u8) -> bool {
    let distance = distance_of(seat, from);
    if die == distance {
        return true;
    }
    if die < distance {
        return false;
    }
    // Overshoot: only from the highest occupied home point.
    if seat == 0 {
        ((from as usize + 1)..6).all(|i| own_on(points, seat, i) == 0)
    } else {
        (18..from as usize).all(|i| own_on(points, seat, i) == 0)
    }
}

fn push_unique(out: &mut Vec<BackgammonMove>, mv: BackgammonMove) {
    if !out.contains(&mv) {
        out.push(mv);
    }
}

/// Every legal checker move of `seat` for the given remaining dice:
/// bar entries only while on the bar, otherwise per-die point moves and
/// bear-offs. Duplicate dice never duplicate a move.
fn checker_moves(points: &[i8; 24], bar: &[u8; 2], seat: Seat, dice: &[u8]) -> Vec<BackgammonMove> {
    let mut out = Vec::new();
    // Distinct die values, in rolled order.
    let mut distinct = [0u8; 4];
    let mut distinct_len = 0usize;
    for &die in dice {
        if !(1..=6).contains(&die) {
            continue;
        }
        if !distinct[..distinct_len].contains(&die) {
            distinct[distinct_len] = die;
            distinct_len += 1;
        }
    }
    let distinct = &distinct[..distinct_len];

    if bar[seat as usize] > 0 {
        for &die in distinct {
            let to = entry_point(seat, die);
            if opp_on(points, seat, to as usize) < 2 {
                push_unique(&mut out, BackgammonMove::Checker { from: BAR, to });
            }
        }
        return out;
    }

    let bearable = all_in_home(points, bar, seat);
    for from in 0..POINTS {
        if own_on(points, seat, from as usize) == 0 {
            continue;
        }
        for &die in distinct {
            let dest: i32 =
                if seat == 0 { from as i32 - die as i32 } else { from as i32 + die as i32 };
            if (0..24).contains(&dest) {
                let to = dest as u8;
                if opp_on(points, seat, to as usize) < 2 {
                    push_unique(&mut out, BackgammonMove::Checker { from, to });
                }
            } else if bearable && can_bear_off(points, seat, from, die) {
                push_unique(&mut out, BackgammonMove::Checker { from, to: OFF });
            }
        }
    }
    out
}

impl Rules for Backgammon {
    type Move = BackgammonMove;

    fn seats(&self) -> u8 {
        2
    }

    fn to_move(&self) -> Seat {
        self.to_move
    }

    fn legal_moves(&self, out: &mut Vec<BackgammonMove>) {
        if self.outcome().is_over() {
            return;
        }
        if self.dice_len == 0 {
            out.push(BackgammonMove::Roll);
            return;
        }
        out.extend(self.legal_checker_moves());
    }

    fn apply(&mut self, mv: BackgammonMove) {
        debug_assert!(self.is_legal(mv), "illegal backgammon move {mv:?} in {self:?}");
        self.apply_raw(mv);
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // As in Pig: restarts mix the restart count in so the same dice
        // stream is not replayed.
        if games_started == 0 {
            Self::with_seed(seed)
        } else {
            Self::with_seed(derive_seed(seed, games_started))
        }
    }

    fn outcome(&self) -> Outcome {
        if self.borne_off[0] >= CHECKERS_PER_SEAT {
            Outcome::Won(0)
        } else if self.borne_off[1] >= CHECKERS_PER_SEAT {
            Outcome::Won(1)
        } else {
            Outcome::Ongoing
        }
    }

    fn is_legal(&self, mv: BackgammonMove) -> bool {
        if self.outcome().is_over() {
            return false;
        }
        match mv {
            BackgammonMove::Roll => self.dice_len == 0,
            BackgammonMove::Checker { .. } => {
                self.dice_len > 0 && self.legal_checker_moves().contains(&mv)
            }
        }
    }

    fn move_squares(&self, mv: BackgammonMove) -> Vec<u8> {
        match mv {
            BackgammonMove::Roll => Vec::new(),
            // `from` may be BAR (24) and `to` may be OFF (24).
            BackgammonMove::Checker { from, to } => vec![from, to],
        }
    }

    fn encode_move(&self, mv: BackgammonMove) -> u32 {
        mv.code()
    }

    fn decode_move(&self, code: u32) -> Option<BackgammonMove> {
        if code == 0 {
            return Some(BackgammonMove::Roll);
        }
        let from_plus = code / 32;
        let to_plus = code % 32;
        if from_plus == 0 || to_plus == 0 || from_plus > 25 || to_plus > 25 {
            return None;
        }
        Some(BackgammonMove::Checker { from: (from_plus - 1) as u8, to: (to_plus - 1) as u8 })
    }
}

// ---------------------------------------------------------------------------
// AI
// ---------------------------------------------------------------------------

/// Picks a move for the seat to move, or `None` if there are no legal moves.
///
/// Easy plays a uniformly random legal move (including the roll). Medium
/// and Hard are 1-ply: each legal checker move is applied and the result
/// scored from the mover's point of view by pip difference, borne-off
/// progress, bar checkers, made points (home-board points and anchors —
/// made points in the opponent's home board — count extra) and exposed
/// blots. Hard weighs the same terms more heavily and penalises blots an
/// opponent checker can hit within one roll much more strongly.
pub fn choose_move(
    game: &Backgammon,
    difficulty: Difficulty,
    rng: &mut GameRng,
) -> Option<BackgammonMove> {
    let mut legal = Vec::new();
    game.legal_moves(&mut legal);
    if legal.is_empty() {
        return None;
    }
    if legal.len() == 1 {
        return Some(legal[0]);
    }
    match difficulty {
        Difficulty::Easy => Some(pick(rng, &legal)),
        Difficulty::Medium | Difficulty::Hard => {
            let hard = difficulty == Difficulty::Hard;
            let seat = game.to_move;
            let mut best_score = i32::MIN;
            let mut best: Vec<BackgammonMove> = Vec::new();
            for mv in legal {
                if mv.is_roll() {
                    // The roll is the only move available then; the
                    // len == 1 case above handles it, so this is a guard.
                    return Some(mv);
                }
                let mut next = *game;
                next.apply(mv);
                let score = evaluate_for(&next, seat, hard);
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

impl AiPlayer for Backgammon {
    fn choose_move(&self, difficulty: Difficulty, rng: &mut GameRng) -> BackgammonMove {
        choose_move(self, difficulty, rng).unwrap_or(BackgammonMove::Roll)
    }
}

fn in_home(seat: Seat, point: usize) -> bool {
    if seat == 0 { point < 6 } else { point >= 18 }
}

/// Static features of one seat in a position (higher is better for `seat`).
fn side_score(game: &Backgammon, seat: Seat, hard: bool) -> i32 {
    let pip_weight = if hard { 12 } else { 10 };
    let borne_weight = if hard { 90 } else { 70 };
    let bar_weight = if hard { 150 } else { 120 };
    let made_weight = if hard { 18 } else { 14 };
    let home_weight = if hard { 10 } else { 6 };
    let anchor_weight = if hard { 16 } else { 0 };

    let mut score = -(game.pip_count(seat) as i32) * pip_weight
        + game.borne_off[seat as usize] as i32 * borne_weight
        - game.bar[seat as usize] as i32 * bar_weight;

    // Made points, anchors and blots.
    let mut run = 0i32;
    for point in 0..24 {
        let own = own_on(&game.points, seat, point) as i32;
        if own >= 2 {
            score += made_weight;
            if in_home(seat, point) {
                score += home_weight;
            } else if (seat == 0 && point >= 18) || (seat == 1 && point < 6) {
                // A made point in the opponent's home board is an anchor.
                score += anchor_weight;
            }
            run += 1;
            if run >= 3 {
                score += run * 2;
            }
        } else {
            run = 0;
            if own == 1 {
                score -= blot_penalty(game, seat, point, hard);
            }
        }
    }
    score
}

fn blot_penalty(game: &Backgammon, seat: Seat, point: usize, hard: bool) -> i32 {
    if !hard {
        return 8;
    }
    // An opponent checker within one roll behind the blot can hit it.
    let exposed = if seat == 0 {
        (point.saturating_sub(6)..point).any(|j| opp_on(&game.points, seat, j) > 0)
    } else {
        (point + 1..=(point + 6).min(23)).any(|j| opp_on(&game.points, seat, j) > 0)
    };
    if exposed { 35 } else { 10 }
}

/// Score of `next` from `seat`'s point of view after `seat` has moved.
fn evaluate_for(next: &Backgammon, seat: Seat, hard: bool) -> i32 {
    let opp = 1 - seat;
    match next.outcome() {
        Outcome::Won(winner) => {
            let sign = if winner == seat { 1 } else { -1 };
            sign * 1_000_000
        }
        Outcome::Lost(loser) => {
            let sign = if loser == seat { -1 } else { 1 };
            sign * 1_000_000
        }
        Outcome::Draw => 0,
        Outcome::Ongoing => side_score(next, seat, hard) - side_score(next, opp, hard),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::rng::seeded;
    use crate::session::{SeatKind, Session};

    fn legal(g: &Backgammon) -> Vec<BackgammonMove> {
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        moves
    }

    /// An empty board with the given seat to move and dice pending.
    fn blank(to_move: Seat, dice: &[u8]) -> Backgammon {
        let mut g = Backgammon::with_seed(123);
        g.points = [0; 24];
        g.bar = [0, 0];
        g.borne_off = [0, 0];
        g.dice = [0; 4];
        g.dice_len = dice.len() as u8;
        for (i, &d) in dice.iter().enumerate() {
            g.dice[i] = d;
        }
        g.to_move = to_move;
        g.last_move = None;
        g
    }

    fn seed_for_roll(first: u8, second: u8) -> u64 {
        (0..100_000u64)
            .find(|&seed| {
                let mut g = Backgammon::with_seed(seed);
                g.apply(BackgammonMove::Roll);
                g.dice() == [first, second]
            })
            .expect("some seed rolls the wanted pair first")
    }

    #[test]
    fn starting_position_counts_and_pips() {
        let g = Backgammon::new();
        assert_eq!(g.seats(), 2);
        assert_eq!(g.to_move(), 0);
        assert_eq!(legal(&g), vec![BackgammonMove::Roll]);
        assert_eq!(g.point(23), 2);
        assert_eq!(g.point(12), 5);
        assert_eq!(g.point(7), 3);
        assert_eq!(g.point(5), 5);
        assert_eq!(g.point(0), -2);
        assert_eq!(g.point(11), -5);
        assert_eq!(g.point(16), -3);
        assert_eq!(g.point(18), -5);
        let positive: i32 = g.points().iter().filter(|&&p| p > 0).map(|&p| p as i32).sum();
        let negative: i32 = g.points().iter().filter(|&&p| p < 0).map(|&p| -(p as i32)).sum();
        assert_eq!(positive, 15);
        assert_eq!(negative, 15);
        assert_eq!(g.checker_count(0), 15);
        assert_eq!(g.checker_count(1), 15);
        assert_eq!(g.bar(), [0, 0]);
        assert_eq!(g.borne_off(), [0, 0]);
        assert!(g.dice().is_empty());
        assert_eq!(g.last_move(), None);
        assert_eq!(g.pip_count(0), 167);
        assert_eq!(g.pip_count(1), 167);
        assert_eq!(g.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn dice_generation_is_deterministic_and_doubles_are_four_moves() {
        let seed = seed_for_roll(2, 5);
        let mut a = Backgammon::with_seed(seed);
        let mut b = Backgammon::with_seed(seed);
        a.apply(BackgammonMove::Roll);
        b.apply(BackgammonMove::Roll);
        assert_eq!(a.dice(), [2, 5]);
        assert_eq!(a, b, "same seed must roll the same dice");
        assert_eq!(a.to_move(), 0);

        // Find a doubles seed rather than hard-coding one.
        let double_seed = (0..100_000u64)
            .find(|&s| {
                let mut g = Backgammon::with_seed(s);
                g.apply(BackgammonMove::Roll);
                g.dice().len() == 4 && g.dice().iter().all(|&d| d == g.dice()[0])
            })
            .expect("some seed rolls doubles first");
        let face = {
            let mut g = Backgammon::with_seed(double_seed);
            g.apply(BackgammonMove::Roll);
            g.dice()[0]
        };
        let mut g = Backgammon::with_seed(double_seed);
        g.apply(BackgammonMove::Roll);
        assert_eq!(g.dice(), [face, face, face, face]);
        let first = legal(&g)
            .into_iter()
            .find(|m| !m.is_roll())
            .expect("a doubles roll on the opening still moves");
        g.apply(first);
        assert_eq!(g.dice().len(), 3, "one checker move consumes one die");
        assert!(g.dice().iter().all(|&d| d == face));
        assert_eq!(g.to_move(), 0, "remaining doubles keep the turn");
    }

    #[test]
    fn bar_entry_is_forced_and_limited_to_the_entry_points() {
        // Seat 0 on the bar with die 3 must enter on 24 - 3 = 21, and may
        // not move its point checkers instead.
        let mut g = blank(0, &[3, 6]);
        g.bar[0] = 1;
        g.points[10] = 2;
        let moves = legal(&g);
        assert!(moves.contains(&BackgammonMove::Checker { from: BAR, to: 21 }));
        assert!(moves.contains(&BackgammonMove::Checker { from: BAR, to: 18 }));
        assert!(
            moves.iter().all(|m| m.from_square() == Some(BAR)),
            "bar checkers must enter first, got {moves:?}"
        );

        // Entry onto a point held by two opponent checkers is blocked.
        g.points[21] = -2;
        let moves = legal(&g);
        assert!(!moves.contains(&BackgammonMove::Checker { from: BAR, to: 21 }));
        assert!(moves.contains(&BackgammonMove::Checker { from: BAR, to: 18 }));

        // Seat 1 enters on die - 1.
        let mut g = blank(1, &[4]);
        g.bar[1] = 1;
        g.points[10] = -2;
        assert_eq!(legal(&g), vec![BackgammonMove::Checker { from: BAR, to: 3 }]);
    }

    #[test]
    fn hitting_a_blot_sends_it_to_the_bar() {
        let mut g = blank(0, &[3, 5]);
        g.points[10] = 1;
        g.points[7] = -1;
        let hit = BackgammonMove::Checker { from: 10, to: 7 };
        assert!(g.is_legal(hit));
        g.apply(hit);
        assert_eq!(g.point(7), 1);
        assert_eq!(g.point(10), 0);
        assert_eq!(g.bar(), [0, 1]);
        assert_eq!(g.dice(), [5], "the other die remains");
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.last_move(), Some(hit.code() as u16));

        // Two opponent checkers block the point instead of being hit.
        let mut g = blank(0, &[3]);
        g.points[10] = 1;
        g.points[7] = -2;
        assert!(!g.is_legal(hit));
    }

    #[test]
    fn bear_off_legality_exact_higher_and_restrictions() {
        // Exact roll bears off; an overshoot from a lower point is illegal
        // while a higher home point is occupied.
        let mut g = blank(0, &[3]);
        g.points[2] = 1;
        g.points[0] = 1;
        g.borne_off = [13, 0];
        assert!(g.is_legal(BackgammonMove::Checker { from: 2, to: OFF }));
        assert!(!g.is_legal(BackgammonMove::Checker { from: 0, to: OFF }));

        // A higher roll bears off the highest occupied point.
        let mut g = blank(0, &[4]);
        g.points[1] = 1;
        assert!(g.is_legal(BackgammonMove::Checker { from: 1, to: OFF }));

        // ...but not from a lower point while a higher one is occupied.
        let mut g = blank(0, &[4]);
        g.points[5] = 1;
        g.points[1] = 1;
        assert!(!g.is_legal(BackgammonMove::Checker { from: 1, to: OFF }));
        assert!(g.is_legal(BackgammonMove::Checker { from: 5, to: 1 }));

        // No bearing off while a checker is outside the home board.
        let mut g = blank(0, &[4]);
        g.points[10] = 1;
        g.points[1] = 1;
        assert!(!g.is_legal(BackgammonMove::Checker { from: 1, to: OFF }));
        assert!(g.is_legal(BackgammonMove::Checker { from: 10, to: 6 }));

        // No bearing off while a checker is on the bar (entry only).
        let mut g = blank(0, &[4]);
        g.bar[0] = 1;
        g.points[1] = 1;
        assert!(!g.is_legal(BackgammonMove::Checker { from: 1, to: OFF }));

        // Seat 1 mirror: point 22 has distance 2, a 4 bears it off unless
        // the lower home point 18 is occupied.
        let mut g = blank(1, &[4]);
        g.points[22] = -1;
        assert!(g.is_legal(BackgammonMove::Checker { from: 22, to: OFF }));
        g.points[18] = -1;
        assert!(!g.is_legal(BackgammonMove::Checker { from: 22, to: OFF }));
    }

    #[test]
    fn higher_die_must_be_played_when_both_cannot_be_played() {
        // One checker on 12, dice 2 and 5, point 5 blocked by two opponent
        // checkers. Either first move strands the other die (12->10->5 and
        // 12->7->5 are both blocked), so standard rules force the higher
        // die first: 12 -> 7 is the only legal move.
        let mut g = blank(0, &[2, 5]);
        g.points[12] = 1;
        g.points[5] = -2;
        assert_eq!(legal(&g), vec![BackgammonMove::Checker { from: 12, to: 7 }]);
        assert!(!g.is_legal(BackgammonMove::Checker { from: 12, to: 10 }));
        assert!(g.is_legal(BackgammonMove::Checker { from: 12, to: 7 }));
    }

    #[test]
    fn both_dice_must_be_used_when_a_sequence_uses_both() {
        // Checkers on 10 and 6, dice 2 and 6, points 2 and 0 blocked.
        // 10 -> 8 (die 2) strands the 6 (8 -> 2 and 6 -> 0 are blocked),
        // while 10 -> 4 (die 6) then 6 -> 4 uses both dice. The stranded
        // first move is illegal; both-dice sequences are the legal ones.
        let mut g = blank(0, &[2, 6]);
        g.points[10] = 1;
        g.points[6] = 1;
        g.points[2] = -2;
        g.points[0] = -2;
        assert!(!g.is_legal(BackgammonMove::Checker { from: 10, to: 8 }));
        assert!(!legal(&g).contains(&BackgammonMove::Checker { from: 10, to: 8 }));
        assert!(g.is_legal(BackgammonMove::Checker { from: 10, to: 4 }));
    }

    #[test]
    fn no_move_passes_on_the_roll_and_mid_turn() {
        // Seat 0's only checker is on the bar and every entry point
        // (18..24) is held by two seat-1 checkers: the roll passes.
        let mut g = blank(0, &[]);
        g.bar[0] = 1;
        for p in 18..24 {
            g.points[p] = -2;
        }
        g.apply(BackgammonMove::Roll);
        assert_eq!(g.to_move(), 1);
        assert!(g.dice().is_empty());
        assert_eq!(legal(&g), vec![BackgammonMove::Roll]);

        // Mid-turn: 7 -> 6 uses the 1; the remaining 2 is blocked at 4,
        // so the turn passes with a die still showing.
        let mut g = blank(0, &[1, 2]);
        g.points[7] = 1;
        g.points[5] = -2;
        g.points[4] = -2;
        assert_eq!(legal(&g), vec![BackgammonMove::Checker { from: 7, to: 6 }]);
        g.apply(BackgammonMove::Checker { from: 7, to: 6 });
        assert_eq!(g.to_move(), 1);
        assert!(g.dice().is_empty());

        // Using the last die passes too.
        let mut g = blank(0, &[1]);
        g.points[7] = 1;
        g.apply(BackgammonMove::Checker { from: 7, to: 6 });
        assert_eq!(g.to_move(), 1);
        assert!(g.dice().is_empty());
    }

    #[test]
    fn bearing_off_the_fifteenth_checker_wins() {
        let mut g = blank(0, &[1]);
        g.borne_off = [14, 3];
        g.points[0] = 1;
        let win = BackgammonMove::Checker { from: 0, to: OFF };
        assert!(g.is_legal(win));
        g.apply(win);
        assert_eq!(g.borne_off_count(0), 15);
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert!(legal(&g).is_empty());
        assert!(!g.is_legal(BackgammonMove::Roll));
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = Backgammon::new();
        assert_eq!(g.encode_move(BackgammonMove::Roll), 0);
        assert_eq!(g.decode_move(0), Some(BackgammonMove::Roll));
        for from in 0..=BAR {
            for to in 0..=OFF {
                let mv = BackgammonMove::Checker { from, to };
                assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv), "{mv:?}");
            }
        }
        // Bar (25) -> point 5 (6): 25 * 32 + 6.
        assert_eq!(BackgammonMove::Checker { from: BAR, to: 5 }.code(), 806);
        assert_eq!(g.decode_move(1), None, "from part 0 is not a square");
        assert_eq!(g.decode_move(32), None, "to part 0 is not a square");
        assert_eq!(g.decode_move(26 * 32 + 1), None);
        assert_eq!(g.decode_move(u32::MAX), None);
    }

    #[test]
    fn ai_prefers_hits_and_bearing_off_and_never_plays_illegally() {
        // Die 3: 10 -> 7 hits a blot; 12 -> 9 is quiet. Medium and Hard hit.
        let mut g = blank(0, &[3]);
        g.points[10] = 1;
        g.points[12] = 1;
        g.points[7] = -1;
        for difficulty in [Difficulty::Medium, Difficulty::Hard] {
            for seed in 0..5u64 {
                assert_eq!(
                    choose_move(&g, difficulty, &mut seeded(seed)),
                    Some(BackgammonMove::Checker { from: 10, to: 7 }),
                    "{difficulty:?} seed {seed}"
                );
            }
        }

        // Die 1: bearing off point 0 beats stacking on point 1.
        let mut g = blank(0, &[1]);
        g.points[0] = 1;
        g.points[2] = 1;
        for difficulty in [Difficulty::Medium, Difficulty::Hard] {
            assert_eq!(
                choose_move(&g, difficulty, &mut seeded(1)),
                Some(BackgammonMove::Checker { from: 0, to: OFF }),
                "{difficulty:?} should bear off"
            );
        }

        // Every difficulty returns a legal move from a spread of states.
        for seed in 0..20u64 {
            let initial = Backgammon::with_seed(seed);
            for difficulty in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
                let mv = choose_move(&initial, difficulty, &mut seeded(seed))
                    .expect("opening move exists");
                assert!(initial.is_legal(mv), "{difficulty:?} seed {seed}: {mv:?}");
            }
        }
        // The trait version must not panic on a finished game either.
        let mut won = blank(0, &[]);
        won.borne_off = [15, 0];
        assert_eq!(won.choose_move(Difficulty::Hard, &mut seeded(1)), BackgammonMove::Roll);
    }

    #[test]
    fn session_undo_replays_through_the_roll() {
        let seed = seed_for_roll(3, 4);
        let mut s = Session::new(
            Backgammon::with_seed(seed),
            vec![SeatKind::Human, SeatKind::Ai(Difficulty::Easy)],
            42,
        );
        s.play_human(BackgammonMove::Roll).unwrap();
        assert_eq!(s.to_move(), 0, "an opening roll always has a move");
        assert!(!s.ai_to_move());
        let mv =
            legal(s.state()).into_iter().find(|m| !m.is_roll()).expect("a checker move exists");
        s.play_human(mv).unwrap();
        assert!(s.can_undo());
        // Session undo steps back one move at a time: the checker move is
        // taken back, the roll (and its dice) survive the replay.
        s.undo().unwrap();
        assert_eq!(s.history().len(), 1);
        assert_eq!(s.state().points(), Backgammon::with_seed(seed).points());
        assert_eq!(s.state().dice(), [3, 4]);
        assert_eq!(s.state().last_move(), None);
        assert_eq!(s.to_move(), 0);
        // Undoing the roll itself rebuilds the initial position.
        s.undo().unwrap();
        assert_eq!(s.history().len(), 0);
        assert_eq!(*s.state(), Backgammon::with_seed(seed));
        assert_eq!(s.to_move(), 0);
        assert!(s.state().dice().is_empty());
    }

    #[test]
    fn playout_invariants_hold() {
        let mut g = Backgammon::with_seed(99);
        let mut rng = seeded(123);
        for _ in 0..300 {
            if g.outcome().is_over() {
                break;
            }
            let mv = choose_move(&g, Difficulty::Easy, &mut rng).expect("a move exists");
            assert!(g.is_legal(mv), "illegal {mv:?} in {g:?}");
            g.apply(mv);
            for seat in [0, 1] {
                assert_eq!(g.checker_count(seat), 15, "seat {seat} in {g:?}");
                assert!(g.borne_off_count(seat) <= 15);
            }
            assert!(g.dice().len() <= 4);
            assert!(g.dice().iter().all(|&d| (1..=6).contains(&d)));
            assert!(g.points().iter().all(|&p| p.abs() <= 15));
        }
    }
}
