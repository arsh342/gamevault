//! The list of games shown on Home, defined once for every platform.

/// Every game the core implements. New games are added here as they're ported.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, uniffi::Enum)]
pub enum GameKind {
    TicTacToe,
}

impl GameKind {
    /// Stable id used for saved stats and the network protocol. Never change these.
    pub fn id(self) -> &'static str {
        match self {
            GameKind::TicTacToe => "tictactoe",
        }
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
    pub difficulties: Vec<Difficulty>,
    pub min_players: u8,
    pub max_players: u8,
    /// Seat labels in order, e.g. ["X", "O"].
    pub seat_labels: Vec<String>,
}

/// Games to show on Home, in display order.
#[uniffi::export]
pub fn game_catalog() -> Vec<GameInfo> {
    vec![GameInfo {
        kind: GameKind::TicTacToe,
        id: GameKind::TicTacToe.id().into(),
        name: "Tic Tac Toe".into(),
        tagline: "Three in a row".into(),
        category: GameCategory::Board,
        modes: vec![PlayMode::VsAi, PlayMode::Local],
        difficulties: vec![Difficulty::Easy, Difficulty::Medium, Difficulty::Hard],
        min_players: 2,
        max_players: 2,
        seat_labels: vec!["X".into(), "O".into()],
    }]
}
