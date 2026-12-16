//! A game in progress: the position, the move log, who controls each seat,
//! and undo/restart. Shared by every turn-based game.

use crate::games::ludo::{Ludo, LudoMove};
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
    /// Seat that played each history move (parallel to `history`), recorded
    /// at apply time so undo never has to replay the game.
    history_seats: Vec<Seat>,
    /// `encode_move` of the last move, computed when it was played.
    last_encoded: Option<u32>,
    seats: Vec<SeatKind>,
    seed: u64,
    games_started: u64,
    ai_rng: GameRng,
    chance_rng: GameRng,
}

impl<R: Rules> Session<R> {
    /// `seats` must have one entry per seat of `initial`.
    pub fn new(initial: R, seats: Vec<SeatKind>, seed: u64) -> Self {
        assert_eq!(seats.len(), initial.seats() as usize, "one SeatKind per seat");
        Self {
            state: initial.clone(),
            initial,
            history: Vec::new(),
            history_seats: Vec::new(),
            last_encoded: None,
            seats,
            seed,
            games_started: 0,
            ai_rng: seeded(derive_seed(seed, 0)),
            chance_rng: seeded(derive_seed(seed, 1)),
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

    /// Rolls for a remote seat (Ludo online): the client sends a roll
    /// request, the server rolls authoritatively and broadcasts the state.
    pub fn roll_remote(&mut self, seat: Seat) -> Result<u8, PlayError> {
        if self.outcome().is_over() {
            return Err(PlayError::GameOver);
        }
        if self.to_move() != seat || self.seat_kind(seat) != SeatKind::Remote {
            return Err(PlayError::NotYourTurn);
        }
        self.state.roll_online(&mut self.chance_rng).ok_or(PlayError::IllegalMove)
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
        self.push_history(mv);
        self.state.apply(mv);
        Ok(())
    }

    /// Records a move about to be applied (or, for Ludo pass entries, already
    /// reflected in the state): encodes it against the current position and
    /// remembers who played it, so undo/last-move queries never replay.
    fn push_history(&mut self, mv: R::Move) {
        self.last_encoded = Some(self.state.encode_move(mv));
        self.history_seats.push(self.state.to_move());
        self.history.push(mv);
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
        // Walk back to the most recent human move (seats recorded at apply
        // time; previously this replayed the whole game on every snapshot).
        for i in (0..self.history.len()).rev() {
            match self.seat_kind(self.history_seats[i]) {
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
        self.history_seats.truncate(target);
        self.rebuild();
        Ok(())
    }

    fn rebuild(&mut self) {
        let mut state = self.initial.clone();
        let mut last_encoded = None;
        for &mv in &self.history {
            last_encoded = Some(state.encode_move(mv));
            state.apply(mv);
        }
        self.state = state;
        self.last_encoded = last_encoded;
    }

    /// Starts a new game with the same seats. Each new game gets fresh AI randomness.
    pub fn restart(&mut self) {
        self.games_started += 1;
        self.state = self.initial.fresh_state(self.seed, self.games_started);
        self.history.clear();
        self.history_seats.clear();
        self.last_encoded = None;
        self.ai_rng = seeded(derive_seed(self.seed, self.games_started << 8));
        self.chance_rng = seeded(derive_seed(self.seed, (self.games_started << 8) | 1));
    }

    /// Code of the last move, encoded against the position it was played in.
    pub fn last_move_code(&self) -> Option<u32> {
        self.last_encoded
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
        // An AI bug must not panic the session (on the FFI AI thread that
        // would kill the thread and surface as a misleading Superseded).
        self.apply_checked(mv).ok()?;
        Some(mv)
    }
}

impl Session<Ludo> {
    /// Rolls for the human seat. A roll with no legal pawn move is recorded as
    /// a pass action so undo can replay the turn transition deterministically.
    pub fn roll_ludo(&mut self) -> Result<u8, PlayError> {
        if self.outcome().is_over() {
            return Err(PlayError::GameOver);
        }
        if self.seat_kind(self.to_move()) != SeatKind::Human {
            return Err(PlayError::NotYourTurn);
        }
        let roll =
            self.state.roll_dice(&mut self.chance_rng).map_err(|_| PlayError::IllegalMove)?;
        if !self.state.roll_pending() {
            self.push_history(LudoMove { piece: u8::MAX, steps: roll });
        }
        Ok(roll)
    }

    /// Plays an AI Ludo turn, including bonus rolls, until another seat must
    /// act. A pass is preserved in history even though it has no pawn move.
    pub fn play_ludo_ai(&mut self) -> Option<LudoMove> {
        let ai_seat = self.to_move();
        let mut last_move = None;
        // Let the UI observe each active-seat change when several AIs play consecutively.
        while self.to_move() == ai_seat && self.ai_to_move() {
            if !self.state.roll_pending() {
                let roll = self.state.roll_dice(&mut self.chance_rng).ok()?;
                if !self.state.roll_pending() {
                    self.push_history(LudoMove { piece: u8::MAX, steps: roll });
                    continue;
                }
            }
            let difficulty = match self.seat_kind(self.to_move()) {
                SeatKind::Ai(difficulty) => difficulty,
                _ => break,
            };
            let mv = self.state.choose_move(difficulty, &mut self.ai_rng);
            if self.apply_checked(mv).is_err() {
                break;
            }
            last_move = Some(mv);
        }
        last_move
    }
}
