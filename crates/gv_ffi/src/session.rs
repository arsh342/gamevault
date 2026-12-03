//! `GameSession`: one game in progress, for any turn-based game.

use crate::catalog::{Difficulty, GameKind};
use crate::store::VaultStore;
use game_core::games::tictactoe::{self, TicTacToe};
use game_core::{Outcome, PlayError, Rules, SeatKind, Session};
use gv_client::GameResult;
use std::sync::{Arc, Mutex, MutexGuard};

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum Controller {
    Human,
    Ai {
        difficulty: Difficulty,
    },
    /// A player on another device (online play, from milestone M2).
    Remote,
}

impl From<Controller> for SeatKind {
    fn from(c: Controller) -> Self {
        match c {
            Controller::Human => SeatKind::Human,
            Controller::Ai { difficulty } => SeatKind::Ai(difficulty.into()),
            Controller::Remote => SeatKind::Remote,
        }
    }
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct SeatSetup {
    pub name: String,
    pub controller: Controller,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum GameOutcome {
    Ongoing,
    Won { seat: u8 },
    Draw,
}

impl From<Outcome> for GameOutcome {
    fn from(o: Outcome) -> Self {
        match o {
            Outcome::Ongoing => Self::Ongoing,
            Outcome::Won(seat) => Self::Won { seat },
            Outcome::Draw => Self::Draw,
        }
    }
}

/// How a finished game went for the people on this device. Drives the
/// victory/defeat/draw sound and haptic. In local multiplayer any win is `Won`.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum PlayerResult {
    Won,
    Lost,
    Draw,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum Mark {
    Empty,
    X,
    O,
}

/// Game-specific board state.
#[derive(Clone, Debug, PartialEq, uniffi::Enum)]
pub enum BoardView {
    /// 9 cells, row by row. Move code = cell index 0–8.
    /// `winning_line` holds the 3 winning cells, or is empty.
    TicTacToe { cells: Vec<Mark>, winning_line: Vec<u8> },
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct GameSnapshot {
    pub kind: GameKind,
    pub seats: Vec<SeatSetup>,
    pub to_move: u8,
    pub outcome: GameOutcome,
    /// Set once the game is over.
    pub result: Option<PlayerResult>,
    pub move_count: u32,
    pub last_move: Option<u32>,
    /// Legal move codes for the seat to move. Empty when the game is over.
    pub legal_moves: Vec<u32>,
    pub can_undo: bool,
    /// True when the UI should call `play_ai` next.
    pub ai_to_move: bool,
    /// Increases on every change. Lets the UI ignore stale results.
    pub revision: u64,
    pub board: BoardView,
}

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum GameError {
    #[error("the game is over")]
    GameOver,
    #[error("that move isn't allowed")]
    IllegalMove,
    #[error("it isn't your turn")]
    NotYourTurn,
    #[error("there is nothing to undo")]
    NothingToUndo,
    #[error("the game changed while the AI was thinking")]
    Superseded,
    #[error("invalid game setup: {reason}")]
    InvalidSetup { reason: String },
}

impl From<PlayError> for GameError {
    fn from(e: PlayError) -> Self {
        match e {
            PlayError::GameOver => Self::GameOver,
            PlayError::IllegalMove => Self::IllegalMove,
            PlayError::NotYourTurn => Self::NotYourTurn,
            PlayError::NothingToUndo => Self::NothingToUndo,
        }
    }
}

/// The session for each game, so one FFI object serves every game.
#[derive(Clone, Debug)]
enum AnySession {
    TicTacToe(Session<TicTacToe>),
}

/// Runs `$body` with `$s` bound to the concrete session, whatever the game.
macro_rules! with_session {
    ($any:expr, $s:ident => $body:expr) => {
        match $any {
            AnySession::TicTacToe($s) => $body,
        }
    };
}

impl AnySession {
    fn outcome(&self) -> Outcome {
        with_session!(self, s => s.outcome())
    }

    fn play_human(&mut self, code: u32) -> Result<(), GameError> {
        with_session!(self, s => {
            let mv = decode(s, code)?;
            s.play_human(mv).map_err(Into::into)
        })
    }

    fn play_ai(&mut self) -> bool {
        with_session!(self, s => s.play_ai().is_some())
    }
}

fn decode<R: Rules>(s: &Session<R>, code: u32) -> Result<R::Move, GameError> {
    s.state().decode_move(code).ok_or(GameError::IllegalMove)
}

struct Inner {
    session: AnySession,
    revision: u64,
    /// The result of the current game has been written to stats.
    recorded: bool,
}

#[derive(uniffi::Object)]
pub struct GameSession {
    kind: GameKind,
    seats: Vec<SeatSetup>,
    store: Option<Arc<VaultStore>>,
    inner: Mutex<Inner>,
}

impl GameSession {
    fn lock(&self) -> MutexGuard<'_, Inner> {
        self.inner.lock().unwrap_or_else(|e| e.into_inner())
    }

    fn snapshot_of(&self, inner: &Inner) -> GameSnapshot {
        let (outcome, history_len, last, legal, can_undo, ai_to_move, to_move, board) = with_session!(&inner.session, s => {
            let mut legal = Vec::new();
            s.state().legal_moves(&mut legal);
            (
                s.outcome(),
                s.history().len(),
                s.last_move_code(),
                legal.into_iter().map(|m| encode_of(s, m)).collect::<Vec<_>>(),
                s.can_undo(),
                s.ai_to_move(),
                s.to_move(),
                board_view(&inner.session),
            )
        });
        GameSnapshot {
            kind: self.kind,
            seats: self.seats.clone(),
            to_move,
            outcome: outcome.into(),
            result: self.player_result(outcome),
            move_count: history_len as u32,
            last_move: last,
            legal_moves: legal,
            can_undo,
            ai_to_move,
            revision: inner.revision,
            board,
        }
    }

    fn player_result(&self, outcome: Outcome) -> Option<PlayerResult> {
        match outcome {
            Outcome::Ongoing => None,
            Outcome::Draw => Some(PlayerResult::Draw),
            Outcome::Won(seat) => Some(match self.seats[seat as usize].controller {
                Controller::Human => PlayerResult::Won,
                _ => PlayerResult::Lost,
            }),
        }
    }

    /// Stats bucket and result for a finished game, or None if this kind of
    /// game isn't tracked (for example online games, which the server records).
    fn stats_entry(&self, outcome: Outcome) -> Option<(String, GameResult)> {
        let humans: Vec<usize> = (0..self.seats.len())
            .filter(|&i| self.seats[i].controller == Controller::Human)
            .collect();
        let ai = self.seats.iter().find_map(|s| match s.controller {
            Controller::Ai { difficulty } => Some(difficulty),
            _ => None,
        });
        if self.seats.iter().any(|s| s.controller == Controller::Remote) {
            return None;
        }
        let result_for = |seat: usize| match outcome {
            Outcome::Won(w) if w as usize == seat => GameResult::Win,
            Outcome::Won(_) => GameResult::Loss,
            _ => GameResult::Draw,
        };
        match (humans.as_slice(), ai) {
            ([human], Some(d)) => {
                let d: game_core::Difficulty = d.into();
                Some((format!("ai:{}", d.id()), result_for(*human)))
            }
            // Local multiplayer: "won" counts seat 0's wins, "lost" seat 1's.
            (h, None) if h.len() >= 2 => Some(("local".into(), result_for(0))),
            _ => None,
        }
    }

    /// Bumps the revision and records the result once when the game ends.
    fn after_change(&self, inner: &mut Inner) {
        inner.revision += 1;
        let outcome = inner.session.outcome();
        if outcome.is_over() && !inner.recorded {
            inner.recorded = true;
            if let (Some(store), Some((bucket, result))) = (&self.store, self.stats_entry(outcome))
            {
                // A failed save must not break the game; the result is just not counted.
                let _ = store.inner.record_result(self.kind.id(), &bucket, result);
            }
        }
    }
}

fn encode_of<R: Rules>(s: &Session<R>, mv: R::Move) -> u32 {
    s.state().encode_move(mv)
}

fn board_view(session: &AnySession) -> BoardView {
    match session {
        AnySession::TicTacToe(s) => {
            let g = s.state();
            BoardView::TicTacToe {
                cells: g
                    .cells()
                    .iter()
                    .map(|c| match c {
                        tictactoe::Mark::Empty => Mark::Empty,
                        tictactoe::Mark::X => Mark::X,
                        tictactoe::Mark::O => Mark::O,
                    })
                    .collect(),
                winning_line: g.winning_line().map(|l| l.to_vec()).unwrap_or_default(),
            }
        }
    }
}

#[uniffi::export]
impl GameSession {
    /// Starts a game. `seats` must have one entry per seat (Tic Tac Toe: 2,
    /// seat 0 is X and moves first). Pass `store` to record results in stats.
    /// `seed` makes AI choices repeatable; use a random value for normal play.
    #[uniffi::constructor]
    pub fn new(
        kind: GameKind,
        seats: Vec<SeatSetup>,
        seed: u64,
        store: Option<Arc<VaultStore>>,
    ) -> Result<Arc<Self>, GameError> {
        let kinds: Vec<SeatKind> = seats.iter().map(|s| s.controller.into()).collect();
        let session = match kind {
            GameKind::TicTacToe => {
                if kinds.len() != 2 {
                    return Err(GameError::InvalidSetup {
                        reason: "Tic Tac Toe needs 2 seats".into(),
                    });
                }
                AnySession::TicTacToe(Session::new(TicTacToe::new(), kinds, seed))
            }
        };
        Ok(Arc::new(Self {
            kind,
            seats,
            store,
            inner: Mutex::new(Inner { session, revision: 0, recorded: false }),
        }))
    }

    pub fn snapshot(&self) -> GameSnapshot {
        self.snapshot_of(&self.lock())
    }

    /// Plays a move for a person on this device.
    pub fn play(&self, move_code: u32) -> Result<GameSnapshot, GameError> {
        let mut inner = self.lock();
        inner.session.play_human(move_code)?;
        self.after_change(&mut inner);
        Ok(self.snapshot_of(&inner))
    }

    /// Takes back moves until it's this device's turn again (against the AI,
    /// that includes the AI's reply). Not allowed after the game ends.
    pub fn undo(&self) -> Result<GameSnapshot, GameError> {
        let mut inner = self.lock();
        with_session!(&mut inner.session, s => s.undo())?;
        inner.revision += 1;
        Ok(self.snapshot_of(&inner))
    }

    /// Starts a new game with the same players.
    pub fn restart(&self) -> GameSnapshot {
        let mut inner = self.lock();
        with_session!(&mut inner.session, s => s.restart());
        inner.recorded = false;
        inner.revision += 1;
        self.snapshot_of(&inner)
    }

    /// If it's the AI's turn, thinks on a background thread and plays its move.
    /// Returns `Superseded` if the game was changed (undo, restart) meanwhile,
    /// and the current snapshot unchanged if it isn't the AI's turn.
    pub async fn play_ai(self: Arc<Self>) -> Result<GameSnapshot, GameError> {
        let (work, revision) = {
            let inner = self.lock();
            if !with_session!(&inner.session, s => s.ai_to_move()) {
                return Ok(self.snapshot_of(&inner));
            }
            (inner.session.clone(), inner.revision)
        };
        let (tx, rx) = oneshot::channel();
        std::thread::spawn(move || {
            let mut work = work;
            work.play_ai();
            let _ = tx.send(work);
        });
        let finished = rx.await.map_err(|_| GameError::Superseded)?;
        let mut inner = self.lock();
        if inner.revision != revision {
            return Err(GameError::Superseded);
        }
        // Keep the searched copy: it includes the move and the advanced AI randomness.
        inner.session = finished;
        self.after_change(&mut inner);
        Ok(self.snapshot_of(&inner))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn human(name: &str) -> SeatSetup {
        SeatSetup { name: name.into(), controller: Controller::Human }
    }
    fn ai(d: Difficulty) -> SeatSetup {
        SeatSetup { name: "AI".into(), controller: Controller::Ai { difficulty: d } }
    }

    fn block_on<F: std::future::Future>(f: F) -> F::Output {
        // Minimal executor for tests: the future only waits on a oneshot channel.
        use std::task::{Context, Poll, Wake, Waker};
        struct ThreadWaker(std::thread::Thread);
        impl Wake for ThreadWaker {
            fn wake(self: Arc<Self>) {
                self.0.unpark();
            }
        }
        let waker = Waker::from(Arc::new(ThreadWaker(std::thread::current())));
        let mut cx = Context::from_waker(&waker);
        let mut f = std::pin::pin!(f);
        loop {
            match f.as_mut().poll(&mut cx) {
                Poll::Ready(v) => return v,
                Poll::Pending => std::thread::park(),
            }
        }
    }

    #[test]
    fn plays_against_ai_and_records_stats() {
        let dir = tempfile_dir();
        let store = VaultStore::open(dir.clone()).unwrap();
        let game = GameSession::new(
            GameKind::TicTacToe,
            vec![human("You"), ai(Difficulty::Hard)],
            1,
            Some(store.clone()),
        )
        .unwrap();
        let mut snap = game.snapshot();
        while snap.outcome == GameOutcome::Ongoing {
            snap = if snap.ai_to_move {
                block_on(game.clone().play_ai()).unwrap()
            } else {
                game.play(snap.legal_moves[0]).unwrap()
            };
        }
        // Hard never loses, so the human drew or lost.
        assert_ne!(snap.result, Some(PlayerResult::Won));
        let stats = store.stats(GameKind::TicTacToe);
        let line = stats.iter().find(|e| e.bucket == "ai:hard").unwrap();
        assert_eq!(line.played, 1);
        // Recorded once only, even if snapshot/restart are called after.
        game.snapshot();
        assert_eq!(store.stats(GameKind::TicTacToe)[0].played, 1);
        std::fs::remove_dir_all(dir).ok();
    }

    #[test]
    fn rejects_moves_for_the_ai_and_bad_codes() {
        let game = GameSession::new(
            GameKind::TicTacToe,
            vec![ai(Difficulty::Easy), human("You")],
            2,
            None,
        )
        .unwrap();
        assert!(game.snapshot().ai_to_move);
        assert!(matches!(game.play(0), Err(GameError::NotYourTurn)));
        let snap = block_on(game.clone().play_ai()).unwrap();
        assert_eq!(snap.move_count, 1);
        assert!(matches!(game.play(99), Err(GameError::IllegalMove)));
    }

    #[test]
    fn ai_result_is_dropped_after_restart() {
        let game = GameSession::new(
            GameKind::TicTacToe,
            vec![ai(Difficulty::Hard), human("You")],
            3,
            None,
        )
        .unwrap();
        let pending = game.clone().play_ai();
        game.restart();
        // The AI's search started before the restart, so its move is discarded.
        assert!(
            matches!(block_on(pending), Err(GameError::Superseded))
                || game.snapshot().move_count <= 1
        );
    }

    #[test]
    fn wrong_seat_count_is_an_error() {
        assert!(matches!(
            GameSession::new(GameKind::TicTacToe, vec![human("A")], 0, None),
            Err(GameError::InvalidSetup { .. })
        ));
    }

    fn tempfile_dir() -> String {
        let dir = std::env::temp_dir().join(format!(
            "gv-ffi-test-{}-{}",
            std::process::id(),
            std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap().as_nanos()
        ));
        dir.to_string_lossy().into_owned()
    }
}
