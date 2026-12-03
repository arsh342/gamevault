//! `GameSession`: one game in progress, for any turn-based game.

use crate::catalog::{Difficulty, GameKind};
use crate::record::{RecordUpdate, record};
use crate::store::VaultStore;
use game_core::games::checkers::{self, Checkers};
use game_core::games::dots_boxes::{self, DotsBoxes};
use game_core::games::four_in_a_row::{self, FourInARow};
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

/// Extra setup for [`GameSession::with_options`]. Leave a field `None` for
/// the game's default.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, uniffi::Record)]
pub struct BoardOptions {
    /// Dots & Boxes only: rows of boxes, 3–6 (default 4).
    #[uniffi(default)]
    pub rows: Option<u8>,
    /// Dots & Boxes only: columns of boxes, 3–6 (default 4).
    #[uniffi(default)]
    pub cols: Option<u8>,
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

/// One of the 32 dark squares of a checkers board.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum CheckerSquare {
    Empty,
    /// Seat 0 is Red, seat 1 is Black.
    Piece {
        seat: u8,
        king: bool,
    },
}

/// One legal checkers move, so the UI can build a move tap by tap.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct CheckersMoveView {
    /// Pass this to `play`.
    pub code: u32,
    /// The start square, then every square the piece lands on (one per jump).
    pub path: Vec<u8>,
    /// Squares of the pieces it captures, in the order they're jumped.
    pub captured: Vec<u8>,
    /// The move crowns a man (and ends there).
    pub crowns: bool,
}

/// Game-specific board state.
#[derive(Clone, Debug, PartialEq, uniffi::Enum)]
pub enum BoardView {
    /// 9 cells, row by row. Move code = cell index 0–8.
    /// `winning_line` holds the 3 winning cells, or is empty.
    TicTacToe { cells: Vec<Mark>, winning_line: Vec<u8> },
    /// Four in a Row: 7 columns × 6 rows. Seat 0 is Red and moves first.
    ///
    /// Move code = column 0–6 (left to right); the piece lands on the lowest
    /// empty cell.
    FourInARow {
        /// 42 cells, index `row * 7 + col`, **row 0 at the bottom**. −1 is
        /// empty, otherwise the seat whose piece is there.
        cells: Vec<i8>,
        /// Cell indices (same numbering) of every winning line, or empty.
        winning_cells: Vec<u8>,
        /// The row the last piece landed in (its column is `last_move`), for
        /// the drop animation. `None` before the first move.
        last_row: Option<u8>,
    },
    /// Checkers (American rules, 8×8). Seat 0 is Red (bottom, moves up and
    /// first); seat 1 is Black (top, moves down).
    ///
    /// **Squares:** the 32 dark squares are numbered 0–31 row by row from the
    /// top-left. Square `s` is on row `s / 4` (row 0 = top, Black's side) and
    /// column `2 * (s % 4) + 1` on even rows or `2 * (s % 4)` on odd rows
    /// (columns 0–7 left to right).
    ///
    /// **Moves:** a move is a whole path, multi-jumps included. Its code is
    /// its index in `moves`. To build one tap by tap, keep the moves whose
    /// `path` starts with the squares tapped so far; when one is left, play
    /// its `code`. Captures are compulsory, so when `must_capture` is true
    /// every move in `moves` is a capture.
    Checkers {
        /// 32 squares, index = square number.
        squares: Vec<CheckerSquare>,
        must_capture: bool,
        /// Every legal move for the seat to move. Empty when the game is over.
        moves: Vec<CheckersMoveView>,
        /// The last move's path and captured squares (empty before the first
        /// move), for animating it, including the AI's multi-jumps.
        last_path: Vec<u8>,
        last_captured: Vec<u8>,
    },
    /// Dots & Boxes: `rows × cols` boxes, `(rows + 1) × (cols + 1)` dots.
    /// Completing a box gives the same seat another move.
    ///
    /// **Lines (move code = line index):**
    /// - Horizontal lines first. The line on dot row `r` (`0..=rows`, 0 = top)
    ///   between dot columns `c` and `c + 1` (`0..cols`) is `r * cols + c`.
    /// - Then vertical lines. With `H = (rows + 1) * cols`, the line in box
    ///   row `r` (`0..rows`) on dot column `c` (`0..=cols`, 0 = left) is
    ///   `H + r * (cols + 1) + c`.
    /// - Box `(r, c)` has index `r * cols + c`. Its sides are top `r*cols + c`,
    ///   bottom `(r+1)*cols + c`, left `H + r*(cols+1) + c` and right that + 1.
    DotsBoxes {
        rows: u8,
        cols: u8,
        /// Who drew each line (−1 = not drawn), by line index.
        lines: Vec<i8>,
        /// Who claimed each box (−1 = nobody yet), by box index.
        boxes: Vec<i8>,
        /// Boxes claimed by seat 0 and seat 1.
        scores: Vec<u8>,
        /// Boxes completed by the last move, for the claim animation.
        last_completed: Vec<u8>,
    },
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

fn invalid(reason: &str) -> GameError {
    GameError::InvalidSetup { reason: reason.to_owned() }
}

/// The session for each game, so one FFI object serves every game.
#[derive(Clone, Debug)]
enum AnySession {
    TicTacToe(Session<TicTacToe>),
    FourInARow(Session<FourInARow>),
    Checkers(Session<Checkers>),
    DotsBoxes(Session<DotsBoxes>),
}

/// Runs `$body` with `$s` bound to the concrete session, whatever the game.
macro_rules! with_session {
    ($any:expr, $s:ident => $body:expr) => {
        match $any {
            AnySession::TicTacToe($s) => $body,
            AnySession::FourInARow($s) => $body,
            AnySession::Checkers($s) => $body,
            AnySession::DotsBoxes($s) => $body,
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
    /// What recording the current game changed, once it's recorded.
    last_record: Option<RecordUpdate>,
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

    fn from_session(
        kind: GameKind,
        seats: Vec<SeatSetup>,
        session: AnySession,
        store: Option<Arc<VaultStore>>,
    ) -> Arc<Self> {
        Arc::new(Self {
            kind,
            seats,
            store,
            inner: Mutex::new(Inner { session, revision: 0, recorded: false, last_record: None }),
        })
    }

    fn snapshot_of(&self, inner: &Inner) -> GameSnapshot {
        let (outcome, history_len, last, legal, can_undo, ai_to_move, to_move, board) = with_session!(&inner.session, s => {
            let mut legal = Vec::new();
            if !s.outcome().is_over() {
                s.state().legal_moves(&mut legal);
            }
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
                inner.last_record = record(store, self.kind, &bucket, result, None, None);
            }
        }
    }
}

fn encode_of<R: Rules>(s: &Session<R>, mv: R::Move) -> u32 {
    s.state().encode_move(mv)
}

fn seat_or_empty(seat: Option<u8>) -> i8 {
    seat.map_or(-1, |s| s as i8)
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
        AnySession::FourInARow(s) => {
            let g = s.state();
            BoardView::FourInARow {
                cells: g.cells().iter().map(|&c| seat_or_empty(c)).collect(),
                winning_cells: g
                    .winning_cells()
                    .into_iter()
                    .map(|(col, row)| row * four_in_a_row::COLS + col)
                    .collect(),
                last_row: s.history().last().map(|&col| g.height(col) - 1),
            }
        }
        AnySession::Checkers(s) => {
            let g = s.state();
            let moves = if s.outcome().is_over() {
                Vec::new()
            } else {
                g.moves_with_prefix(&[])
                    .iter()
                    .map(|m| CheckersMoveView {
                        code: g.encode_move(*m),
                        path: m.path().to_vec(),
                        captured: m.captured_squares(),
                        crowns: g.crowns(m),
                    })
                    .collect()
            };
            let last = s.history().last();
            BoardView::Checkers {
                squares: g
                    .squares()
                    .iter()
                    .map(|p| match p {
                        None => CheckerSquare::Empty,
                        Some(checkers::Piece { seat, king }) => {
                            CheckerSquare::Piece { seat: *seat, king: *king }
                        }
                    })
                    .collect(),
                must_capture: !s.outcome().is_over() && g.must_capture(),
                moves,
                last_path: last.map(|m| m.path().to_vec()).unwrap_or_default(),
                last_captured: last.map(|m| m.captured_squares()).unwrap_or_default(),
            }
        }
        AnySession::DotsBoxes(s) => {
            let g = s.state();
            BoardView::DotsBoxes {
                rows: g.rows(),
                cols: g.cols(),
                lines: (0..g.line_count()).map(|l| seat_or_empty(g.line_owner(l))).collect(),
                boxes: (0..g.box_count()).map(|b| seat_or_empty(g.box_owner(b))).collect(),
                scores: g.scores().to_vec(),
                last_completed: g.last_completed_boxes(),
            }
        }
    }
}

/// Builds the session for a turn-based game, checking seats and options.
fn build_session(
    kind: GameKind,
    kinds: Vec<SeatKind>,
    seed: u64,
    options: BoardOptions,
) -> Result<AnySession, GameError> {
    if kind.is_puzzle() {
        return Err(invalid("puzzles are played with PuzzleSession"));
    }
    if kind != GameKind::DotsBoxes && (options.rows.is_some() || options.cols.is_some()) {
        return Err(invalid("only Dots & Boxes takes a board size"));
    }
    if kinds.len() != 2 {
        return Err(GameError::InvalidSetup {
            reason: format!("{} needs 2 seats", crate::catalog::info(kind).name),
        });
    }
    Ok(match kind {
        GameKind::TicTacToe => AnySession::TicTacToe(Session::new(TicTacToe::new(), kinds, seed)),
        GameKind::FourInARow => {
            AnySession::FourInARow(Session::new(FourInARow::new(), kinds, seed))
        }
        GameKind::Checkers => AnySession::Checkers(Session::new(Checkers::new(), kinds, seed)),
        GameKind::DotsBoxes => {
            let rows = options.rows.unwrap_or(dots_boxes::DEFAULT_SIZE);
            let cols = options.cols.unwrap_or(dots_boxes::DEFAULT_SIZE);
            let game = DotsBoxes::new(rows, cols)
                .map_err(|_| invalid("Dots & Boxes rows and columns must each be 3 to 6"))?;
            AnySession::DotsBoxes(Session::new(game, kinds, seed))
        }
        GameKind::Memory | GameKind::Sudoku | GameKind::Minesweeper | GameKind::WordSearch => {
            unreachable!("puzzles are rejected above")
        }
    })
}

#[uniffi::export]
impl GameSession {
    /// Starts a game. `seats` must have one entry per seat (every turn-based
    /// game has 2; seat 0 moves first: X, Red, Red, Player 1). Pass `store`
    /// to record results in stats. `seed` makes AI choices repeatable; use a
    /// random value for normal play. Puzzles use `PuzzleSession` instead.
    #[uniffi::constructor]
    pub fn new(
        kind: GameKind,
        seats: Vec<SeatSetup>,
        seed: u64,
        store: Option<Arc<VaultStore>>,
    ) -> Result<Arc<Self>, GameError> {
        Self::with_options(kind, seats, seed, BoardOptions::default(), store)
    }

    /// Like `new`, with extra setup (the Dots & Boxes board size). Sizes out
    /// of range, or a size for a game without one, give `InvalidSetup`.
    #[uniffi::constructor]
    pub fn with_options(
        kind: GameKind,
        seats: Vec<SeatSetup>,
        seed: u64,
        options: BoardOptions,
        store: Option<Arc<VaultStore>>,
    ) -> Result<Arc<Self>, GameError> {
        let kinds: Vec<SeatKind> = seats.iter().map(|s| s.controller.into()).collect();
        let session = build_session(kind, kinds, seed, options)?;
        Ok(Self::from_session(kind, seats, session, store))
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

    /// Starts a new game with the same players (and board size).
    pub fn restart(&self) -> GameSnapshot {
        let mut inner = self.lock();
        with_session!(&mut inner.session, s => s.restart());
        inner.recorded = false;
        inner.last_record = None;
        inner.revision += 1;
        self.snapshot_of(&inner)
    }

    /// What recording the finished game changed in stats (bucket, streak),
    /// for the result card. `None` while the game is going, after `restart`,
    /// without a store, and for games that aren't recorded (online).
    pub fn last_record(&self) -> Option<RecordUpdate> {
        self.lock().last_record.clone()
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
pub(crate) mod tests {
    use super::*;
    use checkers::{Piece, square_at};

    pub(crate) fn human(name: &str) -> SeatSetup {
        SeatSetup { name: name.into(), controller: Controller::Human }
    }
    pub(crate) fn ai(d: Difficulty) -> SeatSetup {
        SeatSetup { name: "AI".into(), controller: Controller::Ai { difficulty: d } }
    }

    pub(crate) fn block_on<F: std::future::Future>(f: F) -> F::Output {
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

    /// Plays to the end: the human always plays its first legal move.
    fn play_out(game: &Arc<GameSession>) -> GameSnapshot {
        let mut snap = game.snapshot();
        let mut moves = 0;
        while snap.outcome == GameOutcome::Ongoing {
            snap = if snap.ai_to_move {
                block_on(game.clone().play_ai()).unwrap()
            } else {
                game.play(snap.legal_moves[0]).unwrap()
            };
            moves += 1;
            assert!(moves < 1000, "game didn't finish");
        }
        assert!(snap.legal_moves.is_empty());
        snap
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
        let snap = play_out(&game);
        // Hard never loses, so the human drew or lost.
        assert_ne!(snap.result, Some(PlayerResult::Won));
        let stats = store.stats(GameKind::TicTacToe);
        let line = stats.iter().find(|e| e.bucket == "ai:hard").unwrap();
        assert_eq!(line.played, 1);
        // Recorded once only, even if snapshot/restart are called after.
        game.snapshot();
        assert_eq!(store.stats(GameKind::TicTacToe)[0].played, 1);
        assert_eq!(game.last_record().unwrap().bucket, "ai:hard");
        game.restart();
        assert_eq!(game.last_record(), None);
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
        assert!(matches!(
            GameSession::new(GameKind::Checkers, vec![human("A")], 0, None),
            Err(GameError::InvalidSetup { .. })
        ));
        assert!(matches!(
            GameSession::new(GameKind::Sudoku, vec![human("A"), human("B")], 0, None),
            Err(GameError::InvalidSetup { .. })
        ));
    }

    fn full_game_vs_ai(kind: GameKind, seed: u64) {
        let dir = tempfile_dir();
        let store = VaultStore::open(dir.clone()).unwrap();
        // The AI moves first, so `play_ai` and the AI-first path are covered.
        let game = GameSession::new(
            kind,
            vec![ai(Difficulty::Medium), human("You")],
            seed,
            Some(store.clone()),
        )
        .unwrap();
        let snap = play_out(&game);
        let stats = store.stats(kind);
        assert_eq!(stats.len(), 1);
        let line = &stats[0];
        assert_eq!(line.bucket, "ai:medium");
        assert_eq!(line.played, 1);
        assert_eq!(line.won + line.lost + line.drawn, 1);
        let expected = match snap.result.unwrap() {
            PlayerResult::Won => (1, 0, 0),
            PlayerResult::Lost => (0, 1, 0),
            PlayerResult::Draw => (0, 0, 1),
        };
        assert_eq!((line.won, line.lost, line.drawn), expected);
        // Snapshots and moves after the end change nothing.
        game.snapshot();
        // (Checkers codes index the legal-move list, which is empty now.)
        assert!(matches!(game.play(0), Err(GameError::GameOver | GameError::IllegalMove)));
        assert_eq!(store.stats(kind)[0].played, 1);
        assert!(!game.snapshot().can_undo);
        std::fs::remove_dir_all(dir).ok();
    }

    #[test]
    fn four_in_a_row_full_game_against_ai() {
        full_game_vs_ai(GameKind::FourInARow, 7);
    }

    #[test]
    fn checkers_full_game_against_ai() {
        full_game_vs_ai(GameKind::Checkers, 8);
    }

    #[test]
    fn dots_boxes_full_game_against_ai() {
        full_game_vs_ai(GameKind::DotsBoxes, 9);
    }

    #[test]
    fn four_in_a_row_view_and_illegal_moves() {
        let game =
            GameSession::new(GameKind::FourInARow, vec![human("A"), human("B")], 0, None).unwrap();
        let snap = game.snapshot();
        let BoardView::FourInARow { cells, winning_cells, last_row } = &snap.board else {
            panic!("wrong view")
        };
        assert_eq!(cells.len(), 42);
        assert!(cells.iter().all(|&c| c == -1));
        assert!(winning_cells.is_empty());
        assert_eq!(*last_row, None);
        assert_eq!(snap.legal_moves, (0..7).collect::<Vec<u32>>());
        assert!(matches!(game.play(7), Err(GameError::IllegalMove)));

        // Fill column 3: pieces stack from the bottom row up.
        for i in 0..6u8 {
            let snap = game.play(3).unwrap();
            let BoardView::FourInARow { cells, last_row, .. } = &snap.board else { panic!() };
            assert_eq!(*last_row, Some(i));
            assert_eq!(cells[(i * 7 + 3) as usize], (i % 2) as i8);
            assert_eq!(snap.last_move, Some(3));
        }
        assert!(matches!(game.play(3), Err(GameError::IllegalMove)));
        assert!(!game.snapshot().legal_moves.contains(&3));

        // Red wins along the bottom row: 0, 1, 2 (with 3 already Red's).
        game.restart();
        for col in [0, 0, 1, 1, 2, 2] {
            game.play(col).unwrap();
        }
        let snap = game.play(3).unwrap();
        assert_eq!(snap.outcome, GameOutcome::Won { seat: 0 });
        let BoardView::FourInARow { winning_cells, .. } = &snap.board else { panic!() };
        assert_eq!(winning_cells, &vec![0, 1, 2, 3]);
        assert!(matches!(game.play(4), Err(GameError::GameOver)));
    }

    #[test]
    fn checkers_multi_jump_through_the_move_list() {
        // Red man at (5,0); Black men at (4,1) and (2,3) with empty landings
        // at (3,2) and (1,4): a forced double jump. A third Black piece keeps
        // the game going afterwards.
        let sq = |r, c| square_at(r, c).unwrap();
        let mut squares = [None; 32];
        let red = Piece { seat: 0, king: false };
        let black = Piece { seat: 1, king: false };
        squares[sq(5, 0) as usize] = Some(red);
        squares[sq(4, 1) as usize] = Some(black);
        squares[sq(2, 3) as usize] = Some(black);
        squares[sq(0, 7) as usize] = Some(black);
        let kinds = vec![SeatKind::Human, SeatKind::Human];
        let session =
            AnySession::Checkers(Session::new(Checkers::from_pieces(&squares, 0), kinds, 0));
        let game = GameSession::from_session(
            GameKind::Checkers,
            vec![human("A"), human("B")],
            session,
            None,
        );

        let snap = game.snapshot();
        let BoardView::Checkers { squares: view, must_capture, moves, .. } = &snap.board else {
            panic!("wrong view")
        };
        assert!(must_capture);
        assert_eq!(view[sq(5, 0) as usize], CheckerSquare::Piece { seat: 0, king: false });
        assert_eq!(snap.legal_moves, moves.iter().map(|m| m.code).collect::<Vec<_>>());

        // Build the move tap by tap, as the UI does.
        let mut taps = vec![sq(5, 0)];
        let mut candidates: Vec<&CheckersMoveView> = moves.iter().collect();
        for next in [sq(3, 2), sq(1, 4)] {
            taps.push(next);
            candidates.retain(|m| m.path.starts_with(&taps));
        }
        assert_eq!(candidates.len(), 1);
        let mv = candidates[0];
        assert_eq!(mv.path, vec![sq(5, 0), sq(3, 2), sq(1, 4)]);
        assert_eq!(mv.captured, vec![sq(4, 1), sq(2, 3)]);
        assert!(!mv.crowns);

        // Stopping part-way isn't a move.
        let partial: Vec<_> = moves.iter().filter(|m| m.path == taps[..2]).collect();
        assert!(partial.is_empty());

        let snap = game.play(mv.code).unwrap();
        let BoardView::Checkers { squares: view, last_path, last_captured, .. } = &snap.board
        else {
            panic!()
        };
        assert_eq!(view[sq(4, 1) as usize], CheckerSquare::Empty);
        assert_eq!(view[sq(2, 3) as usize], CheckerSquare::Empty);
        assert_eq!(view[sq(1, 4) as usize], CheckerSquare::Piece { seat: 0, king: false });
        assert_eq!(last_path, &vec![sq(5, 0), sq(3, 2), sq(1, 4)]);
        assert_eq!(last_captured, &vec![sq(4, 1), sq(2, 3)]);
        assert_eq!(snap.to_move, 1);
        assert!(matches!(game.play(999), Err(GameError::IllegalMove)));
    }

    #[test]
    fn dots_boxes_size_option() {
        let seats = || vec![human("A"), human("B")];
        let opts = BoardOptions { rows: Some(3), cols: Some(5) };
        let game = GameSession::with_options(GameKind::DotsBoxes, seats(), 0, opts, None).unwrap();
        let snap = game.snapshot();
        let BoardView::DotsBoxes { rows, cols, lines, boxes, scores, last_completed } = &snap.board
        else {
            panic!("wrong view")
        };
        assert_eq!((*rows, *cols), (3, 5));
        // 4 dot rows × 5 horizontal lines + 3 box rows × 6 vertical lines.
        assert_eq!(lines.len(), 4 * 5 + 3 * 6);
        assert_eq!(boxes.len(), 15);
        assert_eq!(scores, &vec![0, 0]);
        assert!(last_completed.is_empty());
        assert_eq!(snap.legal_moves.len(), 38);

        // Default is 4×4.
        let game = GameSession::new(GameKind::DotsBoxes, seats(), 0, None).unwrap();
        let BoardView::DotsBoxes { rows, cols, .. } = game.snapshot().board else { panic!() };
        assert_eq!((rows, cols), (4, 4));

        // Box 0 of a 4×4 board: top 0, bottom 4, left 20, right 21.
        for line in [0, 4, 20] {
            let snap = game.play(line).unwrap();
            // Turns alternate while no box is completed.
            assert_eq!(snap.to_move as u32, snap.move_count % 2);
        }
        let before = game.snapshot().to_move;
        let snap = game.play(21).unwrap();
        let BoardView::DotsBoxes { boxes, last_completed, scores, lines, .. } = &snap.board else {
            panic!()
        };
        assert_eq!(boxes[0], before as i8);
        assert_eq!(last_completed, &vec![0]);
        assert_eq!(scores[before as usize], 1);
        assert_eq!(lines[21], before as i8);
        assert_eq!(snap.to_move, before, "completing a box moves again");
        assert!(matches!(game.play(21), Err(GameError::IllegalMove)));
        assert!(matches!(game.play(40), Err(GameError::IllegalMove)));

        // Bad sizes, and sizes for games without one.
        for (rows, cols) in [(Some(2), None), (None, Some(7)), (Some(0), Some(4))] {
            let opts = BoardOptions { rows, cols };
            assert!(matches!(
                GameSession::with_options(GameKind::DotsBoxes, seats(), 0, opts, None),
                Err(GameError::InvalidSetup { .. })
            ));
        }
        let opts = BoardOptions { rows: Some(4), cols: None };
        assert!(matches!(
            GameSession::with_options(GameKind::FourInARow, seats(), 0, opts, None),
            Err(GameError::InvalidSetup { .. })
        ));
    }

    #[test]
    fn last_record_tracks_streaks() {
        let dir = tempfile_dir();
        let store = VaultStore::open(dir.clone()).unwrap();
        let game = GameSession::new(
            GameKind::TicTacToe,
            vec![human("A"), human("B")],
            0,
            Some(store.clone()),
        )
        .unwrap();
        // X takes the top row twice: seat 0 wins count as "won" in `local`.
        for round in 0..2u32 {
            assert_eq!(game.last_record(), None);
            for cell in [0, 3, 1, 4] {
                game.play(cell).unwrap();
            }
            assert_eq!(game.last_record(), None, "not recorded before the end");
            let snap = game.play(2).unwrap();
            assert_eq!(snap.outcome, GameOutcome::Won { seat: 0 });
            let rec = game.last_record().unwrap();
            assert_eq!(rec.bucket, "local");
            assert_eq!((rec.streak_before, rec.streak_after), (round, round + 1));
            assert!(!rec.new_best_time && !rec.new_fewest_moves);
            assert_eq!(rec.best_time_ms, None);
            game.restart();
        }
        // O wins: the streak resets.
        for cell in [0, 3, 1, 4, 8, 5] {
            game.play(cell).unwrap();
        }
        let rec = game.last_record().unwrap();
        assert_eq!((rec.streak_before, rec.streak_after), (2, 0));
        let line = &store.stats(GameKind::TicTacToe)[0];
        assert_eq!((line.played, line.won, line.lost, line.best_streak), (3, 2, 1, 2));
        std::fs::remove_dir_all(dir).ok();
    }

    /// A fresh directory per call (tests run in parallel, and the clock alone
    /// can repeat on platforms with microsecond resolution).
    pub(crate) fn tempfile_dir() -> String {
        use std::sync::atomic::{AtomicU64, Ordering};
        static NEXT: AtomicU64 = AtomicU64::new(0);
        let dir = std::env::temp_dir().join(format!(
            "gv-ffi-test-{}-{}-{}",
            std::process::id(),
            std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap().as_nanos(),
            NEXT.fetch_add(1, Ordering::Relaxed)
        ));
        dir.to_string_lossy().into_owned()
    }
}
