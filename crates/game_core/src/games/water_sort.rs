//! Water Sort: pour the top run of coloured liquid between tubes until
//! every tube holds a single colour.
//!
//! # Rules
//! - One seat (solo). A tube is a stack of colour ids, bottom first
//!   (`tubes[i][0]` is the bottom unit), holding at most [`CAPACITY`]
//!   units. Colour ids run `0..colors` (see [`WaterSort::color_count`]).
//! - A pour takes the contiguous top run of the source tube and moves
//!   as much of it as fits in the destination: the amount poured is
//!   `min(top_run_len, capacity - dest_len)`. It is legal only when the
//!   source is non-empty, the destination is not full, and the
//!   destination is empty or its top colour matches the source's top
//!   colour (the classic rule).
//! - Pouring a whole monochromatic tube into an empty tube is legal,
//!   as in the classic game; undo is the session's job.
//! - A tube is *complete* when it is full and monochromatic. The game
//!   is won when every tube is empty or complete. A position that is
//!   not won and has no legal pour is lost (the Tile2048/Peg Solitaire
//!   precedent for solo puzzles; taking the move back with undo is the
//!   escape, so there is no deadlock detection beyond that).
//!
//! # Moves
//! [`Rules::Move`] is a packed `u16` code: `from * 16 + to`, where
//! `from`/`to` are tube indices. Tube indices must stay below 16 for
//! the encoding (generated levels use at most 9 tubes).
//! [`Rules::move_squares`] returns `[from, to]`.
//!
//! # Generation and replay
//! Levels are dealt by **reverse pours from the solved state**: start
//! with one full monochromatic tube per colour plus empty tubes, then
//! repeatedly move a chunk from one tube to another with a *reverse
//! pour* — a move whose inverse is exactly one legal forward pour
//! (see `reverse_candidates` for the precise validity conditions).
//! Playing the recorded inverses in reverse order therefore always
//! solves the deal, so every generated level is solvable by
//! construction. The solution is never stored in the game state or
//! exposed outside this module. Deals that are already won, have no
//! legal pour, or have any complete tube (trivial near-solved deals)
//! are rejected and the next attempt is dealt from the continuing RNG
//! stream.
//!
//! Difficulty (`level`, clamped to 2): Easy = 3 colours, Medium = 5,
//! Hard = 7, always with [`EMPTY_TUBES`] empty tubes and capacity
//! [`CAPACITY`].
//!
//! Randomness is a SplitMix64 generator consumed only at construction
//! (the Flow/Hangman pattern); its advanced state is carried in the
//! game state and play consumes none, so a position plus its move log
//! rebuilds byte-for-byte under undo/restart. Solo, so there is no
//! `AiPlayer` (the Flow/Tile2048 precedent).

use crate::rng::derive_seed;
use crate::rules::{Outcome, Rules, Seat};

/// Units a tube can hold.
pub const CAPACITY: u8 = 4;

/// Empty tubes every level is dealt with (on top of one tube per colour).
pub const EMPTY_TUBES: u8 = 2;

/// Fixed seed [`WaterSort::default`] deals from (Medium), so a
/// default-constructed game is still a playable, deterministic board.
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

/// Level [`WaterSort::default`] deals at (Medium), matching the FFI
/// default when no level option is passed.
pub const DEFAULT_LEVEL: u8 = 1;

/// Highest recognised level (Hard); levels above this clamp to it.
const MAX_LEVEL: u8 = 2;

/// Generation attempts before falling back to the best deal seen.
const MAX_GENERATION_ATTEMPTS: usize = 128;

/// Attempts in `fresh_state` to find a deal different from the current one.
const MAX_FRESH_ATTEMPTS: u64 = 1000;

/// `(colour count, empty tube count)` for a difficulty `level`
/// (clamped to Hard): Easy 3 colours, Medium 5, Hard 7.
fn level_params(level: u8) -> (u8, u8) {
    match level.min(MAX_LEVEL) {
        0 => (3, EMPTY_TUBES),
        1 => (5, EMPTY_TUBES),
        _ => (7, EMPTY_TUBES),
    }
}

/// Packs a pour into its move code: `from * 16 + to`.
const fn encode_pour(from: u8, to: u8) -> u16 {
    (from as u16) * 16 + (to as u16)
}

/// Unpacks a pour code into `(from, to)` (no range checking here).
const fn decode_pour(mv: u16) -> (u16, u16) {
    (mv >> 4, mv & 0xF)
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

/// `(top colour, top run length)` of a tube, or `None` when empty.
fn top_run(tube: &[u8]) -> Option<(u8, u8)> {
    let &colour = tube.last()?;
    let run = tube.iter().rev().take_while(|&&c| c == colour).count();
    Some((colour, run.min(u8::MAX as usize) as u8))
}

/// Whether a tube is complete: full and monochromatic.
fn is_complete_tube(tube: &[u8], capacity: u8) -> bool {
    !tube.is_empty() && tube.len() == capacity as usize && tube.iter().all(|&c| c == tube[0])
}

/// Number of complete tubes.
fn completed_count(tubes: &[Vec<u8>], capacity: u8) -> u8 {
    tubes.iter().filter(|t| is_complete_tube(t, capacity)).count() as u8
}

/// Number of tubes holding more than one colour.
fn mixed_tube_count(tubes: &[Vec<u8>]) -> usize {
    tubes.iter().filter(|t| t.iter().any(|&c| c != t[0])).count()
}

/// Whether every tube is empty or complete.
fn is_won_tubes(tubes: &[Vec<u8>], capacity: u8) -> bool {
    tubes.iter().all(|t| t.is_empty() || is_complete_tube(t, capacity))
}

/// Whether `from -> to` is a legal pour, ignoring the game-over check
/// (so `outcome` can use it without recursing).
fn can_pour_tubes(tubes: &[Vec<u8>], capacity: u8, from: u8, to: u8) -> bool {
    if from == to {
        return false;
    }
    let (Some(src), Some(dst)) = (tubes.get(from as usize), tubes.get(to as usize)) else {
        return false;
    };
    let Some((colour, _)) = top_run(src) else {
        return false;
    };
    if dst.len() >= capacity as usize {
        return false;
    }
    dst.last().is_none_or(|&top| top == colour)
}

/// `(colour, amount)` a pour `from -> to` would move, if legal
/// (ignoring the game-over check, like [`can_pour_tubes`]).
fn pour_amount_tubes(tubes: &[Vec<u8>], capacity: u8, from: u8, to: u8) -> Option<(u8, u8)> {
    if !can_pour_tubes(tubes, capacity, from, to) {
        return None;
    }
    let (_, run) = top_run(&tubes[from as usize])?;
    let free = (capacity as usize - tubes[to as usize].len()) as u8;
    Some((tubes[from as usize][tubes[from as usize].len() - 1], run.min(free)))
}

/// Whether any legal pour exists between these tubes.
fn has_legal_pour_tubes(tubes: &[Vec<u8>], capacity: u8) -> bool {
    let count = tubes.len();
    (0..count)
        .any(|from| (0..count).any(|to| can_pour_tubes(tubes, capacity, from as u8, to as u8)))
}

/// All reverse pours available from `tubes`: `(src, dst, amount)`
/// triples moving `amount` units of the source's top colour onto the
/// destination, chosen so the inverse move (`dst -> src`) is exactly
/// one legal forward pour that restores the current position:
///
/// - the amount is below the source's top run, so the source keeps
///   that colour on top (the inverse pour may then land on it), or
///   equal to the whole run of a monochromatic tube, so the source
///   empties (the inverse pour may then land in an empty tube);
/// - when the destination's top is already that colour, the source
///   must be full, so the inverse pour is capped by its free space
///   at exactly the amount moved here instead of pouring the
///   destination's whole (now longer) run back.
///
/// Pouring a whole monochromatic tube into an empty tube merely
/// relocates it, and exactly undoing `prev` (the previous reverse
/// pour) is a wasted step; both are excluded. Tube counts are small
/// (≤ 9 in generated levels), so the `as u8` casts cannot wrap there.
fn reverse_candidates(
    tubes: &[Vec<u8>],
    capacity: u8,
    prev: Option<(u8, u8, u8)>,
) -> Vec<(u8, u8, u8)> {
    let mut out = Vec::new();
    for src in 0..tubes.len() {
        let Some((colour, run)) = top_run(&tubes[src]) else {
            continue;
        };
        let src_full = tubes[src].len() == capacity as usize;
        for dst in 0..tubes.len() {
            if dst == src || tubes[dst].len() >= capacity as usize {
                continue;
            }
            let free = (capacity as usize - tubes[dst].len()) as u8;
            let dst_top = tubes[dst].last().copied();
            for amount in 1..=run.min(free) {
                // Whole tube into an empty tube is a pure relocation.
                if dst_top.is_none() && amount as usize == tubes[src].len() {
                    continue;
                }
                // Moving the whole top run is reversible only when the
                // tube empties; a part-run move leaves the colour on top.
                if amount == run && tubes[src].len() != run as usize {
                    continue;
                }
                // Onto the same colour only a full source inverts exactly.
                if dst_top == Some(colour) && !src_full {
                    continue;
                }
                // Never immediately undo the previous reverse pour.
                if prev == Some((dst as u8, src as u8, amount)) {
                    continue;
                }
                out.push((src as u8, dst as u8, amount));
            }
        }
    }
    out
}

/// Water Sort position: the tubes, the pour count and the last pour.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct WaterSort {
    /// Tube contents, bottom first; `tubes[i].len() <= capacity`.
    tubes: Vec<Vec<u8>>,
    capacity: u8,
    /// Colour ids in play (`0..colors`); derived in `from_tubes`.
    colors: u8,
    /// Number of pours applied so far.
    moves: u16,
    /// SplitMix64 state after generation at construction.
    rng_state: u64,
    /// Difficulty level (0 = Easy, 1 = Medium, 2 = Hard), clamped.
    level: u8,
    /// The last pour applied (`from * 16 + to`), if any.
    last_move: Option<u16>,
}

impl Default for WaterSort {
    fn default() -> Self {
        Self::new(DEFAULT_SEED, DEFAULT_LEVEL)
    }
}

impl WaterSort {
    /// New game at `level` (0 = Easy, 1 = Medium, 2 = Hard; clamped
    /// to ≤2) generated deterministically from `seed`.
    pub fn new(seed: u64, level: u8) -> Self {
        let level = level.min(MAX_LEVEL);
        let (colors, _empty) = level_params(level);
        let (tubes, _solution, rng_state) = Self::generate_full(seed, level);
        Self { tubes, capacity: CAPACITY, colors, moves: 0, rng_state, level, last_move: None }
    }

    /// Builds a position from explicit tubes (saved games, tests,
    /// imported boards). Tubes are taken as-is (`0` bottom unit first);
    /// `colors` is derived as one past the largest colour id present,
    /// and the level defaults to Medium.
    pub fn from_tubes(tubes: Vec<Vec<u8>>, capacity: u8) -> Self {
        let colors = tubes.iter().flatten().max().map_or(0, |&c| c.saturating_add(1));
        Self {
            tubes,
            capacity,
            colors,
            moves: 0,
            rng_state: DEFAULT_SEED,
            level: DEFAULT_LEVEL,
            last_move: None,
        }
    }

    /// Generation returning the dealt tubes, the forward solution
    /// (pour codes that solve the deal, for tests only — never stored
    /// in the game state) and the RNG state after sampling. Deals are
    /// rejected when already won, without a legal pour, or with any
    /// complete tube; after [`MAX_GENERATION_ATTEMPTS`] attempts the
    /// best playable deal seen (fewest complete tubes, then most
    /// mixed tubes) is used; if none was playable the stream keeps
    /// dealing instead of ever returning a won or stuck deal.
    fn generate_full(seed: u64, level: u8) -> (Vec<Vec<u8>>, Vec<u16>, u64) {
        let level = level.min(MAX_LEVEL);
        let (colors, empty_tubes) = level_params(level);
        let capacity = CAPACITY;
        let solved: Vec<Vec<u8>> = (0..colors)
            .map(|c| vec![c; capacity as usize])
            .chain((0..empty_tubes).map(|_| Vec::new()))
            .collect();
        // Enough reverse pours to mix every colour onto another tube
        // several times over; acceptance below guards the outcome for
        // any particular seed.
        let steps = 24 + 20 * usize::from(colors);
        let mut rng_state = seed;
        let mut best: Option<(Vec<Vec<u8>>, Vec<u16>, u8, usize)> = None;

        let mut attempt = 0usize;
        loop {
            attempt += 1;
            let mut tubes = solved.clone();
            let mut reverse_steps: Vec<(u8, u8, u8)> = Vec::new();
            let mut prev: Option<(u8, u8, u8)> = None;
            for _ in 0..steps {
                let candidates = reverse_candidates(&tubes, capacity, prev);
                if candidates.is_empty() {
                    break;
                }
                let pick =
                    candidates[(next_u64(&mut rng_state) % candidates.len() as u64) as usize];
                let (src, dst, amount) = pick;
                let colour = tubes[src as usize]
                    .last()
                    .copied()
                    .expect("reverse segment source is non-empty");
                let new_len = tubes[src as usize].len() - amount as usize;
                tubes[src as usize].truncate(new_len);
                for _ in 0..amount {
                    tubes[dst as usize].push(colour);
                }
                reverse_steps.push(pick);
                prev = Some(pick);
            }
            // The forward solution is each reverse pour inverted, in
            // reverse order (`dst -> src` pours back what was moved).
            let solution: Vec<u16> = reverse_steps
                .iter()
                .rev()
                .map(|&(src, dst, _amount)| encode_pour(dst, src))
                .collect();
            let completed = completed_count(&tubes, capacity);
            let acceptable = completed == 0
                && !is_won_tubes(&tubes, capacity)
                && has_legal_pour_tubes(&tubes, capacity);
            if acceptable {
                return (tubes, solution, rng_state);
            }
            // Keep the best fallback deal that is at least playable.
            if !is_won_tubes(&tubes, capacity) && has_legal_pour_tubes(&tubes, capacity) {
                let mixed = mixed_tube_count(&tubes);
                let better = match &best {
                    None => true,
                    Some((_, _, best_completed, best_mixed)) => {
                        completed < *best_completed
                            || (completed == *best_completed && mixed > *best_mixed)
                    }
                };
                if better {
                    best = Some((tubes, solution, completed, mixed));
                }
            }
            if attempt >= MAX_GENERATION_ATTEMPTS {
                if let Some((tubes, solution, ..)) = best.take() {
                    return (tubes, solution, rng_state);
                }
                // No playable deal within the bounded attempts: keep
                // dealing from the continuing stream rather than ever
                // returning a won or stuck deal. The stream advances on
                // every attempt, so this terminates in practice (the
                // Tangram precedent); observed seeds accept far earlier.
            }
        }
    }

    /// Tube contents, bottom first, in tube order.
    pub fn tubes(&self) -> &[Vec<u8>] {
        &self.tubes
    }

    /// Contents of tube `tube` (bottom first); empty when out of range.
    pub fn tube(&self, tube: u8) -> &[u8] {
        self.tubes.get(tube as usize).map_or(&[], Vec::as_slice)
    }

    /// All tube contents flattened in tube order. This is the
    /// `BoardView::WaterSort` `tubes` field: tube `i` occupies the next
    /// `tube_len()[i]` entries, bottom unit first.
    pub fn tubes_flattened(&self) -> Vec<u8> {
        self.tubes.iter().flatten().copied().collect()
    }

    /// Length of each tube, in tube order. This is the
    /// `BoardView::WaterSort` `tube_len` field.
    pub fn tube_len(&self) -> Vec<u8> {
        self.tubes.iter().map(|t| t.len() as u8).collect()
    }

    /// Number of tubes (colour tubes plus empty tubes).
    pub fn tube_count(&self) -> u8 {
        self.tubes.len() as u8
    }

    /// Units a tube can hold.
    pub fn capacity(&self) -> u8 {
        self.capacity
    }

    /// Number of colours in play; colour ids run `0..color_count()`.
    pub fn color_count(&self) -> u8 {
        self.colors
    }

    /// Number of pours applied so far.
    pub fn moves(&self) -> u16 {
        self.moves
    }

    /// Number of complete tubes (full and monochromatic).
    pub fn completed(&self) -> u8 {
        completed_count(&self.tubes, self.capacity)
    }

    /// Whether tube `tube` is complete (false when out of range).
    pub fn is_complete_tube(&self, tube: u8) -> bool {
        self.tubes.get(tube as usize).is_some_and(|t| is_complete_tube(t, self.capacity))
    }

    /// Whether every tube is empty or complete.
    pub fn is_won(&self) -> bool {
        is_won_tubes(&self.tubes, self.capacity)
    }

    /// Difficulty level (0 = Easy, 1 = Medium, 2 = Hard).
    pub fn level(&self) -> u8 {
        self.level
    }

    /// SplitMix64 state after generation (kept for deterministic replay).
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }

    /// The last pour applied, as its `from * 16 + to` code.
    pub fn last_move(&self) -> Option<u16> {
        self.last_move
    }

    /// Whether `mv` names two distinct in-range tubes (ignoring the
    /// pour rules and the game-over check).
    fn pour_in_range(&self, mv: u16) -> bool {
        let (from, to) = decode_pour(mv);
        from != to && from < u16::from(self.tube_count()) && to < u16::from(self.tube_count())
    }
}

impl Rules for WaterSort {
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
        for from in 0..self.tube_count() {
            for to in 0..self.tube_count() {
                if can_pour_tubes(&self.tubes, self.capacity, from, to) {
                    out.push(encode_pour(from, to));
                }
            }
        }
    }

    fn apply(&mut self, mv: u16) {
        if self.outcome().is_over() || !self.pour_in_range(mv) {
            return;
        }
        let (from_u16, to_u16) = decode_pour(mv);
        let (from, to) = (from_u16 as u8, to_u16 as u8);
        let Some((colour, amount)) = pour_amount_tubes(&self.tubes, self.capacity, from, to) else {
            return; // an illegal pour changes nothing, like the other solo games
        };
        debug_assert!(self.is_legal(mv), "illegal water sort pour {mv} in {self:?}");
        let new_len = self.tubes[from as usize].len() - amount as usize;
        self.tubes[from as usize].truncate(new_len);
        for _ in 0..amount {
            self.tubes[to as usize].push(colour);
        }
        self.moves = self.moves.saturating_add(1);
        self.last_move = Some(mv);
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // Same level, new deal (the Flow attempt-loop): never replay
        // the current tubes.
        for attempt in 0..MAX_FRESH_ATTEMPTS {
            let candidate = WaterSort::new(
                derive_seed(
                    seed,
                    games_started.wrapping_mul(MAX_FRESH_ATTEMPTS).wrapping_add(attempt),
                ),
                self.level,
            );
            if candidate.tubes != self.tubes {
                return candidate;
            }
        }
        WaterSort::new(derive_seed(seed, games_started), self.level)
    }

    fn outcome(&self) -> Outcome {
        if is_won_tubes(&self.tubes, self.capacity) {
            Outcome::Won(0)
        } else if has_legal_pour_tubes(&self.tubes, self.capacity) {
            Outcome::Ongoing
        } else {
            Outcome::Lost(0)
        }
    }

    fn is_legal(&self, mv: u16) -> bool {
        if self.outcome().is_over() || !self.pour_in_range(mv) {
            return false;
        }
        let (from, to) = decode_pour(mv);
        can_pour_tubes(&self.tubes, self.capacity, from as u8, to as u8)
    }

    fn encode_move(&self, mv: u16) -> u32 {
        u32::from(mv)
    }

    fn decode_move(&self, code: u32) -> Option<u16> {
        let mv = u16::try_from(code).ok()?;
        self.pour_in_range(mv).then_some(mv)
    }

    fn move_squares(&self, mv: u16) -> Vec<u8> {
        let (from, to) = decode_pour(mv);
        if from < u16::from(self.tube_count()) && to < u16::from(self.tube_count()) {
            vec![from as u8, to as u8]
        } else {
            Vec::new()
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn legal(g: &WaterSort) -> Vec<u16> {
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        moves
    }

    fn code(from: u8, to: u8) -> u16 {
        encode_pour(from, to)
    }

    fn stacked(tubes: Vec<Vec<u8>>) -> WaterSort {
        WaterSort::from_tubes(tubes, CAPACITY)
    }

    fn colour_counts(g: &WaterSort) -> Vec<usize> {
        let mut counts = vec![0usize; g.color_count() as usize];
        for &c in g.tubes_flattened().iter() {
            counts[c as usize] += 1;
        }
        counts
    }

    #[test]
    fn generation_dimensions_counts_and_acceptance_per_level() {
        let expected = [(0u8, 3u8, 5u8), (1, 5, 7), (2, 7, 9)];
        for (level, colours, tubes) in expected {
            for seed in 0..10u64 {
                let g = WaterSort::new(seed, level);
                assert_eq!(g.level(), level, "seed {seed} level {level}");
                assert_eq!(g.color_count(), colours);
                assert_eq!(g.tube_count(), tubes);
                assert_eq!(g.capacity(), CAPACITY);
                assert_eq!(g.moves(), 0);
                assert_eq!(g.last_move(), None);
                assert!(g.tubes().iter().all(|t| t.len() <= CAPACITY as usize));
                // Every colour is dealt exactly `capacity` units.
                let total: usize = g.tubes().iter().map(Vec::len).sum();
                assert_eq!(total, colours as usize * CAPACITY as usize);
                assert_eq!(
                    colour_counts(&g),
                    vec![CAPACITY as usize; colours as usize],
                    "seed {seed} level {level}"
                );
                // Accepted deals are playable and not trivially solved.
                assert_eq!(g.outcome(), Outcome::Ongoing, "seed {seed} level {level}");
                assert_eq!(g.completed(), 0, "no complete tube in a fresh deal");
                assert!(!legal(&g).is_empty());
            }
        }
    }

    #[test]
    fn generation_solution_solves_every_deal() {
        // The recorded forward solution (reverse pours inverted) must
        // be legal move by move and end in a win: deals are solvable
        // by construction, not just unscored shuffles.
        for level in 0..=2u8 {
            for seed in [0u64, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 42, 999] {
                let (tubes, solution, _rng_state) = WaterSort::generate_full(seed, level);
                let mut g = stacked(tubes);
                assert_ne!(g.outcome(), Outcome::Won(0), "seed {seed} level {level}");
                assert!(!solution.is_empty());
                for &mv in &solution {
                    assert!(g.is_legal(mv), "solution pour {mv} legal (seed {seed} level {level})");
                    g.apply(mv);
                }
                assert_eq!(g.outcome(), Outcome::Won(0), "seed {seed} level {level}");
                assert_eq!(g.completed(), g.color_count());
                assert_eq!(g.moves() as usize, solution.len());
            }
        }
    }

    #[test]
    fn pour_moves_top_run_and_counts_the_move() {
        // Tube 0 bottom-up [0, 1, 1]: the top run is two 1s.
        let mut g = stacked(vec![vec![0, 1, 1], vec![1], vec![]]);
        assert!(g.is_legal(code(0, 1)));
        assert!(g.is_legal(code(0, 2)), "an empty destination is legal");
        g.apply(code(0, 1));
        assert_eq!(g.tube(0), &[0]);
        assert_eq!(g.tube(1), &[1, 1, 1]);
        assert_eq!(g.moves(), 1);
        assert_eq!(g.last_move(), Some(code(0, 1)));
        assert!(g.is_legal(code(1, 2)), "whole run pours into the empty tube");
    }

    #[test]
    fn pour_is_capped_by_free_space() {
        // Top run of three 1s into a tube with only two free cells.
        let mut g = stacked(vec![vec![0, 1, 1, 1], vec![1, 1], vec![]]);
        g.apply(code(0, 1));
        assert_eq!(g.tube(0), &[0, 1], "only two units fit");
        assert_eq!(g.tube(1), &[1, 1, 1, 1]);
        assert!(g.is_complete_tube(1));
        assert_eq!(g.completed(), 1);
    }

    #[test]
    fn pour_into_empty_takes_the_whole_run() {
        let mut g = stacked(vec![vec![0, 1, 1], vec![]]);
        g.apply(code(0, 1));
        assert_eq!(g.tube(0), &[0]);
        assert_eq!(g.tube(1), &[1, 1]);
        assert_eq!(g.moves(), 1);
    }

    #[test]
    fn illegal_pours_are_rejected_and_change_nothing() {
        // [0,1] -> [2] mismatches; tube 2 is full; tube 3 is empty.
        let mut g = stacked(vec![vec![0, 1], vec![2], vec![3, 3, 3, 3], vec![], vec![1, 1, 1, 1]]);
        let illegal = [
            code(0, 1), // top colours differ (1 onto 2)
            code(0, 2), // destination full
            code(3, 0), // source empty
            code(0, 0), // same tube
            code(0, 5), // out of range
            code(5, 0), // out of range
        ];
        for mv in illegal {
            assert!(!g.is_legal(mv), "pour {mv} must be illegal");
            assert!(!legal(&g).contains(&mv));
        }
        let before = g.clone();
        for mv in illegal {
            g.apply(mv);
        }
        assert_eq!(g, before, "illegal pours are no-ops (moves and last_move too)");
    }

    #[test]
    fn win_when_every_tube_is_empty_or_complete() {
        let mut g =
            stacked(vec![vec![0, 0, 0, 0], vec![1, 1, 1], vec![1], vec![], vec![2, 2, 2, 2]]);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert_eq!(g.completed(), 2);
        let mv = code(1, 2);
        assert!(g.is_legal(mv));
        g.apply(mv);
        assert_eq!(g.tube(1), &[] as &[u8]);
        assert_eq!(g.tube(2), &[1, 1, 1, 1]);
        assert_eq!(g.completed(), 3);
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert!(legal(&g).is_empty(), "no moves after a win");
        assert!(!g.is_legal(code(2, 3)), "no pours out of a won position");
        let settled = g.clone();
        g.apply(code(2, 3));
        assert_eq!(g, settled);
    }

    #[test]
    fn stuck_without_a_win_is_lost() {
        // No empty tube, and the only tube with space (top colour 2)
        // matches no other tube's top (1 and 0): no legal pour, not won.
        let g = stacked(vec![vec![0, 0, 1, 1], vec![1, 1, 0, 0], vec![0, 0, 2]]);
        assert!(!g.is_won());
        assert!(legal(&g).is_empty());
        assert_eq!(g.outcome(), Outcome::Lost(0));
        assert!(!g.is_legal(code(2, 0)));
    }

    #[test]
    fn board_view_fields_match_tubes() {
        let g = stacked(vec![vec![0, 0, 0, 0], vec![1, 1], vec![]]);
        assert_eq!(g.tubes_flattened(), vec![0, 0, 0, 0, 1, 1]);
        assert_eq!(g.tube_len(), vec![4, 2, 0]);
        assert_eq!(g.tube_count(), 3);
        assert_eq!(g.capacity(), 4);
        assert_eq!(g.completed(), 1);
        assert!(g.is_complete_tube(0));
        assert!(!g.is_complete_tube(1), "partial mono tube is not complete");
        assert!(!g.is_complete_tube(99), "out of range is not complete");
        assert_eq!(g.tube(1), &[1, 1]);
        assert_eq!(g.tube(99), &[] as &[u8]);
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = WaterSort::new(5, 1);
        let count = g.tube_count();
        for from in 0..count {
            for to in 0..count {
                let mv = code(from, to);
                assert_eq!(mv, u16::from(from) * 16 + u16::from(to));
                assert_eq!(g.move_squares(mv), vec![from, to]);
                if from != to {
                    assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv));
                } else {
                    assert_eq!(g.decode_move(g.encode_move(mv)), None, "same tube rejected");
                    assert!(!g.is_legal(mv));
                }
            }
        }
        assert_eq!(g.decode_move(u32::from(code(0, count))), None, "to out of range");
        assert_eq!(g.decode_move(u32::from(code(count, 0))), None, "from out of range");
        assert_eq!(g.decode_move(65536), None, "codes past u16 are not moves");
        assert_eq!(g.decode_move(u32::MAX), None);
        assert!(g.move_squares(code(0, count)).is_empty());
    }

    #[test]
    fn fresh_state_redeals_same_level_deterministically() {
        let g = WaterSort::new(11, 2);
        let fresh = g.fresh_state(123, 3);
        assert_eq!(fresh.level(), g.level());
        assert_eq!(fresh.tube_count(), g.tube_count());
        assert_eq!(fresh.color_count(), g.color_count());
        assert_eq!(fresh.moves(), 0);
        assert_eq!(fresh.outcome(), Outcome::Ongoing);
        assert_ne!(fresh.tubes(), g.tubes(), "a restart deals a new layout");
        let again = g.fresh_state(123, 3);
        assert_eq!(fresh, again, "same parameters, same deal");
    }

    #[test]
    fn level_is_clamped_and_sizes_match() {
        let hard = WaterSort::new(7, 99);
        assert_eq!(hard.level(), 2);
        assert_eq!((hard.color_count(), hard.tube_count()), (7, 9));
        assert_eq!(hard, WaterSort::new(7, 2), "clamping matches level 2 exactly");
        assert_eq!((WaterSort::new(7, 0).color_count(), WaterSort::new(7, 0).tube_count()), (3, 5));
        assert_eq!((WaterSort::new(7, 1).color_count(), WaterSort::new(7, 1).tube_count()), (5, 7));
        assert_eq!(WaterSort::default(), WaterSort::new(DEFAULT_SEED, DEFAULT_LEVEL));
    }

    #[test]
    fn generation_is_deterministic_and_seed_sensitive() {
        assert_eq!(WaterSort::new(42, 1), WaterSort::new(42, 1));
        assert_eq!(WaterSort::new(42, 1).rng_state(), WaterSort::new(42, 1).rng_state());
        let deals: std::collections::HashSet<Vec<Vec<u8>>> =
            (0..8u64).map(|seed| WaterSort::new(seed, 0).tubes().to_vec()).collect();
        assert!(deals.len() > 1, "different seeds deal different layouts");
    }

    #[test]
    fn replay_from_move_log_rebuilds_state() {
        let mut g = WaterSort::new(7, 0);
        let initial = g.clone();
        let rng_before = g.rng_state();
        let mut log: Vec<u16> = Vec::new();
        for _ in 0..25 {
            let Some(&mv) = legal(&g).first() else { break };
            assert!(g.is_legal(mv), "generated move {mv} must be legal");
            g.apply(mv);
            log.push(mv);
        }
        assert!(!log.is_empty());
        assert_eq!(g.rng_state(), rng_before, "play consumes no RNG");
        let mut rebuilt = initial;
        for &mv in &log {
            rebuilt.apply(mv);
        }
        assert_eq!(rebuilt, g, "identical seed + moves, identical state");
        assert_eq!(rebuilt.tubes_flattened(), g.tubes_flattened());
        assert_eq!(rebuilt.moves(), log.len() as u16);
    }
}
