//! Pig. Race to 100 with a single die.
//!
//! # Rules
//! - Two seats; seat 0 rolls first. On a turn the seat to move may **Roll**
//!   the die repeatedly or **Hold** to bank the turn total.
//! - Rolling a 2–6 adds the face to the turn total and the same seat rolls
//!   again. Rolling a 1 ("bust") loses the whole turn total and the turn
//!   passes. Banked scores are never lost.
//! - Holding banks the turn total into the seat's score and passes the turn.
//!   Holding with a turn total of 0 is illegal (there is nothing to bank).
//! - The first seat whose banked score reaches [`WIN_SCORE`] (100) wins.
//!   The win is checked after banking, so overshooting 100 still wins.
//!
//! # Moves
//! [`PigMove::Roll`] encodes as code 0, [`PigMove::Hold`] as code 1.
//!
//! # Dice and replay
//! A roll is the only move, so unlike Ludo (which rolls through an external
//! RNG and records the rolled steps in its move codes) there is no room to
//! record the outcome in the move: replaying a `Roll` code alone must
//! reproduce the same face. The die therefore draws from a `u64` RNG state
//! carried inside the game state, so a position plus its move log always
//! rebuilds byte-for-byte.
//!
//! The generator is SplitMix64 stepping with the same finaliser constants
//! as `crate::rng::derive_seed` (the SplitMix64 mix used there). It is not
//! `crate::rng::GameRng`: that is a ChaCha8 generator whose mid-stream
//! state (key + counter) cannot be restored from a single `u64`, so it
//! cannot be carried in this small `Copy` state. The modulo-6 reduction's
//! bias is negligible (below 2^-62).

use crate::rng::{GameRng, derive_seed};
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};
use rand::RngExt;

/// Banked score that wins the game.
pub const WIN_SCORE: u16 = 100;

/// Fixed seed for [`Pig::new`]: games constructed without an explicit seed
/// (tests, defaults) still get a deterministic, non-degenerate dice stream.
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub enum PigMove {
    /// Roll the die. Adds 2–6 to the turn total, or busts on a 1.
    Roll,
    /// Bank the turn total and pass the turn. Illegal at a turn total of 0.
    Hold,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub struct Pig {
    scores: [u16; 2],
    turn_total: u16,
    /// Last rolled face: 0 = nothing rolled this turn (game start, or after
    /// a hold), 1–6 = the face most recently rolled.
    dice: u8,
    /// SplitMix64 state for the dice; advanced on every roll, never reseeded
    /// mid-game.
    rng_state: u64,
    to_move: Seat,
}

impl Default for Pig {
    fn default() -> Self {
        Self::new()
    }
}

impl Pig {
    /// New game with the fixed [`DEFAULT_SEED`] dice stream. Session
    /// factories should prefer [`Pig::with_seed`] with the session seed.
    pub fn new() -> Self {
        Self::with_seed(DEFAULT_SEED)
    }

    /// New game (2 seats) whose dice stream starts from `seed`.
    pub fn with_seed(seed: u64) -> Self {
        Self { scores: [0, 0], turn_total: 0, dice: 0, rng_state: seed, to_move: 0 }
    }

    /// New game for `n_seats` players. Pig is a two-player game, so this
    /// asserts `n_seats == 2` and otherwise behaves like [`Pig::new`].
    pub fn new_with_seats(n_seats: u8) -> Self {
        assert_eq!(n_seats, 2, "pig needs exactly 2 players");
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

    /// Points rolled this turn but not yet banked. Lost on a bust.
    pub fn turn_total(&self) -> u16 {
        self.turn_total
    }

    /// Last die face: 0 = nothing rolled this turn, else 1–6.
    pub fn dice(&self) -> u8 {
        self.dice
    }

    /// Current dice RNG state (the state the next roll advances from).
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }

    /// Next SplitMix64 output. The finaliser matches the mix in
    /// `crate::rng::derive_seed`: bump the state by the golden-gamma
    /// constant, then apply the two xor-shift/multiply rounds.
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
}

impl Rules for Pig {
    type Move = PigMove;

    fn seats(&self) -> u8 {
        2
    }

    fn to_move(&self) -> Seat {
        self.to_move
    }

    fn legal_moves(&self, out: &mut Vec<PigMove>) {
        if self.outcome().is_over() {
            return;
        }
        out.push(PigMove::Roll);
        if self.turn_total > 0 {
            out.push(PigMove::Hold);
        }
    }

    fn apply(&mut self, mv: PigMove) {
        if self.outcome().is_over() || !self.is_legal(mv) {
            return;
        }
        debug_assert!(self.is_legal(mv), "illegal pig move {mv:?} in {self:?}");
        match mv {
            PigMove::Roll => {
                let face = self.next_die();
                self.dice = face;
                if face == 1 {
                    // Bust: the unbanked turn total is lost, turn passes.
                    // `dice` keeps showing the 1 until the next roll/hold.
                    self.turn_total = 0;
                    self.pass_turn();
                } else {
                    self.turn_total = self.turn_total.saturating_add(face as u16);
                }
            }
            PigMove::Hold => {
                let seat = self.to_move as usize;
                self.scores[seat] = self.scores[seat].saturating_add(self.turn_total);
                self.turn_total = 0;
                self.dice = 0;
                // Banking to WIN_SCORE ends the game (see `outcome`); the
                // turn only passes while the game is still ongoing, so
                // `to_move` stays on the winner.
                if self.scores[seat] < WIN_SCORE {
                    self.pass_turn();
                }
            }
        }
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // `games_started == 0` is a plain reseed from `seed`. Restarts mix
        // the restart count in (as WordHunch does for its word) so a
        // restarted Pig game does not replay the identical dice stream.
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

    fn is_legal(&self, mv: PigMove) -> bool {
        if self.outcome().is_over() {
            return false;
        }
        match mv {
            PigMove::Roll => true,
            PigMove::Hold => self.turn_total > 0,
        }
    }

    fn encode_move(&self, mv: PigMove) -> u32 {
        match mv {
            PigMove::Roll => 0,
            PigMove::Hold => 1,
        }
    }

    fn decode_move(&self, code: u32) -> Option<PigMove> {
        match code {
            0 => Some(PigMove::Roll),
            1 => Some(PigMove::Hold),
            _ => None,
        }
    }
}

/// Picks a Pig move for the seat to move: a threshold strategy — keep
/// rolling until the turn total reaches the difficulty's hold threshold,
/// then bank it. Never holds at 0; returns `None` once the game is over.
///
/// - Easy holds at a random-ish 10–18 (rolled fresh on every decision via
///   `rng`), so it banks early and gives away big turns.
/// - Medium holds at 20, close to the classic Pig optimum.
/// - Hard holds at 25, banking sooner (20) when ahead and pushing on (25)
///   when behind; if the opponent is about to win (≥ 85) while behind, it
///   keeps rolling for the bank-to-win (holding short only hands the
///   opponent the winning turn).
///
/// Every difficulty first banks a total that reaches [`WIN_SCORE`].
pub fn choose_move(game: &Pig, difficulty: Difficulty, rng: &mut GameRng) -> Option<PigMove> {
    if game.outcome().is_over() {
        return None;
    }
    if game.turn_total == 0 {
        return Some(PigMove::Roll);
    }
    let seat = game.to_move as usize;
    let opponent = 1 - seat;
    if game.scores[seat].saturating_add(game.turn_total) >= WIN_SCORE {
        return Some(PigMove::Hold);
    }
    let threshold: u16 = match difficulty {
        Difficulty::Easy => rng.random_range(10u16..=18u16),
        Difficulty::Medium => 20,
        Difficulty::Hard => {
            if game.scores[opponent] >= 85 && game.scores[seat] < game.scores[opponent] {
                // Desperate endgame: only a bank that wins helps, and the
                // win check above holds as soon as the total reaches it —
                // so push the roll rather than banking short.
                return Some(PigMove::Roll);
            }
            if game.scores[seat] > game.scores[opponent] { 20 } else { 25 }
        }
    };
    Some(if game.turn_total >= threshold { PigMove::Hold } else { PigMove::Roll })
}

impl AiPlayer for Pig {
    fn choose_move(&self, difficulty: Difficulty, rng: &mut GameRng) -> PigMove {
        // A finished game has no move to choose; `Roll` is a harmless dummy
        // there (Session never asks once the outcome is over, and would
        // reject the move if it did).
        crate::games::pig::choose_move(self, difficulty, rng).unwrap_or(PigMove::Roll)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::rng::seeded;
    use crate::session::{SeatKind, Session};

    /// Smallest seed whose first roll shows `face` (keeps the tests honest
    /// about the dice without hard-coding one seed's magic sequence).
    fn seed_first_face(face: u8) -> u64 {
        (0..100_000u64)
            .find(|&seed| {
                let mut g = Pig::with_seed(seed);
                g.apply(PigMove::Roll);
                g.dice() == face
            })
            .expect("some seed rolls the wanted face first")
    }

    #[test]
    fn hold_at_zero_is_illegal() {
        let g = Pig::new();
        assert_eq!(g.seats(), 2);
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.dice(), 0);
        assert!(g.is_legal(PigMove::Roll));
        assert!(!g.is_legal(PigMove::Hold), "nothing to bank yet");
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert_eq!(moves, vec![PigMove::Roll]);

        // Once points are on the turn total, Hold joins the legal moves.
        let mut g = Pig::with_seed(seed_first_face(4));
        g.apply(PigMove::Roll);
        assert!(g.turn_total() > 0);
        assert!(g.is_legal(PigMove::Hold));
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert_eq!(moves, vec![PigMove::Roll, PigMove::Hold]);
    }

    #[test]
    fn hold_at_zero_apply_is_a_noop() {
        // `is_legal` forbids holding with nothing banked; `apply` must
        // refuse it too rather than silently passing the turn for free.
        let mut g = Pig::new();
        let before = g;
        g.apply(PigMove::Hold);
        assert_eq!(g, before, "holding at zero changes nothing");
        assert_eq!(g.to_move(), 0);
    }

    #[test]
    fn bust_zeroes_turn_total_and_passes_turn() {
        let mut g = Pig::with_seed(seed_first_face(1));
        g.scores = [10, 20];
        g.turn_total = 18;
        g.dice = 5;
        g.to_move = 0;
        g.apply(PigMove::Roll);
        assert_eq!(g.dice(), 1, "the busting face stays on the die");
        assert_eq!(g.turn_total(), 0, "unbanked points are lost");
        assert_eq!(g.scores(), [10, 20], "banked points are safe");
        assert_eq!(g.to_move(), 1);
        assert_eq!(g.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn safe_roll_accumulates_and_keeps_the_turn() {
        let mut g = Pig::with_seed(seed_first_face(5));
        g.apply(PigMove::Roll);
        assert_eq!(g.dice(), 5);
        assert_eq!(g.turn_total(), 5);
        assert_eq!(g.to_move(), 0, "same seat rolls again");

        // Every first roll is either a bust (pass, zeroed total) or a safe
        // roll (total = face, same seat) — for a spread of seeds.
        for seed in 0..50u64 {
            let mut g = Pig::with_seed(seed);
            g.apply(PigMove::Roll);
            if g.dice() == 1 {
                assert_eq!(g.turn_total(), 0, "seed {seed}");
                assert_eq!(g.to_move(), 1, "seed {seed}");
            } else {
                assert_eq!(g.turn_total(), g.dice() as u16, "seed {seed}");
                assert_eq!(g.to_move(), 0, "seed {seed}");
            }
        }
    }

    #[test]
    fn hold_banks_turn_total_and_passes_turn() {
        let mut g = Pig::with_seed(7);
        g.scores = [10, 20];
        g.turn_total = 15;
        g.dice = 4;
        g.to_move = 1;
        assert!(g.is_legal(PigMove::Hold));
        g.apply(PigMove::Hold);
        assert_eq!(g.scores(), [10, 35]);
        assert_eq!(g.turn_total(), 0);
        assert_eq!(g.dice(), 0, "a new turn starts with no roll showing");
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn banking_to_100_wins_and_ends_the_game() {
        let mut g = Pig::with_seed(7);
        g.scores = [94, 50];
        g.turn_total = 6;
        g.to_move = 0;
        g.apply(PigMove::Hold);
        assert_eq!(g.scores(), [100, 50]);
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert_eq!(g.turn_total(), 0);
        assert_eq!(g.dice(), 0);

        // No moves remain, and applying one changes nothing.
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.is_empty());
        assert!(!g.is_legal(PigMove::Roll));
        assert!(!g.is_legal(PigMove::Hold));
        let won = g;
        g.apply(PigMove::Roll);
        assert_eq!(g, won);

        // Overshooting 100 also wins (race to at least 100, not exact).
        let mut g = Pig::with_seed(7);
        g.scores = [96, 0];
        g.turn_total = 6;
        g.apply(PigMove::Hold);
        assert_eq!(g.score(0), 102);
        assert_eq!(g.outcome(), Outcome::Won(0));
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = Pig::new();
        assert_eq!(g.encode_move(PigMove::Roll), 0);
        assert_eq!(g.encode_move(PigMove::Hold), 1);
        for mv in [PigMove::Roll, PigMove::Hold] {
            assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv));
        }
        assert_eq!(g.decode_move(2), None);
        assert_eq!(g.decode_move(u32::MAX), None);
    }

    #[test]
    fn deterministic_replay_same_seed_same_state() {
        fn strategy(g: &Pig) -> PigMove {
            if g.turn_total() >= 20 && g.is_legal(PigMove::Hold) {
                PigMove::Hold
            } else {
                PigMove::Roll
            }
        }

        let mut first = Pig::with_seed(0xC0FFEE);
        let mut moves = Vec::new();
        for _ in 0..10_000 {
            if first.outcome().is_over() {
                break;
            }
            let mv = strategy(&first);
            assert!(first.is_legal(mv));
            moves.push(mv);
            first.apply(mv);
        }
        assert!(first.outcome().is_over(), "scripted game should finish");

        // Replaying the move log on a fresh game with the same seed
        // rebuilds the identical state (scores, dice and RNG state).
        let mut replay = Pig::with_seed(0xC0FFEE);
        for &mv in &moves {
            assert!(replay.is_legal(mv));
            replay.apply(mv);
        }
        assert_eq!(first, replay);
    }

    #[test]
    fn fresh_state_reseeds_and_mixes_restarts() {
        let g = Pig::with_seed(9);
        let fresh = g.fresh_state(42, 0);
        assert_eq!(fresh.rng_state(), 42);
        assert_eq!(fresh.scores(), [0, 0]);
        assert_eq!(fresh.turn_total(), 0);
        assert_eq!(fresh.dice(), 0);
        assert_eq!(fresh.to_move(), 0);
        assert_ne!(
            g.fresh_state(42, 1).rng_state(),
            g.fresh_state(42, 2).rng_state(),
            "each restart deals a different dice stream"
        );
    }

    #[test]
    fn new_with_seats_only_takes_two() {
        assert_eq!(Pig::new_with_seats(2).seats(), 2);
        assert_eq!(Pig::new_with_seats(2), Pig::new());
    }

    #[test]
    #[should_panic(expected = "pig needs exactly 2 players")]
    fn new_with_seats_rejects_other_counts() {
        let _ = Pig::new_with_seats(3);
    }

    #[test]
    fn ai_never_holds_at_zero_and_follows_thresholds() {
        let fresh = Pig::new();
        for difficulty in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
            assert_eq!(
                choose_move(&fresh, difficulty, &mut seeded(1)),
                Some(PigMove::Roll),
                "{difficulty:?} must roll with nothing to bank"
            );
        }

        let mut g = Pig::with_seed(3);
        g.turn_total = 5;
        for difficulty in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
            assert_eq!(choose_move(&g, difficulty, &mut seeded(1)), Some(PigMove::Roll));
        }

        // Medium holds at 20, Hard at 25 (scores level, seat 0 to move).
        g.turn_total = 19;
        assert_eq!(choose_move(&g, Difficulty::Medium, &mut seeded(1)), Some(PigMove::Roll));
        g.turn_total = 20;
        assert_eq!(choose_move(&g, Difficulty::Medium, &mut seeded(1)), Some(PigMove::Hold));
        g.turn_total = 24;
        assert_eq!(choose_move(&g, Difficulty::Hard, &mut seeded(1)), Some(PigMove::Roll));
        g.turn_total = 25;
        assert_eq!(choose_move(&g, Difficulty::Hard, &mut seeded(1)), Some(PigMove::Hold));

        // Easy's threshold tops out at 18, so 19+ is always a hold.
        g.turn_total = 19;
        for seed in 0..10u64 {
            assert_eq!(choose_move(&g, Difficulty::Easy, &mut seeded(seed)), Some(PigMove::Hold));
        }

        // Banking to 100 is held at every difficulty, even below threshold.
        g.scores = [97, 10];
        g.turn_total = 3;
        g.to_move = 0;
        for difficulty in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
            assert_eq!(choose_move(&g, difficulty, &mut seeded(1)), Some(PigMove::Hold));
        }

        // A finished game has no move.
        g.scores = [100, 0];
        assert_eq!(choose_move(&g, Difficulty::Hard, &mut seeded(1)), None);
        // ...and the trait version must not panic there either.
        assert_eq!(g.choose_move(Difficulty::Easy, &mut seeded(1)), PigMove::Roll);
    }

    #[test]
    fn hard_ai_pushes_when_behind_and_protects_a_lead() {
        let mut g = Pig::with_seed(3);
        // Behind against an opponent on 90 at a turn total a plain threshold
        // would bank: holding hands over the winning turn, so push on.
        g.scores = [40, 90];
        g.turn_total = 25;
        g.to_move = 0;
        assert_eq!(choose_move(&g, Difficulty::Hard, &mut seeded(1)), Some(PigMove::Roll));
        // But the moment the total banks to 100, Hard takes the win.
        g.turn_total = 60;
        assert_eq!(choose_move(&g, Difficulty::Hard, &mut seeded(1)), Some(PigMove::Hold));

        // Ahead: bank at 20 instead of pressing for 25.
        g.scores = [60, 40];
        g.turn_total = 20;
        assert_eq!(choose_move(&g, Difficulty::Hard, &mut seeded(1)), Some(PigMove::Hold));
    }

    #[test]
    fn session_ai_takes_its_turn_and_restart_resets() {
        let first_seed = seed_first_face(4);
        let mut s = Session::new(
            Pig::with_seed(first_seed),
            vec![SeatKind::Human, SeatKind::Ai(Difficulty::Hard)],
            7,
        );
        assert_eq!(s.to_move(), 0);
        assert!(!s.ai_to_move());

        // A safe first roll keeps the turn with the human.
        s.play_human(PigMove::Roll).unwrap();
        assert_eq!(s.to_move(), 0);
        assert!(!s.ai_to_move());

        s.play_human(PigMove::Hold).unwrap();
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
        assert_eq!(s.state().dice(), 0);
        assert_eq!(s.to_move(), 0);
        assert_ne!(s.state().rng_state(), first_seed, "restart mixes a fresh stream");
    }
}
