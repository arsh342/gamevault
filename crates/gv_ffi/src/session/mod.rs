//! `GameSession`: one game in progress, for any turn-based game.

mod board_view;
mod factory;

pub use board_view::BoardView;
use board_view::board_view;
use factory::build_session;

use crate::catalog::{Difficulty, GameKind};
use crate::record::{RecordUpdate, record_with_score};
use crate::store::VaultStore;
use game_core::games::backgammon::Backgammon;
use game_core::games::battleship::Battleship;
use game_core::games::blackjack::Blackjack;
use game_core::games::block_blast::BlockBlast;
use game_core::games::card_bluff::CardBluff;
use game_core::games::checkers::{self, Checkers};
use game_core::games::chess::Chess;
use game_core::games::connections::Connections;
use game_core::games::crazy_eights::CrazyEights;
use game_core::games::dice_poker::DicePoker;
use game_core::games::dominoes::Dominoes;
use game_core::games::dots_boxes::{self, DotsBoxes};
use game_core::games::emoji_guess::EmojiGuess;
use game_core::games::farkle::Farkle;
use game_core::games::fifteen_puzzle::FifteenPuzzle;
use game_core::games::flow::Flow;
use game_core::games::four_in_a_row::{self, FourInARow};
use game_core::games::freecell::FreeCell;
use game_core::games::gin_rummy::GinRummy;
use game_core::games::go_fish::GoFish;
use game_core::games::gomoku::Gomoku;
use game_core::games::hangman::Hangman;
use game_core::games::hanoi::Hanoi;
use game_core::games::higher_lower::HigherOrLower;
use game_core::games::klondike::Klondike;
use game_core::games::liars_dice::LiarsDice;
use game_core::games::lights_out::LightsOut;
use game_core::games::ludo::Ludo;
use game_core::games::mahjong_solitaire::MahjongSolitaire;
use game_core::games::mancala::Mancala;
use game_core::games::mastermind::Mastermind;
use game_core::games::match3_swap::Match3Swap;
use game_core::games::nine_mens_morris::NineMensMorris;
use game_core::games::nonogram::{self, Nonogram};
use game_core::games::number_guess::NumberGuess;
use game_core::games::onitama::Onitama;
use game_core::games::peg_solitaire::PegSolitaire;
use game_core::games::pig::Pig;
use game_core::games::quoridor::Quoridor;
use game_core::games::reversi::Reversi;
use game_core::games::set_game::SetGame;
use game_core::games::simon::Simon;
use game_core::games::sokoban::Sokoban;
use game_core::games::spelling_bee::SpellingBee;
use game_core::games::tangram::Tangram;
use game_core::games::tictactoe::{self, TicTacToe};
use game_core::games::tile2048::Tile2048;
use game_core::games::tripeaks::TriPeaks;
use game_core::games::ultimate_tictactoe::UltimateTicTacToe;
use game_core::games::video_poker::VideoPoker;
use game_core::games::water_sort::WaterSort;
use game_core::games::word_hunch::WordHunch;
use game_core::games::word_ladder::WordLadder;
use game_core::games::word_scramble::WordScramble;
use game_core::games::yahtzee::Yahtzee;
use game_core::{Outcome, PlayError, Rules, SeatKind, Session};
use gv_client::GameResult;
use std::sync::{Arc, Mutex, MutexGuard};

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum Controller {
    Human,
    Ai {
        difficulty: Difficulty,
    },
    /// A player on another device. Reserved for remote play: online play
    /// was dropped on 2026-12-13 and is currently unused (offline-only).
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
    /// Nonogram, Lights Out, 15 Puzzle, Flow, Number Guess,
    /// Sokoban, Water Sort and Simon only: difficulty tier
    /// (0 = Easy, 1 = Medium, 2 = Hard; clamped to at most 2 by the
    /// core constructors). Simon defaults to Easy (0) when unset —
    /// the original 4-pad game; the other levelled solos default to
    /// Medium (1) in the factory. For Mahjong Solitaire only: the
    /// layout index (0 = Turtle, the default).
    #[uniffi(default)]
    pub level: Option<u8>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum GameOutcome {
    Ongoing,
    Won { seat: u8 },
    Lost { seat: u8 },
    Draw,
}

impl From<Outcome> for GameOutcome {
    fn from(o: Outcome) -> Self {
        match o {
            Outcome::Ongoing => Self::Ongoing,
            Outcome::Won(seat) => Self::Won { seat },
            Outcome::Lost(seat) => Self::Lost { seat },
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

/// One legal chess move, so the UI can build a move tap by tap.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ChessMoveView {
    /// Pass this to `play`. Index into the `moves` list.
    pub code: u32,
    /// From square (0–63).
    pub from: u8,
    /// To square (0–63).
    pub to: u8,
    /// True if this is a capture.
    pub capture: bool,
    /// True if this is a castle.
    pub castle: bool,
    /// Pawn promotion piece type (1=queen, 2=rook, 3=bishop, 4=knight), 0 if none.
    pub promotion: u8,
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
    #[error("this action is only available in Ludo")]
    WrongGame,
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
    Ludo(Session<Ludo>),
    Chess(Session<Chess>),
    WordHunch(Session<WordHunch>),
    Reversi(Session<Reversi>),
    Gomoku(Session<Gomoku>),
    Mancala(Session<Mancala>),
    Pig(Session<Pig>),
    Hanoi(Session<Hanoi>),
    Tiles2048(Session<Tile2048>),
    NineMensMorris(Session<NineMensMorris>),
    Backgammon(Session<Backgammon>),
    UltimateTicTacToe(Session<UltimateTicTacToe>),
    Hangman(Session<Hangman>),
    Blackjack(Session<Blackjack>),
    Farkle(Session<Farkle>),
    Nonogram(Session<Nonogram>),
    LightsOut(Session<LightsOut>),
    PegSolitaire(Session<PegSolitaire>),
    FifteenPuzzle(Session<FifteenPuzzle>),
    Flow(Session<Flow>),
    WordScramble(Session<WordScramble>),
    WordLadder(Session<WordLadder>),
    GoFish(Session<GoFish>),
    CrazyEights(Session<CrazyEights>),
    Mastermind(Session<Mastermind>),
    Yahtzee(Session<Yahtzee>),
    LiarsDice(Session<LiarsDice>),
    CardBluff(Session<CardBluff>),
    SetGame(Session<SetGame>),
    Klondike(Session<Klondike>),
    FreeCell(Session<FreeCell>),
    Simon(Session<Simon>),
    NumberGuess(Session<NumberGuess>),
    HigherOrLower(Session<HigherOrLower>),
    Sokoban(Session<Sokoban>),
    TriPeaks(Session<TriPeaks>),
    Dominoes(Session<Dominoes>),
    DicePoker(Session<DicePoker>),
    Tangram(Session<Tangram>),
    BlockBlast(Session<BlockBlast>),
    Connections(Session<Connections>),
    WaterSort(Session<WaterSort>),
    Battleship(Session<Battleship>),
    Match3Swap(Session<Match3Swap>),
    GinRummy(Session<GinRummy>),
    Quoridor(Session<Quoridor>),
    SpellingBee(Session<SpellingBee>),
    VideoPoker(Session<VideoPoker>),
    Onitama(Session<Onitama>),
    MahjongSolitaire(Session<MahjongSolitaire>),
    EmojiGuess(Session<EmojiGuess>),
}

/// Runs `$body` with `$s` bound to the concrete session, whatever the game.
macro_rules! with_session {
    ($any:expr, $s:ident => $body:expr) => {
        match $any {
            AnySession::TicTacToe($s) => $body,
            AnySession::FourInARow($s) => $body,
            AnySession::Checkers($s) => $body,
            AnySession::DotsBoxes($s) => $body,
            AnySession::Ludo($s) => $body,
            AnySession::Chess($s) => $body,
            AnySession::WordHunch($s) => $body,
            AnySession::Reversi($s) => $body,
            AnySession::Gomoku($s) => $body,
            AnySession::Mancala($s) => $body,
            AnySession::Pig($s) => $body,
            AnySession::Hanoi($s) => $body,
            AnySession::Tiles2048($s) => $body,
            AnySession::NineMensMorris($s) => $body,
            AnySession::Backgammon($s) => $body,
            AnySession::UltimateTicTacToe($s) => $body,
            AnySession::Hangman($s) => $body,
            AnySession::Blackjack($s) => $body,
            AnySession::Farkle($s) => $body,
            AnySession::Nonogram($s) => $body,
            AnySession::LightsOut($s) => $body,
            AnySession::PegSolitaire($s) => $body,
            AnySession::FifteenPuzzle($s) => $body,
            AnySession::Flow($s) => $body,
            AnySession::WordScramble($s) => $body,
            AnySession::WordLadder($s) => $body,
            AnySession::GoFish($s) => $body,
            AnySession::CrazyEights($s) => $body,
            AnySession::Mastermind($s) => $body,
            AnySession::Yahtzee($s) => $body,
            AnySession::LiarsDice($s) => $body,
            AnySession::CardBluff($s) => $body,
            AnySession::SetGame($s) => $body,
            AnySession::Klondike($s) => $body,
            AnySession::FreeCell($s) => $body,
            AnySession::Simon($s) => $body,
            AnySession::NumberGuess($s) => $body,
            AnySession::HigherOrLower($s) => $body,
            AnySession::Sokoban($s) => $body,
            AnySession::TriPeaks($s) => $body,
            AnySession::Dominoes($s) => $body,
            AnySession::DicePoker($s) => $body,
            AnySession::Tangram($s) => $body,
            AnySession::BlockBlast($s) => $body,
            AnySession::Connections($s) => $body,
            AnySession::WaterSort($s) => $body,
            AnySession::Battleship($s) => $body,
            AnySession::Match3Swap($s) => $body,
            AnySession::GinRummy($s) => $body,
            AnySession::Quoridor($s) => $body,
            AnySession::SpellingBee($s) => $body,
            AnySession::VideoPoker($s) => $body,
            AnySession::Onitama($s) => $body,
            AnySession::MahjongSolitaire($s) => $body,
            AnySession::EmojiGuess($s) => $body,
        }
    };
}

impl AnySession {
    fn outcome(&self) -> Outcome {
        with_session!(self, s => s.outcome())
    }

    fn play_human(&mut self, code: u32) -> Result<(), GameError> {
        match self {
            Self::WordHunch(session) => play_word_hunch(session, code),
            _ => with_session!(self, s => {
                let mv = decode(s, code)?;
                s.play_human(mv).map_err(Into::into)
            }),
        }
    }

    fn play_ai(&mut self) -> bool {
        // Explicit dispatch, not `with_session!`: Hanoi and Tiles2048 are
        // solo games with no `AiPlayer` impl in the core, so their
        // `Session` has no `play_ai` for the macro's generic arm to call.
        match self {
            Self::TicTacToe(s) => s.play_ai().is_some(),
            Self::FourInARow(s) => s.play_ai().is_some(),
            Self::Checkers(s) => s.play_ai().is_some(),
            Self::DotsBoxes(s) => s.play_ai().is_some(),
            Self::Ludo(s) => s.play_ludo_ai().is_some(),
            Self::Chess(s) => s.play_ai().is_some(),
            Self::WordHunch(s) => s.play_ai().is_some(),
            Self::Reversi(s) => s.play_ai().is_some(),
            Self::Gomoku(s) => s.play_ai().is_some(),
            Self::Mancala(s) => s.play_ai().is_some(),
            Self::Pig(s) => s.play_ai().is_some(),
            Self::NineMensMorris(s) => s.play_ai().is_some(),
            Self::Backgammon(s) => s.play_ai().is_some(),
            Self::UltimateTicTacToe(s) => s.play_ai().is_some(),
            // Solo games with a dummy `AiPlayer`, handled like WordHunch
            // above: the solo guard in `build_session` rejects AI seats,
            // so this is never reached in play.
            Self::Hangman(s) => s.play_ai().is_some(),
            Self::Blackjack(s) => s.play_ai().is_some(),
            Self::Farkle(s) => s.play_ai().is_some(),
            Self::GoFish(s) => s.play_ai().is_some(),
            Self::CrazyEights(s) => s.play_ai().is_some(),
            Self::LiarsDice(s) => s.play_ai().is_some(),
            Self::CardBluff(s) => s.play_ai().is_some(),
            Self::Dominoes(s) => s.play_ai().is_some(),
            Self::DicePoker(s) => s.play_ai().is_some(),
            Self::Battleship(s) => s.play_ai().is_some(),
            Self::GinRummy(s) => s.play_ai().is_some(),
            Self::Quoridor(s) => s.play_ai().is_some(),
            Self::Onitama(s) => s.play_ai().is_some(),
            // Solo games with no `AiPlayer` impl in the core (like Hanoi
            // above); the solo guard in `build_session` rejects AI seats,
            // so this is never reached in play.
            Self::Hanoi(_)
            | Self::Tiles2048(_)
            | Self::Nonogram(_)
            | Self::LightsOut(_)
            | Self::PegSolitaire(_)
            | Self::FifteenPuzzle(_)
            | Self::Flow(_)
            | Self::WordScramble(_)
            | Self::WordLadder(_)
            | Self::Mastermind(_)
            | Self::Yahtzee(_)
            | Self::SetGame(_)
            | Self::Klondike(_)
            | Self::FreeCell(_)
            | Self::Simon(_)
            | Self::NumberGuess(_)
            | Self::HigherOrLower(_)
            | Self::Sokoban(_)
            | Self::TriPeaks(_)
            | Self::Tangram(_)
            | Self::BlockBlast(_)
            | Self::Connections(_)
            | Self::WaterSort(_)
            | Self::Match3Swap(_)
            | Self::SpellingBee(_)
            | Self::VideoPoker(_)
            | Self::MahjongSolitaire(_)
            | Self::EmojiGuess(_) => false,
        }
    }
}

fn decode<R: Rules>(s: &Session<R>, code: u32) -> Result<R::Move, GameError> {
    s.state().decode_move(code).ok_or(GameError::IllegalMove)
}

fn play_word_hunch(s: &mut Session<WordHunch>, code: u32) -> Result<(), GameError> {
    let mv = s.state().decode_move(code).ok_or(GameError::IllegalMove)?;
    s.play_human(mv).map_err(Into::into)
}

struct Inner {
    session: AnySession,
    revision: u64,
    /// The result of the current game has been written to stats.
    recorded: bool,
    /// What recording the current game changed, once it's recorded.
    last_record: Option<RecordUpdate>,
    /// Seed the current game was started (or last restarted) with.
    seed: u64,
    /// Replay (process-death restore) mode, set via `set_replay_mode`:
    /// while on, `after_change` makes no store writes and sets no
    /// `last_record`, so replaying an already-finished game cannot record
    /// its result a second time. Survives `restart`/`restart_with_seed`
    /// (a replayed history may contain restart ops); the caller owns
    /// turning it off.
    replay_mode: bool,
    /// Board/level options the session was created with, reused by
    /// `restart_with_seed` so the new game is set up exactly like a fresh
    /// session with the new seed.
    options: BoardOptions,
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
        seed: u64,
        options: BoardOptions,
        session: AnySession,
        store: Option<Arc<VaultStore>>,
    ) -> Arc<Self> {
        Arc::new(Self {
            kind,
            seats,
            store,
            inner: Mutex::new(Inner {
                session,
                revision: 0,
                recorded: false,
                last_record: None,
                seed,
                replay_mode: false,
                options,
            }),
        })
    }

    fn snapshot_of(&self, inner: &Inner) -> GameSnapshot {
        let (outcome, history_len, last, legal, can_undo, ai_to_move, to_move, board) = with_session!(&inner.session, s => {
            // Compute the outcome once: some games' outcome() is itself a
            // move enumeration (Chess, Mahjong), so the legal-move gate
            // must not recompute it.
            let outcome = s.outcome();
            let mut legal = Vec::new();
            if !outcome.is_over() {
                s.state().legal_move_codes(&mut legal);
            }
            (
                outcome,
                s.history().len(),
                s.last_move_code(),
                legal,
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
            Outcome::Lost(seat) => Some(
                if self.seats.iter().enumerate().any(|(index, setup)| {
                    index != seat as usize && setup.controller == Controller::Human
                }) {
                    PlayerResult::Won
                } else {
                    PlayerResult::Lost
                },
            ),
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
            Outcome::Lost(l) if l as usize == seat => GameResult::Loss,
            Outcome::Lost(_) => GameResult::Win,
            _ => GameResult::Draw,
        };
        match (humans.as_slice(), ai) {
            ([human], Some(d)) => {
                let d: game_core::Difficulty = d.into();
                Some((format!("ai:{}", d.id()), result_for(*human)))
            }
            // Local multiplayer: "won" counts seat 0's wins, "lost" seat 1's.
            (h, None) if h.len() >= 2 => Some(("local".into(), result_for(0))),
            // Solo turn game (WordHunch): recorded in `local` from the human seat.
            ([human], None) if self.seats.len() == 1 => Some(("local".into(), result_for(*human))),
            _ => None,
        }
    }

    /// The chase score to offer as a new best for a finished 1-seat solo
    /// turn game, read from the board view the UI shows at the finish.
    /// Only variants with a cumulative score field (higher is better,
    /// varying at a Won/Lost terminal) qualify; the rest have no score,
    /// a progress tally, or a non-score value — Blackjack's hand value,
    /// Video Poker's credits balance (0 at its only terminal). Klondike
    /// and FreeCell foundations are always 52 at their only (Won)
    /// terminal, so they are not chase scores either.
    fn solo_finish_score(&self, inner: &Inner, outcome: Outcome) -> Option<i64> {
        if self.seats.len() != 1 || !matches!(outcome, Outcome::Won(_) | Outcome::Lost(_)) {
            return None;
        }
        let score = match board_view(&inner.session) {
            BoardView::Tiles2048 { score, .. } => score,
            BoardView::Yahtzee { total, .. } => total as u32,
            BoardView::Simon { score, .. } => score as u32,
            BoardView::HigherOrLower { score, .. } => score as u32,
            BoardView::TriPeaks { score, .. } => score as u32,
            BoardView::BlockBlast { score, .. } => score,
            BoardView::Match3 { score, .. } => score,
            BoardView::SpellingBee { score, .. } => score,
            BoardView::EmojiGuess { score, .. } => score,
            // The core defines Set's score as the sets claimed.
            BoardView::SetGame { sets_found, .. } => sets_found as u32,
            _ => return None,
        };
        Some(i64::from(score))
    }

    /// Bumps the revision and records the result once when the game ends.
    /// In replay mode the revision and game state evolve exactly as in
    /// live play, but nothing is written to the store: a game that ended
    /// before process death was already recorded by the live session
    /// that finished it, so recording again here would double-count it.
    fn after_change(&self, inner: &mut Inner) {
        inner.revision += 1;
        let outcome = inner.session.outcome();
        if outcome.is_over() && inner.replay_mode && !inner.recorded {
            // Mark (but do not notify via `last_record`): turning replay
            // mode off on this finished game must not retroactively
            // record it on this instance. `restart`/`restart_with_seed`
            // clear the flag for the next game.
            inner.recorded = true;
            return;
        }
        if outcome.is_over() && !inner.recorded {
            match (&self.store, self.stats_entry(outcome)) {
                (Some(store), Some((bucket, result))) => {
                    // Only mark recorded when the save succeeded (the store
                    // rolls back on failure, so a later retry is safe).
                    let score = self.solo_finish_score(inner, outcome);
                    if let Some(update) =
                        record_with_score(store, self.kind, &bucket, result, None, None, score)
                    {
                        inner.recorded = true;
                        inner.last_record = Some(update);
                    }
                }
                _ => inner.recorded = true,
            }
        }
    }
}

fn seat_or_empty(seat: Option<u8>) -> i8 {
    seat.map_or(-1, |s| s as i8)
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
        Ok(Self::from_session(kind, seats, seed, options, session, store))
    }

    pub fn snapshot(&self) -> GameSnapshot {
        self.snapshot_of(&self.lock())
    }

    /// Plays a move for a person on this device. Rejected with
    /// `NotYourTurn` when the seat to move is not a human seat — including
    /// during replay: an AI seat's historical move cannot be forced through
    /// `play`; replay it with `play_ai()` on a session built with the same
    /// seed and the same preceding moves (see `restart_with_seed`).
    pub fn play(&self, move_code: u32) -> Result<GameSnapshot, GameError> {
        let mut inner = self.lock();
        inner.session.play_human(move_code)?;
        self.after_change(&mut inner);
        Ok(self.snapshot_of(&inner))
    }

    /// Rolls the Ludo die for the human seat. The resulting snapshot contains
    /// the die value and the legal pawn moves, or reflects an automatic pass.
    pub fn roll_ludo(&self) -> Result<GameSnapshot, GameError> {
        let mut inner = self.lock();
        match &mut inner.session {
            AnySession::Ludo(session) => {
                session.roll_ludo().map_err(GameError::from)?;
            }
            _ => return Err(GameError::WrongGame),
        }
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
    ///
    /// The new game is derived from the construction seed plus a restart
    /// counter kept in the core session, so replaying `restart()` the same
    /// number of times on a session built with the same seed reproduces it
    /// exactly. Prefer `restart_with_seed` when the caller records a fresh
    /// seed per game (e.g. for process-death replay): `current_seed()` does
    /// not change on a plain `restart()`.
    pub fn restart(&self) -> GameSnapshot {
        let mut inner = self.lock();
        with_session!(&mut inner.session, s => s.restart());
        inner.recorded = false;
        inner.last_record = None;
        inner.revision += 1;
        self.snapshot_of(&inner)
    }

    /// Starts a new game with the same players and board/level options,
    /// seeded with `seed` — exactly the game a newly constructed session
    /// (`new`/`with_options` with this seed) would start with, including
    /// its dealt position and its AI/dice randomness streams.
    ///
    /// For replay after process death: record `seed` with this call in the
    /// op history. Reconstruction may either replay this call on the
    /// original session, or build a fresh session with `seed` and replay
    /// only the moves after it — both give the identical game.
    pub fn restart_with_seed(&self, seed: u64) -> Result<GameSnapshot, GameError> {
        let mut inner = self.lock();
        let kinds: Vec<SeatKind> = self.seats.iter().map(|s| s.controller.into()).collect();
        // Build first, so a setup error leaves the current game untouched.
        let session = build_session(self.kind, kinds, seed, inner.options)?;
        inner.session = session;
        inner.seed = seed;
        inner.recorded = false;
        inner.last_record = None;
        inner.revision += 1;
        Ok(self.snapshot_of(&inner))
    }

    /// The seed the current game was started with: the construction seed,
    /// or the seed of the last `restart_with_seed`. Plain `restart()` does
    /// not change it (see its docs).
    pub fn current_seed(&self) -> u64 {
        self.lock().seed
    }

    /// Turns replay (process-death restore) mode on or off.
    ///
    /// Restoring a game constructs a fresh session with the real store
    /// and replays the recorded ops. Without this, the replayed terminal
    /// move would record the finished game's result a second time,
    /// inflating stats on every restore of a finished game.
    ///
    /// Call `set_replay_mode(true)` immediately after construction,
    /// before replaying any ops, and `set_replay_mode(false)` once the
    /// replay is done (on failure paths too). While it is on:
    ///
    /// - `play`/`play_ai`/`roll_ludo` evolve state and snapshots
    ///   exactly as in live play (the revision still bumps), but no
    ///   result is written to the store and no `last_record` is set;
    /// - a game that finishes while it is on is left marked recorded
    ///   internally, so turning the mode off afterwards does not
    ///   retroactively record it — `restart`/`restart_with_seed` clear
    ///   that for the next game (they do not turn replay mode off, so a
    ///   replayed history containing restart ops stays passive);
    /// - `last_record()` returns `None`, so a restored finished game
    ///   shows its result card from the caller's own result logic, not
    ///   from a record this replay never made.
    ///
    /// Turning it off resumes normal recording: an unfinished replayed
    /// game played to the end afterwards records exactly once, as does
    /// a new game after `restart`. Toggling the mode does not change
    /// the game or its snapshot revision.
    pub fn set_replay_mode(&self, on: bool) {
        self.lock().replay_mode = on;
    }

    /// What recording the finished game changed in stats (bucket, streak),
    /// for the result card. `None` while the game is going, after `restart`,
    /// without a store, for games that aren't recorded (online), and
    /// while replay mode is on (see `set_replay_mode`).
    pub fn last_record(&self) -> Option<RecordUpdate> {
        let inner = self.lock();
        if inner.replay_mode {
            return None;
        }
        inner.last_record.clone()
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
    fn simon_levels_open_with_their_pads_target_and_legal_moves() {
        fn opts(level: Option<u8>) -> BoardOptions {
            BoardOptions { rows: None, cols: None, level }
        }
        fn simon_board(game: &Arc<GameSession>) -> (u8, u8, u16, Vec<u8>) {
            let snap = game.snapshot();
            let BoardView::Simon { level, pad_count, target, sequence, .. } = &snap.board else {
                panic!("expected Simon board");
            };
            (*level, *pad_count, *target, sequence.clone())
        }

        // No level passed: the original Easy game (4 pads, target 20),
        // identical board to an explicit level 0.
        let default = GameSession::new(GameKind::Simon, vec![human("You")], 42, None).unwrap();
        assert_eq!(simon_board(&default), (0, 4, 20, Simon::new(42).sequence().to_vec()));
        assert_eq!(default.snapshot().legal_moves, vec![255], "showing: only Begin");
        let explicit_easy =
            GameSession::with_options(GameKind::Simon, vec![human("You")], 42, opts(Some(0)), None)
                .unwrap();
        assert_eq!(explicit_easy.snapshot().board, default.snapshot().board);

        for (level, pads, target) in [(1u8, 6u8, 28u16), (2, 8, 36), (9, 8, 36)] {
            let game = GameSession::with_options(
                GameKind::Simon,
                vec![human("You")],
                42,
                opts(Some(level)),
                None,
            )
            .unwrap();
            let (got_level, got_pads, got_target, sequence) = simon_board(&game);
            assert_eq!(got_level, level.min(2), "level option {level} clamps to Hard");
            assert_eq!((got_pads, got_target), (pads, target));
            assert!(sequence.iter().all(|&c| c < pads));

            // Open input: one legal press per pad, and the pad past the
            // end is an illegal move (not a silent loss).
            let snap = game.play(255).unwrap();
            assert_eq!(snap.legal_moves, (0..u32::from(pads)).collect::<Vec<_>>());
            assert!(matches!(game.play(u32::from(pads)), Err(GameError::IllegalMove)));

            // The correct press completes round 1 and shows again.
            let snap = game.play(u32::from(sequence[0])).unwrap();
            assert_eq!(snap.legal_moves, vec![255]);
            let (_, _, _, grown) = simon_board(&game);
            assert_eq!(grown.len(), 2);
            assert!(grown.iter().all(|&c| c < pads));

            // Restarting with a seed keeps the level, re-dealt.
            game.restart_with_seed(7).unwrap();
            assert_eq!(simon_board(&game).0, level.min(2));
            assert_eq!(simon_board(&game).1, pads);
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
    fn replay_mode_does_not_record_a_restored_finished_game_again() {
        let dir = tempfile_dir();
        let store = VaultStore::open(dir.clone()).unwrap();
        let seats = || vec![human("You"), ai(Difficulty::Hard)];
        let live = GameSession::new(GameKind::TicTacToe, seats(), 1, Some(store.clone())).unwrap();
        let (ops, live_snap) = record_and_play(&live, 100);
        assert!(live_snap.result.is_some(), "live game must finish");
        assert_eq!(store.stats(GameKind::TicTacToe)[0].played, 1);
        assert!(live.last_record().is_some());

        // Process-death restore: same seed and the real store, but the
        // replay is passive — it must not record the result a second time.
        let restored =
            GameSession::new(GameKind::TicTacToe, seats(), 1, Some(store.clone())).unwrap();
        restored.set_replay_mode(true);
        let replay_snap = replay_ops(&restored, &ops);
        assert_replayed_equal(&live_snap, &replay_snap);
        assert_eq!(restored.last_record(), None, "replay must not notify a record");
        assert_eq!(
            store.stats(GameKind::TicTacToe)[0].played,
            1,
            "replaying a finished game must not record it again"
        );

        // Turning replay off does not retroactively record that game...
        restored.set_replay_mode(false);
        assert_eq!(store.stats(GameKind::TicTacToe)[0].played, 1);

        // ...but the next live game on this session records normally.
        restored.restart();
        let next = play_out(&restored);
        assert!(next.result.is_some());
        assert_eq!(store.stats(GameKind::TicTacToe)[0].played, 2);
        assert_eq!(restored.last_record().unwrap().bucket, "ai:hard");
        std::fs::remove_dir_all(dir).ok();
    }

    #[test]
    fn turning_replay_mode_off_resumes_recording_for_an_unfinished_restore() {
        let dir = tempfile_dir();
        let store = VaultStore::open(dir.clone()).unwrap();
        let seats = || vec![human("You"), ai(Difficulty::Hard)];
        let live = GameSession::new(GameKind::TicTacToe, seats(), 1, Some(store.clone())).unwrap();
        let (ops, _) = record_and_play(&live, 2);
        assert_eq!(ops.len(), 2);

        let restored =
            GameSession::new(GameKind::TicTacToe, seats(), 1, Some(store.clone())).unwrap();
        restored.set_replay_mode(true);
        replay_ops(&restored, &ops);
        assert_eq!(restored.last_record(), None);

        // The restored game is unfinished, so finishing it live after
        // turning replay mode off records exactly once.
        restored.set_replay_mode(false);
        let snap = play_out(&restored);
        assert!(snap.result.is_some());
        assert_eq!(store.stats(GameKind::TicTacToe)[0].played, 1);
        assert_eq!(restored.last_record().unwrap().bucket, "ai:hard");
        std::fs::remove_dir_all(dir).ok();
    }

    #[test]
    fn wordhunch_solo_records_stats() {
        let dir = tempfile_dir();
        let store = VaultStore::open(dir.clone()).unwrap();
        let game =
            GameSession::new(GameKind::WordHunch, vec![human("You")], 1, Some(store.clone()))
                .unwrap();
        // Play legal guesses from the snapshot until the game ends (win or lose).
        for _ in 0..6 {
            let snap = game.snapshot();
            if snap.result.is_some() {
                break;
            }
            let code = snap.legal_moves[0];
            game.play(code).unwrap();
        }
        assert!(game.snapshot().result.is_some(), "game must be over after at most 6 guesses");
        let stats = store.stats(GameKind::WordHunch);
        let line =
            stats.iter().find(|e| e.bucket == "local").expect("solo game recorded in local bucket");
        assert_eq!(line.played, 1);
        std::fs::remove_dir_all(dir).ok();
    }

    /// Finishes an Emoji Guess run: the first `correct_first` picks are
    /// correct, every later pick is wrong (spending the remaining lives),
    /// advancing past each recorded pick. Returns the final snapshot and
    /// the final score shown on its board.
    fn finish_emoji_guess(game: &Arc<GameSession>, correct_first: usize) -> (GameSnapshot, i64) {
        let mut correct_left = correct_first;
        let mut snap = game.snapshot();
        let mut steps = 0;
        while snap.outcome == GameOutcome::Ongoing {
            let (answer, picked) = {
                let BoardView::EmojiGuess { answer_index, picked, .. } = &snap.board else {
                    panic!("expected EmojiGuess board")
                };
                (u32::from(*answer_index), *picked)
            };
            let code = if picked >= 0 {
                0
            } else if correct_left > 0 {
                correct_left -= 1;
                answer
            } else {
                (answer + 1) % 4
            };
            snap = game.play(code).unwrap();
            steps += 1;
            assert!(steps < 100, "Emoji Guess run didn't finish");
        }
        let final_score = {
            let BoardView::EmojiGuess { score, .. } = &snap.board else {
                panic!("expected EmojiGuess board")
            };
            i64::from(*score)
        };
        (snap, final_score)
    }

    #[test]
    fn solo_score_game_records_best_score_in_local_bucket() {
        let dir = tempfile_dir();
        let store = VaultStore::open(dir.clone()).unwrap();
        let solo_line = |store: &VaultStore| {
            store
                .stats(GameKind::EmojiGuess)
                .into_iter()
                .find(|e| e.bucket == "local")
                .expect("solo game recorded in local bucket")
        };

        // First sitting: one correct pick, then the run is lost.
        let game =
            GameSession::new(GameKind::EmojiGuess, vec![human("You")], 42, Some(store.clone()))
                .unwrap();
        let (snap, score) = finish_emoji_guess(&game, 1);
        assert_eq!(snap.outcome, GameOutcome::Lost { seat: 0 });
        assert!(score > 0, "the run must have scored");
        let line = solo_line(&store);
        assert_eq!(line.played, 1);
        assert_eq!(line.best_score, Some(score));

        // A later sitting that scores less records the game but not a best.
        let game =
            GameSession::new(GameKind::EmojiGuess, vec![human("You")], 7, Some(store.clone()))
                .unwrap();
        let (_, low) = finish_emoji_guess(&game, 0);
        assert!(low < score);
        let line = solo_line(&store);
        assert_eq!(line.played, 2);
        assert_eq!(line.best_score, Some(score), "a lower score must not lower the best");

        // A sitting that scores more raises the best.
        let game =
            GameSession::new(GameKind::EmojiGuess, vec![human("You")], 99, Some(store.clone()))
                .unwrap();
        let (_, high) = finish_emoji_guess(&game, 3);
        assert!(high > score);
        let line = solo_line(&store);
        assert_eq!(line.played, 3);
        assert_eq!(line.best_score, Some(high));
        std::fs::remove_dir_all(dir).ok();
    }

    #[test]
    fn solo_score_replay_finish_does_not_offer_a_score() {
        let dir = tempfile_dir();
        let store = VaultStore::open(dir.clone()).unwrap();
        let live =
            GameSession::new(GameKind::EmojiGuess, vec![human("You")], 42, Some(store.clone()))
                .unwrap();
        let (_, score) = finish_emoji_guess(&live, 1);
        assert_eq!(store.stats(GameKind::EmojiGuess)[0].played, 1);
        assert_eq!(store.stats(GameKind::EmojiGuess)[0].best_score, Some(score));

        // Process-death restore in replay mode: replaying the same run to
        // its finish must neither re-record the game nor re-offer its score.
        let restored =
            GameSession::new(GameKind::EmojiGuess, vec![human("You")], 42, Some(store.clone()))
                .unwrap();
        restored.set_replay_mode(true);
        let (snap, replay_score) = finish_emoji_guess(&restored, 1);
        assert_eq!(snap.outcome, GameOutcome::Lost { seat: 0 });
        assert_eq!(replay_score, score);
        assert_eq!(restored.last_record(), None, "replay must not notify a record");
        let line = &store.stats(GameKind::EmojiGuess)[0];
        assert_eq!(line.played, 1, "replaying a finished game must not record it again");
        assert_eq!(line.best_score, Some(score));

        // Turning replay mode off afterwards does not retroactively record
        // that game either.
        restored.set_replay_mode(false);
        assert_eq!(store.stats(GameKind::EmojiGuess)[0].played, 1);

        // The next live game on this session records normally (a scoreless
        // run still leaves the best untouched).
        restored.restart();
        let (_, low) = finish_emoji_guess(&restored, 0);
        assert!(low < score);
        let line = &store.stats(GameKind::EmojiGuess)[0];
        assert_eq!(line.played, 2);
        assert_eq!(line.best_score, Some(score));
        assert_eq!(restored.last_record().unwrap().bucket, "local");
        std::fs::remove_dir_all(dir).ok();
    }

    #[test]
    fn emoji_guess_solo_flow_advance_and_game_over() {
        // Solo guard: an AI seat is rejected, and Emoji Guess takes
        // no level option (it is not a levelled solo game).
        assert!(matches!(
            GameSession::new(GameKind::EmojiGuess, vec![ai(Difficulty::Easy)], 0, None),
            Err(GameError::InvalidSetup { .. })
        ));
        let levelled = BoardOptions { rows: None, cols: None, level: Some(1) };
        assert!(matches!(
            GameSession::with_options(GameKind::EmojiGuess, vec![human("You")], 0, levelled, None),
            Err(GameError::InvalidSetup { .. })
        ));

        let game = GameSession::new(GameKind::EmojiGuess, vec![human("You")], 42, None).unwrap();
        let snap = game.snapshot();
        let BoardView::EmojiGuess {
            emojis,
            category,
            options,
            answer_index,
            round,
            score,
            streak,
            lives_left,
            picked,
            picked_correct,
        } = &snap.board
        else {
            panic!("expected EmojiGuess board")
        };
        assert!(!emojis.is_empty() && !category.is_empty());
        assert_eq!(options.len(), 4);
        assert!((*answer_index as usize) < options.len());
        assert_eq!((*round, *score, *streak, *lives_left, *picked), (1, 0, 0, 3, -1));
        assert!(!picked_correct);
        assert_eq!(snap.legal_moves, vec![0, 1, 2, 3]);
        assert!(!snap.ai_to_move);
        // Out-of-range codes are rejected while awaiting a pick.
        assert!(matches!(game.play(4), Err(GameError::IllegalMove)));

        // Wrong pick: a life and the streak go, the pick is recorded.
        let wrong = ((*answer_index as u32) + 1) % 4;
        let snap = game.play(wrong).unwrap();
        let BoardView::EmojiGuess {
            lives_left, streak, score, picked, picked_correct, round, ..
        } = &snap.board
        else {
            panic!("expected EmojiGuess board")
        };
        assert_eq!((*lives_left, *streak, *score, *round), (2, 0, 0, 1));
        assert_eq!(*picked, wrong as i8);
        assert!(!picked_correct);
        assert_eq!(snap.outcome, GameOutcome::Ongoing);

        // Any option code advances once a pick is recorded.
        let snap = game.play(0).unwrap();
        let BoardView::EmojiGuess { round, picked, picked_correct, .. } = &snap.board else {
            panic!("expected EmojiGuess board")
        };
        assert_eq!((*round, *picked), (2, -1));
        assert!(!picked_correct);

        // Correct pick: base points, streak grows.
        let BoardView::EmojiGuess { answer_index, .. } = &game.snapshot().board else {
            panic!("expected EmojiGuess board")
        };
        let answer = u32::from(*answer_index);
        let snap = game.play(answer).unwrap();
        let BoardView::EmojiGuess { score, streak, picked, picked_correct, .. } = &snap.board
        else {
            panic!("expected EmojiGuess board")
        };
        assert_eq!((*score, *streak), (10, 1));
        assert_eq!(*picked, answer as i8);
        assert!(picked_correct);
        // Auto-advance replays the recorded pick's code.
        let snap = game.play(answer).unwrap();
        let BoardView::EmojiGuess { round, picked, .. } = &snap.board else { panic!() };
        assert_eq!((*round, *picked), (3, -1));

        // Two more wrong picks spend the remaining lives; the run
        // ends only when that round is advanced.
        for lives_after in [1u32, 0] {
            let BoardView::EmojiGuess { answer_index, picked: p, .. } = &game.snapshot().board
            else {
                panic!("expected EmojiGuess board")
            };
            assert_eq!(*p, -1);
            let wrong = (u32::from(*answer_index) + 1) % 4;
            let snap = game.play(wrong).unwrap();
            let BoardView::EmojiGuess { lives_left, .. } = &snap.board else { panic!() };
            assert_eq!(*lives_left, lives_after);
            assert_eq!(snap.outcome, GameOutcome::Ongoing, "not over at the pick itself");
            let snap = game.play(0).unwrap();
            if lives_after == 1 {
                assert_eq!(snap.outcome, GameOutcome::Ongoing);
            } else {
                assert_eq!(snap.outcome, GameOutcome::Lost { seat: 0 });
                assert_eq!(snap.result, Some(PlayerResult::Lost));
                assert_ne!(snap.result, Some(PlayerResult::Won));
                assert!(snap.legal_moves.is_empty());
            }
        }
        assert!(matches!(game.play(0), Err(GameError::GameOver)));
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
    fn card_bluff_session_bid_ai_undo_and_challenge() {
        let game = GameSession::new(
            GameKind::CardBluff,
            vec![human("You"), ai(Difficulty::Hard)],
            42,
            None,
        )
        .unwrap();
        let snap = game.snapshot();
        let BoardView::CardBluff {
            hand0,
            hand1,
            card_counts,
            current_bid,
            last_bidder,
            last_challenger,
        } = &snap.board
        else {
            panic!("expected CardBluff board")
        };
        assert_eq!((hand0.len(), hand1.len()), (5, 5));
        assert_eq!(card_counts, &vec![5, 5]);
        assert!(current_bid.is_empty());
        assert_eq!((*last_bidder, *last_challenger), (-1, -1));
        let mut all: Vec<u8> = hand0.iter().chain(hand1).copied().collect();
        assert!(all.iter().all(|&c| c < 52));
        all.sort_unstable();
        all.dedup();
        assert_eq!(all.len(), 10, "one deck, no duplicate cards dealt");
        for hand in [hand0, hand1] {
            assert!(hand.windows(2).all(|w| w[0] < w[1]), "hand sorted: {hand:?}");
        }
        // Bid codes are count * 16 + rank; Challenge (255) is not open yet.
        assert!(snap.legal_moves.contains(&17), "bid (1, 1)");
        assert!(snap.legal_moves.contains(&173), "bid (10, 13)");
        assert!(!snap.legal_moves.contains(&255));

        // Opening bid (1, 1), then the AI replies; undo takes both back to
        // the human's turn at the initial deal.
        let snap = game.play(17).unwrap();
        assert!(snap.ai_to_move);
        let snap = block_on(game.clone().play_ai()).unwrap();
        assert_eq!(snap.move_count, 2);
        let snap = game.undo().unwrap();
        assert_eq!(snap.move_count, 0);
        assert!(!snap.ai_to_move);
        let BoardView::CardBluff { current_bid, card_counts, .. } = &snap.board else {
            panic!("expected CardBluff board")
        };
        assert!(current_bid.is_empty());
        assert_eq!(card_counts, &vec![5, 5]);

        // Local pass-and-play: challenge code 255 resolves the round and
        // the loser of the challenge drops a card (sum 9, redealt hands).
        let local = GameSession::new(GameKind::CardBluff, vec![human("P1"), human("P2")], 42, None)
            .unwrap();
        local.play(17).unwrap();
        assert!(local.snapshot().legal_moves.contains(&255));
        let snap = local.play(255).unwrap();
        let BoardView::CardBluff { card_counts, current_bid, last_challenger, .. } = &snap.board
        else {
            panic!("expected CardBluff board")
        };
        assert_eq!(card_counts.iter().sum::<u8>(), 9, "the challenge loser drops a card");
        assert!(current_bid.is_empty(), "the resolved bid is cleared into a new round");
        assert_eq!(*last_challenger, 1);
        // Whoever lost the card (bidder if the bid fell, challenger if it
        // held) opens the next round.
        assert_eq!(card_counts[snap.to_move as usize], 4, "the loser opens the next round");
    }

    /// One recorded operation of a live game, as a process-death replay
    /// stores it.
    #[derive(Clone, Copy, Debug, PartialEq, Eq)]
    enum ReplayOp {
        Human(u32),
        /// `play_ai`, with the `last_move` it produced when recorded.
        Ai(Option<u32>),
        RollLudo,
    }

    /// FNV-1a over the board's debug form: a stable board hash for comparing
    /// snapshots from two sessions.
    fn board_hash(snap: &GameSnapshot) -> u64 {
        let mut hash = 0xcbf2_9ce4_8422_2325u64;
        for byte in format!("{:?}", snap.board).bytes() {
            hash ^= u64::from(byte);
            hash = hash.wrapping_mul(0x0000_0100_0000_01b3);
        }
        hash
    }

    fn assert_replayed_equal(expected: &GameSnapshot, actual: &GameSnapshot) {
        assert_eq!(expected.outcome, actual.outcome);
        assert_eq!(expected.move_count, actual.move_count);
        assert_eq!(expected.to_move, actual.to_move);
        assert_eq!(expected.last_move, actual.last_move);
        assert_eq!(expected.legal_moves, actual.legal_moves);
        assert_eq!(board_hash(expected), board_hash(actual), "board hash differs");
        assert_eq!(expected.board, actual.board);
    }

    /// Plays with a fixed policy (AI via `play_ai`, human first legal move,
    /// Ludo rolls via `roll_ludo`), recording every operation.
    fn record_and_play(game: &Arc<GameSession>, max_ops: usize) -> (Vec<ReplayOp>, GameSnapshot) {
        let mut ops = Vec::new();
        let mut snap = game.snapshot();
        while snap.outcome == GameOutcome::Ongoing && ops.len() < max_ops {
            // Ludo only: `Some(roll_pending)` when the board is a Ludo board.
            let ludo_roll_pending = if let BoardView::Ludo { roll_pending, .. } = &snap.board {
                Some(*roll_pending)
            } else {
                None
            };
            if snap.ai_to_move {
                snap = block_on(game.clone().play_ai()).unwrap();
                ops.push(ReplayOp::Ai(snap.last_move));
            } else if ludo_roll_pending == Some(false) {
                snap = game.roll_ludo().unwrap();
                ops.push(ReplayOp::RollLudo);
            } else {
                let code = snap.legal_moves[0];
                snap = game.play(code).unwrap();
                ops.push(ReplayOp::Human(code));
            }
        }
        (ops, snap)
    }

    /// Replays recorded operations in order: human codes through `play`,
    /// AI moves through `play_ai` (never forced through `play`).
    fn replay_ops(game: &Arc<GameSession>, ops: &[ReplayOp]) -> GameSnapshot {
        let mut snap = game.snapshot();
        for op in ops {
            snap = match *op {
                ReplayOp::Human(code) => game.play(code).unwrap(),
                ReplayOp::Ai(expected_last) => {
                    assert!(game.snapshot().ai_to_move, "replay: expected the AI to move");
                    let snap = block_on(game.clone().play_ai()).unwrap();
                    assert_eq!(snap.last_move, expected_last, "replayed AI move differs");
                    snap
                }
                ReplayOp::RollLudo => game.roll_ludo().unwrap(),
            };
        }
        snap
    }

    #[test]
    fn replay_same_seed_same_ops_reproduces_snapshot() {
        let cases: Vec<(GameKind, u64, Vec<SeatSetup>, usize)> = vec![
            // Dice game: rolls are moves whose faces come from the seeded
            // state RNG; AI moves go through `play_ai`.
            (GameKind::Pig, 4242, vec![human("You"), ai(Difficulty::Medium)], 60),
            // Pure search AI, moving first.
            (GameKind::Reversi, 77, vec![ai(Difficulty::Medium), human("You")], 80),
            (GameKind::Chess, 99, vec![human("You"), ai(Difficulty::Medium)], 40),
            // Ludo: human/AI rolls draw from the session chance stream, so
            // replay must include the roll operations, not just pawn codes.
            (GameKind::Ludo, 2024, vec![human("You"), ai(Difficulty::Easy)], 80),
        ];
        for (kind, seed, seats, max_ops) in cases {
            let first = GameSession::new(kind, seats.clone(), seed, None).unwrap();
            let (ops, snap_first) = record_and_play(&first, max_ops);
            assert!(ops.len() >= 10, "{kind:?}: recorded only {} ops", ops.len());
            assert!(
                ops.iter().any(|op| matches!(op, ReplayOp::Ai(_))),
                "{kind:?}: replay never exercised play_ai"
            );
            if kind == GameKind::Ludo {
                assert!(
                    ops.iter().any(|op| matches!(op, ReplayOp::RollLudo)),
                    "Ludo: replay never exercised roll_ludo"
                );
            }
            let second = GameSession::new(kind, seats, seed, None).unwrap();
            let snap_second = replay_ops(&second, &ops);
            assert_replayed_equal(&snap_first, &snap_second);
        }
    }

    #[test]
    fn restart_with_seed_matches_a_fresh_session_with_that_seed() {
        let seats = || vec![human("You"), ai(Difficulty::Medium)];
        let a = GameSession::new(GameKind::Pig, seats(), 111, None).unwrap();
        assert_eq!(a.current_seed(), 111);
        let (pre_ops, _) = record_and_play(&a, 3);
        assert!(!pre_ops.is_empty());

        let restarted = a.restart_with_seed(222).unwrap();
        assert_eq!(a.current_seed(), 222);
        assert_eq!(restarted.move_count, 0);
        let (ops, snap_a) = record_and_play(&a, 40);

        // A fresh session built with the restart seed starts the identical
        // game, and the same post-restart ops reproduce it exactly.
        let b = GameSession::new(GameKind::Pig, seats(), 222, None).unwrap();
        assert_eq!(b.current_seed(), 222);
        assert_eq!(b.snapshot().board, restarted.board);
        let snap_b = replay_ops(&b, &ops);
        assert_replayed_equal(&snap_a, &snap_b);

        // Replaying the whole original history (including the restart op)
        // on a third session lands in the same place too.
        let c = GameSession::new(GameKind::Pig, seats(), 111, None).unwrap();
        let _ = replay_ops(&c, &pre_ops);
        let _ = c.restart_with_seed(222).unwrap();
        let snap_c = replay_ops(&c, &ops);
        assert_replayed_equal(&snap_a, &snap_c);

        // A different restart/construction seed plays a different game.
        let d = GameSession::new(GameKind::Pig, seats(), 333, None).unwrap();
        let (_, snap_d) = record_and_play(&d, 40);
        assert_ne!(snap_a.board, snap_d.board, "different seeds play different Pig games");
    }

    #[test]
    fn plain_restart_replays_from_the_construction_seed() {
        let seats = || vec![human("You"), ai(Difficulty::Medium)];
        let a = GameSession::new(GameKind::Pig, seats(), 555, None).unwrap();
        let (pre_ops, _) = record_and_play(&a, 3);
        a.restart();
        assert_eq!(a.current_seed(), 555, "plain restart keeps the construction seed");
        let (ops, snap_a) = record_and_play(&a, 40);

        let b = GameSession::new(GameKind::Pig, seats(), 555, None).unwrap();
        let _ = replay_ops(&b, &pre_ops);
        b.restart();
        let snap_b = replay_ops(&b, &ops);
        assert_replayed_equal(&snap_a, &snap_b);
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
    fn word_hunch_accepts_encoded_valid_guesses_through_session() {
        let game = GameSession::new(GameKind::WordHunch, vec![human("You")], 1, None).unwrap();
        let guess = b"APPLE";
        let code =
            guess.iter().fold(0u32, |packed, letter| (packed << 5) | u32::from(*letter - b'A' + 1));
        let snapshot = game.play(code).unwrap();
        assert_eq!(snapshot.move_count, 1);
        assert_eq!(snapshot.last_move, Some(code));
        match snapshot.board {
            BoardView::WordHunch { letters, states, row, col, word_length, .. } => {
                assert_eq!(row, 1);
                assert_eq!(col, 0);
                assert_eq!(word_length, 5);
                assert_eq!(letters.len(), usize::from(word_length) * 6);
                assert_eq!(letters[0..5], [1, 16, 16, 12, 5]);
                assert!(states[0..5].iter().any(|&state| state != 0));
            }
            _ => panic!("expected WordHunch board"),
        }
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
            0,
            BoardOptions::default(),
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
        let opts = BoardOptions { rows: Some(3), cols: Some(5), level: None };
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
            let opts = BoardOptions { rows, cols, level: None };
            assert!(matches!(
                GameSession::with_options(GameKind::DotsBoxes, seats(), 0, opts, None),
                Err(GameError::InvalidSetup { .. })
            ));
        }
        let opts = BoardOptions { rows: Some(4), cols: None, level: None };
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
