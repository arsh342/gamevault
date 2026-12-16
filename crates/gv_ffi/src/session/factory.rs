use super::*;

/// Builds the session for a turn-based game, checking seats and options.
pub(super) fn build_session(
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
    if options.level.is_some()
        && !matches!(
            kind,
            GameKind::Nonogram
                | GameKind::LightsOut
                | GameKind::FifteenPuzzle
                | GameKind::Flow
                | GameKind::NumberGuess
                | GameKind::Sokoban
                | GameKind::WaterSort
                | GameKind::MahjongSolitaire
                | GameKind::Simon
        )
    {
        return Err(invalid(
            "only Nonogram, Lights Out, 15 Puzzle, Flow, Number Guess, \
             Sokoban, Water Sort, Mahjong Solitaire and Simon take a level",
        ));
    }
    match kind.seat_count() {
        Some(n) if kinds.len() != n => {
            return Err(GameError::InvalidSetup {
                reason: format!("{} needs {} seats", crate::catalog::info(kind).name, n),
            });
        }
        Some(_) => {}
        None => {
            // Ludo: 2–4 players.
            if kinds.len() < 2 || kinds.len() > 4 {
                return Err(GameError::InvalidSetup {
                    reason: format!("{} needs 2 to 4 seats", crate::catalog::info(kind).name),
                });
            }
        }
    }
    if kind == GameKind::WordHunch && kinds.iter().any(|k| *k != SeatKind::Human) {
        return Err(invalid("WordHunch is a solo game"));
    }
    if matches!(kind, GameKind::Hanoi | GameKind::Tiles2048)
        && kinds.iter().any(|k| *k != SeatKind::Human)
    {
        return Err(invalid("Hanoi and Tiles2048 are solo games"));
    }
    if matches!(kind, GameKind::Hangman | GameKind::Blackjack)
        && kinds.iter().any(|k| *k != SeatKind::Human)
    {
        return Err(invalid("Hangman and Blackjack are solo games"));
    }
    if matches!(
        kind,
        GameKind::Nonogram
            | GameKind::LightsOut
            | GameKind::PegSolitaire
            | GameKind::FifteenPuzzle
            | GameKind::Flow
            | GameKind::WordScramble
            | GameKind::WordLadder
    ) && kinds.iter().any(|k| *k != SeatKind::Human)
    {
        return Err(invalid(
            "Nonogram, Lights Out, Peg Solitaire, 15 Puzzle, Flow, \
             Word Scramble and Word Ladder are solo games",
        ));
    }
    if matches!(
        kind,
        GameKind::Mastermind
            | GameKind::Yahtzee
            | GameKind::SetGame
            | GameKind::Klondike
            | GameKind::FreeCell
            | GameKind::Simon
    ) && kinds.iter().any(|k| *k != SeatKind::Human)
    {
        return Err(invalid(
            "Mastermind, Yahtzee, Set, Klondike, FreeCell and Simon are solo games",
        ));
    }
    if matches!(
        kind,
        GameKind::NumberGuess
            | GameKind::HigherOrLower
            | GameKind::Sokoban
            | GameKind::TriPeaks
            | GameKind::Tangram
    ) && kinds.iter().any(|k| *k != SeatKind::Human)
    {
        return Err(invalid(
            "Number Guess, Higher or Lower, Sokoban, TriPeaks and Tangram are solo games",
        ));
    }
    if matches!(
        kind,
        GameKind::BlockBlast
            | GameKind::Connections
            | GameKind::WaterSort
            | GameKind::Match3Swap
            | GameKind::SpellingBee
            | GameKind::VideoPoker
            | GameKind::MahjongSolitaire
            | GameKind::EmojiGuess
    ) && kinds.iter().any(|k| *k != SeatKind::Human)
    {
        return Err(invalid(
            "Block Blast, Connections, Water Sort, Match 3, Spelling Bee, \
             Video Poker, Mahjong Solitaire and Emoji Guess are solo games",
        ));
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
        GameKind::Ludo => AnySession::Ludo(Session::new(Ludo::new(kinds.len() as u8), kinds, seed)),
        GameKind::Chess => AnySession::Chess(Session::new(Chess::new(), kinds, seed)),
        GameKind::WordHunch => {
            AnySession::WordHunch(Session::new(WordHunch::new(seed), kinds, seed))
        }
        GameKind::Reversi => AnySession::Reversi(Session::new(Reversi::new(), kinds, seed)),
        GameKind::Gomoku => AnySession::Gomoku(Session::new(Gomoku::new(), kinds, seed)),
        GameKind::Mancala => AnySession::Mancala(Session::new(Mancala::new(), kinds, seed)),
        GameKind::Pig => AnySession::Pig(Session::new(Pig::with_seed(seed), kinds, seed)),
        GameKind::Hanoi => AnySession::Hanoi(Session::new(Hanoi::new(4), kinds, seed)),
        GameKind::Tiles2048 => {
            AnySession::Tiles2048(Session::new(Tile2048::new().fresh_state(seed, 0), kinds, seed))
        }
        GameKind::NineMensMorris => {
            AnySession::NineMensMorris(Session::new(NineMensMorris::new(), kinds, seed))
        }
        GameKind::Backgammon => {
            AnySession::Backgammon(Session::new(Backgammon::with_seed(seed), kinds, seed))
        }
        GameKind::UltimateTicTacToe => {
            AnySession::UltimateTicTacToe(Session::new(UltimateTicTacToe::new(), kinds, seed))
        }
        GameKind::Hangman => AnySession::Hangman(Session::new(Hangman::new(seed), kinds, seed)),
        GameKind::Blackjack => {
            AnySession::Blackjack(Session::new(Blackjack::new(seed), kinds, seed))
        }
        GameKind::Farkle => AnySession::Farkle(Session::new(Farkle::with_seed(seed), kinds, seed)),
        // Levelled solo games: the core constructors clamp `level` to ≤2;
        // Medium (1) is the default when no level was passed.
        GameKind::Nonogram => AnySession::Nonogram(Session::new(
            Nonogram::new(seed, options.level.unwrap_or(1)),
            kinds,
            seed,
        )),
        GameKind::LightsOut => AnySession::LightsOut(Session::new(
            LightsOut::new(seed, options.level.unwrap_or(1)),
            kinds,
            seed,
        )),
        GameKind::PegSolitaire => {
            AnySession::PegSolitaire(Session::new(PegSolitaire::new(), kinds, seed))
        }
        GameKind::FifteenPuzzle => AnySession::FifteenPuzzle(Session::new(
            FifteenPuzzle::new(seed, options.level.unwrap_or(1)),
            kinds,
            seed,
        )),
        GameKind::Flow => {
            AnySession::Flow(Session::new(Flow::new(seed, options.level.unwrap_or(1)), kinds, seed))
        }
        GameKind::WordScramble => {
            AnySession::WordScramble(Session::new(WordScramble::new(seed), kinds, seed))
        }
        GameKind::WordLadder => {
            AnySession::WordLadder(Session::new(WordLadder::new(seed), kinds, seed))
        }
        GameKind::GoFish => AnySession::GoFish(Session::new(GoFish::new(seed), kinds, seed)),
        GameKind::CrazyEights => {
            AnySession::CrazyEights(Session::new(CrazyEights::new(seed), kinds, seed))
        }
        GameKind::Mastermind => {
            AnySession::Mastermind(Session::new(Mastermind::new(seed), kinds, seed))
        }
        GameKind::Yahtzee => AnySession::Yahtzee(Session::new(Yahtzee::new(seed), kinds, seed)),
        GameKind::LiarsDice => {
            AnySession::LiarsDice(Session::new(LiarsDice::new(seed), kinds, seed))
        }
        GameKind::CardBluff => {
            AnySession::CardBluff(Session::new(CardBluff::new(seed), kinds, seed))
        }
        GameKind::SetGame => AnySession::SetGame(Session::new(SetGame::new(seed), kinds, seed)),
        GameKind::Klondike => AnySession::Klondike(Session::new(Klondike::new(seed), kinds, seed)),
        GameKind::FreeCell => AnySession::FreeCell(Session::new(FreeCell::new(seed), kinds, seed)),
        // Levelled solo game, but Easy (0) is the default here — unlike
        // the levelled solos above, level 0 is the original 4-pad game,
        // so no level passed means the game exactly as it always was.
        GameKind::Simon => AnySession::Simon(Session::new(
            Simon::with_level(seed, options.level.unwrap_or(0)),
            kinds,
            seed,
        )),
        GameKind::NumberGuess => AnySession::NumberGuess(Session::new(
            NumberGuess::new(seed, options.level.unwrap_or(1)),
            kinds,
            seed,
        )),
        GameKind::HigherOrLower => {
            AnySession::HigherOrLower(Session::new(HigherOrLower::new(seed), kinds, seed))
        }
        GameKind::Sokoban => AnySession::Sokoban(Session::new(
            Sokoban::new(seed, options.level.unwrap_or(1)),
            kinds,
            seed,
        )),
        GameKind::TriPeaks => AnySession::TriPeaks(Session::new(TriPeaks::new(seed), kinds, seed)),
        GameKind::Dominoes => AnySession::Dominoes(Session::new(Dominoes::new(seed), kinds, seed)),
        GameKind::DicePoker => {
            AnySession::DicePoker(Session::new(DicePoker::new(seed), kinds, seed))
        }
        GameKind::Tangram => AnySession::Tangram(Session::new(Tangram::new(seed), kinds, seed)),
        GameKind::BlockBlast => {
            AnySession::BlockBlast(Session::new(BlockBlast::with_seed(seed), kinds, seed))
        }
        GameKind::Connections => {
            AnySession::Connections(Session::new(Connections::new(seed), kinds, seed))
        }
        // Levelled solo game: Medium (1) is the default when no level
        // was passed, as with the other levelled solos above.
        GameKind::WaterSort => AnySession::WaterSort(Session::new(
            WaterSort::new(seed, options.level.unwrap_or(1)),
            kinds,
            seed,
        )),
        GameKind::Battleship => {
            AnySession::Battleship(Session::new(Battleship::new(seed), kinds, seed))
        }
        GameKind::Match3Swap => {
            AnySession::Match3Swap(Session::new(Match3Swap::new(seed), kinds, seed))
        }
        GameKind::GinRummy => AnySession::GinRummy(Session::new(GinRummy::new(seed), kinds, seed)),
        GameKind::Quoridor => AnySession::Quoridor(Session::new(Quoridor::new(), kinds, seed)),
        GameKind::SpellingBee => {
            AnySession::SpellingBee(Session::new(SpellingBee::new(seed), kinds, seed))
        }
        GameKind::VideoPoker => {
            AnySession::VideoPoker(Session::new(VideoPoker::new(seed), kinds, seed))
        }
        GameKind::Onitama => {
            AnySession::Onitama(Session::new(Onitama::with_seed(seed), kinds, seed))
        }
        // `options.level` carries the layout index here (default 0 =
        // Turtle); the level guard above whitelists Mahjong Solitaire.
        GameKind::MahjongSolitaire => AnySession::MahjongSolitaire(Session::new(
            MahjongSolitaire::new(seed, options.level.unwrap_or(0)),
            kinds,
            seed,
        )),
        GameKind::EmojiGuess => {
            AnySession::EmojiGuess(Session::new(EmojiGuess::new(seed), kinds, seed))
        }
        GameKind::Stackfall => {
            return Err(invalid("Stackfall is a real-time game, not turn-based"));
        }
        GameKind::ReactionSprint
        | GameKind::WhackAMole
        | GameKind::Snake
        | GameKind::Stacker
        | GameKind::Flappy
        | GameKind::Breakout
        | GameKind::AnagramRush
        | GameKind::DoodleJump => {
            return Err(invalid("real-time arcade game: use ArcadeSession"));
        }
        GameKind::Memory
        | GameKind::Sudoku
        | GameKind::Minesweeper
        | GameKind::WordSearch
        | GameKind::Crossword => {
            unreachable!("puzzles are rejected above")
        }
    })
}
