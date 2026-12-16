//! The list of games shown on Home, defined once for every platform.

/// Every game the core implements. New games are added here as they're ported.
///
/// Turn-based games (`TicTacToe`, `FourInARow`, `Checkers`, `DotsBoxes`,
/// `Ludo`, `Chess`, `Reversi`, `Gomoku`, `Mancala`, `Pig`, `Hanoi`,
/// `Tiles2048`, `NineMensMorris`, `Backgammon`, `UltimateTicTacToe`,
/// `Hangman`, `Blackjack`, `Farkle`, `WordHunch`, `Stackfall`, `Nonogram`,
/// `LightsOut`, `PegSolitaire`, `FifteenPuzzle`, `Flow`,
/// `WordScramble`, `WordLadder`, `GoFish`, `CrazyEights`,
/// `Mastermind`, `Yahtzee`, `LiarsDice`, `CardBluff`, `SetGame`, `Klondike`, `FreeCell`,
/// `Simon`, `ReactionSprint`, `WhackAMole`, `Snake`, `Stacker`,
/// `Flappy`, `Breakout`, `NumberGuess`, `HigherOrLower`, `Sokoban`,
/// `TriPeaks`, `Dominoes`, `DicePoker`,
/// `Tangram`, `AnagramRush`, `BlockBlast`, `Connections`, `WaterSort`,
/// `Battleship`, `Match3Swap`, `GinRummy`, `Quoridor`, `SpellingBee`,
/// `VideoPoker`, `Onitama`, `MahjongSolitaire`, `DoodleJump`, `EmojiGuess`)
/// are played with [`crate::GameSession`]; puzzles (`Sudoku`, `Minesweeper`, `Memory`,
/// `WordSearch`, `Crossword`) with [`crate::PuzzleSession`].
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, uniffi::Enum)]
pub enum GameKind {
    TicTacToe,
    FourInARow,
    Checkers,
    DotsBoxes,
    Ludo,
    Chess,
    Reversi,
    Gomoku,
    Mancala,
    Pig,
    Memory,
    Sudoku,
    Minesweeper,
    WordSearch,
    Crossword,
    Hanoi,
    Tiles2048,
    NineMensMorris,
    Backgammon,
    UltimateTicTacToe,
    Hangman,
    Blackjack,
    Farkle,
    WordHunch,
    Stackfall,
    Nonogram,
    LightsOut,
    PegSolitaire,
    FifteenPuzzle,
    Flow,
    WordScramble,
    WordLadder,
    GoFish,
    CrazyEights,
    Mastermind,
    Yahtzee,
    LiarsDice,
    CardBluff,
    SetGame,
    Klondike,
    FreeCell,
    Simon,
    ReactionSprint,
    WhackAMole,
    Snake,
    Stacker,
    Flappy,
    Breakout,
    NumberGuess,
    HigherOrLower,
    Sokoban,
    TriPeaks,
    Dominoes,
    DicePoker,
    Tangram,
    AnagramRush,
    BlockBlast,
    Connections,
    WaterSort,
    Battleship,
    Match3Swap,
    GinRummy,
    Quoridor,
    SpellingBee,
    VideoPoker,
    Onitama,
    MahjongSolitaire,
    DoodleJump,
    EmojiGuess,
}

impl GameKind {
    /// Every kind, in catalog (Home) order: board games, then puzzles.
    pub const ALL: [GameKind; 69] = [
        GameKind::TicTacToe,
        GameKind::FourInARow,
        GameKind::Checkers,
        GameKind::DotsBoxes,
        GameKind::Ludo,
        GameKind::Chess,
        GameKind::Reversi,
        GameKind::Gomoku,
        GameKind::Mancala,
        GameKind::Pig,
        GameKind::Sudoku,
        GameKind::Minesweeper,
        GameKind::Memory,
        GameKind::WordSearch,
        GameKind::Crossword,
        GameKind::Hanoi,
        GameKind::Tiles2048,
        GameKind::WordHunch,
        GameKind::Stackfall,
        GameKind::NineMensMorris,
        GameKind::Backgammon,
        GameKind::UltimateTicTacToe,
        GameKind::Hangman,
        GameKind::Blackjack,
        GameKind::Farkle,
        GameKind::Nonogram,
        GameKind::LightsOut,
        GameKind::PegSolitaire,
        GameKind::FifteenPuzzle,
        GameKind::Flow,
        GameKind::WordScramble,
        GameKind::WordLadder,
        GameKind::GoFish,
        GameKind::CrazyEights,
        GameKind::Mastermind,
        GameKind::Yahtzee,
        GameKind::LiarsDice,
        GameKind::CardBluff,
        GameKind::SetGame,
        GameKind::Klondike,
        GameKind::FreeCell,
        GameKind::Simon,
        GameKind::ReactionSprint,
        GameKind::WhackAMole,
        GameKind::Snake,
        GameKind::Stacker,
        GameKind::Flappy,
        GameKind::Breakout,
        GameKind::NumberGuess,
        GameKind::HigherOrLower,
        GameKind::Sokoban,
        GameKind::TriPeaks,
        GameKind::Dominoes,
        GameKind::DicePoker,
        GameKind::Tangram,
        GameKind::AnagramRush,
        GameKind::BlockBlast,
        GameKind::Connections,
        GameKind::WaterSort,
        GameKind::Battleship,
        GameKind::Match3Swap,
        GameKind::GinRummy,
        GameKind::Quoridor,
        GameKind::SpellingBee,
        GameKind::VideoPoker,
        GameKind::Onitama,
        GameKind::MahjongSolitaire,
        GameKind::DoodleJump,
        GameKind::EmojiGuess,
    ];

    /// Stable id used for saved stats and the network protocol. Never change these.
    pub fn id(self) -> &'static str {
        match self {
            GameKind::TicTacToe => "tictactoe",
            GameKind::FourInARow => "fourinarow",
            GameKind::Checkers => "checkers",
            GameKind::DotsBoxes => "dotsboxes",
            GameKind::Ludo => "ludo",
            GameKind::Chess => "chess",
            GameKind::Reversi => "reversi",
            GameKind::Gomoku => "gomoku",
            GameKind::Mancala => "mancala",
            GameKind::Pig => "pig",
            GameKind::Memory => "memory",
            GameKind::Sudoku => "sudoku",
            GameKind::Minesweeper => "minesweeper",
            GameKind::WordSearch => "wordsearch",
            GameKind::Crossword => "crossword",
            GameKind::Hanoi => "hanoi",
            GameKind::Tiles2048 => "tile2048",
            GameKind::NineMensMorris => "ninemensmorris",
            GameKind::Backgammon => "backgammon",
            GameKind::UltimateTicTacToe => "ultimatetictactoe",
            GameKind::Hangman => "hangman",
            GameKind::Blackjack => "blackjack",
            GameKind::Farkle => "farkle",
            GameKind::WordHunch => "wordhunch",
            GameKind::Stackfall => "stackfall",
            GameKind::Nonogram => "nonogram",
            GameKind::LightsOut => "lightsout",
            GameKind::PegSolitaire => "pegsolitaire",
            GameKind::FifteenPuzzle => "fifteenpuzzle",
            GameKind::Flow => "flow",
            GameKind::WordScramble => "wordscramble",
            GameKind::WordLadder => "wordladder",
            GameKind::GoFish => "gofish",
            GameKind::CrazyEights => "crazyeights",
            GameKind::Mastermind => "mastermind",
            GameKind::Yahtzee => "yahtzee",
            GameKind::LiarsDice => "liarsdice",
            GameKind::CardBluff => "cardbluff",
            GameKind::SetGame => "setgame",
            GameKind::Klondike => "klondike",
            GameKind::FreeCell => "freecell",
            GameKind::Simon => "simon",
            GameKind::ReactionSprint => "reactionsprint",
            GameKind::WhackAMole => "whackamole",
            GameKind::Snake => "snake",
            GameKind::Stacker => "stacker",
            GameKind::Flappy => "flappy",
            GameKind::Breakout => "breakout",
            GameKind::NumberGuess => "numberguess",
            GameKind::HigherOrLower => "higherorlower",
            GameKind::Sokoban => "sokoban",
            GameKind::TriPeaks => "tripeaks",
            GameKind::Dominoes => "dominoes",
            GameKind::DicePoker => "dicepoker",
            GameKind::Tangram => "tangram",
            GameKind::AnagramRush => "anagramrush",
            GameKind::BlockBlast => "blockblast",
            GameKind::Connections => "connections",
            GameKind::WaterSort => "watersort",
            GameKind::Battleship => "battleship",
            GameKind::Match3Swap => "match3swap",
            GameKind::GinRummy => "ginrummy",
            GameKind::Quoridor => "quoridor",
            GameKind::SpellingBee => "spellingbee",
            GameKind::VideoPoker => "videopoker",
            GameKind::Onitama => "onitama",
            GameKind::MahjongSolitaire => "mahjongsolitaire",
            GameKind::DoodleJump => "doodlejump",
            GameKind::EmojiGuess => "emojiguess",
        }
    }

    /// True for the single-player puzzles played with `PuzzleSession`.
    pub fn is_puzzle(self) -> bool {
        matches!(
            self,
            GameKind::Memory
                | GameKind::Sudoku
                | GameKind::Minesweeper
                | GameKind::WordSearch
                | GameKind::Crossword
        )
    }

    /// The number of seats this game needs. `None` means any count in the
    /// range given by [`GameInfo::min_players`]/`max_players`.
    pub fn seat_count(self) -> Option<usize> {
        match self {
            GameKind::TicTacToe | GameKind::FourInARow | GameKind::Checkers | GameKind::Chess => {
                Some(2)
            }
            GameKind::DotsBoxes => Some(2),
            GameKind::Reversi | GameKind::Gomoku | GameKind::Mancala | GameKind::Pig => Some(2),
            GameKind::Ludo => None, // 2–4 players, set by seat count
            GameKind::Hanoi | GameKind::Tiles2048 => Some(1), // solo
            GameKind::WordHunch => Some(1), // solo
            GameKind::Stackfall => Some(1), // solo
            GameKind::Nonogram
            | GameKind::LightsOut
            | GameKind::PegSolitaire
            | GameKind::FifteenPuzzle
            | GameKind::Flow
            | GameKind::WordScramble
            | GameKind::WordLadder
            | GameKind::Mastermind
            | GameKind::Yahtzee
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
            | GameKind::Tangram
            | GameKind::AnagramRush
            | GameKind::BlockBlast
            | GameKind::Connections
            | GameKind::WaterSort
            | GameKind::Match3Swap
            | GameKind::SpellingBee
            | GameKind::VideoPoker
            | GameKind::MahjongSolitaire
            | GameKind::DoodleJump
            | GameKind::EmojiGuess => Some(1), // solo
            GameKind::NineMensMorris
            | GameKind::Backgammon
            | GameKind::UltimateTicTacToe
            | GameKind::Farkle
            | GameKind::GoFish
            | GameKind::CrazyEights
            | GameKind::LiarsDice
            | GameKind::CardBluff
            | GameKind::Dominoes
            | GameKind::DicePoker
            | GameKind::Battleship
            | GameKind::GinRummy
            | GameKind::Quoridor
            | GameKind::Onitama => Some(2),
            GameKind::Hangman | GameKind::Blackjack => Some(1), // solo
            GameKind::Memory
            | GameKind::Sudoku
            | GameKind::Minesweeper
            | GameKind::WordSearch
            | GameKind::Crossword => None, // puzzles use PuzzleSession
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
        GameKind::Minesweeper | GameKind::Memory | GameKind::WordSearch | GameKind::Crossword => {
            vec![Easy, Medium, Hard]
        }
        GameKind::TicTacToe
        | GameKind::FourInARow
        | GameKind::Checkers
        | GameKind::DotsBoxes
        | GameKind::Ludo
        | GameKind::Chess
        | GameKind::Reversi
        | GameKind::Gomoku
        | GameKind::Mancala
        | GameKind::Pig
        | GameKind::Hanoi
        | GameKind::Tiles2048
        | GameKind::WordHunch
        | GameKind::Stackfall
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
        | GameKind::EmojiGuess => vec![],
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum PlayMode {
    /// Against the built-in AI.
    VsAi,
    /// Two or more people on one device.
    Local,
    /// Against people on other devices. Legacy online mode, dropped and
    /// unused; apps use Solo/VsAi/TwoPlayers.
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
    use GameCategory::{Arcade, Board, Cards, Dice, Puzzle, Word};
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
        GameKind::Ludo => (
            "Ludo",
            "Race your pawns home",
            Board,
            vec![VsAi, Local],
            (2, 4),
            &["Red", "Green", "Yellow", "Blue"],
        ),
        GameKind::Chess => (
            "Chess",
            "The classic battle of wits",
            Board,
            vec![VsAi, Local],
            (2, 2),
            &["White", "Black"],
        ),
        GameKind::Reversi => (
            "Reversi",
            "Flip discs to outflank",
            Board,
            vec![VsAi, Local],
            (2, 2),
            &["Black", "White"],
        ),
        GameKind::Gomoku => {
            ("Gomoku", "Five in a row wins", Board, vec![VsAi, Local], (2, 2), &["Black", "White"])
        }
        GameKind::Mancala => (
            "Mancala",
            "Sow stones, capture stores",
            Board,
            vec![VsAi, Local],
            (2, 2),
            &["Player 1", "Player 2"],
        ),
        GameKind::Pig => (
            "Pig",
            "Race to one hundred",
            Dice,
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
        GameKind::Crossword => {
            ("Crossword", "Fill the grid from clues", Word, vec![Solo], (1, 1), &[])
        }
        GameKind::Hanoi => {
            ("Tower of Hanoi", "Stack the discs in order", Puzzle, vec![Solo], (1, 1), &[])
        }
        GameKind::Tiles2048 => ("2048", "Merge tiles, reach 2048", Puzzle, vec![Solo], (1, 1), &[]),
        GameKind::WordHunch => {
            ("WordHunch", "Guess the word in six", Word, vec![Solo], (1, 1), &[])
        }
        GameKind::Stackfall => {
            ("Stackfall", "Stack blocks, clear lines", Arcade, vec![Solo], (1, 1), &[])
        }
        GameKind::NineMensMorris => (
            "Nine Men's Morris",
            "Make a mill, capture stones",
            Board,
            vec![VsAi, Local],
            (2, 2),
            &["Player 1", "Player 2"],
        ),
        GameKind::Backgammon => (
            "Backgammon",
            "Bear all fifteen checkers off",
            Board,
            vec![VsAi, Local],
            (2, 2),
            &["Player 1", "Player 2"],
        ),
        GameKind::UltimateTicTacToe => (
            "Ultimate Tic Tac Toe",
            "Win boards, win the meta board",
            Board,
            vec![VsAi, Local],
            (2, 2),
            &["X", "O"],
        ),
        GameKind::Hangman => {
            ("Hangman", "Guess the word letter by letter", Word, vec![Solo], (1, 1), &[])
        }
        GameKind::Blackjack => {
            ("Blackjack", "Beat the dealer to twenty-one", Cards, vec![Solo], (1, 1), &[])
        }
        GameKind::Farkle => (
            "Farkle",
            "Score big or farkle out",
            Dice,
            vec![VsAi, Local],
            (2, 2),
            &["Player 1", "Player 2"],
        ),
        GameKind::Nonogram => {
            ("Nonogram", "Paint by numbers clues", Puzzle, vec![Solo], (1, 1), &[])
        }
        GameKind::LightsOut => {
            ("Lights Out", "Turn every light off", Puzzle, vec![Solo], (1, 1), &[])
        }
        GameKind::PegSolitaire => {
            ("Peg Solitaire", "Jump pegs, leave one", Puzzle, vec![Solo], (1, 1), &[])
        }
        GameKind::FifteenPuzzle => {
            ("15 Puzzle", "Slide tiles into order", Puzzle, vec![Solo], (1, 1), &[])
        }
        GameKind::Flow => ("Flow", "Connect matching colours", Puzzle, vec![Solo], (1, 1), &[]),
        GameKind::WordScramble => {
            ("Word Scramble", "Unscramble the word", Word, vec![Solo], (1, 1), &[])
        }
        GameKind::WordLadder => {
            ("Word Ladder", "Change one letter at a time", Word, vec![Solo], (1, 1), &[])
        }
        GameKind::GoFish => (
            "Go Fish",
            "Ask, catch, make books",
            Cards,
            vec![VsAi, Local],
            (2, 2),
            &["Player 1", "Player 2"],
        ),
        GameKind::CrazyEights => (
            "Crazy Eights",
            "Match suit or rank",
            Cards,
            vec![VsAi, Local],
            (2, 2),
            &["Player 1", "Player 2"],
        ),
        GameKind::Mastermind => {
            ("Mastermind", "Crack the hidden color code", Puzzle, vec![Solo], (1, 1), &[])
        }
        GameKind::Yahtzee => ("Yahtzee", "Roll, keep, score big", Dice, vec![Solo], (1, 1), &[]),
        GameKind::LiarsDice => (
            "Liar's Dice",
            "Bid or call the bluff",
            Dice,
            vec![VsAi, Local],
            (2, 2),
            &["Player 1", "Player 2"],
        ),
        GameKind::CardBluff => (
            "Card Bluff",
            "Bid hidden cards, call the bluff",
            Cards,
            vec![VsAi, Local],
            (2, 2),
            &["Player 1", "Player 2"],
        ),
        GameKind::SetGame => ("Set", "Find sets of three cards", Cards, vec![Solo], (1, 1), &[]),
        GameKind::Klondike => {
            ("Klondike", "Classic solitaire, draw one", Cards, vec![Solo], (1, 1), &[])
        }
        GameKind::FreeCell => {
            ("FreeCell", "Every card face up, plan ahead", Cards, vec![Solo], (1, 1), &[])
        }
        GameKind::Simon => {
            ("Simon", "Repeat the growing sequence", Arcade, vec![Solo], (1, 1), &[])
        }
        GameKind::ReactionSprint => {
            ("Reaction Sprint", "Tap fast when it turns green", Arcade, vec![Solo], (1, 1), &[])
        }
        GameKind::WhackAMole => {
            ("Whack-a-Mole", "Bonk moles, skip the blanks", Arcade, vec![Solo], (1, 1), &[])
        }
        GameKind::Snake => {
            ("Snake", "Eat, grow, don't bite yourself", Arcade, vec![Solo], (1, 1), &[])
        }
        GameKind::Stacker => {
            ("Stacker", "Drop, trim, stack to the top", Arcade, vec![Solo], (1, 1), &[])
        }
        GameKind::Flappy => {
            ("Flappy", "Tap to flap through the gaps", Arcade, vec![Solo], (1, 1), &[])
        }
        GameKind::Breakout => {
            ("Breakout", "Smash bricks, guard the base", Arcade, vec![Solo], (1, 1), &[])
        }
        GameKind::NumberGuess => {
            ("Number Guess", "Find the secret number", Puzzle, vec![Solo], (1, 1), &[])
        }
        GameKind::HigherOrLower => {
            ("Higher or Lower", "Call the next card right", Cards, vec![Solo], (1, 1), &[])
        }
        GameKind::Sokoban => ("Sokoban", "Push every box home", Puzzle, vec![Solo], (1, 1), &[]),
        GameKind::TriPeaks => {
            ("TriPeaks Solitaire", "Clear the three peaks", Cards, vec![Solo], (1, 1), &[])
        }
        GameKind::Dominoes => (
            "Dominoes",
            "Match ends, empty your hand",
            Board,
            vec![VsAi, Local],
            (2, 2),
            &["Player 1", "Player 2"],
        ),
        GameKind::DicePoker => (
            "Dice Poker",
            "Outroll your rival's hand",
            Dice,
            vec![VsAi, Local],
            (2, 2),
            &["Player 1", "Player 2"],
        ),
        GameKind::Tangram => {
            ("Tangram", "Fit the tans to the shape", Puzzle, vec![Solo], (1, 1), &[])
        }
        GameKind::AnagramRush => {
            ("Anagram Rush", "Unscramble against the clock", Arcade, vec![Solo], (1, 1), &[])
        }
        GameKind::BlockBlast => {
            ("Block Blast", "Drag pieces, clear lines", Puzzle, vec![Solo], (1, 1), &[])
        }
        GameKind::Connections => {
            ("Connections", "Four groups of four", Word, vec![Solo], (1, 1), &[])
        }
        GameKind::WaterSort => {
            ("Water Sort", "Pour to monochrome tubes", Puzzle, vec![Solo], (1, 1), &[])
        }
        GameKind::Battleship => (
            "Battleship",
            "Hidden fleets",
            Board,
            vec![VsAi, Local],
            (2, 2),
            &["Player 1", "Player 2"],
        ),
        GameKind::Match3Swap => {
            ("Match-3 Swap", "Swap, match, cascade", Puzzle, vec![Solo], (1, 1), &[])
        }
        GameKind::GinRummy => (
            "Gin Rummy",
            "Meld, knock, undercut",
            Cards,
            vec![VsAi, Local],
            (2, 2),
            &["Player 1", "Player 2"],
        ),
        GameKind::Quoridor => (
            "Quoridor",
            "Race or wall them out",
            Board,
            vec![VsAi, Local],
            (2, 2),
            &["Player 1", "Player 2"],
        ),
        GameKind::SpellingBee => ("Spelling Bee", "The hive hunt", Word, vec![Solo], (1, 1), &[]),
        GameKind::VideoPoker => ("Video Poker", "Hold and draw", Cards, vec![Solo], (1, 1), &[]),
        GameKind::Onitama => (
            "Onitama",
            "Five squares, five cards",
            Board,
            vec![VsAi, Local],
            (2, 2),
            &["Player 1", "Player 2"],
        ),
        GameKind::MahjongSolitaire => {
            ("Mahjong Solitaire", "Free the matching pairs", Puzzle, vec![Solo], (1, 1), &[])
        }
        GameKind::DoodleJump => ("Doodle Jump", "Bounce forever", Arcade, vec![Solo], (1, 1), &[]),
        // Emoji Guess: read the emoji sequence and pick which of the
        // four answers it names. Endless rounds with three lives —
        // build a streak to score more, but three wrong picks end the run.
        GameKind::EmojiGuess => {
            ("Emoji Guess", "Read the emojis, name the thing", Word, vec![Solo], (1, 1), &[])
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
        for g in &games {
            assert!(g.tagline.chars().count() <= 32, "{} tagline too long", g.id);
            assert_eq!(g.kind.is_puzzle(), !puzzle_levels(g.kind).is_empty());
            if !g.kind.is_puzzle() {
                // Turn-based games declare their seat count via min/max players.
                assert!(g.min_players >= 1 && g.max_players >= g.min_players);
                assert!(g.max_players <= 4);
            }
        }
        assert_eq!(puzzle_levels(GameKind::Sudoku).last(), Some(&PuzzleLevel::Expert));
        assert_eq!(PuzzleLevel::Expert.id(), "expert");
    }
}
