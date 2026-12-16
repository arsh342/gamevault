//! Simon: repeat an ever-growing sequence of colours from memory.
//!
//! # Difficulties
//! Level 0 (Easy, the original game): 4 pads, win at length [`TARGET`].
//! Level 1 (Medium): 6 pads, win at [`TARGET_MEDIUM`]. Level 2 (Hard):
//! 8 pads, win at [`TARGET_HARD`]. Levels above 2 clamp to Hard, and
//! [`Simon::new`] is plain Easy — level 0 reproduces the pre-level game
//! exactly (same seed, same colour stream). Playback *speed* per level
//! is a UI concern (the Android ViewModel), not a core rule.
//!
//! # Rules
//! - One seat (solo). At construction the sequence holds one random
//!   colour (a pad code of the game's level) and the game is in the
//!   *showing* phase.
//! - The UI plays the sequence back (pads lit one by one), then sends
//!   [`SimonMove::Begin`] to open the *input* phase. The player then
//!   presses colours in order: a correct press advances
//!   [`Simon::input_pos`]; completing the whole sequence scores that
//!   round, appends one new random colour, and returns to *showing*;
//!   a wrong press ends the game in a loss.
//! - Completing the length-`target` sequence wins (the level's target:
//!   [`TARGET`] / [`TARGET_MEDIUM`] / [`TARGET_HARD`]). No next colour
//!   is appended on the win: the sequence stays at the target length
//!   while the score reaches it.
//!
//! # Score
//! The score is the number of rounds *completed*
//! ([`Simon::rounds_completed`]). During play it equals
//! `sequence.len() - 1` (the round in progress is not scored yet); at
//! the win it is the level's target even though the sequence length
//! is also the target, which is why the count is carried in the state
//! rather than derived from the length alone.
//!
//! # Moves
//! [`SimonMove::Press`] encodes as the colour itself (0 up to the
//! level's pad count); [`SimonMove::Begin`] encodes as 255. Illegal moves (a press while
//! showing, `Begin` while already accepting input, any move once the
//! game is over) are no-ops in [`Rules::apply`], never panics.
//!
//! # Dice and replay
//! Colours are drawn from a SplitMix64 generator whose state is
//! carried in the game state (the Pig/Hangman pattern), so a position
//! plus its move log rebuilds byte-for-byte: one draw at construction
//! and one each time a round completes. The finaliser constants match
//! `crate::rng::derive_seed`; the draw is taken modulo the level's
//! pad count (unbiased for 4/8, which divide 2^64; negligible bias
//! for 6).

use crate::rng::derive_seed;
use crate::rules::{Outcome, Rules, Seat};

/// Difficulty tier: Easy (the original 4-pad game).
pub const LEVEL_EASY: u8 = 0;
/// Difficulty tier: Medium (6 pads).
pub const LEVEL_MEDIUM: u8 = 1;
/// Difficulty tier: Hard (8 pads).
pub const LEVEL_HARD: u8 = 2;

/// Number of pads/colours on Easy: red, green, blue, yellow (codes
/// 0–3). Kept as the level-0 pad count for existing callers/tests.
pub const COLOR_COUNT: u8 = 4;

/// Pad colour codes, in pad order (row-major on the Android board:
/// 2×2 on Easy, 3×2 on Medium, 4×2 on Hard).
pub const COLOR_RED: u8 = 0;
pub const COLOR_GREEN: u8 = 1;
pub const COLOR_BLUE: u8 = 2;
pub const COLOR_YELLOW: u8 = 3;
/// Medium/Hard pad 4.
pub const COLOR_PURPLE: u8 = 4;
/// Medium/Hard pad 5.
pub const COLOR_ORANGE: u8 = 5;
/// Hard pad 6.
pub const COLOR_PINK: u8 = 6;
/// Hard pad 7.
pub const COLOR_TEAL: u8 = 7;

/// `(pad_count, win_target)` per clamped level (0 Easy, 1 Medium,
/// 2 Hard): Easy is the original game, Medium/Hard need 8/16 more
/// rounds on top of more pads to memorise from.
fn level_params(level: u8) -> (u8, u16) {
    match level.min(LEVEL_HARD) {
        LEVEL_MEDIUM => (6, TARGET_MEDIUM),
        LEVEL_HARD => (8, TARGET_HARD),
        _ => (COLOR_COUNT, TARGET),
    }
}

/// Rounds that must be completed to win on Easy. Completing the
/// length-`TARGET` sequence wins the game.
pub const TARGET: u16 = 20;
/// Rounds to win on Medium (`TARGET + 8`).
pub const TARGET_MEDIUM: u16 = 28;
/// Rounds to win on Hard (`TARGET + 16`).
pub const TARGET_HARD: u16 = 36;

/// Phase: the UI is (or should be) showing the sequence; only
/// [`SimonMove::Begin`] is legal.
pub const PHASE_SHOWING: u8 = 0;
/// Phase: the player is repeating the sequence; only colour presses
/// are legal.
pub const PHASE_INPUT: u8 = 1;
/// Phase: the game ended in a win or a loss (see [`Rules::outcome`]).
pub const PHASE_OVER: u8 = 2;

/// Move code for [`SimonMove::Begin`] ("playback finished, my turn").
pub const BEGIN_CODE: u32 = 255;

/// Next SplitMix64 output, advancing `rng_state` (the same step and
/// finaliser as Pig's dice and `crate::rng::derive_seed`).
fn next_u64(rng_state: &mut u64) -> u64 {
    *rng_state = rng_state.wrapping_add(0x9E37_79B9_7F4A_7C15);
    let mut z = *rng_state;
    z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    z ^ (z >> 31)
}

/// Next colour (0–`pad_count`) from the SplitMix64 stream.
fn next_color(rng_state: &mut u64, pad_count: u8) -> u8 {
    (next_u64(rng_state) % u64::from(pad_count)) as u8
}

/// A Simon move: either "playback is done, start accepting input"
/// (code 255) or a pad press (code = colour, 0 up to the pad count).
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub enum SimonMove {
    /// The UI finished showing the sequence; switch to the input
    /// phase and reset the input position to 0.
    Begin,
    /// A pad press. The payload is the colour code (0–3 Easy, up to
    /// 5 Medium, up to 7 Hard).
    Press(u8),
}

#[derive(Clone, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub struct Simon {
    /// Difficulty tier: 0 Easy, 1 Medium, 2 Hard (clamped at build).
    level: u8,
    /// Pads in play at this level (4 / 6 / 8); colour codes range
    /// `0..pad_count`.
    pad_count: u8,
    /// Rounds that must be completed to win at this level.
    target: u16,
    /// The full sequence to repeat, colour codes `0..pad_count`.
    /// Grows by one appended colour per completed round (never on
    /// the win).
    sequence: Vec<u8>,
    /// How many colours of the current round have been pressed
    /// correctly. Equals `sequence.len()` once the winning round
    /// completes; 0 whenever a round (re)starts.
    input_pos: usize,
    /// One of [`PHASE_SHOWING`], [`PHASE_INPUT`], [`PHASE_OVER`].
    phase: u8,
    /// Rounds completed so far — the score. See the module docs for
    /// why this is not just `sequence.len() - 1`.
    rounds_completed: u16,
    /// SplitMix64 state for the colour stream; advanced once at
    /// construction and once per completed (non-winning) round.
    rng_state: u64,
}

impl Default for Simon {
    fn default() -> Self {
        Self::new(0)
    }
}

impl Simon {
    /// New Easy game (level 0) — the original 4-pad game.
    pub fn new(seed: u64) -> Self {
        Self::with_level(seed, LEVEL_EASY)
    }

    /// New game at `level` (clamped to at most Hard) whose first
    /// colour is drawn from `seed` by one SplitMix64 step, in the
    /// showing phase. Level 0 draws modulo 4, exactly like
    /// [`Simon::new`] always has.
    pub fn with_level(seed: u64, level: u8) -> Self {
        let level = level.min(LEVEL_HARD);
        let (pad_count, target) = level_params(level);
        let mut rng_state = seed;
        let first = next_color(&mut rng_state, pad_count);
        Self {
            level,
            pad_count,
            target,
            sequence: vec![first],
            input_pos: 0,
            phase: PHASE_SHOWING,
            rounds_completed: 0,
            rng_state,
        }
    }

    /// Difficulty tier: 0 Easy, 1 Medium, 2 Hard.
    pub fn level(&self) -> u8 {
        self.level
    }

    /// Pads in play at this level (4 / 6 / 8).
    pub fn pad_count(&self) -> u8 {
        self.pad_count
    }

    /// Rounds that must be completed to win at this level.
    pub fn target(&self) -> u16 {
        self.target
    }

    /// The sequence to repeat, colour codes `0..pad_count`.
    pub fn sequence(&self) -> &[u8] {
        &self.sequence
    }

    /// Colours correctly pressed in the current round so far.
    pub fn input_pos(&self) -> usize {
        self.input_pos
    }

    /// Current phase code: [`PHASE_SHOWING`] (0), [`PHASE_INPUT`] (1)
    /// or [`PHASE_OVER`] (2). The FFI board view only distinguishes
    /// showing/input while the game is ongoing; a finished game is
    /// reported through the snapshot outcome instead.
    pub fn phase_code(&self) -> u8 {
        self.phase
    }

    /// Rounds completed so far — the score (see the module docs).
    pub fn rounds_completed(&self) -> u16 {
        self.rounds_completed
    }

    /// The score: rounds completed. Alias of
    /// [`Simon::rounds_completed`].
    pub fn score(&self) -> u16 {
        self.rounds_completed
    }

    /// The 1-based round currently being shown or played. This is the
    /// sequence length: it stays at the level's target on the winning
    /// round (no colour is appended), and it is the round a loss
    /// fell on.
    pub fn round_number(&self) -> u16 {
        self.sequence.len() as u16
    }

    /// Current SplitMix64 state (the state the next colour draw
    /// advances from).
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }
}

impl Rules for Simon {
    type Move = SimonMove;

    fn seats(&self) -> u8 {
        1
    }

    fn to_move(&self) -> Seat {
        0
    }

    fn legal_moves(&self, out: &mut Vec<SimonMove>) {
        if self.outcome().is_over() {
            return;
        }
        match self.phase {
            PHASE_SHOWING => out.push(SimonMove::Begin),
            PHASE_INPUT => out.extend((0..self.pad_count).map(SimonMove::Press)),
            _ => {}
        }
    }

    fn apply(&mut self, mv: SimonMove) {
        if self.outcome().is_over() {
            return;
        }
        match mv {
            SimonMove::Begin => {
                // Only meaningful once playback is done; a stray
                // Begin during input must not reset progress.
                if self.phase == PHASE_SHOWING {
                    self.phase = PHASE_INPUT;
                    self.input_pos = 0;
                }
            }
            SimonMove::Press(colour) => {
                if self.phase != PHASE_INPUT || colour >= self.pad_count {
                    return;
                }
                match self.sequence.get(self.input_pos) {
                    Some(&expected) if expected == colour => {
                        self.input_pos += 1;
                        if self.input_pos >= self.sequence.len() {
                            self.rounds_completed = self.rounds_completed.saturating_add(1);
                            if self.rounds_completed >= self.target {
                                // Winning round complete: stop here
                                // instead of appending one more colour.
                                self.phase = PHASE_OVER;
                            } else {
                                let next = next_color(&mut self.rng_state, self.pad_count);
                                self.sequence.push(next);
                                self.input_pos = 0;
                                self.phase = PHASE_SHOWING;
                            }
                        }
                    }
                    // Wrong colour (or a corrupt position past the
                    // end): the game is lost where play stopped.
                    _ => {
                        self.phase = PHASE_OVER;
                    }
                }
            }
        }
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // `games_started == 0` is a plain reseed from `seed`.
        // Restarts mix the restart count in (as Pig does for its dice
        // stream) so a restarted game does not replay the identical
        // colour sequence. The level (pads/target) always carries
        // over — a restart is the same difficulty, freshly dealt.
        if games_started == 0 {
            Self::with_level(seed, self.level)
        } else {
            Self::with_level(derive_seed(seed, games_started), self.level)
        }
    }

    fn outcome(&self) -> Outcome {
        if self.phase != PHASE_OVER {
            Outcome::Ongoing
        } else if self.rounds_completed >= self.target {
            Outcome::Won(0)
        } else {
            Outcome::Lost(0)
        }
    }

    fn is_legal(&self, mv: SimonMove) -> bool {
        if self.outcome().is_over() {
            return false;
        }
        match mv {
            SimonMove::Begin => self.phase == PHASE_SHOWING,
            SimonMove::Press(colour) => self.phase == PHASE_INPUT && colour < self.pad_count,
        }
    }

    fn encode_move(&self, mv: SimonMove) -> u32 {
        match mv {
            SimonMove::Begin => BEGIN_CODE,
            SimonMove::Press(colour) => u32::from(colour),
        }
    }

    fn decode_move(&self, code: u32) -> Option<SimonMove> {
        if code < u32::from(self.pad_count) {
            Some(SimonMove::Press(code as u8))
        } else if code == BEGIN_CODE {
            Some(SimonMove::Begin)
        } else {
            None
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    use crate::rules::Rules as _;

    /// Stage a Simon mid-input: the given sequence, nothing pressed
    /// yet, `seq.len() - 1` rounds already completed, and the given
    /// RNG state for any future appends.
    fn from_sequence(sequence: Vec<u8>, rng_state: u64) -> Simon {
        assert!(!sequence.is_empty());
        assert!(sequence.iter().all(|&c| c < COLOR_COUNT));
        Simon {
            level: LEVEL_EASY,
            pad_count: COLOR_COUNT,
            target: TARGET,
            rounds_completed: (sequence.len() - 1) as u16,
            sequence,
            input_pos: 0,
            phase: PHASE_INPUT,
            rng_state,
        }
    }

    /// A colour that is definitely wrong where `expected` is wanted.
    fn wrong_colour(expected: u8) -> u8 {
        (expected + 1) % COLOR_COUNT
    }

    /// Play `rounds` perfect rounds (Begin + the sequence as staged),
    /// recording every move into `moves`.
    fn play_perfect_rounds(game: &mut Simon, moves: &mut Vec<SimonMove>, rounds: usize) {
        for _ in 0..rounds {
            assert!(game.is_legal(SimonMove::Begin), "must show before input");
            moves.push(SimonMove::Begin);
            game.apply(SimonMove::Begin);
            assert_eq!(game.phase_code(), PHASE_INPUT);
            let sequence = game.sequence().to_vec();
            for colour in sequence {
                let mv = SimonMove::Press(colour);
                assert!(game.is_legal(mv));
                moves.push(mv);
                game.apply(mv);
            }
        }
    }

    #[test]
    fn initial_state_is_length_one_showing() {
        let g = Simon::new(42);
        assert_eq!(g.seats(), 1);
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.sequence().len(), 1);
        assert!(g.sequence()[0] < COLOR_COUNT);
        assert_eq!(g.phase_code(), PHASE_SHOWING);
        assert_eq!(g.input_pos(), 0);
        assert_eq!(g.rounds_completed(), 0);
        assert_eq!(g.score(), 0);
        assert_eq!(g.round_number(), 1);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert_eq!(moves, vec![SimonMove::Begin]);
    }

    #[test]
    fn construction_is_deterministic_for_a_fixed_seed() {
        let first = Simon::new(42);
        let second = Simon::new(42);
        assert_eq!(first, second, "same seed, same first colour and RNG state");
        assert_eq!(first.rng_state(), second.rng_state());
        assert_ne!(first.rng_state(), 42, "construction draws the first colour");
    }

    #[test]
    fn press_during_showing_is_illegal_and_a_noop() {
        let mut g = Simon::new(3);
        let colour = g.sequence()[0];
        assert!(!g.is_legal(SimonMove::Press(colour)));
        assert!(!g.is_legal(SimonMove::Press(COLOR_COUNT)));
        let before = g.clone();
        g.apply(SimonMove::Press(colour));
        assert_eq!(g, before, "even the right colour does nothing while showing");
        assert_eq!(g.phase_code(), PHASE_SHOWING);
    }

    #[test]
    fn begin_enters_input_and_stray_begin_keeps_progress() {
        let mut g = Simon::new(5);
        assert!(g.is_legal(SimonMove::Begin));
        g.apply(SimonMove::Begin);
        assert_eq!(g.phase_code(), PHASE_INPUT);
        assert_eq!(g.input_pos(), 0);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert_eq!(
            moves,
            vec![
                SimonMove::Press(COLOR_RED),
                SimonMove::Press(COLOR_GREEN),
                SimonMove::Press(COLOR_BLUE),
                SimonMove::Press(COLOR_YELLOW),
            ]
        );

        // Grow to a length-2 sequence, re-enter input, press the
        // first colour, then a stray Begin must not reset progress.
        let first = g.sequence()[0];
        g.apply(SimonMove::Press(first));
        assert_eq!(g.phase_code(), PHASE_SHOWING);
        g.apply(SimonMove::Begin);
        let first = g.sequence()[0];
        g.apply(SimonMove::Press(first));
        assert_eq!(g.input_pos(), 1);
        assert!(!g.is_legal(SimonMove::Begin));
        let before = g.clone();
        g.apply(SimonMove::Begin);
        assert_eq!(g, before, "Begin during input changes nothing");
        assert_eq!(g.input_pos(), 1);
    }

    #[test]
    fn correct_presses_advance_then_extend_the_sequence() {
        let mut g = Simon::new(9);
        let first = g.sequence()[0];
        g.apply(SimonMove::Begin);
        g.apply(SimonMove::Press(first));
        // Round 1 complete: one colour appended, back to showing,
        // score is the completed round, progress reset.
        assert_eq!(g.phase_code(), PHASE_SHOWING);
        assert_eq!(g.sequence().len(), 2);
        assert_eq!(g.sequence()[0], first, "the old prefix is preserved");
        assert!(g.sequence()[1] < COLOR_COUNT);
        assert_eq!(g.input_pos(), 0);
        assert_eq!(g.rounds_completed(), 1);
        assert_eq!(g.score(), 1);
        assert_eq!(g.round_number(), 2);
        assert_eq!(g.score(), g.round_number() - 1, "score trails the round in play");
        assert_eq!(g.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn wrong_press_loses_and_freezes_the_game() {
        let mut g = from_sequence(vec![COLOR_RED, COLOR_GREEN], 7);
        // One correct press first: still ongoing, nothing scored yet.
        g.apply(SimonMove::Press(COLOR_RED));
        assert_eq!(g.input_pos(), 1);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert_eq!(g.score(), 1, "the staged length-2 round is not complete yet");

        g.apply(SimonMove::Press(COLOR_RED)); // green was wanted
        assert_eq!(g.outcome(), Outcome::Lost(0));
        assert_eq!(g.phase_code(), PHASE_OVER);
        assert_eq!(g.input_pos(), 1, "play stopped at the failing press");
        assert_eq!(g.rounds_completed(), 1);
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.is_empty());

        // Everything after the loss is a harmless no-op.
        let before = g.clone();
        for mv in [SimonMove::Begin, SimonMove::Press(COLOR_GREEN)] {
            assert!(!g.is_legal(mv));
            g.apply(mv);
        }
        assert_eq!(g, before);
    }

    #[test]
    fn wrong_first_press_loses_with_zero_score() {
        let mut g = Simon::new(13);
        g.apply(SimonMove::Begin);
        let expected = g.sequence()[0];
        g.apply(SimonMove::Press(wrong_colour(expected)));
        assert_eq!(g.outcome(), Outcome::Lost(0));
        assert_eq!(g.phase_code(), PHASE_OVER);
        assert_eq!(g.score(), 0);
        assert_eq!(g.round_number(), 1);
    }

    #[test]
    fn completing_round_20_wins_without_appending() {
        let sequence: Vec<u8> = (0..TARGET as usize).map(|i| (i as u8) % COLOR_COUNT).collect();
        let mut g = from_sequence(sequence.clone(), 7);
        assert_eq!(g.round_number(), TARGET);
        assert_eq!(g.score(), TARGET - 1);
        assert_eq!(g.outcome(), Outcome::Ongoing);

        for (i, &colour) in sequence.iter().enumerate() {
            assert!(g.is_legal(SimonMove::Press(colour)), "press {i}");
            g.apply(SimonMove::Press(colour));
        }

        assert_eq!(g.outcome(), Outcome::Won(0));
        assert_eq!(g.phase_code(), PHASE_OVER);
        assert_eq!(g.score(), TARGET, "the winning round counts");
        assert_eq!(g.rounds_completed(), TARGET);
        assert_eq!(g.sequence().len(), TARGET as usize, "no 21st colour appended");
        assert_eq!(g.sequence(), sequence.as_slice());
        assert_eq!(g.input_pos(), TARGET as usize);
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.is_empty());
        let before = g.clone();
        g.apply(SimonMove::Press(COLOR_RED));
        g.apply(SimonMove::Begin);
        assert_eq!(g, before, "no moves after a win");
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = Simon::new(1);
        assert_eq!(g.encode_move(SimonMove::Begin), 255);
        assert_eq!(g.encode_move(SimonMove::Begin), BEGIN_CODE);
        for colour in [COLOR_RED, COLOR_GREEN, COLOR_BLUE, COLOR_YELLOW] {
            let mv = SimonMove::Press(colour);
            assert_eq!(g.encode_move(mv), u32::from(colour));
            assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv));
        }
        assert_eq!(g.decode_move(g.encode_move(SimonMove::Begin)), Some(SimonMove::Begin));
        // Codes 4..=254 (and anything above 255) are not moves.
        for code in [4u32, 100, 254, 256, u32::MAX] {
            assert_eq!(g.decode_move(code), None, "code {code} must be rejected");
        }
    }

    #[test]
    fn deterministic_replay_same_seed_same_state() {
        let mut first = Simon::new(0xC0FFEE);
        let mut moves = Vec::new();
        play_perfect_rounds(&mut first, &mut moves, 5);
        assert_eq!(first.sequence().len(), 6, "one append per completed round");
        assert_eq!(first.score(), 5);
        assert_eq!(first.phase_code(), PHASE_SHOWING);
        assert!(first.sequence().iter().all(|&c| c < COLOR_COUNT));

        // Replaying the move log on a fresh game with the same seed
        // rebuilds the identical state (sequence, phase, RNG state).
        let mut replay = Simon::new(0xC0FFEE);
        for &mv in &moves {
            assert!(replay.is_legal(mv), "replay move {mv:?} must be legal");
            replay.apply(mv);
        }
        assert_eq!(first, replay);
    }

    #[test]
    fn level_zero_reproduces_legacy_new_exactly() {
        assert_eq!(Simon::with_level(42, 0), Simon::new(42));
        let mut legacy = Simon::new(0xC0FFEE);
        let mut levelled = Simon::with_level(0xC0FFEE, 0);
        let mut legacy_moves = Vec::new();
        let mut levelled_moves = Vec::new();
        play_perfect_rounds(&mut legacy, &mut legacy_moves, 5);
        play_perfect_rounds(&mut levelled, &mut levelled_moves, 5);
        assert_eq!(legacy, levelled, "level 0 is the pre-level game, byte for byte");
        assert_eq!(legacy_moves, levelled_moves);
        assert_eq!(levelled.level(), LEVEL_EASY);
        assert_eq!(levelled.pad_count(), COLOR_COUNT);
        assert_eq!(levelled.target(), TARGET);
    }

    #[test]
    fn levels_give_pad_counts_and_targets() {
        for (level, pads, target) in
            [(LEVEL_EASY, 4u8, 20u16), (LEVEL_MEDIUM, 6u8, 28u16), (LEVEL_HARD, 8u8, 36u16)]
        {
            let g = Simon::with_level(7, level);
            assert_eq!(g.level(), level, "level {level}");
            assert_eq!(g.pad_count(), pads, "level {level} pad count");
            assert_eq!(g.target(), target, "level {level} win target");
            assert_eq!(g.sequence().len(), 1);
            assert!(g.sequence()[0] < pads, "first colour within level pads");
        }
        // Levels above Hard clamp to Hard, like the other levelled solos.
        let clamped = Simon::with_level(7, 9);
        assert_eq!(clamped.level(), LEVEL_HARD);
        assert_eq!(clamped.pad_count(), 8);
        assert_eq!(clamped.target(), 36);
    }

    #[test]
    fn medium_and_hard_sequences_stay_within_pad_range() {
        for level in [LEVEL_MEDIUM, LEVEL_HARD] {
            let mut g = Simon::with_level(0xC0FFEE, level);
            let mut moves = Vec::new();
            play_perfect_rounds(&mut g, &mut moves, 6);
            assert_eq!(g.sequence().len(), 7, "level {level}: one append per round");
            assert_eq!(g.score(), 6);
            assert!(
                g.sequence().iter().all(|&c| c < g.pad_count()),
                "level {level}: every colour is a real pad"
            );
            // Replay determinism at this level.
            let mut replay = Simon::with_level(0xC0FFEE, level);
            for mv in &moves {
                assert!(replay.is_legal(*mv), "level {level} replay move {mv:?}");
                replay.apply(*mv);
            }
            assert_eq!(g, replay, "level {level} replay rebuilds the state");
        }
    }

    #[test]
    fn win_at_target_per_level() {
        for level in [LEVEL_EASY, LEVEL_MEDIUM, LEVEL_HARD] {
            let mut g = Simon::with_level(11, level);
            let target = g.target() as usize;
            let mut moves = Vec::new();
            play_perfect_rounds(&mut g, &mut moves, target);
            assert_eq!(g.outcome(), Outcome::Won(0), "level {level} wins at its target");
            assert_eq!(g.score(), g.target(), "level {level} score is its target");
            assert_eq!(g.sequence().len(), target, "level {level}: no colour past the win");
            assert_eq!(g.phase_code(), PHASE_OVER);
            let mut rest = Vec::new();
            g.legal_moves(&mut rest);
            assert!(rest.is_empty(), "level {level}: no moves after the win");
        }
    }

    #[test]
    fn pad_legality_and_codes_follow_the_level() {
        // Medium: pads 0-5 legal while input is open; 6+ are not, and the
        // move-code decoding range follows the pad count too.
        let mut medium = Simon::with_level(5, LEVEL_MEDIUM);
        medium.apply(SimonMove::Begin);
        assert!(medium.is_legal(SimonMove::Press(5)));
        assert!(!medium.is_legal(SimonMove::Press(6)));
        assert_eq!(medium.decode_move(5), Some(SimonMove::Press(5)));
        assert_eq!(medium.decode_move(6), None);
        let mut moves = Vec::new();
        medium.legal_moves(&mut moves);
        assert_eq!(moves.len(), 6, "one legal press per Medium pad");

        let mut hard = Simon::with_level(5, LEVEL_HARD);
        hard.apply(SimonMove::Begin);
        assert!(hard.is_legal(SimonMove::Press(7)));
        assert!(!hard.is_legal(SimonMove::Press(8)));
        assert_eq!(hard.decode_move(7), Some(SimonMove::Press(7)));
        assert_eq!(hard.decode_move(8), None);
        assert_eq!(hard.encode_move(SimonMove::Press(7)), 7);

        // Easy keeps rejecting the new pads' codes, exactly as before.
        let easy = Simon::new(5);
        assert_eq!(easy.decode_move(4), None);
        assert_eq!(easy.decode_move(7), None);
    }

    #[test]
    fn fresh_state_preserves_level() {
        let g = Simon::with_level(9, LEVEL_HARD);
        assert_eq!(g.fresh_state(42, 0), Simon::with_level(42, LEVEL_HARD));
        let restarted = g.fresh_state(42, 1);
        assert_eq!(restarted.level(), LEVEL_HARD);
        assert_eq!(restarted.pad_count(), 8);
        assert_eq!(restarted.target(), 36);
        assert_eq!(restarted.sequence().len(), 1);
    }

    #[test]
    fn fresh_state_reseeds_and_mixes_restarts() {
        let g = Simon::new(9);
        let fresh = g.fresh_state(42, 0);
        assert_eq!(fresh, Simon::new(42), "games_started == 0 is a plain reseed");
        assert_eq!(fresh.sequence().len(), 1);
        assert_eq!(fresh.phase_code(), PHASE_SHOWING);
        assert_eq!(fresh.score(), 0);
        assert_eq!(fresh.round_number(), 1);
        assert_ne!(
            g.fresh_state(42, 1).rng_state(),
            g.fresh_state(42, 2).rng_state(),
            "each restart deals a different colour stream"
        );
    }
}
