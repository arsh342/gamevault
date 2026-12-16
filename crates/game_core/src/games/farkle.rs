//! Farkle. Race to 1000 with five dice (solo-friendly target; see below).
//!
//! # Rules
//! - Two seats; seat 0 rolls first. A turn starts in phase 0 (must roll):
//!   the seat rolls five dice. A roll that scores nothing is a **Farkle**:
//!   the whole turn total is lost, the dice reset, and the turn passes.
//! - A scoring roll moves to phase 1 (must keep): the seat selects a subset
//!   of the rolled dice to keep, and every kept die must contribute to the
//!   subset's score (see [`score_subset`]). Kept dice are set aside
//!   (`dice[i]` becomes 0, the `kept_mask` bit is set) and their score is
//!   added to the turn total. The turn then moves to phase 2
//!   (roll-or-bank): the seat may **Bank** the turn total, or **Roll** the
//!   remaining dice again. Keeping all five dice ("hot dice") also lands in
//!   phase 2, and rolling from there rerolls all five dice, continuing the
//!   same turn with the turn total kept.
//! - Banking adds the turn total to the seat's score and passes the turn.
//!   Banking is illegal before the turn's first keep (turn total 0).
//! - The first seat whose banked score reaches [`TARGET`] wins; the win is
//!   checked after banking, so overshooting still wins.
//!
//! # Target: 1000, not the classic 10,000
//! Classic Farkle races to 10,000, which in solo / vs-AI app play takes a
//! very long session. This implementation targets [`TARGET`] = 1000 so a
//! game finishes in a handful of turns. The constant is the only change
//! needed to play to 10,000.
//!
//! # Scoring
//! Single 1 = 100, single 5 = 50. Three of a kind: 1s = 1000, then
//! face × 100 (2 = 200 … 6 = 600). Four of a kind pays 2× the triple
//! value, five of a kind 3×. Three pairs = 1500 and a 1–6 straight = 1500.
//! Note: with five dice the last two can never occur in a real roll (a
//! straight needs six distinct faces, three pairs need six dice); they are
//! implemented in the generic subset scorer so
//! [`score_subset`] stays complete for six-dice subsets.
//!
//! # Moves
//! [`FarkleMove::Roll`] encodes as code 0, [`FarkleMove::Bank`] as code 1,
//! and [`FarkleMove::Keep`] `(mask)` as code `100 + mask`, where bit `i`
//! of `mask` selects die `i` of the current roll (masks are 1–31).
//!
//! # Dice and replay
//! As in Pig, a roll's outcome cannot be recorded in the move code, so the
//! five dice draw from a `u64` SplitMix64 state carried inside the game
//! state (same finaliser as [`crate::rng::derive_seed`], copied from Pig
//! because a `GameRng` ChaCha8 mid-stream state cannot be restored from a
//! single `u64`). Replaying the move log on the same seed rebuilds the
//! position byte-for-byte.

use crate::rng::{GameRng, derive_seed};
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};
use rand::RngExt;

/// Banked score that wins the game.
pub const WIN_SCORE: u16 = 1000;

/// Race target (named as in the game spec; alias of [`WIN_SCORE`]).
/// Classic Farkle is 10,000; 1000 keeps solo/vs-AI app games short.
pub const TARGET: u16 = WIN_SCORE;

/// Fixed seed for [`Farkle::new`]: games constructed without an explicit
/// seed (tests, defaults) still get a deterministic dice stream.
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

/// Phase 0: the seat to move must roll (turn start).
pub const PHASE_ROLL: u8 = 0;
/// Phase 1: a scoring roll is showing; the seat must keep a subset.
pub const PHASE_KEEP: u8 = 1;
/// Phase 2: at least one keep is banked into the turn total; the seat may
/// roll the remaining dice again or bank.
pub const PHASE_ROLL_OR_BANK: u8 = 2;

/// Exact Farkle probability per mille for rerolling 1..=5 dice, by
/// enumeration of all rolls (a roll Farkles when no scoring subset
/// exists): 4/6, 16/36, 60/216, 204/1296, 600/7776. Used by the Hard AI.
const FARKLE_PROB_PERMILLE: [i32; 5] = [667, 444, 278, 157, 77];

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub enum FarkleMove {
    /// Roll the dice not set aside (all five at turn start / on hot dice).
    /// A Farkle roll loses the turn total and passes the turn.
    Roll,
    /// Bank the turn total and pass the turn. Only legal in phase 2
    /// (after at least one successful keep this turn).
    Bank,
    /// Keep the dice selected by `mask` (bit `i` = die `i` of the current
    /// roll). Every selected die must be used by the scoring subset.
    Keep(u8),
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub struct Farkle {
    scores: [u16; 2],
    turn_total: u16,
    /// Die faces by position. 0 = not in play: not rolled yet this roll,
    /// or set aside by a keep earlier this turn (kept faces are cleared).
    dice: [u8; 5],
    /// Bits of dice set aside by keeps this turn (0b11111 = hot dice).
    kept_mask: u8,
    /// One of [`PHASE_ROLL`], [`PHASE_KEEP`], [`PHASE_ROLL_OR_BANK`].
    phase: u8,
    /// SplitMix64 state for the dice; advanced on every roll.
    rng_state: u64,
    to_move: Seat,
}

impl Default for Farkle {
    fn default() -> Self {
        Self::new()
    }
}

impl Farkle {
    /// New game with the fixed [`DEFAULT_SEED`] dice stream. Session
    /// factories should prefer [`Farkle::with_seed`] with the session seed.
    pub fn new() -> Self {
        Self::with_seed(DEFAULT_SEED)
    }

    /// New game (2 seats) whose dice stream starts from `seed`.
    pub fn with_seed(seed: u64) -> Self {
        Self {
            scores: [0, 0],
            turn_total: 0,
            dice: [0; 5],
            kept_mask: 0,
            phase: PHASE_ROLL,
            rng_state: seed,
            to_move: 0,
        }
    }

    /// New game for `n_seats` players. Farkle here is a two-player game
    /// (player vs AI, or two local players), so this asserts
    /// `n_seats == 2` and otherwise behaves like [`Farkle::new`].
    pub fn new_with_seats(n_seats: u8) -> Self {
        assert_eq!(n_seats, 2, "farkle needs exactly 2 players");
        Self::new()
    }

    /// Banked scores by seat: `[seat0, seat1]`.
    pub fn scores(&self) -> [u16; 2] {
        self.scores
    }

    /// Banked score of one seat (`seat` must be 0 or 1).
    pub fn score(&self, seat: Seat) -> u16 {
        self.scores[seat as usize]
    }

    /// Points kept this turn but not yet banked. Lost on a Farkle.
    pub fn turn_total(&self) -> u16 {
        self.turn_total
    }

    /// Die faces by position; 0 = not in play (not rolled, or set aside).
    pub fn dice(&self) -> [u8; 5] {
        self.dice
    }

    /// Bits of the dice set aside by keeps this turn.
    pub fn kept_mask(&self) -> u8 {
        self.kept_mask
    }

    /// Per-die "set aside this turn" flags, for the board view.
    pub fn kept(&self) -> [bool; 5] {
        let mut out = [false; 5];
        for i in 0..5 {
            out[i] = self.kept_mask & (1 << i) != 0;
        }
        out
    }

    /// Current phase: [`PHASE_ROLL`], [`PHASE_KEEP`] or
    /// [`PHASE_ROLL_OR_BANK`].
    pub fn phase(&self) -> u8 {
        self.phase
    }

    /// Current dice RNG state (the state the next roll advances from).
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }

    /// Next SplitMix64 output (Pig's generator, verbatim).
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
        self.to_move = (self.to_move + 1) % 2;
    }

    /// Reset per-turn state (scores and RNG are untouched).
    fn clear_turn(&mut self) {
        self.turn_total = 0;
        self.dice = [0; 5];
        self.kept_mask = 0;
        self.phase = PHASE_ROLL;
    }

    /// Score of keeping the dice selected by `mask` from the current roll,
    /// or `None` when the mask is empty, touches a set-aside die, or the
    /// selected faces do not form a fully-used scoring subset.
    fn keep_score(&self, mask: u8) -> Option<u16> {
        if mask == 0 || mask & !0b11111u8 != 0 {
            return None;
        }
        let mut faces = Vec::with_capacity(mask.count_ones() as usize);
        for i in 0..5 {
            if mask & (1 << i) != 0 {
                if self.dice[i] == 0 {
                    return None; // die not in play (already set aside)
                }
                faces.push(self.dice[i]);
            }
        }
        score_subset(&faces)
    }

    /// Every legal keep in the current position, as `(mask, score)`,
    /// in ascending mask order.
    fn keep_options(&self) -> Vec<(u8, u16)> {
        (1..=31u8).filter_map(|mask| self.keep_score(mask).map(|s| (mask, s))).collect()
    }

    /// Faces of the dice currently in play (rolled and not yet kept).
    fn in_play_faces(&self) -> Vec<u8> {
        self.dice.iter().copied().filter(|&d| d != 0).collect()
    }
}

/// Score a subset of kept dice, or `None` when the subset is not fully
/// usable: every die must be consumed by the scoring decomposition.
///
/// Decomposition (greedy, per face present in the subset):
/// - six-dice specials first: 1–6 straight = 1500, three pairs
///   = 1500 (unreachable with five dice; kept for completeness);
/// - five of a kind = 3× the triple value, four of a kind = 2×, three of
///   a kind = 1× (triples: 1s 1000, face × 100 otherwise);
/// - leftover dice score only as singles: 1 = 100, 5 = 50. A leftover
///   2/3/4/6 (single or pair) is unused, so the subset is invalid.
///
/// Examples: `[1, 1, 1, 5]` = 1050; `[1, 2]` and the full-house-ish
/// `[2, 2, 2, 3, 3]` are `None` (the non-scoring dice are unused).
pub fn score_subset(faces: &[u8]) -> Option<u16> {
    if faces.is_empty() || faces.iter().any(|&f| f == 0 || f > 6) {
        return None;
    }
    let mut counts = [0u16; 7];
    for &f in faces {
        counts[f as usize] += 1;
    }
    if faces.len() == 6 {
        if (1..=6).all(|f| counts[f] == 1) {
            return Some(1500); // straight 1-6
        }
        if (1..=6).filter(|&f| counts[f] == 2).count() == 3 {
            return Some(1500); // three pairs
        }
    }
    let mut total: u16 = 0;
    for face in 1..=6u8 {
        let mut n = counts[face as usize];
        let triple: u16 = if face == 1 { 1000 } else { face as u16 * 100 };
        if n >= 5 {
            total = total.saturating_add(triple * 3);
            n -= 5;
        } else if n == 4 {
            total = total.saturating_add(triple * 2);
            n = 0;
        } else if n == 3 {
            total = total.saturating_add(triple);
            n = 0;
        }
        if n > 0 {
            match face {
                1 => total = total.saturating_add(n * 100),
                5 => total = total.saturating_add(n * 50),
                // A leftover 2/3/4/6 single or pair contributes nothing:
                // the subset does not fully score.
                _ => return None,
            }
        }
    }
    Some(total)
}

/// Best score obtainable from a roll (the largest valid keep subset),
/// ignoring dice that score nothing. 0 means the roll is a Farkle.
/// `faces` is one roll of dice (five here, at most six in classic play).
pub fn roll_score(faces: &[u8]) -> u16 {
    if faces.len() >= 31 {
        return score_subset(faces).unwrap_or(0);
    }
    let mut best: u16 = 0;
    for bits in 1u32..(1u32 << faces.len()) {
        let subset: Vec<u8> = faces
            .iter()
            .enumerate()
            .filter(|(i, _)| bits & (1 << i) != 0)
            .map(|(_, &f)| f)
            .collect();
        if let Some(s) = score_subset(&subset) {
            best = best.max(s);
        }
    }
    best
}

/// True when a roll contains no scoring subset (a Farkle).
pub fn is_farkle(faces: &[u8]) -> bool {
    roll_score(faces) == 0
}

impl Rules for Farkle {
    type Move = FarkleMove;

    fn seats(&self) -> u8 {
        2
    }

    fn to_move(&self) -> Seat {
        self.to_move
    }

    fn legal_moves(&self, out: &mut Vec<FarkleMove>) {
        if self.outcome().is_over() {
            return;
        }
        match self.phase {
            PHASE_ROLL => out.push(FarkleMove::Roll),
            PHASE_KEEP => {
                for (mask, _) in self.keep_options() {
                    out.push(FarkleMove::Keep(mask));
                }
            }
            PHASE_ROLL_OR_BANK => {
                out.push(FarkleMove::Roll);
                if self.turn_total > 0 {
                    out.push(FarkleMove::Bank);
                }
            }
            _ => {}
        }
    }

    fn apply(&mut self, mv: FarkleMove) {
        if self.outcome().is_over() || !self.is_legal(mv) {
            return;
        }
        debug_assert!(self.is_legal(mv), "illegal farkle move {mv:?} in {self:?}");
        match mv {
            FarkleMove::Roll => {
                // Hot dice: all five kept on the previous keep, so this
                // roll rerolls all five (the turn total is kept).
                if self.kept_mask == 0b11111 {
                    self.kept_mask = 0;
                }
                for i in 0..5 {
                    if self.kept_mask & (1 << i) == 0 {
                        self.dice[i] = self.next_die();
                    }
                }
                if is_farkle(&self.in_play_faces()) {
                    // Farkle: the unbanked turn total is lost, the dice
                    // reset, and the turn passes.
                    self.clear_turn();
                    self.pass_turn();
                } else {
                    self.phase = PHASE_KEEP;
                }
            }
            FarkleMove::Keep(mask) => {
                let Some(score) = self.keep_score(mask) else { return };
                self.turn_total = self.turn_total.saturating_add(score);
                for i in 0..5 {
                    if mask & (1 << i) != 0 {
                        self.kept_mask |= 1 << i;
                        self.dice[i] = 0; // set aside
                    }
                }
                self.phase = PHASE_ROLL_OR_BANK;
            }
            FarkleMove::Bank => {
                let seat = self.to_move as usize;
                self.scores[seat] = self.scores[seat].saturating_add(self.turn_total);
                self.clear_turn();
                // Banking to TARGET ends the game (see `outcome`); the
                // turn only passes while ongoing (Pig's hold-win rule).
                if self.scores[seat] < WIN_SCORE {
                    self.pass_turn();
                }
            }
        }
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // Mirror Pig: plain reseed at 0, restart count mixed in afterwards.
        if games_started == 0 {
            Self::with_seed(seed)
        } else {
            Self::with_seed(derive_seed(seed, games_started))
        }
    }

    fn outcome(&self) -> Outcome {
        if self.scores[0] >= WIN_SCORE {
            Outcome::Won(0)
        } else if self.scores[1] >= WIN_SCORE {
            Outcome::Won(1)
        } else {
            Outcome::Ongoing
        }
    }

    fn is_legal(&self, mv: FarkleMove) -> bool {
        if self.outcome().is_over() {
            return false;
        }
        match (self.phase, mv) {
            (PHASE_ROLL, FarkleMove::Roll) => true,
            (PHASE_KEEP, FarkleMove::Keep(mask)) => self.keep_score(mask).is_some(),
            (PHASE_ROLL_OR_BANK, FarkleMove::Roll) => true,
            (PHASE_ROLL_OR_BANK, FarkleMove::Bank) => self.turn_total > 0,
            _ => false,
        }
    }

    fn encode_move(&self, mv: FarkleMove) -> u32 {
        match mv {
            FarkleMove::Roll => 0,
            FarkleMove::Bank => 1,
            FarkleMove::Keep(mask) => 100 + (mask & 0b11111) as u32,
        }
    }

    fn decode_move(&self, code: u32) -> Option<FarkleMove> {
        match code {
            0 => Some(FarkleMove::Roll),
            1 => Some(FarkleMove::Bank),
            // Keep masks are 1..=31; code 100 (empty mask) is never legal.
            101..=131 => Some(FarkleMove::Keep((code - 100) as u8)),
            _ => None,
        }
    }
}

/// Picks a Farkle move for the seat to move. Returns `None` once the game
/// is over (or in a defensive unreachable state with no legal move).
///
/// - Phase 0 always rolls. Phase 2 banks a total that reaches
///   [`WIN_SCORE`] at every difficulty.
/// - Phase 1 (keep): Easy picks a random valid keep. Medium greedily
///   keeps the highest-scoring subset (ties: more dice kept). Hard keeps
///   the subset maximising `score − reroll risk`, where the risk penalty
///   is the exact Farkle probability permille for the dice that would be
///   rerolled (five on hot dice) times the points at risk
///   (`turn_total + score`) — so with a large turn total it may leave a
///   lone 5 unkept rather than shorten the reroll.
/// - Phase 2 (roll-or-bank): Easy banks at a random 100–350 threshold
///   (rolled fresh per decision), Medium banks at 300, Hard banks at 400
///   — or at 300 when ahead of the opponent.
pub fn choose_move(game: &Farkle, difficulty: Difficulty, rng: &mut GameRng) -> Option<FarkleMove> {
    if game.outcome().is_over() {
        return None;
    }
    let seat = game.to_move as usize;
    let opponent = 1 - seat;
    match game.phase {
        PHASE_ROLL => Some(FarkleMove::Roll),
        PHASE_KEEP => {
            let keeps = game.keep_options();
            if keeps.is_empty() {
                return None;
            }
            match difficulty {
                Difficulty::Easy => {
                    let idx = rng.random_range(0..keeps.len());
                    Some(FarkleMove::Keep(keeps[idx].0))
                }
                Difficulty::Medium => {
                    let mut best = keeps[0];
                    for &cand in &keeps[1..] {
                        let better = cand.1 > best.1
                            || (cand.1 == best.1 && cand.0.count_ones() > best.0.count_ones());
                        if better {
                            best = cand;
                        }
                    }
                    Some(FarkleMove::Keep(best.0))
                }
                Difficulty::Hard => {
                    let in_play = game.in_play_faces().len();
                    let mut best: Option<(i32, u16, u8)> = None; // (value, score, mask)
                    for &(mask, score) in &keeps {
                        let remaining = in_play - mask.count_ones() as usize;
                        let risk_dice = if remaining == 0 { 5 } else { remaining };
                        let values = score as i32
                            - ((game.turn_total + score) as i32
                                * FARKLE_PROB_PERMILLE[risk_dice - 1]
                                / 1000);
                        let better = match best {
                            None => true,
                            Some((bval, bscore, bmask)) => {
                                values > bval
                                    || (values == bval
                                        && (score > bscore
                                            || (score == bscore
                                                && mask.count_ones() > bmask.count_ones())))
                            }
                        };
                        if better {
                            best = Some((values, score, mask));
                        }
                    }
                    best.map(|(_, _, mask)| FarkleMove::Keep(mask))
                }
            }
        }
        PHASE_ROLL_OR_BANK => {
            if game.scores[seat].saturating_add(game.turn_total) >= WIN_SCORE {
                return Some(FarkleMove::Bank);
            }
            let threshold: u16 = match difficulty {
                Difficulty::Easy => rng.random_range(100u16..=350u16),
                Difficulty::Medium => 300,
                Difficulty::Hard => {
                    if game.scores[seat] > game.scores[opponent] {
                        300
                    } else {
                        400
                    }
                }
            };
            Some(if game.turn_total >= threshold { FarkleMove::Bank } else { FarkleMove::Roll })
        }
        _ => None,
    }
}

impl AiPlayer for Farkle {
    fn choose_move(&self, difficulty: Difficulty, rng: &mut GameRng) -> FarkleMove {
        // A finished game has no move to choose; `Roll` is a harmless dummy
        // there (Session never asks once the outcome is over, and would
        // reject the move if it did). Mirrors Pig.
        crate::games::farkle::choose_move(self, difficulty, rng).unwrap_or(FarkleMove::Roll)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::rng::seeded;
    use crate::session::{SeatKind, Session};

    /// The first `n` faces a game seeded with `seed` would roll.
    fn peek_roll(seed: u64, n: usize) -> Vec<u8> {
        let mut g = Farkle::with_seed(seed);
        (0..n).map(|_| g.next_die()).collect()
    }

    /// Smallest seed whose first roll is exactly `target` (keeps the tests
    /// honest about the dice without hard-coding one seed's sequence).
    fn seed_for_roll(target: &[u8]) -> u64 {
        (0..500_000u64)
            .find(|&seed| peek_roll(seed, target.len()) == target)
            .expect("some seed rolls the wanted faces first")
    }

    /// A game mid-turn in the keep phase, showing `dice`.
    fn game_in_keep(dice: [u8; 5]) -> Farkle {
        let mut g = Farkle::with_seed(7);
        g.dice = dice;
        g.phase = PHASE_KEEP;
        g
    }

    #[test]
    fn scoring_subsets_singles_triples_and_multipliers() {
        // Singles and pairs of scoring faces.
        assert_eq!(score_subset(&[1]), Some(100));
        assert_eq!(score_subset(&[5]), Some(50));
        assert_eq!(score_subset(&[1, 5]), Some(150));
        assert_eq!(score_subset(&[1, 1]), Some(200));
        assert_eq!(score_subset(&[5, 5]), Some(100));
        // Triples: 1s = 1000, face x 100 otherwise.
        assert_eq!(score_subset(&[1, 1, 1]), Some(1000));
        assert_eq!(score_subset(&[2, 2, 2]), Some(200));
        assert_eq!(score_subset(&[3, 3, 3]), Some(300));
        assert_eq!(score_subset(&[4, 4, 4]), Some(400));
        assert_eq!(score_subset(&[5, 5, 5]), Some(500));
        assert_eq!(score_subset(&[6, 6, 6]), Some(600));
        // Four of a kind = 2x triple, five of a kind = 3x triple.
        assert_eq!(score_subset(&[1, 1, 1, 1]), Some(2000));
        assert_eq!(score_subset(&[2, 2, 2, 2]), Some(400));
        assert_eq!(score_subset(&[5, 5, 5, 5]), Some(1000));
        assert_eq!(score_subset(&[1, 1, 1, 1, 1]), Some(3000));
        assert_eq!(score_subset(&[6, 6, 6, 6, 6]), Some(1800));
        // Mixed usable subsets decompose per face.
        assert_eq!(score_subset(&[1, 1, 1, 5, 5]), Some(1100));
        assert_eq!(score_subset(&[1, 1, 1, 5]), Some(1050));
        assert_eq!(score_subset(&[2, 2, 2, 1]), Some(300));
    }

    #[test]
    fn scoring_subsets_specials_and_invalid_combos() {
        // Generically implemented specials (unreachable with five dice in
        // play, but part of the subset scorer's contract).
        assert_eq!(score_subset(&[1, 2, 3, 4, 5, 6]), Some(1500), "straight");
        assert_eq!(score_subset(&[6, 1, 4, 2, 5, 3]), Some(1500), "straight, any order");
        assert_eq!(score_subset(&[2, 2, 3, 3, 4, 4]), Some(1500), "three pairs");
        assert_eq!(score_subset(&[1, 1, 5, 5, 6, 6]), Some(1500), "three pairs incl. 1s/5s");
        // Every die must be used: unused dice invalidate the subset.
        assert_eq!(score_subset(&[2]), None, "lone 2 scores nothing");
        assert_eq!(score_subset(&[1, 2]), None, "a 1 kept with a lone 2");
        assert_eq!(score_subset(&[2, 2]), None, "a pair of 2s alone scores nothing");
        assert_eq!(score_subset(&[2, 2, 2, 3, 3]), None, "full-house-ish: the pair is unused");
        assert_eq!(score_subset(&[1, 1, 1, 2, 2]), None, "triple 1s plus a dead pair");
        assert_eq!(score_subset(&[2, 3, 4, 6, 2]), None, "the farkle roll itself");
        assert_eq!(score_subset(&[]), None, "empty subset");
        assert_eq!(score_subset(&[0]), None, "face 0 is not a die");
        assert_eq!(score_subset(&[1, 7]), None, "face 7 is not a die");
    }

    #[test]
    fn roll_score_and_farkle_detection_ignore_unused_dice() {
        assert_eq!(roll_score(&[2, 3, 4, 6, 2]), 0);
        assert!(is_farkle(&[2, 3, 4, 6, 2]));
        assert!(is_farkle(&[2, 2, 3, 3, 6]), "two dead pairs farkle with five dice");
        assert!(!is_farkle(&[1, 2, 3, 4, 6]), "the single 1 scores");
        assert!(!is_farkle(&[5, 2, 3, 4, 6]), "the single 5 scores");
        assert_eq!(roll_score(&[1, 2, 3, 4, 6]), 100);
        assert_eq!(roll_score(&[2, 2, 2, 3, 3]), 200, "best subset is the triple");
        assert_eq!(roll_score(&[1, 1, 1, 5, 5]), 1100);
        assert_eq!(roll_score(&[5, 5, 5, 5, 5]), 1500);
    }

    #[test]
    fn legal_moves_follow_the_phase() {
        let g = Farkle::new();
        assert_eq!(g.seats(), 2);
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.phase(), PHASE_ROLL);
        assert_eq!(g.dice(), [0; 5]);
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert_eq!(moves, vec![FarkleMove::Roll], "turn start: must roll");
        assert!(!g.is_legal(FarkleMove::Bank));
        assert!(!g.is_legal(FarkleMove::Keep(1)));

        // Keep phase with dice [1, 1, 5, 2, 3]: any non-empty subset of
        // the three scoring positions (bits 0-2) is a legal keep.
        let g = game_in_keep([1, 1, 5, 2, 3]);
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        let expected: Vec<FarkleMove> = (1..=7u8).map(FarkleMove::Keep).collect();
        assert_eq!(moves, expected);
        assert!(!g.is_legal(FarkleMove::Roll), "must keep before rerolling");
        assert!(!g.is_legal(FarkleMove::Bank), "must keep before banking");

        // Roll-or-bank phase offers both moves (turn total is positive).
        let mut g = game_in_keep([1, 5, 2, 3, 4]);
        g.apply(FarkleMove::Keep(0b00011));
        assert_eq!(g.phase(), PHASE_ROLL_OR_BANK);
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert_eq!(moves, vec![FarkleMove::Roll, FarkleMove::Bank]);
    }

    #[test]
    fn illegal_roll_and_bank_apply_are_noops() {
        // Roll during the keep phase must not reroll the dice from under
        // the pending keep, and banking before any keep must not pass the
        // turn with an empty turn total.
        let mut g = game_in_keep([1, 5, 2, 3, 4]);
        let before = g.clone();
        g.apply(FarkleMove::Roll);
        assert_eq!(g, before, "no rerolling in the keep phase");
        g.apply(FarkleMove::Bank);
        assert_eq!(g, before, "no banking before a keep");

        let mut fresh = Farkle::new();
        let before = fresh.clone();
        fresh.apply(FarkleMove::Bank);
        assert_eq!(fresh, before, "no banking at turn start");
    }

    #[test]
    fn keep_requires_every_kept_die_to_score() {
        // Dice [1, 2, 3, 4, 6]: only the lone 1 (bit 0) may be kept.
        let mut g = game_in_keep([1, 2, 3, 4, 6]);
        assert!(g.is_legal(FarkleMove::Keep(0b00001)), "the 1 alone");
        assert!(!g.is_legal(FarkleMove::Keep(0b00010)), "a lone 2 with a 1 showing");
        assert!(!g.is_legal(FarkleMove::Keep(0b00011)), "1 and 2 together");
        assert!(!g.is_legal(FarkleMove::Keep(0)), "empty keep");
        assert!(!g.is_legal(FarkleMove::Keep(0b100000)), "mask beyond five dice");

        g.apply(FarkleMove::Keep(0b00001));
        assert_eq!(g.turn_total(), 100);
        assert_eq!(g.dice(), [0, 2, 3, 4, 6], "kept die is set aside (cleared)");
        assert_eq!(g.kept_mask(), 0b00001);
        assert_eq!(g.kept(), [true, false, false, false, false]);
        assert_eq!(g.phase(), PHASE_ROLL_OR_BANK);
        assert_eq!(g.to_move(), 0, "same seat continues the turn");
    }

    #[test]
    fn farkle_roll_loses_turn_total_and_passes_turn() {
        // The classic dead roll [2, 3, 4, 6, 2] rolls no scoring subset.
        let seed = seed_for_roll(&[2, 3, 4, 6, 2]);
        let mut g = Farkle::with_seed(seed);
        g.scores = [100, 200];
        g.turn_total = 250; // white-box: points already kept this turn
        g.to_move = 0;
        g.apply(FarkleMove::Roll);
        assert_eq!(g.turn_total(), 0, "unbanked points are lost");
        assert_eq!(g.scores(), [100, 200], "banked points are safe");
        assert_eq!(g.dice(), [0; 5], "dice reset");
        assert_eq!(g.kept_mask(), 0);
        assert_eq!(g.phase(), PHASE_ROLL);
        assert_eq!(g.to_move(), 1, "turn passes");
        assert_eq!(g.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn farkle_on_a_reroll_loses_accumulated_turn_total() {
        // One die already kept; the four rerolled dice [2, 3, 4, 6] farkle.
        let seed = seed_for_roll(&[2, 3, 4, 6]);
        let mut g = Farkle::with_seed(9);
        g.scores = [300, 100];
        g.turn_total = 500;
        g.kept_mask = 0b00001;
        g.dice = [0, 1, 1, 1, 5];
        g.phase = PHASE_ROLL_OR_BANK;
        g.rng_state = seed;
        g.apply(FarkleMove::Roll);
        assert_eq!(g.turn_total(), 0);
        assert_eq!(g.scores(), [300, 100]);
        assert_eq!(g.dice(), [0; 5]);
        assert_eq!(g.kept_mask(), 0);
        assert_eq!(g.to_move(), 1);
    }

    #[test]
    fn reroll_only_rolls_dice_not_set_aside() {
        let seed = seed_for_roll(&[2, 2, 2, 6]);
        let mut g = Farkle::with_seed(9);
        g.turn_total = 100;
        g.kept_mask = 0b00001;
        g.dice = [0, 1, 1, 1, 5];
        g.phase = PHASE_ROLL_OR_BANK;
        g.rng_state = seed;
        g.apply(FarkleMove::Roll);
        assert_eq!(g.dice(), [0, 2, 2, 2, 6], "set-aside die stays aside");
        assert_eq!(g.kept_mask(), 0b00001);
        assert_eq!(g.phase(), PHASE_KEEP);
        assert_eq!(g.to_move(), 0);

        // Keeping the new triple 2s (bits 1-3) adds 200 to the turn total.
        g.apply(FarkleMove::Keep(0b01110));
        assert_eq!(g.turn_total(), 300);
        assert_eq!(g.kept_mask(), 0b01111);
        assert_eq!(g.dice(), [0, 0, 0, 0, 6]);
        assert_eq!(g.phase(), PHASE_ROLL_OR_BANK);
    }

    #[test]
    fn hot_dice_rerolls_all_five_and_keeps_turn_total() {
        let mut g = game_in_keep([1, 1, 1, 5, 5]);
        g.apply(FarkleMove::Keep(0b11111));
        assert_eq!(g.turn_total(), 1100, "triple 1s (1000) + pair of 5s (100)");
        assert_eq!(g.kept_mask(), 0b11111);
        assert_eq!(g.dice(), [0; 5]);
        assert_eq!(g.phase(), PHASE_ROLL_OR_BANK, "hot dice: roll again or bank");

        let seed = seed_for_roll(&[1, 2, 3, 4, 5]);
        g.rng_state = seed;
        g.apply(FarkleMove::Roll);
        assert_eq!(g.dice(), [1, 2, 3, 4, 5], "all five dice rerolled");
        assert_eq!(g.kept_mask(), 0, "fresh set of dice after hot dice");
        assert_eq!(g.turn_total(), 1100, "turn total survives the reroll");
        assert_eq!(g.phase(), PHASE_KEEP);
        assert_eq!(g.to_move(), 0, "still the same turn");
    }

    #[test]
    fn bank_adds_turn_total_and_passes_turn() {
        let mut g = Farkle::with_seed(7);
        g.scores = [100, 200];
        g.turn_total = 250;
        g.kept_mask = 0b00011;
        g.dice = [0, 0, 3, 4, 6];
        g.phase = PHASE_ROLL_OR_BANK;
        g.to_move = 1;
        assert!(g.is_legal(FarkleMove::Bank));
        g.apply(FarkleMove::Bank);
        assert_eq!(g.scores(), [100, 450]);
        assert_eq!(g.turn_total(), 0);
        assert_eq!(g.dice(), [0; 5]);
        assert_eq!(g.kept_mask(), 0);
        assert_eq!(g.phase(), PHASE_ROLL);
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn banking_to_target_wins_and_ends_the_game() {
        // Exact target.
        let mut g = Farkle::with_seed(7);
        g.scores = [750, 900];
        g.turn_total = 250;
        g.phase = PHASE_ROLL_OR_BANK;
        g.to_move = 0;
        g.apply(FarkleMove::Bank);
        assert_eq!(g.scores(), [1000, 900]);
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert_eq!(g.to_move(), 0, "the turn does not pass once the game is won");
        assert_eq!(g.turn_total(), 0);

        // No moves remain, and applying one changes nothing.
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.is_empty());
        assert!(!g.is_legal(FarkleMove::Roll));
        assert!(!g.is_legal(FarkleMove::Bank));
        assert!(!g.is_legal(FarkleMove::Keep(1)));
        let won = g;
        g.apply(FarkleMove::Roll);
        assert_eq!(g, won);

        // Overshooting 1000 also wins (race to at least 1000, not exact).
        let mut g = Farkle::with_seed(7);
        g.scores = [0, 950];
        g.turn_total = 120;
        g.phase = PHASE_ROLL_OR_BANK;
        g.to_move = 1;
        g.apply(FarkleMove::Bank);
        assert_eq!(g.score(1), 1070);
        assert_eq!(g.outcome(), Outcome::Won(1));
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = Farkle::new();
        assert_eq!(g.encode_move(FarkleMove::Roll), 0);
        assert_eq!(g.encode_move(FarkleMove::Bank), 1);
        assert_eq!(g.encode_move(FarkleMove::Keep(0b10101)), 121);
        for mv in [FarkleMove::Roll, FarkleMove::Bank, FarkleMove::Keep(1), FarkleMove::Keep(31)] {
            assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv));
        }
        assert_eq!(g.decode_move(2), None);
        assert_eq!(g.decode_move(100), None, "empty keep mask has no code");
        assert_eq!(g.decode_move(132), None, "mask would exceed five dice");
        assert_eq!(g.decode_move(u32::MAX), None);
    }

    #[test]
    fn deterministic_replay_same_seed_same_state() {
        // Scripted strategy: keep Medium's greedy keep, then always bank.
        // Every non-Farkle turn banks at least 50, so the game must finish
        // long before the move guard below.
        fn strategy(g: &Farkle, rng: &mut GameRng) -> FarkleMove {
            match g.phase() {
                PHASE_KEEP => choose_move(g, Difficulty::Medium, rng).expect("a keep exists"),
                PHASE_ROLL_OR_BANK => FarkleMove::Bank,
                _ => FarkleMove::Roll,
            }
        }

        let mut first = Farkle::with_seed(0xC0FFEE);
        let mut ai_rng = seeded(1234);
        let mut moves = Vec::new();
        for _ in 0..100_000 {
            if first.outcome().is_over() {
                break;
            }
            let mv = strategy(&first, &mut ai_rng);
            assert!(first.is_legal(mv), "strategy move {mv:?} illegal in {first:?}");
            moves.push(mv);
            first.apply(mv);
        }
        assert!(first.outcome().is_over(), "scripted game should finish");

        // Replaying the move log on a fresh game with the same seed
        // rebuilds the identical state (scores, dice and RNG state).
        let mut replay = Farkle::with_seed(0xC0FFEE);
        for &mv in &moves {
            assert!(replay.is_legal(mv));
            replay.apply(mv);
        }
        assert_eq!(first, replay);
    }

    #[test]
    fn fresh_state_reseeds_and_mixes_restarts() {
        let g = Farkle::with_seed(9);
        let fresh = g.fresh_state(42, 0);
        assert_eq!(fresh.rng_state(), 42);
        assert_eq!(fresh.scores(), [0, 0]);
        assert_eq!(fresh.turn_total(), 0);
        assert_eq!(fresh.dice(), [0; 5]);
        assert_eq!(fresh.phase(), PHASE_ROLL);
        assert_eq!(fresh.to_move(), 0);
        assert_ne!(
            g.fresh_state(42, 1).rng_state(),
            g.fresh_state(42, 2).rng_state(),
            "each restart deals a different dice stream"
        );
    }

    #[test]
    fn new_with_seats_only_takes_two() {
        assert_eq!(Farkle::new_with_seats(2).seats(), 2);
        assert_eq!(Farkle::new_with_seats(2), Farkle::new());
    }

    #[test]
    #[should_panic(expected = "farkle needs exactly 2 players")]
    fn new_with_seats_rejects_other_counts() {
        let _ = Farkle::new_with_seats(3);
    }

    #[test]
    fn ai_rolls_at_turn_start_and_keeps_greedily() {
        let fresh = Farkle::new();
        for difficulty in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
            assert_eq!(
                choose_move(&fresh, difficulty, &mut seeded(1)),
                Some(FarkleMove::Roll),
                "{difficulty:?} must roll at phase 0"
            );
        }

        // Dice [5, 1, 1, 1, 2]: Medium (greedy max-score) keeps triple 1s
        // plus the 5 (bits 0-3, score 1050). Hard is risk-priced, not
        // greedy: keeping the 5 as well leaves 1 die to reroll (Farkle
        // prob 667 permille on 1050 at risk = 700 penalty, value 350),
        // while keeping only the triple 1s (bits 1-3, score 1000) leaves
        // 2 dice (444 permille on 1000 = 444 penalty, value 556) — so
        // Hard leaves the 5 unkept and picks mask 0b01110.
        let g = game_in_keep([5, 1, 1, 1, 2]);
        assert_eq!(
            choose_move(&g, Difficulty::Medium, &mut seeded(1)),
            Some(FarkleMove::Keep(0b01111))
        );
        assert_eq!(
            choose_move(&g, Difficulty::Hard, &mut seeded(1)),
            Some(FarkleMove::Keep(0b01110))
        );

        // Easy may keep any valid subset, but never an illegal one.
        let mut moves_seen = Vec::new();
        for seed in 0..20u64 {
            let mv = choose_move(&g, Difficulty::Easy, &mut seeded(seed)).unwrap();
            assert!(g.is_legal(mv), "easy keep {mv:?} must be legal");
            moves_seen.push(mv);
        }
        assert!(moves_seen.len() > 1);
    }

    #[test]
    fn hard_ai_prices_reroll_risk_into_its_keep() {
        // Dice [1, 5, 2, 3, 4] with 400 already at risk. Medium keeps
        // 1+5 (150). Hard keeps only the 1 (100): keeping the 5 as well
        // would leave 3 dice to reroll (Farkle prob 278‰ on 550 at
        // risk = 152 penalty) instead of 4 (157‰ on 500 = 78), which
        // costs more than the extra 50 the 5 is worth.
        let mut g = game_in_keep([1, 5, 2, 3, 4]);
        g.turn_total = 400;
        assert_eq!(
            choose_move(&g, Difficulty::Medium, &mut seeded(1)),
            Some(FarkleMove::Keep(0b00011))
        );
        assert_eq!(
            choose_move(&g, Difficulty::Hard, &mut seeded(1)),
            Some(FarkleMove::Keep(0b00001))
        );
    }

    #[test]
    fn ai_bank_thresholds_by_difficulty() {
        let mut g = Farkle::with_seed(3);
        g.phase = PHASE_ROLL_OR_BANK;
        g.scores = [0, 0];
        g.to_move = 0;

        // Medium banks at 300, Hard at 400 with the scores level.
        g.turn_total = 299;
        assert_eq!(choose_move(&g, Difficulty::Medium, &mut seeded(1)), Some(FarkleMove::Roll));
        g.turn_total = 300;
        assert_eq!(choose_move(&g, Difficulty::Medium, &mut seeded(1)), Some(FarkleMove::Bank));
        assert_eq!(
            choose_move(&g, Difficulty::Hard, &mut seeded(1)),
            Some(FarkleMove::Roll),
            "hard pushes past 300 when not ahead"
        );
        g.turn_total = 399;
        assert_eq!(choose_move(&g, Difficulty::Hard, &mut seeded(1)), Some(FarkleMove::Roll));
        g.turn_total = 400;
        assert_eq!(choose_move(&g, Difficulty::Hard, &mut seeded(1)), Some(FarkleMove::Bank));

        // Hard banks at 300 when ahead.
        g.scores = [500, 100];
        g.turn_total = 300;
        assert_eq!(choose_move(&g, Difficulty::Hard, &mut seeded(1)), Some(FarkleMove::Bank));

        // Easy's threshold is 100..=350: always rolls at 50, banks at 400.
        g.scores = [0, 0];
        g.turn_total = 50;
        for seed in 0..10u64 {
            assert_eq!(
                choose_move(&g, Difficulty::Easy, &mut seeded(seed)),
                Some(FarkleMove::Roll)
            );
        }
        g.turn_total = 400;
        for seed in 0..10u64 {
            assert_eq!(
                choose_move(&g, Difficulty::Easy, &mut seeded(seed)),
                Some(FarkleMove::Bank)
            );
        }

        // Banking to TARGET is taken at every difficulty, below threshold.
        g.scores = [900, 10];
        g.turn_total = 100;
        g.to_move = 0;
        for difficulty in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
            assert_eq!(
                choose_move(&g, difficulty, &mut seeded(1)),
                Some(FarkleMove::Bank),
                "{difficulty:?} must bank the win"
            );
        }

        // A finished game has no move; the trait dummy must not panic.
        g.scores = [1000, 0];
        assert_eq!(choose_move(&g, Difficulty::Hard, &mut seeded(1)), None);
        assert_eq!(
            <Farkle as AiPlayer>::choose_move(&g, Difficulty::Easy, &mut seeded(1)),
            FarkleMove::Roll
        );
    }

    #[test]
    fn session_ai_takes_its_turn_and_restart_resets() {
        let seed = seed_for_roll(&[1, 2, 3, 4, 6]);
        let mut s = Session::new(
            Farkle::with_seed(seed),
            vec![SeatKind::Human, SeatKind::Ai(Difficulty::Hard)],
            7,
        );
        assert_eq!(s.to_move(), 0);
        assert!(!s.ai_to_move());

        // The seeded first roll shows [1, 2, 3, 4, 6]: keep the 1, bank it.
        s.play_human(FarkleMove::Roll).unwrap();
        assert_eq!(s.state().dice(), [1, 2, 3, 4, 6]);
        assert_eq!(s.state().phase(), PHASE_KEEP);
        assert!(!s.ai_to_move());

        s.play_human(FarkleMove::Keep(0b00001)).unwrap();
        assert_eq!(s.state().turn_total(), 100);
        s.play_human(FarkleMove::Bank).unwrap();
        assert_eq!(s.state().scores(), [100, 0]);
        assert!(s.ai_to_move());

        let mut guard = 0;
        while s.ai_to_move() && guard < 1_000 {
            assert!(s.play_ai().is_some());
            guard += 1;
        }
        assert!(!s.ai_to_move() || s.outcome().is_over(), "AI turn should end");

        s.restart();
        assert_eq!(s.state().scores(), [0, 0]);
        assert_eq!(s.state().turn_total(), 0);
        assert_eq!(s.state().dice(), [0; 5]);
        assert_eq!(s.state().phase(), PHASE_ROLL);
        assert_eq!(s.to_move(), 0);
        assert_ne!(s.state().rng_state(), seed, "restart mixes a fresh stream");
    }
}
