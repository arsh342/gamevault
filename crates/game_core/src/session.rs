//! A game in progress: the position, the move log, who controls each seat,
//! and undo/restart. Shared by every turn-based game.

use crate::rng::{GameRng, derive_seed, seeded};
use crate::rules::{Outcome, Rules, Seat};
use serde::{Deserialize, Serialize};

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub enum Difficulty {
    Easy,
    Medium,
    Hard,
}

impl Difficulty {
    pub fn id(self) -> &'static str {
        match self {
            Difficulty::Easy => "easy",
            Difficulty::Medium => "medium",
            Difficulty::Hard => "hard",
        }
    }
}

/// Who plays a seat.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum SeatKind {
    /// A person on this device.
    Human,
    /// The built-in AI.
    Ai(Difficulty),
    /// A player on another device (online play). Moves arrive from the server.
    Remote,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum PlayError {
    GameOver,
    IllegalMove,
    /// It's not this seat's turn, or the seat isn't controlled from here.
    NotYourTurn,
    /// There is nothing to undo.
    NothingToUndo,
}

/// A game an AI can play: picks a move for the seat to move.
pub trait AiPlayer: Rules {
    fn choose_move(&self, difficulty: Difficulty, rng: &mut GameRng) -> Self::Move;
}

#[derive(Debug, Clone)]
pub struct Session<R: Rules> {
    initial: R,
    state: R,
    history: Vec<R::Move>,
    seats: Vec<SeatKind>,
    seed: u64,
    games_started: u64,
    ai_rng: GameRng,
}

impl<R: Rules> Session<R> {
    /// `seats` must have one entry per seat of `initial`.
    pub fn new(initial: R, seats: Vec<SeatKind>, seed: u64) -> Self {
        assert_eq!(seats.len(), initial.seats() as usize, "one SeatKind per seat");
        Self {
            state: initial.clone(),
            initial,
            history: Vec::new(),
            seats,
            seed,
            games_started: 0,
            ai_rng: seeded(derive_seed(seed, 0)),
        }
    }

    pub fn state(&self) -> &R {
        &self.state
    }

    pub fn history(&self) -> &[R::Move] {
        &self.history
    }

    pub fn seats(&self) -> &[SeatKind] {
        &self.seats
    }

    pub fn outcome(&self) -> Outcome {
        self.state.outcome()
    }

    pub fn to_move(&self) -> Seat {
        self.state.to_move()
    }

    pub fn seat_kind(&self, seat: Seat) -> SeatKind {
        self.seats[seat as usize]
    }

    /// True if the game is ongoing and the seat to move is the AI.
    pub fn ai_to_move(&self) -> bool {
        !self.outcome().is_over() && matches!(self.seat_kind(self.to_move()), SeatKind::Ai(_))
    }

    /// Plays a move for a human on this device.
    pub fn play_human(&mut self, mv: R::Move) -> Result<(), PlayError> {
        self.check_turn(SeatKind::Human)?;
        self.apply_checked(mv)
    }

    /// Plays a move received from the server for a remote seat.
    pub fn play_remote(&mut self, mv: R::Move) -> Result<(), PlayError> {
        self.check_turn(SeatKind::Remote)?;
        self.apply_checked(mv)
    }

    fn check_turn(&self, expected: SeatKind) -> Result<(), PlayError> {
        if self.outcome().is_over() {
            return Err(PlayError::GameOver);
        }
        if self.seat_kind(self.to_move()) != expected {
            return Err(PlayError::NotYourTurn);
        }
        Ok(())
    }

    fn apply_checked(&mut self, mv: R::Move) -> Result<(), PlayError> {
        if !self.state.is_legal(mv) {
            return Err(PlayError::IllegalMove);
        }
        self.state.apply(mv);
        self.history.push(mv);
        Ok(())
    }

    /// Undo is allowed while the game is ongoing, on this device's turn, and
    /// when at least one human move can be taken back. Undo is disabled after
    /// the game ends, so results already saved to stats can't be changed.
    pub fn can_undo(&self) -> bool {
        self.undo_target().is_some()
    }

    /// Length the move log will have after an undo, if undo is possible.
    ///
    /// Against the AI this takes back the AI's replies and the last human move,
    /// so it's the human's turn again. Never undoes into a remote seat's move.
    fn undo_target(&self) -> Option<usize> {
        if self.outcome().is_over() || self.seat_kind(self.to_move()) != SeatKind::Human {
            return None;
        }
        let mut pos = self.initial.clone();
        let mut seat_before_move = Vec::with_capacity(self.history.len());
        for &mv in &self.history {
            seat_before_move.push(pos.to_move());
            pos.apply(mv);
        }
        // Walk back to the most recent human move.
        for i in (0..self.history.len()).rev() {
            match self.seat_kind(seat_before_move[i]) {
                SeatKind::Human => return Some(i),
                SeatKind::Ai(_) => continue,
                SeatKind::Remote => return None,
            }
        }
        None
    }

    pub fn undo(&mut self) -> Result<(), PlayError> {
        let target = self.undo_target().ok_or(PlayError::NothingToUndo)?;
        self.history.truncate(target);
        self.rebuild();
        Ok(())
    }

    fn rebuild(&mut self) {
        let mut state = self.initial.clone();
        for &mv in &self.history {
            state.apply(mv);
        }
        self.state = state;
    }

    /// Starts a new game with the same seats. Each new game gets fresh AI randomness.
    pub fn restart(&mut self) {
        self.games_started += 1;
        self.state = self.initial.clone();
        self.history.clear();
        self.ai_rng = seeded(derive_seed(self.seed, self.games_started << 8));
    }

    /// Code of the last move, encoded against the position it was played in.
    pub fn last_move_code(&self) -> Option<u32> {
        let (&last, earlier) = self.history.split_last()?;
        let mut pos = self.initial.clone();
        for &mv in earlier {
            pos.apply(mv);
        }
        Some(pos.encode_move(last))
    }

    pub fn replace_seats(&mut self, seats: Vec<SeatKind>) {
        assert_eq!(seats.len(), self.seats.len());
        self.seats = seats;
    }
}

impl<R: AiPlayer> Session<R> {
    /// Picks the AI's move without playing it (for hints, or to animate first).
    pub fn ai_choose(&mut self) -> Option<R::Move> {
        match self.seat_kind(self.to_move()) {
            SeatKind::Ai(difficulty) if !self.outcome().is_over() => {
                Some(self.state.choose_move(difficulty, &mut self.ai_rng))
            }
            _ => None,
        }
    }

    /// Picks and plays the AI's move if it's the AI's turn. Returns the move played.
    pub fn play_ai(&mut self) -> Option<R::Move> {
        let mv = self.ai_choose()?;
        self.apply_checked(mv).expect("AI chose an illegal move");
        Some(mv)
    }
}
