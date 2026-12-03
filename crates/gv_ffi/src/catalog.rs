//! The list of games shown on Home, defined once for every platform.

/// Every game the core implements. New games are added here as they're ported.
///
/// Turn-based games (`TicTacToe`, `FourInARow`, `Checkers`, `DotsBoxes`) are
/// played with [`crate::GameSession`]; puzzles (`Sudoku`, `Minesweeper`,
/// `Memory`, `WordSearch`) with [`crate::PuzzleSession`].
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, uniffi::Enum)]
pub enum GameKind {
    TicTacToe,
    FourInARow,
    Checkers,
    DotsBoxes,
    Memory,
    Sudoku,
    Minesweeper,
    WordSearch,
}

impl GameKind {
    /// Every kind, in catalog (Home) order: board games, then puzzles.
    pub const ALL: [GameKind; 8] = [
        GameKind::TicTacToe,
        GameKind::FourInARow,
        GameKind::Checkers,
        GameKind::DotsBoxes,
        GameKind::Sudoku,
        GameKind::Minesweeper,
        GameKind::Memory,
        GameKind::WordSearch,
    ];

    /// Stable id used for saved stats and the network protocol. Never change these.
    pub fn id(self) -> &'static str {
        match self {
            GameKind::TicTacToe => "tictactoe",
            GameKind::FourInARow => "fourinarow",
            GameKind::Checkers => "checkers",
            GameKind::DotsBoxes => "dotsboxes",
            GameKind::Memory => "memory",
            GameKind::Sudoku => "sudoku",
            GameKind::Minesweeper => "minesweeper",
            GameKind::WordSearch => "wordsearch",
        }
    }

    /// True for the single-player puzzles played with `PuzzleSession`.
    pub fn is_puzzle(self) -> bool {
        matches!(
            self,
            GameKind::Memory | GameKind::Sudoku | GameKind::Minesweeper | GameKind::WordSearch
        )
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum Difficulty {
    Easy,
    Medium,
    Hard,
}

impl From<Difficulty> for game_core::Difficulty {
    fn from(d: Difficulty) -> Self {
        match d {
            Difficulty::Easy => Self::Easy,
            Difficulty::Medium => Self::Medium,
            Difficulty::Hard => Self::Hard,
        }
    }
}

impl From<game_core::Difficulty> for Difficulty {
    fn from(d: game_core::Difficulty) -> Self {
        match d {
            game_core::Difficulty::Easy => Self::Easy,
            game_core::Difficulty::Medium => Self::Medium,
            game_core::Difficulty::Hard => Self::Hard,
        }
    }
}

/// Difficulty of a puzzle. Which levels a puzzle offers comes from
/// [`puzzle_levels`] (only Sudoku has `Expert`). The level's id (`easy`,
/// `medium`, `hard`, `expert`) is also its stats bucket.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, uniffi::Enum)]
pub enum PuzzleLevel {
    Easy,
    Medium,
    Hard,
    Expert,
}

impl PuzzleLevel {
    /// Stable id, also used as the stats bucket.
    pub fn id(self) -> &'static str {
        game_core::puzzle::PuzzleDifficulty::from(self).id()
    }
}

impl From<PuzzleLevel> for game_core::puzzle::PuzzleDifficulty {
    fn from(l: PuzzleLevel) -> Self {
        match l {
            PuzzleLevel::Easy => Self::Easy,
            PuzzleLevel::Medium => Self::Medium,
            PuzzleLevel::Hard => Self::Hard,
            PuzzleLevel::Expert => Self::Expert,
        }
    }
}

/// The levels a puzzle offers, easiest first. Empty for turn-based games
/// (they use [`GameInfo::difficulties`] for the AI).
#[uniffi::export]
pub fn puzzle_levels(kind: GameKind) -> Vec<PuzzleLevel> {
    use PuzzleLevel::*;
    match kind {
        GameKind::Sudoku => vec![Easy, Medium, Hard, Expert],
        GameKind::Minesweeper | GameKind::Memory | GameKind::WordSearch => {
            vec![Easy, Medium, Hard]
        }
        GameKind::TicTacToe | GameKind::FourInARow | GameKind::Checkers | GameKind::DotsBoxes => {
            vec![]
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum PlayMode {
    /// Against the built-in AI.
    VsAi,
    /// Two or more people on one device.
    Local,
    /// Against people on other devices (from milestone M2).
    Online,
    /// A single-player puzzle.
    Solo,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum GameCategory {
    Board,
    Cards,
    Dice,
    Puzzle,
    Word,
    Arcade,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct GameInfo {
    pub kind: GameKind,
    /// Stable id, also the key for this game's colour in `design/tokens.json`.
    pub id: String,
    pub name: String,
    pub tagline: String,
    pub category: GameCategory,
    pub modes: Vec<PlayMode>,
    /// AI levels for turn-based games. Puzzles list Easy, Medium and Hard
    /// here, but their full list is [`puzzle_levels`] (Sudoku adds Expert).
    pub difficulties: Vec<Difficulty>,
    pub min_players: u8,
    pub max_players: u8,
    /// Seat labels in order, e.g. ["X", "O"]. Empty for solo-only puzzles.
    pub seat_labels: Vec<String>,
}

/// Games to show on Home, in display order: board games, then puzzles.
#[uniffi::export]
pub fn game_catalog() -> Vec<GameInfo> {
    GameKind::ALL.into_iter().map(info).collect()
}

/// Name, tagline, category, modes, (min, max) players and seat labels.
type Entry =
    (&'static str, &'static str, GameCategory, Vec<PlayMode>, (u8, u8), &'static [&'static str]);

pub(crate) fn info(kind: GameKind) -> GameInfo {
    use GameCategory::{Board, Puzzle, Word};
    use PlayMode::{Local, Solo, VsAi};
    let (name, tagline, category, modes, players, seats): Entry = match kind {
        GameKind::TicTacToe => {
            ("Tic Tac Toe", "Three in a row wins", Board, vec![VsAi, Local], (2, 2), &["X", "O"])
        }
        GameKind::FourInARow => (
            "Four in a Row",
            "Drop discs, connect four",
            Board,
            vec![VsAi, Local],
            (2, 2),
            &["Red", "Yellow"],
        ),
        GameKind::Checkers => (
            "Checkers",
            "Jump, capture, crown",
            Board,
            vec![VsAi, Local],
            (2, 2),
            &["Red", "Black"],
        ),
        GameKind::DotsBoxes => (
            "Dots & Boxes",
            "Close a box, go again",
            Board,
            vec![VsAi, Local],
            (2, 2),
            &["Player 1", "Player 2"],
        ),
        GameKind::Sudoku => {
            ("Sudoku", "Every row, column and box", Puzzle, vec![Solo], (1, 1), &[])
        }
        GameKind::Minesweeper => {
            ("Minesweeper", "Clear the field, flag the mines", Puzzle, vec![Solo], (1, 1), &[])
        }
        GameKind::Memory => (
            "Memory Match",
            "Find every matching pair",
            Puzzle,
            vec![Solo, Local],
            (1, 2),
            &["Player 1", "Player 2"],
        ),
        GameKind::WordSearch => {
            ("Word Search", "Spot the hidden words", Word, vec![Solo], (1, 1), &[])
        }
    };
    GameInfo {
        kind,
        id: kind.id().into(),
        name: name.into(),
        tagline: tagline.into(),
        category,
        modes,
        difficulties: vec![Difficulty::Easy, Difficulty::Medium, Difficulty::Hard],
        min_players: players.0,
        max_players: players.1,
        seat_labels: seats.iter().map(|s| (*s).to_owned()).collect(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn catalog_is_complete_and_ordered() {
        let games = game_catalog();
        let ids: Vec<&str> = games.iter().map(|g| g.id.as_str()).collect();
        assert_eq!(
            ids,
            [
                "tictactoe",
                "fourinarow",
                "checkers",
                "dotsboxes",
                "sudoku",
                "minesweeper",
                "memory",
                "wordsearch"
            ]
        );
        for g in &games {
            assert!(g.tagline.chars().count() <= 32, "{} tagline too long", g.id);
            assert_eq!(g.kind.is_puzzle(), !puzzle_levels(g.kind).is_empty());
            if !g.kind.is_puzzle() {
                assert_eq!(g.seat_labels.len(), 2);
            }
        }
        assert_eq!(puzzle_levels(GameKind::Sudoku).last(), Some(&PuzzleLevel::Expert));
        assert_eq!(PuzzleLevel::Expert.id(), "expert");
    }
}
