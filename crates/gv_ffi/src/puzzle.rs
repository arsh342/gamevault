//! `PuzzleSession`: one single-player puzzle in progress (Sudoku,
//! Minesweeper, Memory Match, Word Search).
//!
//! Time: the core never reads a clock. Every call that cares about time takes
//! `now_ms`, a monotonic millisecond counter from the app (for example
//! milliseconds since launch; only differences matter). The timer starts with
//! the first action (or `start`), stops while paused and freezes when the
//! puzzle ends, so paused time never counts.

use crate::catalog::{GameKind, PuzzleLevel, puzzle_levels};
use crate::record::{RecordUpdate, record};
use crate::store::VaultStore;
use game_core::Rules as _;
use game_core::games::crossword::Crossword;
use game_core::games::memory::{
    CardState as CoreCard, FlipOutcome, Memory, MemoryConfig, MemoryError, MemoryMode, Phase,
};
use game_core::games::minesweeper::{
    self, MineCell as CoreMine, Minesweeper, MinesweeperConfig, MinesweeperError, RevealOutcome,
};
use game_core::games::sudoku::{self, Entry, Sudoku, SudokuConfig, SudokuError};
use game_core::games::word_search::{
    Selection, Theme, WordSearch, WordSearchConfig, WordSearchError,
};
use game_core::puzzle::PuzzleStatus as CoreStatus;
use gv_client::GameResult;
use std::sync::{Arc, Mutex, MutexGuard};

/// Who plays a puzzle.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum PuzzleMode {
    /// One player. Every puzzle supports it.
    Solo,
    /// Two players taking turns on one device (Memory Match only).
    TwoPlayer,
}

/// Extra setup for [`PuzzleSession::with_options`]. Options for other games
/// are ignored.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct PuzzleOptions {
    /// Minesweeper: only deal boards a careful player can clear without
    /// guessing. The board is generated on the first reveal, which then takes
    /// longer (call `act` off the main thread for it). Off by default.
    #[uniffi(default = false)]
    pub no_guess: bool,
    /// Minesweeper: marking cycles flag → "?" → none (on, the default) or
    /// just flag → none.
    #[uniffi(default = true)]
    pub question_marks: bool,
    /// Word Search: a theme id (`animals`, `food`, `space`, `sports`,
    /// `nature`, `ocean`, `weather`, `music`). `None` lets the seed pick.
    #[uniffi(default)]
    pub word_theme: Option<String>,
}

impl Default for PuzzleOptions {
    fn default() -> Self {
        Self { no_guess: false, question_marks: true, word_theme: None }
    }
}

/// Where a puzzle is in its life.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum PuzzleStatus {
    /// Not started: the timer starts with the first action (or `start`).
    Ready,
    Playing,
    /// Paused: actions are refused until `resume`. Sudoku hides the board.
    Paused,
    Won,
    Lost,
}

/// A player action. Use the ones for the session's game; others give `WrongGame`.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum PuzzleAction {
    /// Enter digit 1–9 in a cell. Wrong digits count a mistake; the third loses.
    SudokuEnter { row: u8, col: u8, digit: u8 },
    /// Toggle pencil mark `digit` on an empty cell.
    SudokuToggleNote { row: u8, col: u8, digit: u8 },
    /// Clear a wrong digit, or else the cell's notes.
    SudokuClear { row: u8, col: u8 },
    /// Reveal this cell's digit (counts a hint, never a mistake).
    SudokuHint { row: u8, col: u8 },
    /// Hint without a selected cell: fixes a wrong digit if there is one,
    /// otherwise fills the easiest empty cell.
    SudokuHintAnywhere,
    /// Open a hidden cell. The first reveal is always safe.
    MineReveal { row: u8, col: u8 },
    /// On a revealed number with that many adjacent flags, open its other
    /// hidden neighbours.
    MineChord { row: u8, col: u8 },
    /// Cycle a hidden cell's mark: none → flag → "?" → none.
    MineToggleMark { row: u8, col: u8 },
    /// Flip a face-down card (index row by row).
    MemoryFlip { index: u8 },
    /// A drag from one cell to another, inclusive, in either direction.
    WordSelect { start_row: u8, start_col: u8, end_row: u8, end_col: u8 },
    /// Set (or erase, with letter 0) one crossword cell. `letter` is
    /// b'A'..=b'Z'. Black or off-board cells give `OutOfBounds`.
    CrosswordSet { cell: u16, letter: u8 },
    /// Reveal the correct letter in one crossword cell (counts a hint).
    /// A cell that is already correct gives `NothingToClear`.
    CrosswordHintAt { cell: u16 },
    /// Reveal the first wrong/empty crossword cell (counts a hint).
    CrosswordHintAnywhere,
    /// Give up: fill the whole crossword with the solution (a loss).
    CrosswordReveal,
}

/// A Minesweeper mark.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum MineMark {
    Unmarked,
    Flag,
    Question,
}

/// What the last action did, so the UI can play the right sound and haptic.
/// Win and loss show in `status`. Only `act` and `resolve_mismatch` report
/// one; other calls report `NoAction`.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum PuzzleOutcome {
    NoAction,
    /// Sudoku: the digit is right and now locked.
    SudokuCorrect,
    /// Sudoku: the digit is wrong (one more mistake); it stays, marked wrong.
    SudokuWrong,
    /// Sudoku: the cell already showed that wrong digit; nothing changed.
    SudokuUnchanged,
    SudokuNoteToggled {
        on: bool,
    },
    SudokuCleared,
    /// Sudoku: a hint filled `(row, col)` with `digit`.
    SudokuHinted {
        row: u8,
        col: u8,
        digit: u8,
    },
    /// Minesweeper: opened this many cells (the flood fill included).
    MineOpened {
        cells: u32,
    },
    /// Minesweeper: opened a mine; the game is lost.
    MineHit,
    MineMarked {
        mark: MineMark,
    },
    /// Memory: the first card of a pair is up.
    MemoryFirst,
    /// Memory: a pair matched; the same player goes again.
    MemoryMatch,
    /// Memory: the two cards differ. Show them ~800 ms, then call
    /// `resolve_mismatch` (flipping another card also resolves it).
    MemoryMismatch,
    /// Memory: the mismatched pair turned back down; the turn passed.
    MemoryResolved,
    /// Word Search: found the word at this index of the word list.
    WordFound {
        index: u32,
    },
    /// Word Search: spells a word that was already found.
    WordAlreadyFound {
        index: u32,
    },
    /// Word Search: not a word on the list (including a single cell).
    WordNotFound,
    /// Crossword: a letter was placed or erased (`Won` shows in `status`).
    CrosswordPlaced,
    /// Crossword: a hint revealed `letter` at `cell`.
    CrosswordHinted {
        cell: u16,
        letter: u8,
    },
    /// Crossword: the answer was revealed (game lost).
    CrosswordRevealed,
}

/// A Minesweeper cell as drawn.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum MineCell {
    Hidden,
    Flagged,
    Questioned,
    /// Opened; `adjacent` mines around it (0 draws as an empty cell).
    Revealed {
        adjacent: u8,
    },
    /// An unflagged mine, shown after a loss.
    Mine,
    /// The mine that was opened and lost the game.
    Exploded,
    /// A flag on a cell without a mine, shown after a loss.
    WrongFlag,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum CardState {
    FaceDown,
    FaceUp,
    Matched,
}

/// One Memory card.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Record)]
pub struct MemoryCard {
    /// Symbol id 0–31 (the UI maps ids to art). `None` while face down.
    pub symbol: Option<u8>,
    pub state: CardState,
    /// The player (0 or 1) who matched it.
    pub matched_by: Option<u8>,
}

/// First and last cell of a found word.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Record)]
pub struct WordSpan {
    pub start_row: u8,
    pub start_col: u8,
    pub end_row: u8,
    pub end_col: u8,
}

/// One word to find.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct WordView {
    /// Uppercase A–Z.
    pub word: String,
    /// Where the player found it, once found.
    pub found: Option<WordSpan>,
}

/// Everything the UI draws for one puzzle.
#[derive(Clone, Debug, PartialEq, uniffi::Enum)]
pub enum PuzzleView {
    /// 81 cells row by row (index `row * 9 + col`; rows and columns 0–8).
    Sudoku {
        /// 1–9, or 0 when empty.
        values: Vec<u8>,
        /// Locked starting digits.
        givens: Vec<bool>,
        /// The value is a wrong entry (draw it in the error colour).
        wrong: Vec<bool>,
        /// Pencil marks: bit `d - 1` set means note `d` shows. 0 when filled.
        notes: Vec<u16>,
        /// How many of each digit are still to place (index 0 = digit 1).
        remaining: Vec<u8>,
        /// Mistakes that lose the game (3).
        max_mistakes: u8,
    },
    /// `cells` row by row (index `row * cols + col`).
    Minesweeper {
        rows: u8,
        cols: u8,
        cells: Vec<MineCell>,
        mines: u16,
        /// Mines minus flags; can go negative.
        mines_remaining: i32,
        /// With the no-guess option, once the board exists: whether it was
        /// proved to need no guessing. `None` otherwise.
        no_guess_verified: Option<bool>,
    },
    /// `cards` row by row (index `row * cols + col`).
    Memory {
        rows: u8,
        cols: u8,
        cards: Vec<MemoryCard>,
        /// Whose turn it is (always 0 in solo).
        current_player: u8,
        /// Pairs found by player 0 and player 1.
        scores: Vec<u32>,
        pairs_left: u32,
        /// Two different cards are showing; call `resolve_mismatch` soon.
        mismatch_pending: bool,
    },
    WordSearch {
        rows: u8,
        cols: u8,
        /// One string per row, uppercase A–Z, `cols` letters each.
        letters: Vec<String>,
        /// Theme id, for a localized title.
        theme: String,
        /// The words to find, alphabetical.
        words: Vec<WordView>,
    },
    Crossword {
        width: u8,
        height: u8,
        /// Row-major (index `row * width + col`); true = black cell.
        black: Vec<bool>,
        /// Player entries, row-major: 0 = empty (always 0 on black cells),
        /// else b'A'..=b'Z'.
        entries: Vec<u8>,
        /// Crossword number printed in each cell, row-major (0 = none).
        numbers: Vec<u8>,
        /// Solution letters, row-major (0 on black cells). Clients must only
        /// reveal these once the game is over (or via an explicit check).
        solution: Vec<u8>,
        /// Clues in number order.
        across: Vec<ClueView>,
        down: Vec<ClueView>,
    },
}

/// One crossword clue.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ClueView {
    pub number: u8,
    /// Cell indices (row-major) from first to last letter.
    pub cells: Vec<u16>,
    pub text: String,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct PuzzleSnapshot {
    pub kind: GameKind,
    pub level: PuzzleLevel,
    pub mode: PuzzleMode,
    pub status: PuzzleStatus,
    /// Playing time, excluding pauses. Frozen once the puzzle ends.
    pub elapsed_ms: u64,
    /// Sudoku: digits entered; Minesweeper: reveals and chords; Memory: pairs
    /// flipped (by everyone); Word Search: selections tried.
    pub moves: u32,
    /// Hints used (Sudoku).
    pub hints: u32,
    /// Wrong entries (Sudoku).
    pub mistakes: u32,
    /// Increases on every change.
    pub revision: u64,
    /// What the action that produced this snapshot did.
    pub outcome: PuzzleOutcome,
    pub view: PuzzleView,
}

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum PuzzleError {
    #[error("invalid puzzle setup: {reason}")]
    InvalidSetup { reason: String },
    #[error("that action is for another game")]
    WrongGame,
    #[error("the puzzle is over")]
    GameOver,
    #[error("the puzzle is paused")]
    Paused,
    #[error("that cell is off the board")]
    OutOfBounds,
    #[error("digits are 1 to 9")]
    InvalidDigit,
    #[error("that cell is a given")]
    GivenCell,
    #[error("that cell is already solved")]
    CellSolved,
    #[error("notes only go on empty cells")]
    CellFilled,
    #[error("there is nothing to clear")]
    NothingToClear,
    #[error("that cell is already open")]
    AlreadyRevealed,
    #[error("remove the flag first")]
    Flagged,
    #[error("only hidden cells can be marked")]
    NotHidden,
    #[error("can't chord there")]
    CannotChord,
    #[error("that card is already face up")]
    NotFaceDown,
    #[error("no mismatched pair is showing")]
    NothingToResolve,
    #[error("selections must be straight lines")]
    NotStraight,
}

fn invalid(reason: &str) -> PuzzleError {
    PuzzleError::InvalidSetup { reason: reason.to_owned() }
}

impl From<SudokuError> for PuzzleError {
    fn from(e: SudokuError) -> Self {
        match e {
            SudokuError::GameOver => Self::GameOver,
            SudokuError::Paused => Self::Paused,
            SudokuError::OutOfBounds => Self::OutOfBounds,
            SudokuError::InvalidDigit => Self::InvalidDigit,
            SudokuError::GivenCell => Self::GivenCell,
            SudokuError::CellSolved => Self::CellSolved,
            SudokuError::CellFilled => Self::CellFilled,
            SudokuError::NothingToClear => Self::NothingToClear,
            SudokuError::UnsupportedDifficulty
            | SudokuError::InvalidPuzzle
            | SudokuError::NotUnique => invalid("unsupported Sudoku setup"),
        }
    }
}

impl From<MinesweeperError> for PuzzleError {
    fn from(e: MinesweeperError) -> Self {
        match e {
            MinesweeperError::InvalidConfig => invalid("unsupported Minesweeper setup"),
            MinesweeperError::GameOver => Self::GameOver,
            MinesweeperError::Paused => Self::Paused,
            MinesweeperError::OutOfBounds => Self::OutOfBounds,
            MinesweeperError::AlreadyRevealed => Self::AlreadyRevealed,
            MinesweeperError::Flagged => Self::Flagged,
            MinesweeperError::NotHidden => Self::NotHidden,
            MinesweeperError::CannotChord => Self::CannotChord,
        }
    }
}

impl From<MemoryError> for PuzzleError {
    fn from(e: MemoryError) -> Self {
        match e {
            MemoryError::UnsupportedDifficulty => invalid("unsupported Memory setup"),
            MemoryError::GameOver => Self::GameOver,
            MemoryError::Paused => Self::Paused,
            MemoryError::OutOfBounds => Self::OutOfBounds,
            MemoryError::NotFaceDown => Self::NotFaceDown,
            MemoryError::NothingToResolve => Self::NothingToResolve,
        }
    }
}

impl From<WordSearchError> for PuzzleError {
    fn from(e: WordSearchError) -> Self {
        match e {
            WordSearchError::UnsupportedDifficulty => invalid("unsupported Word Search setup"),
            WordSearchError::GameOver => Self::GameOver,
            WordSearchError::Paused => Self::Paused,
            WordSearchError::OutOfBounds => Self::OutOfBounds,
            WordSearchError::NotStraight => Self::NotStraight,
        }
    }
}

/// The puzzle for each game, so one FFI object serves every puzzle.
#[derive(Clone, Debug)]
enum AnyPuzzle {
    Sudoku(Box<Sudoku>),
    Minesweeper(Minesweeper),
    Memory(Memory),
    WordSearch(WordSearch),
    Crossword(Box<Crossword>),
}

/// Runs `$body` with `$g` bound to the concrete puzzle, whatever the game.
macro_rules! with_puzzle {
    ($any:expr, $g:ident => $body:expr) => {
        match $any {
            AnyPuzzle::Sudoku($g) => $body,
            AnyPuzzle::Minesweeper($g) => $body,
            AnyPuzzle::Memory($g) => $body,
            AnyPuzzle::WordSearch($g) => $body,
            AnyPuzzle::Crossword($g) => $body,
        }
    };
}

impl AnyPuzzle {
    fn status(&self) -> CoreStatus {
        with_puzzle!(self, g => g.status())
    }

    fn is_paused(&self) -> bool {
        with_puzzle!(self, g => g.is_paused())
    }

    fn elapsed_ms(&self, now_ms: u64) -> u64 {
        with_puzzle!(self, g => g.elapsed_ms(now_ms))
    }

    fn moves(&self) -> u32 {
        with_puzzle!(self, g => g.moves())
    }

    fn pause(&mut self, now_ms: u64) {
        with_puzzle!(self, g => g.pause(now_ms))
    }

    fn resume(&mut self, now_ms: u64) {
        with_puzzle!(self, g => g.resume(now_ms))
    }

    fn start(&mut self, now_ms: u64) {
        match self {
            AnyPuzzle::Sudoku(g) => g.start(now_ms),
            // The board (and the timer) starts with the first reveal.
            AnyPuzzle::Minesweeper(_) => {}
            AnyPuzzle::Memory(g) => g.start(now_ms),
            AnyPuzzle::WordSearch(g) => g.start(now_ms),
            AnyPuzzle::Crossword(g) => g.start(now_ms),
        }
    }
}

/// The settings a session was created with; `restart` reuses them.
#[derive(Clone, Debug)]
struct Setup {
    kind: GameKind,
    level: PuzzleLevel,
    mode: PuzzleMode,
    options: PuzzleOptions,
}

impl Setup {
    fn validate(&self) -> Result<(), PuzzleError> {
        if !self.kind.is_puzzle() {
            return Err(invalid("turn-based games are played with GameSession"));
        }
        if !puzzle_levels(self.kind).contains(&self.level) {
            return Err(invalid("that level isn't available for this puzzle"));
        }
        if self.mode == PuzzleMode::TwoPlayer && self.kind != GameKind::Memory {
            return Err(invalid("only Memory Match has a two-player mode"));
        }
        if let Some(id) = &self.options.word_theme
            && !Theme::ALL.iter().any(|t| t.id() == id)
        {
            return Err(invalid("unknown Word Search theme"));
        }
        Ok(())
    }

    fn build(&self, seed: u64) -> Result<AnyPuzzle, PuzzleError> {
        let difficulty = self.level.into();
        Ok(match self.kind {
            GameKind::Sudoku => {
                AnyPuzzle::Sudoku(Box::new(Sudoku::new(SudokuConfig::new(difficulty)?, seed)))
            }
            GameKind::Minesweeper => {
                let config = MinesweeperConfig::for_difficulty(difficulty)?
                    .with_no_guess(self.options.no_guess)
                    .with_question_marks(self.options.question_marks);
                AnyPuzzle::Minesweeper(Minesweeper::new(config, seed))
            }
            GameKind::Memory => {
                let mode = match self.mode {
                    PuzzleMode::Solo => MemoryMode::Solo,
                    PuzzleMode::TwoPlayer => MemoryMode::TwoPlayer,
                };
                AnyPuzzle::Memory(Memory::new(MemoryConfig::new(difficulty, mode)?, seed))
            }
            GameKind::WordSearch => {
                let theme = self
                    .options
                    .word_theme
                    .as_deref()
                    .and_then(|id| Theme::ALL.into_iter().find(|t| t.id() == id));
                AnyPuzzle::WordSearch(WordSearch::new(
                    WordSearchConfig::new(difficulty, theme)?,
                    seed,
                ))
            }
            GameKind::Crossword => AnyPuzzle::Crossword(Box::new(Crossword::new(difficulty, seed))),
            GameKind::TicTacToe
            | GameKind::FourInARow
            | GameKind::Checkers
            | GameKind::DotsBoxes
            | GameKind::Ludo
            | GameKind::Chess
            | GameKind::WordHunch
            | GameKind::Stackfall
            | GameKind::Reversi
            | GameKind::Gomoku
            | GameKind::Mancala
            | GameKind::Pig
            | GameKind::Hanoi
            | GameKind::Tiles2048
            | GameKind::NineMensMorris
            | GameKind::Backgammon
            | GameKind::UltimateTicTacToe
            | GameKind::Hangman
            | GameKind::Blackjack
            | GameKind::Farkle
            | GameKind::Nonogram
            | GameKind::LightsOut
            | GameKind::PegSolitaire
            | GameKind::FifteenPuzzle
            | GameKind::Flow
            | GameKind::WordScramble
            | GameKind::WordLadder
            | GameKind::GoFish
            | GameKind::CrazyEights
            | GameKind::Mastermind
            | GameKind::Yahtzee
            | GameKind::LiarsDice
            | GameKind::CardBluff
            | GameKind::SetGame
            | GameKind::Klondike
            | GameKind::FreeCell
            | GameKind::Simon
            | GameKind::ReactionSprint
            | GameKind::WhackAMole
            | GameKind::Snake
            | GameKind::Stacker
            | GameKind::Flappy
            | GameKind::Breakout
            | GameKind::NumberGuess
            | GameKind::HigherOrLower
            | GameKind::Sokoban
            | GameKind::TriPeaks
            | GameKind::Dominoes
            | GameKind::DicePoker
            | GameKind::Tangram
            | GameKind::AnagramRush
            | GameKind::BlockBlast
            | GameKind::Connections
            | GameKind::WaterSort
            | GameKind::Battleship
            | GameKind::Match3Swap
            | GameKind::GinRummy
            | GameKind::Quoridor
            | GameKind::SpellingBee
            | GameKind::VideoPoker
            | GameKind::Onitama
            | GameKind::MahjongSolitaire
            | GameKind::DoodleJump
            | GameKind::EmojiGuess => {
                unreachable!("validated above")
            }
        })
    }

    /// Stats bucket: the level id, or `local` for two-player Memory.
    fn bucket(&self) -> &'static str {
        match self.mode {
            PuzzleMode::Solo => self.level.id(),
            PuzzleMode::TwoPlayer => "local",
        }
    }
}

struct Inner {
    puzzle: AnyPuzzle,
    revision: u64,
    /// The result of the current puzzle has been written to stats.
    recorded: bool,
    last_record: Option<RecordUpdate>,
    /// Seed the current puzzle was built from (construction or last `restart`).
    seed: u64,
    /// Replay (process-death restore) mode, set via `set_replay_mode`:
    /// while on, `after_change` makes no store writes and sets no
    /// `last_record`, so replaying an already-finished puzzle cannot
    /// record its result a second time. Survives `restart` (a replayed
    /// history may contain restart ops); the caller owns turning it off.
    replay_mode: bool,
}

/// One puzzle in progress. Every method is quick except building a puzzle
/// (`new`, `with_options`, `restart`): Sudoku Hard and Expert generation can
/// take tens of milliseconds (more on slow phones), so call those off the
/// main thread.
#[derive(uniffi::Object)]
pub struct PuzzleSession {
    setup: Setup,
    store: Option<Arc<VaultStore>>,
    inner: Mutex<Inner>,
}

impl PuzzleSession {
    fn lock(&self) -> MutexGuard<'_, Inner> {
        self.inner.lock().unwrap_or_else(|e| e.into_inner())
    }

    fn snapshot_of(&self, inner: &Inner, now_ms: u64, outcome: PuzzleOutcome) -> PuzzleSnapshot {
        let p = &inner.puzzle;
        let status = match p.status() {
            CoreStatus::Won => PuzzleStatus::Won,
            CoreStatus::Lost => PuzzleStatus::Lost,
            _ if p.is_paused() => PuzzleStatus::Paused,
            CoreStatus::Ready => PuzzleStatus::Ready,
            CoreStatus::Playing => PuzzleStatus::Playing,
        };
        let (hints, mistakes) = match p {
            AnyPuzzle::Sudoku(g) => (g.hints_used(), g.mistakes() as u32),
            AnyPuzzle::Crossword(g) => (g.hints_used(), 0),
            _ => (0, 0),
        };
        PuzzleSnapshot {
            kind: self.setup.kind,
            level: self.setup.level,
            mode: self.setup.mode,
            status,
            elapsed_ms: p.elapsed_ms(now_ms),
            moves: p.moves(),
            hints,
            mistakes,
            revision: inner.revision,
            outcome,
            view: view(p),
        }
    }

    /// Bumps the revision and records the result once when the puzzle ends.
    /// In replay mode the revision and puzzle state evolve exactly as in
    /// live play, but nothing is written to the store: a puzzle that ended
    /// before process death was already recorded by the live session that
    /// finished it, so recording again here would double-count it.
    fn after_change(&self, inner: &mut Inner) {
        inner.revision += 1;
        if !inner.puzzle.status().is_over() || inner.recorded {
            return;
        }
        if inner.replay_mode {
            // Mark (but do not notify via `last_record`): turning replay
            // mode off on this finished puzzle must not retroactively
            // record it on this instance. `restart` clears the flag for
            // the next puzzle.
            inner.recorded = true;
            return;
        }
        let Some(store) = &self.store else {
            inner.recorded = true;
            return;
        };
        let (result, time, moves) = match &inner.puzzle {
            AnyPuzzle::Memory(g) => {
                let Some(r) = g.result() else { return };
                match r.mode {
                    // Solo Memory is always won; the records are time and moves.
                    MemoryMode::Solo => {
                        (GameResult::Win, Some(r.puzzle.elapsed_ms), Some(r.puzzle.moves))
                    }
                    // Two players: like other local games, "won" counts
                    // player 1's wins and "lost" player 2's.
                    MemoryMode::TwoPlayer => (
                        match r.winner {
                            Some(0) => GameResult::Win,
                            Some(_) => GameResult::Loss,
                            None => GameResult::Draw,
                        },
                        None,
                        None,
                    ),
                }
            }
            other => {
                let r = match other {
                    AnyPuzzle::Sudoku(g) => g.result(),
                    AnyPuzzle::Minesweeper(g) => g.result(),
                    AnyPuzzle::WordSearch(g) => g.result(),
                    AnyPuzzle::Crossword(g) => g.result(),
                    AnyPuzzle::Memory(_) => unreachable!(),
                };
                let Some(r) = r else { return };
                if r.won {
                    (GameResult::Win, Some(r.elapsed_ms), None)
                } else {
                    (GameResult::Loss, None, None)
                }
            }
        };
        // Only mark recorded when the save succeeded (the store rolls back
        // on failure, so a later retry cannot double-count).
        if let Some(update) =
            record(store, self.setup.kind, self.setup.bucket(), result, time, moves)
        {
            inner.recorded = true;
            inner.last_record = Some(update);
        }
    }

    fn create(
        setup: Setup,
        seed: u64,
        store: Option<Arc<VaultStore>>,
    ) -> Result<Arc<Self>, PuzzleError> {
        setup.validate()?;
        let puzzle = setup.build(seed)?;
        Ok(Arc::new(Self {
            setup,
            store,
            inner: Mutex::new(Inner {
                puzzle,
                revision: 0,
                recorded: false,
                last_record: None,
                seed,
                replay_mode: false,
            }),
        }))
    }
}

fn mine_mark(m: minesweeper::Mark) -> MineMark {
    match m {
        minesweeper::Mark::None => MineMark::Unmarked,
        minesweeper::Mark::Flag => MineMark::Flag,
        minesweeper::Mark::Question => MineMark::Question,
    }
}

fn revealed_count(g: &Minesweeper) -> u32 {
    g.revealed_count()
}

/// Applies one action to the puzzle.
fn apply(
    p: &mut AnyPuzzle,
    action: PuzzleAction,
    now_ms: u64,
) -> Result<PuzzleOutcome, PuzzleError> {
    use PuzzleAction as A;
    use PuzzleOutcome as O;
    Ok(match (p, action) {
        (AnyPuzzle::Sudoku(g), A::SudokuEnter { row, col, digit }) => {
            match g.enter(row, col, digit, now_ms)? {
                Entry::Correct => O::SudokuCorrect,
                Entry::Wrong => O::SudokuWrong,
                Entry::Unchanged => O::SudokuUnchanged,
            }
        }
        (AnyPuzzle::Sudoku(g), A::SudokuToggleNote { row, col, digit }) => {
            O::SudokuNoteToggled { on: g.toggle_note(row, col, digit, now_ms)? }
        }
        (AnyPuzzle::Sudoku(g), A::SudokuClear { row, col }) => {
            g.clear(row, col, now_ms)?;
            O::SudokuCleared
        }
        (AnyPuzzle::Sudoku(g), A::SudokuHint { row, col }) => {
            let digit = g.hint(row, col, now_ms)?;
            O::SudokuHinted { row, col, digit }
        }
        (AnyPuzzle::Sudoku(g), A::SudokuHintAnywhere) => {
            let (row, col) = g.hint_anywhere(now_ms)?;
            O::SudokuHinted { row, col, digit: g.cell(row, col).value }
        }
        (AnyPuzzle::Minesweeper(g), A::MineReveal { row, col }) => {
            let before = revealed_count(g);
            let r = g.reveal(row, col, now_ms)?;
            mine_outcome(g, r, before)
        }
        (AnyPuzzle::Minesweeper(g), A::MineChord { row, col }) => {
            let before = revealed_count(g);
            let r = g.chord(row, col, now_ms)?;
            mine_outcome(g, r, before)
        }
        (AnyPuzzle::Minesweeper(g), A::MineToggleMark { row, col }) => {
            O::MineMarked { mark: mine_mark(g.toggle_mark(row, col)?) }
        }
        (AnyPuzzle::Memory(g), A::MemoryFlip { index }) => match g.flip(index, now_ms)? {
            FlipOutcome::First => O::MemoryFirst,
            FlipOutcome::Match | FlipOutcome::Finished => O::MemoryMatch,
            FlipOutcome::Mismatch => O::MemoryMismatch,
        },
        (AnyPuzzle::WordSearch(g), A::WordSelect { start_row, start_col, end_row, end_col }) => {
            match g.select((start_row, start_col), (end_row, end_col), now_ms)? {
                Selection::Found(i) | Selection::Solved(i) => O::WordFound { index: i as u32 },
                Selection::AlreadyFound(i) => O::WordAlreadyFound { index: i as u32 },
                Selection::NotAWord => O::WordNotFound,
            }
        }
        (AnyPuzzle::Crossword(g), A::CrosswordSet { cell, letter }) => {
            if g.status().is_over() {
                return Err(PuzzleError::GameOver);
            }
            if g.is_paused() {
                return Err(PuzzleError::Paused);
            }
            if !g.is_legal((cell, letter)) {
                return Err(PuzzleError::OutOfBounds);
            }
            g.play((cell, letter), now_ms);
            O::CrosswordPlaced
        }
        (AnyPuzzle::Crossword(g), A::CrosswordHintAt { cell }) => {
            if g.status().is_over() {
                return Err(PuzzleError::GameOver);
            }
            if g.is_paused() {
                return Err(PuzzleError::Paused);
            }
            let idx = cell as usize;
            if idx >= g.cell_count() || g.is_black(cell) {
                return Err(PuzzleError::OutOfBounds);
            }
            match g.hint(Some(cell), now_ms) {
                Some((c, letter)) => O::CrosswordHinted { cell: c, letter },
                None => return Err(PuzzleError::NothingToClear),
            }
        }
        (AnyPuzzle::Crossword(g), A::CrosswordHintAnywhere) => {
            if g.status().is_over() {
                return Err(PuzzleError::GameOver);
            }
            if g.is_paused() {
                return Err(PuzzleError::Paused);
            }
            match g.hint(None, now_ms) {
                Some((c, letter)) => O::CrosswordHinted { cell: c, letter },
                None => return Err(PuzzleError::NothingToClear),
            }
        }
        (AnyPuzzle::Crossword(g), A::CrosswordReveal) => {
            if g.status().is_over() {
                return Err(PuzzleError::GameOver);
            }
            if g.is_paused() {
                return Err(PuzzleError::Paused);
            }
            g.reveal(now_ms);
            O::CrosswordRevealed
        }
        _ => return Err(PuzzleError::WrongGame),
    })
}

fn mine_outcome(g: &Minesweeper, r: RevealOutcome, before: u32) -> PuzzleOutcome {
    match r {
        RevealOutcome::Opened(n) => PuzzleOutcome::MineOpened { cells: n },
        RevealOutcome::Won => {
            PuzzleOutcome::MineOpened { cells: revealed_count(g).saturating_sub(before) }
        }
        RevealOutcome::Lost => PuzzleOutcome::MineHit,
    }
}

fn view(p: &AnyPuzzle) -> PuzzleView {
    match p {
        AnyPuzzle::Sudoku(g) => {
            let cells: Vec<_> = (0..81u8).map(|i| g.cell(i / 9, i % 9)).collect();
            PuzzleView::Sudoku {
                values: cells.iter().map(|c| c.value).collect(),
                givens: cells.iter().map(|c| c.given).collect(),
                wrong: cells.iter().map(|c| c.wrong).collect(),
                notes: cells.iter().map(|c| c.notes).collect(),
                remaining: g.remaining_counts().to_vec(),
                max_mistakes: sudoku::MAX_MISTAKES,
            }
        }
        AnyPuzzle::Minesweeper(g) => {
            let size = g.size();
            PuzzleView::Minesweeper {
                rows: size.rows,
                cols: size.cols,
                cells: g
                    .cells()
                    .into_iter()
                    .map(|c| match c {
                        CoreMine::Hidden => MineCell::Hidden,
                        CoreMine::Flagged => MineCell::Flagged,
                        CoreMine::Questioned => MineCell::Questioned,
                        CoreMine::Revealed(n) => MineCell::Revealed { adjacent: n },
                        CoreMine::Mine => MineCell::Mine,
                        CoreMine::Exploded => MineCell::Exploded,
                        CoreMine::WrongFlag => MineCell::WrongFlag,
                    })
                    .collect(),
                mines: g.config().mines(),
                mines_remaining: g.mines_remaining(),
                no_guess_verified: g.no_guess_verified(),
            }
        }
        AnyPuzzle::Memory(g) => PuzzleView::Memory {
            rows: g.rows(),
            cols: g.columns(),
            cards: g
                .cards()
                .iter()
                .map(|c| MemoryCard {
                    symbol: (c.state != CoreCard::FaceDown).then_some(c.symbol),
                    state: match c.state {
                        CoreCard::FaceDown => CardState::FaceDown,
                        CoreCard::FaceUp => CardState::FaceUp,
                        CoreCard::Matched => CardState::Matched,
                    },
                    matched_by: c.matched_by,
                })
                .collect(),
            current_player: g.current_player(),
            scores: g.scores().to_vec(),
            pairs_left: g.pairs_left(),
            mismatch_pending: matches!(g.phase(), Phase::MismatchPending { .. }),
        },
        AnyPuzzle::WordSearch(g) => {
            let size = g.size();
            PuzzleView::WordSearch {
                rows: size.rows,
                cols: size.cols,
                letters: g
                    .letters()
                    .chunks(size.cols as usize)
                    .map(|row| String::from_utf8_lossy(row).into_owned())
                    .collect(),
                theme: g.theme().id().to_owned(),
                words: g
                    .words()
                    .iter()
                    .map(|w| WordView {
                        word: w.word.to_owned(),
                        found: w.found.map(|(s, e)| WordSpan {
                            start_row: s.0,
                            start_col: s.1,
                            end_row: e.0,
                            end_col: e.1,
                        }),
                    })
                    .collect(),
            }
        }
        AnyPuzzle::Crossword(g) => {
            let cells = g.cell_count();
            let clue_view = |c: &game_core::games::crossword::Clue| ClueView {
                number: c.number,
                cells: c.cells.clone(),
                text: c.text.clone(),
            };
            PuzzleView::Crossword {
                width: g.width(),
                height: g.height(),
                black: (0..cells).map(|i| g.is_black(i as u16)).collect(),
                entries: (0..cells).map(|i| g.entry_at(i as u16)).collect(),
                numbers: (0..cells).map(|i| g.number_at(i as u16)).collect(),
                solution: (0..cells).map(|i| g.solution_at(i as u16)).collect(),
                across: g.clues().iter().filter(|c| c.across).map(clue_view).collect(),
                down: g.clues().iter().filter(|c| !c.across).map(clue_view).collect(),
            }
        }
    }
}

#[uniffi::export]
impl PuzzleSession {
    /// Builds a new puzzle. `level` must be one of `puzzle_levels(kind)`;
    /// `TwoPlayer` is for Memory Match only. The same kind, level and `seed`
    /// always give the same puzzle (use the date for a daily puzzle). Pass
    /// `store` to record results in stats.
    ///
    /// Sudoku Hard and Expert generation can take tens of milliseconds, so
    /// call this off the main thread.
    #[uniffi::constructor]
    pub fn new(
        kind: GameKind,
        level: PuzzleLevel,
        mode: PuzzleMode,
        seed: u64,
        store: Option<Arc<VaultStore>>,
    ) -> Result<Arc<Self>, PuzzleError> {
        Self::with_options(kind, level, mode, seed, PuzzleOptions::default(), store)
    }

    /// Like `new`, with extra options (Minesweeper no-guess boards and "?"
    /// marks, Word Search theme). Call it off the main thread too.
    #[uniffi::constructor]
    pub fn with_options(
        kind: GameKind,
        level: PuzzleLevel,
        mode: PuzzleMode,
        seed: u64,
        options: PuzzleOptions,
        store: Option<Arc<VaultStore>>,
    ) -> Result<Arc<Self>, PuzzleError> {
        Self::create(Setup { kind, level, mode, options }, seed, store)
    }

    /// The current state. Call it as often as needed (e.g. each second for
    /// the timer); `outcome` is always `NoAction` here.
    pub fn snapshot(&self, now_ms: u64) -> PuzzleSnapshot {
        self.snapshot_of(&self.lock(), now_ms, PuzzleOutcome::NoAction)
    }

    /// Plays one action. Records the result in stats once, when it ends the
    /// puzzle.
    pub fn act(&self, action: PuzzleAction, now_ms: u64) -> Result<PuzzleSnapshot, PuzzleError> {
        let mut inner = self.lock();
        let outcome = apply(&mut inner.puzzle, action, now_ms)?;
        self.after_change(&mut inner);
        Ok(self.snapshot_of(&inner, now_ms, outcome))
    }

    /// Starts the timer when the board is first shown, so thinking before the
    /// first action counts (optional: the first action starts it anyway).
    /// Minesweeper ignores it: its timer starts with the first reveal.
    pub fn start(&self, now_ms: u64) -> PuzzleSnapshot {
        let mut inner = self.lock();
        inner.puzzle.start(now_ms);
        inner.revision += 1;
        self.snapshot_of(&inner, now_ms, PuzzleOutcome::NoAction)
    }

    /// Pauses the timer (e.g. when the app goes to the background). Actions
    /// are refused with `Paused` until `resume`. Does nothing once it's over.
    pub fn pause(&self, now_ms: u64) -> PuzzleSnapshot {
        let mut inner = self.lock();
        inner.puzzle.pause(now_ms);
        inner.revision += 1;
        self.snapshot_of(&inner, now_ms, PuzzleOutcome::NoAction)
    }

    pub fn resume(&self, now_ms: u64) -> PuzzleSnapshot {
        let mut inner = self.lock();
        inner.puzzle.resume(now_ms);
        inner.revision += 1;
        self.snapshot_of(&inner, now_ms, PuzzleOutcome::NoAction)
    }

    /// A new puzzle with the same kind, level, mode and options, from `seed`.
    /// An unfinished puzzle is dropped without being recorded. Builds a
    /// puzzle, so call it off the main thread (see `new`).
    pub fn restart(&self, seed: u64, now_ms: u64) -> Result<PuzzleSnapshot, PuzzleError> {
        let puzzle = self.setup.build(seed)?;
        let mut inner = self.lock();
        inner.puzzle = puzzle;
        inner.seed = seed;
        inner.recorded = false;
        inner.last_record = None;
        inner.revision += 1;
        Ok(self.snapshot_of(&inner, now_ms, PuzzleOutcome::NoAction))
    }

    /// Memory Match: turns a mismatched pair back down and passes the turn.
    /// Call it ~800 ms after an action reported `MemoryMismatch`.
    pub fn resolve_mismatch(&self, now_ms: u64) -> Result<PuzzleSnapshot, PuzzleError> {
        let mut inner = self.lock();
        let AnyPuzzle::Memory(g) = &mut inner.puzzle else {
            return Err(PuzzleError::WrongGame);
        };
        g.resolve()?;
        inner.revision += 1;
        Ok(self.snapshot_of(&inner, now_ms, PuzzleOutcome::MemoryResolved))
    }

    /// The seed the current puzzle was built from: the construction seed,
    /// or the seed of the last `restart`. (Unlike `GameSession::restart`,
    /// `PuzzleSession::restart` always takes its seed explicitly.)
    pub fn current_seed(&self) -> u64 {
        self.lock().seed
    }

    /// Turns replay (process-death restore) mode on or off.
    ///
    /// Restoring a puzzle constructs a fresh session with the real store
    /// and replays the recorded actions. Without this, the replayed
    /// finishing action would record the finished puzzle's result a
    /// second time, inflating stats on every restore of a finished
    /// puzzle.
    ///
    /// Call `set_replay_mode(true)` immediately after construction,
    /// before replaying any actions, and `set_replay_mode(false)` once
    /// the replay is done (on failure paths too). While it is on:
    ///
    /// - `act` evolves state and snapshots exactly as in live play
    ///   (the revision still bumps, and the timer/outcome reporting is
    ///   unaffected), but no result is written to the store and no
    ///   `last_record` is set;
    /// - a puzzle that finishes while it is on is left marked recorded
    ///   internally, so turning the mode off afterwards does not
    ///   retroactively record it — `restart` clears that for the next
    ///   puzzle (it does not turn replay mode off, so a replayed
    ///   history containing restart ops stays passive);
    /// - `last_record()` returns `None`, so a restored finished puzzle
    ///   shows its result card from the caller's own result logic, not
    ///   from a record this replay never made.
    ///
    /// Turning it off resumes normal recording: an unfinished replayed
    /// puzzle played to the end afterwards records exactly once, as
    /// does a new puzzle after `restart`. Toggling the mode does not
    /// change the puzzle or its snapshot revision.
    pub fn set_replay_mode(&self, on: bool) {
        self.lock().replay_mode = on;
    }

    /// What recording the finished puzzle changed in stats (streak, new best
    /// time or fewest moves), for the result card. `None` while it's going,
    /// after `restart`, without a store, and while replay mode is on
    /// (see `set_replay_mode`).
    pub fn last_record(&self) -> Option<RecordUpdate> {
        let inner = self.lock();
        if inner.replay_mode {
            return None;
        }
        inner.last_record.clone()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::session::tests::tempfile_dir;

    fn open_store() -> (String, Arc<VaultStore>) {
        let dir = tempfile_dir();
        let store = VaultStore::open(dir.clone()).unwrap();
        (dir, store)
    }

    /// A copy of the session's puzzle, for tests that need hidden state
    /// (where the mines are, which cards match).
    fn peek(s: &PuzzleSession) -> AnyPuzzle {
        s.lock().puzzle.clone()
    }

    fn solo(
        kind: GameKind,
        level: PuzzleLevel,
        seed: u64,
        store: Option<Arc<VaultStore>>,
    ) -> Arc<PuzzleSession> {
        PuzzleSession::new(kind, level, PuzzleMode::Solo, seed, store).unwrap()
    }

    #[test]
    fn setup_is_checked() {
        let bad = |kind, level, mode| {
            matches!(
                PuzzleSession::new(kind, level, mode, 0, None),
                Err(PuzzleError::InvalidSetup { .. })
            )
        };
        assert!(bad(GameKind::TicTacToe, PuzzleLevel::Easy, PuzzleMode::Solo));
        assert!(bad(GameKind::Minesweeper, PuzzleLevel::Expert, PuzzleMode::Solo));
        assert!(bad(GameKind::WordSearch, PuzzleLevel::Expert, PuzzleMode::Solo));
        assert!(bad(GameKind::Sudoku, PuzzleLevel::Easy, PuzzleMode::TwoPlayer));
        let opts = PuzzleOptions { word_theme: Some("dragons".into()), ..Default::default() };
        assert!(matches!(
            PuzzleSession::with_options(
                GameKind::WordSearch,
                PuzzleLevel::Easy,
                PuzzleMode::Solo,
                0,
                opts,
                None
            ),
            Err(PuzzleError::InvalidSetup { .. })
        ));
    }

    #[test]
    fn current_seed_tracks_construction_and_restart() {
        let game = solo(GameKind::Sudoku, PuzzleLevel::Easy, 11, None);
        assert_eq!(game.current_seed(), 11);
        let snap = game.restart(22, 0).unwrap();
        assert_eq!(game.current_seed(), 22);
        // `restart(seed)` deals exactly the puzzle a fresh session with
        // that seed deals (so (seed, actions) replay needs no restart op).
        let fresh = solo(GameKind::Sudoku, PuzzleLevel::Easy, 22, None);
        assert_eq!(snap.view, fresh.snapshot(0).view);
    }

    #[test]
    fn sudoku_win_with_hints_pause_and_errors() {
        let (dir, store) = open_store();
        let game = solo(GameKind::Sudoku, PuzzleLevel::Easy, 11, Some(store.clone()));
        let snap = game.snapshot(0);
        assert_eq!(snap.status, PuzzleStatus::Ready);
        let PuzzleView::Sudoku { values, givens, remaining, max_mistakes, .. } = &snap.view else {
            panic!("wrong view")
        };
        assert_eq!((values.len(), givens.len(), remaining.len(), *max_mistakes), (81, 81, 9, 3));
        let given = givens.iter().position(|&g| g).unwrap() as u8;
        let empty = givens.iter().position(|&g| !g).unwrap() as u8;
        let (er, ec) = (empty / 9, empty % 9);

        // Wrong game, given cell, bad digit.
        assert!(matches!(
            game.act(PuzzleAction::MineReveal { row: 0, col: 0 }, 0),
            Err(PuzzleError::WrongGame)
        ));
        assert!(matches!(
            game.act(PuzzleAction::SudokuEnter { row: given / 9, col: given % 9, digit: 1 }, 0),
            Err(PuzzleError::GivenCell)
        ));
        assert!(matches!(
            game.act(PuzzleAction::SudokuEnter { row: er, col: ec, digit: 10 }, 0),
            Err(PuzzleError::InvalidDigit)
        ));

        // Notes, then a wrong digit, then clear it.
        let AnyPuzzle::Sudoku(copy) = peek(&game) else { panic!() };
        let mut probe = copy.clone();
        let answer = probe.hint(er, ec, 0).unwrap();
        let wrong = if answer == 9 { 1 } else { answer + 1 };
        let snap =
            game.act(PuzzleAction::SudokuToggleNote { row: er, col: ec, digit: 4 }, 0).unwrap();
        assert_eq!(snap.outcome, PuzzleOutcome::SudokuNoteToggled { on: true });
        assert_eq!(snap.status, PuzzleStatus::Playing);
        let PuzzleView::Sudoku { notes, .. } = &snap.view else { panic!() };
        assert_eq!(notes[empty as usize], 1 << 3);
        let snap =
            game.act(PuzzleAction::SudokuEnter { row: er, col: ec, digit: wrong }, 0).unwrap();
        assert_eq!(snap.outcome, PuzzleOutcome::SudokuWrong);
        assert_eq!(snap.mistakes, 1);
        let PuzzleView::Sudoku { wrong: wrong_flags, .. } = &snap.view else { panic!() };
        assert!(wrong_flags[empty as usize]);
        let snap = game.act(PuzzleAction::SudokuClear { row: er, col: ec }, 0).unwrap();
        assert_eq!(snap.outcome, PuzzleOutcome::SudokuCleared);
        let snap =
            game.act(PuzzleAction::SudokuEnter { row: er, col: ec, digit: answer }, 0).unwrap();
        assert_eq!(snap.outcome, PuzzleOutcome::SudokuCorrect);

        // Pause from 1 s to 101 s: refused while paused, and not counted.
        game.act(PuzzleAction::SudokuHintAnywhere, 1_000).unwrap();
        let snap = game.pause(1_000);
        assert_eq!(snap.status, PuzzleStatus::Paused);
        assert!(matches!(
            game.act(PuzzleAction::SudokuHintAnywhere, 50_000),
            Err(PuzzleError::Paused)
        ));
        assert_eq!(game.snapshot(90_000).elapsed_ms, 1_000);
        game.resume(101_000);

        // Finish with hints: a hint win still counts.
        let mut snap = game.snapshot(101_000);
        while snap.status == PuzzleStatus::Playing {
            snap = game.act(PuzzleAction::SudokuHintAnywhere, 102_000).unwrap();
            assert!(matches!(snap.outcome, PuzzleOutcome::SudokuHinted { .. }));
        }
        assert_eq!(snap.status, PuzzleStatus::Won);
        assert_eq!(snap.elapsed_ms, 2_000);
        assert!(snap.hints > 1);
        assert_eq!(game.snapshot(500_000).elapsed_ms, 2_000, "frozen once over");
        assert!(matches!(
            game.act(PuzzleAction::SudokuHintAnywhere, 0),
            Err(PuzzleError::GameOver)
        ));

        let rec = game.last_record().unwrap();
        assert_eq!(rec.bucket, "easy");
        assert_eq!((rec.streak_before, rec.streak_after), (0, 1));
        assert!(rec.new_best_time);
        assert_eq!(rec.best_time_ms, Some(2_000));
        let line = &store.stats(GameKind::Sudoku)[0];
        assert_eq!((line.played, line.won, line.best_time_ms), (1, 1, Some(2_000)));
        std::fs::remove_dir_all(dir).ok();
    }

    #[test]
    fn sudoku_three_mistakes_lose() {
        let (dir, store) = open_store();
        let game = solo(GameKind::Sudoku, PuzzleLevel::Easy, 12, Some(store.clone()));
        let AnyPuzzle::Sudoku(copy) = peek(&game) else { panic!() };
        let mut probe = copy.clone();
        let empties: Vec<u8> = (0..81u8).filter(|&i| !probe.cell(i / 9, i % 9).given).collect();
        let mut snap = game.snapshot(0);
        for &i in &empties[..3] {
            let answer = probe.hint(i / 9, i % 9, 0).unwrap();
            let wrong = if answer == 9 { 1 } else { answer + 1 };
            snap = game
                .act(PuzzleAction::SudokuEnter { row: i / 9, col: i % 9, digit: wrong }, 10)
                .unwrap();
            assert_eq!(snap.outcome, PuzzleOutcome::SudokuWrong);
        }
        assert_eq!(snap.status, PuzzleStatus::Lost);
        assert_eq!(snap.mistakes, 3);
        let rec = game.last_record().unwrap();
        assert!(!rec.new_best_time);
        let line = &store.stats(GameKind::Sudoku)[0];
        assert_eq!((line.played, line.won, line.lost, line.best_time_ms), (1, 0, 1, None));
        std::fs::remove_dir_all(dir).ok();
    }

    /// Finds a hidden cell that does (or doesn't) hold a mine, by trying it on a copy.
    fn find_cell(game: &PuzzleSession, mine: bool) -> (u8, u8) {
        let AnyPuzzle::Minesweeper(g) = peek(game) else { panic!() };
        let size = g.size();
        (0..size.rows)
            .flat_map(|r| (0..size.cols).map(move |c| (r, c)))
            .find(|&(r, c)| {
                g.cell(r, c) == CoreMine::Hidden && {
                    let mut probe = g.clone();
                    let lost = probe.reveal(r, c, 0) == Ok(RevealOutcome::Lost);
                    lost == mine
                }
            })
            .unwrap()
    }

    #[test]
    fn minesweeper_win_and_loss() {
        let (dir, store) = open_store();
        let game = solo(GameKind::Minesweeper, PuzzleLevel::Easy, 5, Some(store.clone()));

        // Flags are allowed before the first reveal and counted down.
        let snap = game.act(PuzzleAction::MineToggleMark { row: 0, col: 0 }, 0).unwrap();
        assert_eq!(snap.outcome, PuzzleOutcome::MineMarked { mark: MineMark::Flag });
        let PuzzleView::Minesweeper { mines_remaining, mines, rows, cols, .. } = snap.view else {
            panic!()
        };
        assert_eq!((rows, cols, mines, mines_remaining), (8, 8, 10, 9));
        assert!(matches!(
            game.act(PuzzleAction::MineReveal { row: 0, col: 0 }, 0),
            Err(PuzzleError::Flagged)
        ));
        game.act(PuzzleAction::MineToggleMark { row: 0, col: 0 }, 0).unwrap();
        let snap = game.act(PuzzleAction::MineToggleMark { row: 0, col: 0 }, 0).unwrap();
        assert_eq!(snap.outcome, PuzzleOutcome::MineMarked { mark: MineMark::Unmarked });
        assert!(matches!(
            game.act(PuzzleAction::MineReveal { row: 8, col: 0 }, 0),
            Err(PuzzleError::OutOfBounds)
        ));

        // Win by opening only safe cells.
        let snap = game.act(PuzzleAction::MineReveal { row: 4, col: 4 }, 1_000).unwrap();
        assert!(matches!(snap.outcome, PuzzleOutcome::MineOpened { cells } if cells >= 9));
        assert!(matches!(
            game.act(PuzzleAction::MineReveal { row: 4, col: 4 }, 1_000),
            Err(PuzzleError::AlreadyRevealed)
        ));
        let mut snap = snap;
        while snap.status == PuzzleStatus::Playing {
            let (row, col) = find_cell(&game, false);
            snap = game.act(PuzzleAction::MineReveal { row, col }, 6_000).unwrap();
            assert!(matches!(snap.outcome, PuzzleOutcome::MineOpened { cells } if cells >= 1));
        }
        assert_eq!(snap.status, PuzzleStatus::Won);
        assert_eq!(snap.elapsed_ms, 5_000);
        assert_eq!(game.last_record().unwrap().best_time_ms, Some(5_000));

        // Lose on a fresh board.
        let snap = game.restart(6, 0).unwrap();
        assert_eq!(snap.status, PuzzleStatus::Ready);
        assert_eq!(game.last_record(), None);
        game.act(PuzzleAction::MineReveal { row: 0, col: 0 }, 0).unwrap();
        let (row, col) = find_cell(&game, true);
        let snap = game.act(PuzzleAction::MineReveal { row, col }, 10).unwrap();
        assert_eq!(snap.outcome, PuzzleOutcome::MineHit);
        assert_eq!(snap.status, PuzzleStatus::Lost);
        let PuzzleView::Minesweeper { cells, .. } = &snap.view else { panic!() };
        assert!(cells.contains(&MineCell::Exploded));
        let rec = game.last_record().unwrap();
        assert_eq!((rec.streak_before, rec.streak_after), (1, 0));
        let line = &store.stats(GameKind::Minesweeper)[0];
        assert_eq!((line.bucket.as_str(), line.played, line.won, line.lost), ("easy", 2, 1, 1));
        assert_eq!(line.best_time_ms, Some(5_000));
        std::fs::remove_dir_all(dir).ok();
    }

    #[test]
    fn minesweeper_no_guess_option() {
        let opts = PuzzleOptions { no_guess: true, question_marks: false, word_theme: None };
        let game = PuzzleSession::with_options(
            GameKind::Minesweeper,
            PuzzleLevel::Easy,
            PuzzleMode::Solo,
            3,
            opts,
            None,
        )
        .unwrap();
        let snap = game.act(PuzzleAction::MineReveal { row: 0, col: 0 }, 0).unwrap();
        let PuzzleView::Minesweeper { no_guess_verified, .. } = snap.view else { panic!() };
        assert!(no_guess_verified.is_some());
        // Without "?" marks, a flag toggles straight back off.
        let (row, col) = find_cell(&game, true);
        game.act(PuzzleAction::MineToggleMark { row, col }, 0).unwrap();
        let snap = game.act(PuzzleAction::MineToggleMark { row, col }, 0).unwrap();
        assert_eq!(snap.outcome, PuzzleOutcome::MineMarked { mark: MineMark::Unmarked });
    }

    /// Card indices grouped in matching pairs.
    fn pairs(game: &PuzzleSession) -> Vec<(u8, u8)> {
        let AnyPuzzle::Memory(g) = peek(game) else { panic!() };
        let cards = g.cards();
        let mut out = Vec::new();
        for i in 0..cards.len() {
            for j in i + 1..cards.len() {
                if cards[i].symbol == cards[j].symbol {
                    out.push((i as u8, j as u8));
                }
            }
        }
        out
    }

    #[test]
    fn memory_solo_records_moves_and_time() {
        let (dir, store) = open_store();
        let game = solo(GameKind::Memory, PuzzleLevel::Easy, 21, Some(store.clone()));
        let PuzzleView::Memory { rows, cols, cards, .. } = game.snapshot(0).view else { panic!() };
        assert_eq!((rows, cols, cards.len()), (4, 4, 16));
        assert!(cards.iter().all(|c| c.symbol.is_none() && c.state == CardState::FaceDown));

        // One miss, then a perfect run: 9 moves.
        let ps = pairs(&game);
        let snap = game.act(PuzzleAction::MemoryFlip { index: ps[0].0 }, 0).unwrap();
        assert_eq!(snap.outcome, PuzzleOutcome::MemoryFirst);
        let snap = game.act(PuzzleAction::MemoryFlip { index: ps[1].0 }, 0).unwrap();
        assert_eq!(snap.outcome, PuzzleOutcome::MemoryMismatch);
        let PuzzleView::Memory { mismatch_pending, cards, .. } = &snap.view else { panic!() };
        assert!(mismatch_pending);
        assert!(cards[ps[1].0 as usize].symbol.is_some());
        let snap = game.resolve_mismatch(0).unwrap();
        assert_eq!(snap.outcome, PuzzleOutcome::MemoryResolved);
        assert!(matches!(game.resolve_mismatch(0), Err(PuzzleError::NothingToResolve)));
        let mut snap = snap;
        for &(a, b) in &ps {
            game.act(PuzzleAction::MemoryFlip { index: a }, 1_000).unwrap();
            assert!(matches!(
                game.act(PuzzleAction::MemoryFlip { index: a }, 1_000),
                Err(PuzzleError::NotFaceDown)
            ));
            snap = game.act(PuzzleAction::MemoryFlip { index: b }, 4_000).unwrap();
            assert_eq!(snap.outcome, PuzzleOutcome::MemoryMatch);
        }
        assert_eq!(snap.status, PuzzleStatus::Won);
        assert_eq!(snap.moves, 9);
        let rec = game.last_record().unwrap();
        assert_eq!(rec.bucket, "easy");
        assert!(rec.new_best_time && rec.new_fewest_moves);
        assert_eq!((rec.fewest_moves, rec.best_time_ms), (Some(9), Some(4_000)));

        // A perfect, slower game beats the moves but not the time.
        game.restart(22, 0).unwrap();
        for &(a, b) in &pairs(&game) {
            game.act(PuzzleAction::MemoryFlip { index: a }, 0).unwrap();
            game.act(PuzzleAction::MemoryFlip { index: b }, 9_000).unwrap();
        }
        let rec = game.last_record().unwrap();
        assert_eq!((rec.streak_before, rec.streak_after), (1, 2));
        assert!(!rec.new_best_time && rec.new_fewest_moves);
        assert_eq!((rec.fewest_moves, rec.best_time_ms), (Some(8), Some(4_000)));
        std::fs::remove_dir_all(dir).ok();
    }

    #[test]
    fn replay_mode_does_not_record_a_restored_finished_puzzle_again() {
        let (dir, store) = open_store();
        let game = solo(GameKind::Memory, PuzzleLevel::Easy, 21, Some(store.clone()));
        // The finishing actions of a perfect live game, with their times.
        let flips: Vec<(u8, u64)> =
            pairs(&game).iter().flat_map(|&(a, b)| [(a, 0), (b, 4_000)]).collect();
        let mut snap = game.snapshot(0);
        for &(index, now) in &flips {
            snap = game.act(PuzzleAction::MemoryFlip { index }, now).unwrap();
        }
        assert_eq!(snap.status, PuzzleStatus::Won);
        assert_eq!(store.stats(GameKind::Memory)[0].played, 1);
        assert!(game.last_record().is_some());

        // Process-death restore: same seed and the real store, but the
        // replay is passive — it must not record the result a second time.
        let restored = solo(GameKind::Memory, PuzzleLevel::Easy, 21, Some(store.clone()));
        restored.set_replay_mode(true);
        let mut replay_snap = restored.snapshot(0);
        for &(index, now) in &flips {
            replay_snap = restored.act(PuzzleAction::MemoryFlip { index }, now).unwrap();
        }
        assert_eq!(replay_snap.status, PuzzleStatus::Won);
        assert_eq!(replay_snap.view, snap.view);
        assert_eq!((replay_snap.moves, replay_snap.elapsed_ms), (snap.moves, snap.elapsed_ms));
        assert_eq!(restored.last_record(), None, "replay must not notify a record");
        assert_eq!(
            store.stats(GameKind::Memory)[0].played,
            1,
            "replaying a finished puzzle must not record it again"
        );

        // Turning replay off does not retroactively record that puzzle...
        restored.set_replay_mode(false);
        assert_eq!(store.stats(GameKind::Memory)[0].played, 1);

        // ...but the next live puzzle on this session records normally.
        restored.restart(22, 0).unwrap();
        let mut snap = restored.snapshot(0);
        for &(a, b) in &pairs(&restored) {
            restored.act(PuzzleAction::MemoryFlip { index: a }, 0).unwrap();
            snap = restored.act(PuzzleAction::MemoryFlip { index: b }, 9_000).unwrap();
        }
        assert_eq!(snap.status, PuzzleStatus::Won);
        assert_eq!(store.stats(GameKind::Memory)[0].played, 2);
        assert_eq!(restored.last_record().unwrap().bucket, "easy");
        std::fs::remove_dir_all(dir).ok();
    }

    #[test]
    fn memory_two_player_goes_to_local() {
        let (dir, store) = open_store();
        let game = PuzzleSession::new(
            GameKind::Memory,
            PuzzleLevel::Easy,
            PuzzleMode::TwoPlayer,
            31,
            Some(store.clone()),
        )
        .unwrap();
        let ps = pairs(&game);
        // Player 1 misses; flipping again resolves the miss automatically.
        game.act(PuzzleAction::MemoryFlip { index: ps[0].0 }, 0).unwrap();
        game.act(PuzzleAction::MemoryFlip { index: ps[1].0 }, 0).unwrap();
        // Player 2 then takes every pair.
        let mut snap = game.snapshot(0);
        for &(a, b) in &ps {
            game.act(PuzzleAction::MemoryFlip { index: a }, 0).unwrap();
            snap = game.act(PuzzleAction::MemoryFlip { index: b }, 0).unwrap();
            let PuzzleView::Memory { current_player, .. } = snap.view else { panic!() };
            assert_eq!(current_player, 1);
        }
        let PuzzleView::Memory { scores, .. } = &snap.view else { panic!() };
        assert_eq!(scores, &vec![0, 8]);
        assert_eq!(snap.status, PuzzleStatus::Won);
        let line = &store.stats(GameKind::Memory)[0];
        assert_eq!((line.bucket.as_str(), line.played, line.lost), ("local", 1, 1));
        assert_eq!((line.best_time_ms, line.fewest_moves), (None, None));
        std::fs::remove_dir_all(dir).ok();
    }

    #[test]
    fn word_search_to_a_win() {
        let (dir, store) = open_store();
        let opts = PuzzleOptions { word_theme: Some("space".into()), ..Default::default() };
        let game = PuzzleSession::with_options(
            GameKind::WordSearch,
            PuzzleLevel::Easy,
            PuzzleMode::Solo,
            41,
            opts,
            Some(store.clone()),
        )
        .unwrap();
        let snap = game.snapshot(0);
        let PuzzleView::WordSearch { rows, cols, letters, theme, words } = &snap.view else {
            panic!()
        };
        assert_eq!((*rows, *cols, words.len(), theme.as_str()), (8, 8, 5, "space"));
        assert!(letters.iter().all(|r| r.len() == 8 && r.bytes().all(|b| b.is_ascii_uppercase())));

        let snap = game
            .act(PuzzleAction::WordSelect { start_row: 0, start_col: 0, end_row: 1, end_col: 2 }, 0)
            .unwrap_err();
        assert!(matches!(snap, PuzzleError::NotStraight));
        let snap = game
            .act(PuzzleAction::WordSelect { start_row: 0, start_col: 0, end_row: 0, end_col: 0 }, 0)
            .unwrap();
        assert_eq!(snap.outcome, PuzzleOutcome::WordNotFound);

        let AnyPuzzle::WordSearch(g) = peek(&game) else { panic!() };
        let mut snap = snap;
        for i in 0..g.words().len() {
            let (s, e) = g.placement(i).unwrap();
            // Select backwards: either direction counts.
            let action = PuzzleAction::WordSelect {
                start_row: e.0,
                start_col: e.1,
                end_row: s.0,
                end_col: s.1,
            };
            snap = game.act(action, 3_000).unwrap();
            assert_eq!(snap.outcome, PuzzleOutcome::WordFound { index: i as u32 });
            if i == 0 {
                let again = game.act(action, 3_000).unwrap();
                assert_eq!(again.outcome, PuzzleOutcome::WordAlreadyFound { index: 0 });
            }
        }
        assert_eq!(snap.status, PuzzleStatus::Won);
        let PuzzleView::WordSearch { words, .. } = &snap.view else { panic!() };
        assert!(words.iter().all(|w| w.found.is_some()));
        assert_eq!(snap.elapsed_ms, 3_000);
        let line = &store.stats(GameKind::WordSearch)[0];
        assert_eq!((line.bucket.as_str(), line.won, line.best_time_ms), ("easy", 1, Some(3_000)));
        std::fs::remove_dir_all(dir).ok();
    }

    #[test]
    fn pause_before_start_and_abandoned_games() {
        let (dir, store) = open_store();
        let game = solo(GameKind::Memory, PuzzleLevel::Medium, 1, Some(store.clone()));
        assert_eq!(game.pause(0).status, PuzzleStatus::Paused);
        assert!(matches!(
            game.act(PuzzleAction::MemoryFlip { index: 0 }, 10),
            Err(PuzzleError::Paused)
        ));
        assert_eq!(game.resume(5_000).status, PuzzleStatus::Ready);
        assert_eq!(game.start(5_000).status, PuzzleStatus::Playing);
        assert_eq!(game.snapshot(7_000).elapsed_ms, 2_000);
        // Restarting an unfinished puzzle records nothing.
        game.restart(2, 7_000).unwrap();
        assert!(store.stats(GameKind::Memory).is_empty());
        assert!(matches!(game.resolve_mismatch(0), Err(PuzzleError::NothingToResolve)));
        let sudoku = solo(GameKind::Sudoku, PuzzleLevel::Easy, 1, None);
        assert!(matches!(sudoku.resolve_mismatch(0), Err(PuzzleError::WrongGame)));
        std::fs::remove_dir_all(dir).ok();
    }

    #[test]
    fn crossword_fill_wins_and_rejects_bad_actions() {
        let game = solo(GameKind::Crossword, PuzzleLevel::Easy, 42, None);
        let snap = game.snapshot(0);
        let (width, height, black, solution, across, down) = match &snap.view {
            PuzzleView::Crossword { width, height, black, solution, across, down, .. } => {
                (*width, *height, black.clone(), solution.clone(), across.clone(), down.clone())
            }
            other => panic!("expected crossword view, got {other:?}"),
        };
        assert_eq!((width, height), (5, 5));
        assert!(!across.is_empty() && !down.is_empty());
        assert!(across.iter().all(|c| !c.text.is_empty()));

        // Black cell and wrong-game actions are errors.
        let black_cell = black.iter().position(|b| *b).unwrap() as u16;
        assert!(matches!(
            game.act(PuzzleAction::CrosswordSet { cell: black_cell, letter: b'A' }, 0),
            Err(PuzzleError::OutOfBounds)
        ));
        assert!(matches!(
            game.act(PuzzleAction::MemoryFlip { index: 0 }, 0),
            Err(PuzzleError::WrongGame)
        ));

        // Fill the solution -> won.
        for (i, &is_black) in black.iter().enumerate() {
            if !is_black {
                let letter = solution[i];
                assert!((b'A'..=b'Z').contains(&letter));
                game.act(PuzzleAction::CrosswordSet { cell: i as u16, letter }, 100).unwrap();
            }
        }
        assert_eq!(game.snapshot(200).status, PuzzleStatus::Won);

        // Hard is a wide grid; Medium is square.
        for (level, want) in [(PuzzleLevel::Medium, (7u8, 7u8)), (PuzzleLevel::Hard, (9u8, 7u8))] {
            let g = solo(GameKind::Crossword, level, 7, None);
            match &g.snapshot(0).view {
                PuzzleView::Crossword { width, height, .. } => {
                    assert_eq!((*width, *height), want, "{level:?}");
                }
                other => panic!("expected crossword view, got {other:?}"),
            }
        }
    }

    #[test]
    fn crossword_hint_and_reveal() {
        let game = solo(GameKind::Crossword, PuzzleLevel::Easy, 42, None);
        let snap = game.snapshot(0);
        let (black, solution) = match &snap.view {
            PuzzleView::Crossword { black, solution, .. } => (black.clone(), solution.clone()),
            other => panic!("expected crossword view, got {other:?}"),
        };
        let first_white = black.iter().position(|b| !b).unwrap() as u16;

        // Hint anywhere reveals the first wrong/empty cell and counts.
        let after = game.act(PuzzleAction::CrosswordHintAnywhere, 100).unwrap();
        assert!(matches!(after.outcome, PuzzleOutcome::CrosswordHinted { cell, letter }
            if cell == first_white && letter == solution[first_white as usize]));
        assert_eq!(after.hints, 1);

        // Hint on an already-correct cell is an error.
        assert!(matches!(
            game.act(PuzzleAction::CrosswordHintAt { cell: first_white }, 200),
            Err(PuzzleError::NothingToClear)
        ));

        // Reveal fills the grid and loses.
        let revealed = game.act(PuzzleAction::CrosswordReveal, 300).unwrap();
        assert_eq!(revealed.outcome, PuzzleOutcome::CrosswordRevealed);
        assert_eq!(revealed.status, PuzzleStatus::Lost);
        match &revealed.view {
            PuzzleView::Crossword { entries, .. } => assert_eq!(entries, &solution),
            other => panic!("expected crossword view, got {other:?}"),
        }
        // Actions after the end are GameOver.
        assert!(matches!(
            game.act(PuzzleAction::CrosswordHintAt { cell: first_white }, 400),
            Err(PuzzleError::GameOver)
        ));
    }

    #[test]
    fn all_stats_lists_every_game() {
        let (dir, store) = open_store();
        let game = solo(GameKind::Memory, PuzzleLevel::Hard, 3, Some(store.clone()));
        for &(a, b) in &pairs(&game) {
            game.act(PuzzleAction::MemoryFlip { index: a }, 0).unwrap();
            game.act(PuzzleAction::MemoryFlip { index: b }, 0).unwrap();
        }
        store.inner.record_result("chess", "ai:easy", GameResult::Win).unwrap();
        let all = store.all_stats();
        let ids: Vec<&str> = all.iter().map(|g| g.game_id.as_str()).collect();
        assert_eq!(
            ids,
            [
                "tictactoe",
                "fourinarow",
                "checkers",
                "dotsboxes",
                "ludo",
                "chess",
                "reversi",
                "gomoku",
                "mancala",
                "pig",
                "sudoku",
                "minesweeper",
                "memory",
                "wordsearch",
                "crossword",
                "hanoi",
                "tile2048",
                "wordhunch",
                "stackfall",
                "ninemensmorris",
                "backgammon",
                "ultimatetictactoe",
                "hangman",
                "blackjack",
                "farkle",
                "nonogram",
                "lightsout",
                "pegsolitaire",
                "fifteenpuzzle",
                "flow",
                "wordscramble",
                "wordladder",
                "gofish",
                "crazyeights",
                "mastermind",
                "yahtzee",
                "liarsdice",
                "cardbluff",
                "setgame",
                "klondike",
                "freecell",
                "simon",
                "reactionsprint",
                "whackamole",
                "snake",
                "stacker",
                "flappy",
                "breakout",
                "numberguess",
                "higherorlower",
                "sokoban",
                "tripeaks",
                "dominoes",
                "dicepoker",
                "tangram",
                "anagramrush",
                "blockblast",
                "connections",
                "watersort",
                "battleship",
                "match3swap",
                "ginrummy",
                "quoridor",
                "spellingbee",
                "videopoker",
                "onitama",
                "mahjongsolitaire",
                "doodlejump",
                "emojiguess"
            ]
        );
        let memory = all.iter().find(|g| g.game_id == "memory").unwrap();
        assert_eq!(memory.entries.len(), 1);
        assert_eq!(
            (memory.entries[0].bucket.as_str(), memory.entries[0].fewest_moves),
            ("hard", Some(12))
        );
        assert!(all[0].entries.is_empty());
        assert_eq!(memory.entries[0].won, 1);
        std::fs::remove_dir_all(dir).ok();
    }
}
