//! Memory Match. See PARITY.md §5.
//!
//! # Board
//! [`COLUMNS`] columns × 4/5/6 rows (Easy/Medium/Hard): 8/10/12 pairs. Cards
//! are numbered 0.. row by row. Each card's face is a symbol id below
//! [`SYMBOL_POOL`]; the UI maps ids to art (emoji, icons, a theme). Which
//! symbols are used and where they go comes from the seed.
//!
//! # Turn flow
//! 1. [`Memory::flip`] a face-down card: it turns face up.
//! 2. Flip a second card. That's one move.
//!    - Same symbol: both stay up as a matched pair, the player scores, and
//!      (in two-player mode) keeps the turn.
//!    - Different: the phase becomes [`Phase::MismatchPending`]. The UI shows
//!      both cards for about 800 ms, then calls [`Memory::resolve`], which
//!      turns them back down and passes the turn. If the player flips another
//!      card first, the pending pair is resolved automatically.
//! 3. The game ends when every pair is matched.
//!
//! Solo games are always won; the score to beat is the fewest moves (a tie
//! is not a new best). In two-player mode the player with more pairs wins.

use crate::puzzle::{PuzzleDifficulty, PuzzleResult, PuzzleStatus, PuzzleTimer, improves_best};
use crate::rng::seeded;
use rand::seq::SliceRandom;
use serde::{Deserialize, Serialize};

pub const COLUMNS: u8 = 4;
/// Number of distinct symbols the UI must provide art for (ids `0..SYMBOL_POOL`).
pub const SYMBOL_POOL: u8 = 32;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub enum MemoryMode {
    Solo,
    /// Two players on one device taking turns.
    TwoPlayer,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct MemoryConfig {
    difficulty: PuzzleDifficulty,
    mode: MemoryMode,
}

impl MemoryConfig {
    /// Easy, Medium or Hard.
    pub fn new(difficulty: PuzzleDifficulty, mode: MemoryMode) -> Result<Self, MemoryError> {
        match difficulty {
            PuzzleDifficulty::Easy | PuzzleDifficulty::Medium | PuzzleDifficulty::Hard => {
                Ok(Self { difficulty, mode })
            }
            _ => Err(MemoryError::UnsupportedDifficulty),
        }
    }

    pub fn difficulty(&self) -> PuzzleDifficulty {
        self.difficulty
    }

    pub fn mode(&self) -> MemoryMode {
        self.mode
    }

    /// 4, 5 or 6.
    pub fn rows(&self) -> u8 {
        match self.difficulty {
            PuzzleDifficulty::Easy => 4,
            PuzzleDifficulty::Medium => 5,
            _ => 6,
        }
    }

    pub fn pairs(&self) -> u8 {
        self.rows() * COLUMNS / 2
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum MemoryError {
    UnsupportedDifficulty,
    GameOver,
    /// The game is paused; call [`Memory::resume`] first.
    Paused,
    OutOfBounds,
    /// The card is already face up or matched.
    NotFaceDown,
    /// [`Memory::resolve`] was called with no mismatched pair showing.
    NothingToResolve,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub enum CardState {
    FaceDown,
    FaceUp,
    Matched,
}

/// One card. The UI should only draw `symbol` when the card isn't face down.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct Card {
    pub symbol: u8,
    pub state: CardState,
    /// The player (0 or 1) who matched this card.
    pub matched_by: Option<u8>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum Phase {
    AwaitingFirst,
    AwaitingSecond {
        first: u8,
    },
    /// Two different cards are showing; call [`Memory::resolve`] after a short delay.
    MismatchPending {
        first: u8,
        second: u8,
    },
    Finished,
}

/// What a flip did.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum FlipOutcome {
    /// The first card of a move is up.
    First,
    /// The second card matched the first. The same player goes again.
    Match,
    /// The second card didn't match: [`Phase::MismatchPending`].
    Mismatch,
    /// The last pair was matched; the game is over.
    Finished,
}

/// The result of a finished game.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct MemoryResult {
    /// `won` is true for every finished solo game, and for a finished
    /// two-player game (who won is in `winner`). `moves` counts pairs flipped
    /// by everyone.
    pub puzzle: PuzzleResult,
    pub mode: MemoryMode,
    /// Pairs found by player 0 and player 1 (player 1 is always 0 in solo).
    pub scores: [u32; 2],
    /// Two-player winner, or `None` for a tie. `Some(0)` in solo.
    pub winner: Option<u8>,
}

impl MemoryResult {
    /// True if this solo game beats the saved best (fewest moves). A tie is not
    /// a new best. `None` or `Some(0)` means no best yet.
    pub fn is_new_best(&self, previous_best_moves: Option<u32>) -> bool {
        self.mode == MemoryMode::Solo
            && improves_best(previous_best_moves.map(u64::from), self.puzzle.moves as u64)
    }
}

#[derive(Clone, Debug)]
pub struct Memory {
    config: MemoryConfig,
    cards: Vec<Card>,
    phase: Phase,
    current_player: u8,
    scores: [u32; 2],
    moves: u32,
    status: PuzzleStatus,
    timer: PuzzleTimer,
    result: Option<MemoryResult>,
}

impl Memory {
    /// Deals a shuffled board. The same config and seed always deal the same board.
    pub fn new(config: MemoryConfig, seed: u64) -> Self {
        let mut rng = seeded(seed);
        let mut pool: Vec<u8> = (0..SYMBOL_POOL).collect();
        let (symbols, _) = pool.partial_shuffle(&mut rng, config.pairs() as usize);
        let mut deck: Vec<u8> = symbols.iter().flat_map(|&s| [s, s]).collect();
        deck.shuffle(&mut rng);
        let cards = deck
            .into_iter()
            .map(|symbol| Card { symbol, state: CardState::FaceDown, matched_by: None })
            .collect();
        Self {
            config,
            cards,
            phase: Phase::AwaitingFirst,
            current_player: 0,
            scores: [0; 2],
            moves: 0,
            status: PuzzleStatus::Ready,
            timer: PuzzleTimer::new(),
            result: None,
        }
    }

    // ----- Read access for the UI -----

    pub fn config(&self) -> &MemoryConfig {
        &self.config
    }

    pub fn rows(&self) -> u8 {
        self.config.rows()
    }

    pub fn columns(&self) -> u8 {
        COLUMNS
    }

    /// All cards, row by row.
    pub fn cards(&self) -> &[Card] {
        &self.cards
    }

    pub fn card(&self, index: u8) -> Option<Card> {
        self.cards.get(index as usize).copied()
    }

    pub fn phase(&self) -> Phase {
        self.phase
    }

    pub fn status(&self) -> PuzzleStatus {
        self.status
    }

    /// Whose turn it is (always 0 in solo).
    pub fn current_player(&self) -> u8 {
        self.current_player
    }

    /// Pairs found by each player.
    pub fn scores(&self) -> [u32; 2] {
        self.scores
    }

    /// Pairs flipped so far (one move = two flips).
    pub fn moves(&self) -> u32 {
        self.moves
    }

    pub fn pairs_left(&self) -> u32 {
        self.config.pairs() as u32 - self.scores[0] - self.scores[1]
    }

    pub fn result(&self) -> Option<MemoryResult> {
        self.result
    }

    // ----- Time -----

    /// Starts the timer (otherwise the first flip starts it).
    pub fn start(&mut self, now_ms: u64) {
        if self.status == PuzzleStatus::Ready {
            self.status = PuzzleStatus::Playing;
            self.timer.start(now_ms);
        }
    }

    /// Pauses the timer; flips are refused until [`Memory::resume`].
    pub fn pause(&mut self, now_ms: u64) {
        if !self.status.is_over() {
            self.timer.pause(now_ms);
        }
    }

    pub fn resume(&mut self, now_ms: u64) {
        self.timer.resume(now_ms);
    }

    pub fn is_paused(&self) -> bool {
        self.timer.is_paused()
    }

    pub fn elapsed_ms(&self, now_ms: u64) -> u64 {
        self.timer.elapsed_ms(now_ms)
    }

    // ----- Actions -----

    /// Flips a face-down card. A pending mismatch is resolved first.
    pub fn flip(&mut self, index: u8, now_ms: u64) -> Result<FlipOutcome, MemoryError> {
        if self.status.is_over() {
            return Err(MemoryError::GameOver);
        }
        if self.is_paused() {
            return Err(MemoryError::Paused);
        }
        let i = index as usize;
        if i >= self.cards.len() {
            return Err(MemoryError::OutOfBounds);
        }
        if matches!(self.phase, Phase::MismatchPending { .. }) {
            self.resolve()?;
        }
        if self.cards[i].state != CardState::FaceDown {
            return Err(MemoryError::NotFaceDown);
        }
        self.start(now_ms);
        self.cards[i].state = CardState::FaceUp;
        match self.phase {
            Phase::AwaitingFirst => {
                self.phase = Phase::AwaitingSecond { first: index };
                Ok(FlipOutcome::First)
            }
            Phase::AwaitingSecond { first } => {
                self.moves += 1;
                let f = first as usize;
                if self.cards[f].symbol != self.cards[i].symbol {
                    self.phase = Phase::MismatchPending { first, second: index };
                    return Ok(FlipOutcome::Mismatch);
                }
                for c in [f, i] {
                    self.cards[c].state = CardState::Matched;
                    self.cards[c].matched_by = Some(self.current_player);
                }
                self.scores[self.current_player as usize] += 1;
                self.phase = Phase::AwaitingFirst;
                if self.pairs_left() == 0 {
                    self.finish(now_ms);
                    Ok(FlipOutcome::Finished)
                } else {
                    Ok(FlipOutcome::Match)
                }
            }
            Phase::MismatchPending { .. } | Phase::Finished => unreachable!("handled above"),
        }
    }

    /// Turns a mismatched pair back down and passes the turn (two-player).
    /// Call it after showing the pair for about 800 ms.
    pub fn resolve(&mut self) -> Result<(), MemoryError> {
        let Phase::MismatchPending { first, second } = self.phase else {
            return Err(MemoryError::NothingToResolve);
        };
        for c in [first, second] {
            self.cards[c as usize].state = CardState::FaceDown;
        }
        if self.config.mode == MemoryMode::TwoPlayer {
            self.current_player = 1 - self.current_player;
        }
        self.phase = Phase::AwaitingFirst;
        Ok(())
    }

    fn finish(&mut self, now_ms: u64) {
        self.status = PuzzleStatus::Won;
        self.phase = Phase::Finished;
        self.timer.stop(now_ms);
        let winner = match self.config.mode {
            MemoryMode::Solo => Some(0),
            MemoryMode::TwoPlayer => match self.scores[0].cmp(&self.scores[1]) {
                std::cmp::Ordering::Greater => Some(0),
                std::cmp::Ordering::Less => Some(1),
                std::cmp::Ordering::Equal => None,
            },
        };
        self.result = Some(MemoryResult {
            puzzle: PuzzleResult {
                difficulty: self.config.difficulty,
                won: true,
                elapsed_ms: self.timer.elapsed_ms(now_ms),
                moves: self.moves,
                hints_used: 0,
                mistakes: 0,
            },
            mode: self.config.mode,
            scores: self.scores,
            winner,
        });
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use proptest::prelude::*;

    fn game(d: PuzzleDifficulty, mode: MemoryMode, seed: u64) -> Memory {
        Memory::new(MemoryConfig::new(d, mode).unwrap(), seed)
    }

    /// Index of the card matching `i`.
    fn partner(g: &Memory, i: u8) -> u8 {
        (0..g.cards.len() as u8)
            .find(|&j| j != i && g.cards[j as usize].symbol == g.cards[i as usize].symbol)
            .unwrap()
    }

    /// A card that doesn't match `i` and is face down.
    fn non_partner(g: &Memory, i: u8) -> u8 {
        (0..g.cards.len() as u8)
            .find(|&j| {
                j != i
                    && g.cards[j as usize].symbol != g.cards[i as usize].symbol
                    && g.cards[j as usize].state == CardState::FaceDown
            })
            .unwrap()
    }

    fn symbol_counts(g: &Memory) -> std::collections::HashMap<u8, usize> {
        let mut counts = std::collections::HashMap::new();
        for c in &g.cards {
            *counts.entry(c.symbol).or_default() += 1;
        }
        counts
    }

    #[test]
    fn board_sizes_match_the_old_app() {
        for (d, rows, pairs) in [
            (PuzzleDifficulty::Easy, 4, 8),
            (PuzzleDifficulty::Medium, 5, 10),
            (PuzzleDifficulty::Hard, 6, 12),
        ] {
            let g = game(d, MemoryMode::Solo, 1);
            assert_eq!(g.rows(), rows);
            assert_eq!(g.columns(), 4);
            assert_eq!(g.cards().len(), rows as usize * 4);
            assert_eq!(g.config().pairs(), pairs);
            assert_eq!(symbol_counts(&g).len(), pairs as usize);
        }
        assert_eq!(
            MemoryConfig::new(PuzzleDifficulty::Expert, MemoryMode::Solo),
            Err(MemoryError::UnsupportedDifficulty)
        );
    }

    #[test]
    fn deals_are_deterministic_per_seed() {
        let a = game(PuzzleDifficulty::Hard, MemoryMode::Solo, 5);
        let b = game(PuzzleDifficulty::Hard, MemoryMode::Solo, 5);
        let c = game(PuzzleDifficulty::Hard, MemoryMode::Solo, 6);
        assert_eq!(a.cards, b.cards);
        assert_ne!(a.cards, c.cards);
    }

    #[test]
    fn a_match_stays_up_and_keeps_the_turn() {
        let mut g = game(PuzzleDifficulty::Easy, MemoryMode::TwoPlayer, 2);
        let p = partner(&g, 0);
        assert_eq!(g.flip(0, 0), Ok(FlipOutcome::First));
        assert_eq!(g.phase(), Phase::AwaitingSecond { first: 0 });
        assert_eq!(g.flip(0, 0), Err(MemoryError::NotFaceDown));
        assert_eq!(g.flip(p, 0), Ok(FlipOutcome::Match));
        assert_eq!(g.card(0).unwrap().state, CardState::Matched);
        assert_eq!(g.card(p).unwrap().matched_by, Some(0));
        assert_eq!(g.current_player(), 0, "a match keeps the turn");
        assert_eq!(g.scores(), [1, 0]);
        assert_eq!(g.moves(), 1);
        assert_eq!(g.flip(p, 0), Err(MemoryError::NotFaceDown));
    }

    #[test]
    fn a_miss_waits_for_resolve_and_passes_the_turn() {
        let mut g = game(PuzzleDifficulty::Easy, MemoryMode::TwoPlayer, 2);
        let other = non_partner(&g, 0);
        g.flip(0, 0).unwrap();
        assert_eq!(g.flip(other, 0), Ok(FlipOutcome::Mismatch));
        assert_eq!(g.phase(), Phase::MismatchPending { first: 0, second: other });
        assert_eq!(g.card(0).unwrap().state, CardState::FaceUp, "both stay visible until resolved");
        assert_eq!(g.current_player(), 0);
        g.resolve().unwrap();
        assert_eq!(g.card(0).unwrap().state, CardState::FaceDown);
        assert_eq!(g.card(other).unwrap().state, CardState::FaceDown);
        assert_eq!(g.current_player(), 1);
        assert_eq!(g.resolve(), Err(MemoryError::NothingToResolve));
        assert_eq!(g.moves(), 1);
    }

    #[test]
    fn next_flip_auto_resolves_a_pending_miss() {
        let mut g = game(PuzzleDifficulty::Easy, MemoryMode::TwoPlayer, 3);
        let other = non_partner(&g, 0);
        g.flip(0, 0).unwrap();
        g.flip(other, 0).unwrap();
        // Tapping one of the shown cards resolves, then flips it as a new first card.
        assert_eq!(g.flip(0, 0), Ok(FlipOutcome::First));
        assert_eq!(g.current_player(), 1);
        assert_eq!(g.card(other).unwrap().state, CardState::FaceDown);
        assert_eq!(g.phase(), Phase::AwaitingSecond { first: 0 });
    }

    #[test]
    fn solo_never_passes_the_turn() {
        let mut g = game(PuzzleDifficulty::Easy, MemoryMode::Solo, 3);
        let other = non_partner(&g, 0);
        g.flip(0, 0).unwrap();
        g.flip(other, 0).unwrap();
        g.resolve().unwrap();
        assert_eq!(g.current_player(), 0);
    }

    /// Plays perfectly (always flipping a known pair) and returns the game.
    fn play_out(mut g: Memory, start: u64, end: u64) -> Memory {
        g.start(start);
        while g.pairs_left() > 0 {
            let i = (0..g.cards.len() as u8)
                .find(|&i| g.cards[i as usize].state == CardState::FaceDown)
                .unwrap();
            g.flip(i, start).unwrap();
            g.flip(partner(&g, i), end).unwrap();
        }
        g
    }

    #[test]
    fn finishing_produces_a_result() {
        let g = play_out(game(PuzzleDifficulty::Medium, MemoryMode::Solo, 4), 1_000, 31_000);
        assert_eq!(g.status(), PuzzleStatus::Won);
        assert_eq!(g.phase(), Phase::Finished);
        let r = g.result().unwrap();
        assert!(r.puzzle.won);
        assert_eq!(r.puzzle.moves, 10);
        assert_eq!(r.puzzle.elapsed_ms, 30_000);
        assert_eq!(r.puzzle.difficulty, PuzzleDifficulty::Medium);
        assert_eq!(r.winner, Some(0));
        let mut g = g;
        assert_eq!(g.flip(0, 0), Err(MemoryError::GameOver));
    }

    /// PARITY §5 minor issue: a tie with the best score must not count as a new best.
    #[test]
    fn best_score_needs_strictly_fewer_moves() {
        let r = play_out(game(PuzzleDifficulty::Easy, MemoryMode::Solo, 4), 0, 1).result().unwrap();
        assert_eq!(r.puzzle.moves, 8);
        assert!(r.is_new_best(None));
        assert!(r.is_new_best(Some(0)), "0 means not set (old app)");
        assert!(r.is_new_best(Some(9)));
        assert!(!r.is_new_best(Some(8)), "a tie is not a new best");
        assert!(!r.is_new_best(Some(7)));
    }

    #[test]
    fn two_player_winner_and_tie() {
        let g = play_out(game(PuzzleDifficulty::Easy, MemoryMode::TwoPlayer, 4), 0, 1);
        let r = g.result().unwrap();
        assert_eq!(r.scores, [8, 0]);
        assert_eq!(r.winner, Some(0));
        assert!(!r.is_new_best(None), "two-player games don't set best scores");

        // Player 0 matches four pairs and misses; player 1 matches the other four.
        let mut g = game(PuzzleDifficulty::Easy, MemoryMode::TwoPlayer, 4);
        let first_down = |g: &Memory| {
            (0..16u8).find(|&i| g.cards[i as usize].state == CardState::FaceDown).unwrap()
        };
        let match_one = |g: &mut Memory| {
            let i = first_down(g);
            g.flip(i, 0).unwrap();
            g.flip(partner(g, i), 0).unwrap();
        };
        for _ in 0..4 {
            match_one(&mut g);
        }
        let i = first_down(&g);
        g.flip(i, 0).unwrap();
        g.flip(non_partner(&g, i), 0).unwrap();
        g.resolve().unwrap();
        assert_eq!(g.current_player(), 1);
        for _ in 0..4 {
            match_one(&mut g);
        }
        let r = g.result().unwrap();
        assert_eq!(r.scores, [4, 4]);
        assert_eq!(r.winner, None);
    }

    #[test]
    fn pause_blocks_flips_and_the_clock() {
        let mut g = game(PuzzleDifficulty::Easy, MemoryMode::Solo, 1);
        assert_eq!(g.status(), PuzzleStatus::Ready);
        g.flip(0, 1_000).unwrap();
        g.pause(2_000);
        assert_eq!(g.flip(1, 2_500), Err(MemoryError::Paused));
        g.resume(9_000);
        assert_eq!(g.elapsed_ms(9_500), 1_500);
        assert_eq!(g.flip(99, 9_500), Err(MemoryError::OutOfBounds));
    }

    proptest! {
        #[test]
        fn prop_every_symbol_appears_exactly_twice(seed: u64, level in 0usize..3) {
            let d = [PuzzleDifficulty::Easy, PuzzleDifficulty::Medium, PuzzleDifficulty::Hard][level];
            let g = game(d, MemoryMode::Solo, seed);
            let counts = symbol_counts(&g);
            prop_assert_eq!(counts.len(), g.config().pairs() as usize);
            prop_assert!(counts.values().all(|&n| n == 2));
            prop_assert!(counts.keys().all(|&s| s < SYMBOL_POOL));
        }

        #[test]
        fn prop_random_flips_keep_invariants(seed: u64, two: bool, flips in prop::collection::vec((0u8..24, any::<bool>()), 1..200)) {
            let mode = if two { MemoryMode::TwoPlayer } else { MemoryMode::Solo };
            let mut g = game(PuzzleDifficulty::Hard, mode, seed);
            for (i, resolve) in flips {
                let _ = if resolve { g.resolve() } else { g.flip(i, 0).map(|_| ()) };
                let up = g.cards.iter().filter(|c| c.state == CardState::FaceUp).count();
                let matched = g.cards.iter().filter(|c| c.state == CardState::Matched).count();
                prop_assert!(up <= 2);
                prop_assert_eq!(matched as u32, 2 * (g.scores()[0] + g.scores()[1]));
                match g.phase() {
                    Phase::AwaitingFirst | Phase::Finished => prop_assert_eq!(up, 0),
                    Phase::AwaitingSecond { .. } => prop_assert_eq!(up, 1),
                    Phase::MismatchPending { first, second } => {
                        prop_assert_eq!(up, 2);
                        prop_assert_ne!(g.cards[first as usize].symbol, g.cards[second as usize].symbol);
                    }
                }
                if !two { prop_assert_eq!(g.current_player(), 0); }
                prop_assert_eq!(g.result().is_some(), g.status().is_over());
            }
        }
    }
}
