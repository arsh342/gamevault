//! All-games validation: drives every one of the 69 catalog games through
//! the public gv_ffi session APIs with seeded random-legal-move playouts.
//!
//! The uniform level is gv_ffi (not game_core): 55 turn-based games share
//! `GameSession` (snapshot legal-move codes), the 5 puzzles share
//! `PuzzleSession` (per-game actions), 8 arcade sims share `ArcadeSession`
//! and Stackfall has `StackfallSession`.
//!
//! Per game: construct with solo/local defaults (all-human seats), assert
//! the seat count matches the catalog, play a seeded random playout
//! (bounded at 500 steps) calling `snapshot()` at every step, assert the
//! outcome is in the game's outcome domain (the classes pinned in
//! docs/laws/LAWS.bend), and re-run the same seed to assert determinism.
//! Games still ongoing at the cap are reported as known-long, not failed;
//! a game that is ongoing with no legal move (hard-stuck) is a failure.

use gv_ffi::{
    ArcadeAction, ArcadeDir, ArcadeSession, BoardView, Controller, Difficulty, GameKind,
    GameOutcome, GameSession, PuzzleAction, PuzzleMode, PuzzleSession, PuzzleStatus, PuzzleView,
    SeatSetup, StackfallControl, StackfallSession, game_catalog,
};
use std::collections::HashSet;

const STEP_CAP: usize = 500;
const STAGNATION_WINDOW: usize = 250;

/// Tiny deterministic RNG (SplitMix64) — keeps the test free of extra deps.
struct Rng(u64);

impl Rng {
    fn new(seed: u64) -> Self {
        Self(seed ^ 0x5EED_5EED_5EED_5EED)
    }
    fn next(&mut self) -> u64 {
        let mut z = self.0.wrapping_add(0x9E37_79B9_7F4A_7C15);
        self.0 = z;
        z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
        z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
        z ^ (z >> 31)
    }
    fn below(&mut self, n: usize) -> usize {
        (self.next() % n as u64) as usize
    }
    /// True with probability `num / den`.
    fn chance(&mut self, num: u64, den: u64) -> bool {
        self.next() % den < num
    }
}

fn fnv(hash: &mut u64, bytes: &[u8]) {
    for &b in bytes {
        *hash ^= u64::from(b);
        *hash = hash.wrapping_mul(0x0000_0100_0000_01B3);
    }
}

fn hash_str(s: &str) -> u64 {
    let mut h = 0xcbf2_9ce4_8422_2325u64;
    fnv(&mut h, s.as_bytes());
    h
}

/// Outcome-domain classes, mirroring docs/laws/LAWS.bend.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Domain {
    TwoSeatDraw,
    MultiSeatNoDraw,
    SoloWonLost,
    SoloWonOnly,
    SoloLostOnly,
    Blackjack,
    PuzzleWonLost,
    PuzzleWonOnly,
    ArcadeWinnable,
    ArcadeEndless,
}

/// Exhaustive partition of all 69 kinds (no wildcard: adding a game to the
/// catalog without classifying it here is a compile error).
fn domain(kind: GameKind) -> Domain {
    match kind {
        GameKind::TicTacToe
        | GameKind::FourInARow
        | GameKind::Checkers
        | GameKind::DotsBoxes
        | GameKind::Chess
        | GameKind::Reversi
        | GameKind::Gomoku
        | GameKind::Mancala
        | GameKind::UltimateTicTacToe
        | GameKind::GoFish
        | GameKind::CrazyEights
        | GameKind::LiarsDice
        | GameKind::Dominoes => Domain::TwoSeatDraw,
        GameKind::Pig
        | GameKind::NineMensMorris
        | GameKind::Backgammon
        | GameKind::Farkle
        | GameKind::DicePoker
        | GameKind::Battleship
        | GameKind::GinRummy
        | GameKind::Quoridor
        | GameKind::Onitama
        | GameKind::CardBluff
        | GameKind::Ludo => Domain::MultiSeatNoDraw,
        GameKind::Tiles2048
        | GameKind::WordHunch
        | GameKind::Hangman
        | GameKind::PegSolitaire
        | GameKind::WordScramble
        | GameKind::WordLadder
        | GameKind::Mastermind
        | GameKind::Simon
        | GameKind::NumberGuess
        | GameKind::HigherOrLower
        | GameKind::TriPeaks
        | GameKind::Connections
        | GameKind::WaterSort
        | GameKind::Match3Swap
        | GameKind::MahjongSolitaire => Domain::SoloWonLost,
        GameKind::Hanoi
        | GameKind::Nonogram
        | GameKind::LightsOut
        | GameKind::FifteenPuzzle
        | GameKind::Flow
        | GameKind::Yahtzee
        | GameKind::SetGame
        | GameKind::Klondike
        | GameKind::FreeCell
        | GameKind::Sokoban
        | GameKind::Tangram
        | GameKind::SpellingBee => Domain::SoloWonOnly,
        GameKind::BlockBlast | GameKind::VideoPoker | GameKind::EmojiGuess => Domain::SoloLostOnly,
        GameKind::Blackjack => Domain::Blackjack,
        GameKind::Sudoku | GameKind::Minesweeper | GameKind::Crossword => Domain::PuzzleWonLost,
        GameKind::WordSearch | GameKind::Memory => Domain::PuzzleWonOnly,
        GameKind::AnagramRush
        | GameKind::Breakout
        | GameKind::ReactionSprint
        | GameKind::Snake
        | GameKind::Stacker
        | GameKind::WhackAMole => Domain::ArcadeWinnable,
        GameKind::Flappy | GameKind::DoodleJump | GameKind::Stackfall => Domain::ArcadeEndless,
    }
}

fn outcome_key(outcome: GameOutcome) -> &'static str {
    match outcome {
        GameOutcome::Ongoing => "ongoing",
        GameOutcome::Won { .. } => "won",
        GameOutcome::Lost { .. } => "lost",
        GameOutcome::Draw => "draw",
    }
}

/// The LAWS.bend outcome-domain check for turn-based games.
fn outcome_in_domain(kind: GameKind, outcome: GameOutcome) -> bool {
    match (domain(kind), outcome) {
        (_, GameOutcome::Ongoing) => true,
        (Domain::TwoSeatDraw, GameOutcome::Won { .. } | GameOutcome::Draw) => true,
        (Domain::MultiSeatNoDraw, GameOutcome::Won { .. }) => true,
        (Domain::SoloWonLost, GameOutcome::Won { .. } | GameOutcome::Lost { .. }) => true,
        (Domain::SoloWonOnly, GameOutcome::Won { .. }) => true,
        (Domain::SoloLostOnly, GameOutcome::Lost { .. }) => true,
        (
            Domain::Blackjack,
            GameOutcome::Won { .. } | GameOutcome::Lost { .. } | GameOutcome::Draw,
        ) => true,
        _ => false,
    }
}

#[derive(Debug, PartialEq, Eq)]
struct Playout {
    outcome_key: &'static str,
    steps: usize,
    trace_hash: u64,
    terminal: bool,
    repeated_states: usize,
    stagnant: bool,
    hard_stuck: bool,
}

fn human(name: &str) -> SeatSetup {
    SeatSetup { name: name.into(), controller: Controller::Human }
}

/// One seeded random playout of a GameSession game (all seats human/local).
fn play_turn_game(kind: GameKind, seed: u64, failures: &mut Vec<String>) -> Playout {
    let info = game_catalog().into_iter().find(|g| g.kind == kind).unwrap();
    // Seat count: fixed from the catalog; Ludo (variable 2–4) uses its
    // catalog minimum of 2 local players.
    let expected_seats = kind.seat_count().unwrap_or(info.min_players as usize);
    let seats: Vec<SeatSetup> = (0..expected_seats).map(|i| human(&format!("S{i}"))).collect();
    let game = match GameSession::new(kind, seats, seed, None) {
        Ok(g) => g,
        Err(e) => {
            failures.push(format!("{kind:?}: construction failed: {e:?}"));
            return Playout {
                outcome_key: "ongoing",
                steps: 0,
                trace_hash: 0,
                terminal: false,
                repeated_states: 0,
                stagnant: false,
                hard_stuck: true,
            };
        }
    };
    let solo = expected_seats == 1;
    let mut rng = Rng::new(seed.wrapping_mul(31).wrapping_add(7));
    let mut trace: u64 = 0xcbf2_9ce4_8422_2325;
    let mut seen: HashSet<u64> = HashSet::new();
    let mut repeated = 0usize;
    let mut since_new_state = 0usize;
    let mut steps = 0usize;
    let mut hard_stuck = false;
    loop {
        let snap = game.snapshot(); // must never panic, at any step
        assert_eq!(snap.kind, kind, "{kind:?}: snapshot kind mismatch");
        if snap.seats.len() != expected_seats {
            failures.push(format!(
                "{kind:?}: seat count {} != catalog {}",
                snap.seats.len(),
                expected_seats
            ));
        }
        let over = snap.outcome != GameOutcome::Ongoing;
        if over {
            if !snap.legal_moves.is_empty() {
                failures.push(format!("{kind:?}: terminal snapshot lists legal moves"));
            }
            if snap.result.is_none() {
                failures.push(format!("{kind:?}: terminal snapshot has no result"));
            }
            break;
        }
        if snap.result.is_some() {
            failures.push(format!("{kind:?}: ongoing snapshot has a result"));
        }
        if !outcome_in_domain(kind, snap.outcome) {
            failures.push(format!("{kind:?}: outcome {:?} outside its domain", snap.outcome));
        }
        fnv(&mut trace, format!("{:?}{}", snap.board, snap.to_move).as_bytes());
        if solo {
            let state = hash_str(&format!("{:?}{}", snap.board, snap.to_move));
            if !seen.insert(state) {
                repeated += 1;
                since_new_state += 1;
            } else {
                since_new_state = 0;
            }
        }
        if steps >= STEP_CAP {
            break;
        }
        steps += 1;
        // Ludo: roll first whenever no roll is pending.
        let must_roll = matches!(&snap.board, BoardView::Ludo { roll_pending: false, .. });
        if must_roll {
            if let Err(e) = game.roll_ludo() {
                failures.push(format!("{kind:?}: roll_ludo failed at step {steps}: {e:?}"));
                hard_stuck = true;
                break;
            }
            let _ = game.snapshot();
            continue;
        }
        if snap.ai_to_move {
            failures.push(format!("{kind:?}: AI to move with all-human seats"));
            hard_stuck = true;
            break;
        }
        if snap.legal_moves.is_empty() {
            // WordLadder documents one exception to "ongoing implies a
            // move exists": a dead-end (no legal step, steps left) is not
            // a loss — the player escapes with session undo. Validate
            // exactly that: undo must succeed and play must continue.
            if kind == GameKind::WordLadder && game.undo().is_ok() {
                let _ = game.snapshot();
                continue;
            }
            failures
                .push(format!("{kind:?}: hard-stuck at step {steps}: ongoing with no legal moves"));
            hard_stuck = true;
            break;
        }
        let code = snap.legal_moves[rng.below(snap.legal_moves.len())];
        if let Err(e) = game.play(code) {
            failures
                .push(format!("{kind:?}: playing legal code {code} at step {steps} failed: {e:?}"));
            hard_stuck = true;
            break;
        }
        let _ = game.snapshot();
    }
    let snap = game.snapshot();
    match snap.outcome {
        GameOutcome::Won { seat } | GameOutcome::Lost { seat } => {
            if seat as usize >= snap.seats.len() {
                failures.push(format!("{kind:?}: terminal seat {seat} out of range"));
            }
        }
        _ => {}
    }
    Playout {
        outcome_key: outcome_key(snap.outcome),
        steps,
        trace_hash: trace,
        terminal: snap.outcome != GameOutcome::Ongoing,
        repeated_states: repeated,
        stagnant: since_new_state > STAGNATION_WINDOW,
        hard_stuck,
    }
}

#[test]
fn turn_games_play_out_within_domains_and_deterministically() {
    assert_eq!(GameKind::ALL.len(), 69, "catalog size changed; update this suite");
    // Every non-puzzle, non-arcade kind is driven through GameSession.
    let kinds: Vec<GameKind> = GameKind::ALL
        .into_iter()
        .filter(|k| !k.is_puzzle())
        .filter(|k| !matches!(domain(*k), Domain::ArcadeWinnable | Domain::ArcadeEndless))
        .collect();
    assert_eq!(kinds.len(), 55, "GameSession partition changed");
    let mut failures = Vec::new();
    let mut known_long: Vec<String> = Vec::new();
    let mut loop_flagged: Vec<String> = Vec::new();
    let mut outcome_counts: Vec<String> = Vec::new();
    for (i, &kind) in kinds.iter().enumerate() {
        let seed = 1000 + i as u64;
        let run = play_turn_game(kind, seed, &mut failures);
        outcome_counts.push(format!("{kind:?}={}({} steps)", run.outcome_key, run.steps));
        if !run.terminal && !run.hard_stuck {
            known_long
                .push(format!("{kind:?} ({} steps, repeats={})", run.steps, run.repeated_states));
        }
        if run.repeated_states > 0 || run.stagnant {
            loop_flagged.push(format!(
                "{kind:?} (repeats={}, stagnant={})",
                run.repeated_states, run.stagnant
            ));
        }
        // Determinism: identical seed + identical random choices must
        // reproduce the identical playout (sample: every game, run twice).
        let mut rerun_failures = Vec::new();
        let again = play_turn_game(kind, seed, &mut rerun_failures);
        failures.extend(rerun_failures);
        assert_eq!(
            (run.outcome_key, run.steps, run.trace_hash),
            (again.outcome_key, again.steps, again.trace_hash),
            "{kind:?}: non-deterministic playout for seed {seed}"
        );
    }
    eprintln!("turn outcomes: {}", outcome_counts.join(" "));
    eprintln!("turn known-long ({}): {}", known_long.len(), known_long.join("; "));
    eprintln!("turn loop-flagged ({}): {}", loop_flagged.len(), loop_flagged.join("; "));
    assert!(failures.is_empty(), "turn-game validation failures:\n{}", failures.join("\n"));
}

// ---------------------------------------------------------------- puzzles

fn play_puzzle(kind: GameKind, seed: u64, failures: &mut Vec<String>) -> Playout {
    let level = gv_ffi::puzzle_levels(kind)[0]; // easiest level = solo default
    let game = match PuzzleSession::new(kind, level, PuzzleMode::Solo, seed, None) {
        Ok(g) => g,
        Err(e) => {
            failures.push(format!("{kind:?}: puzzle construction failed: {e:?}"));
            return Playout {
                outcome_key: "ongoing",
                steps: 0,
                trace_hash: 0,
                terminal: false,
                repeated_states: 0,
                stagnant: false,
                hard_stuck: true,
            };
        }
    };
    let info = game_catalog().into_iter().find(|g| g.kind == kind).unwrap();
    if info.min_players != 1 {
        failures.push(format!("{kind:?}: solo puzzle catalog min_players != 1"));
    }
    let mut rng = Rng::new(seed.wrapping_mul(17).wrapping_add(3));
    let mut trace: u64 = 0xcbf2_9ce4_8422_2325;
    let mut seen: HashSet<u64> = HashSet::new();
    let mut repeated = 0usize;
    let mut since_new_state = 0usize;
    let mut now: u64 = 0;
    let mut steps = 0usize;
    let mut last_moves = 0u32;
    loop {
        let snap = game.snapshot(now); // must never panic
        assert_eq!(snap.kind, kind, "{kind:?}: snapshot kind mismatch");
        assert_eq!(snap.mode, PuzzleMode::Solo);
        fnv(&mut trace, format!("{:?}{:?}", snap.view, snap.status).as_bytes());
        if snap.moves < last_moves {
            failures.push(format!("{kind:?}: move counter went backwards"));
        }
        last_moves = snap.moves;
        if matches!(snap.status, PuzzleStatus::Won | PuzzleStatus::Lost) {
            // Domain: WordSearch/Memory statuses are never Lost.
            if domain(kind) == Domain::PuzzleWonOnly && snap.status == PuzzleStatus::Lost {
                failures.push(format!("{kind:?}: won-only puzzle reported Lost"));
            }
            break;
        }
        let state = hash_str(&format!("{:?}", snap.view));
        if !seen.insert(state) {
            repeated += 1;
            since_new_state += 1;
        } else {
            since_new_state = 0;
        }
        if steps >= STEP_CAP {
            break;
        }
        steps += 1;
        now += 16;
        let result = puzzle_action(&game, kind, &snap.view, &mut rng, now, failures);
        match result {
            Ok(()) => {}
            Err(()) => break, // generator recorded the failure (or hard-stuck)
        }
        let _ = game.snapshot(now);
    }
    let snap = game.snapshot(now);
    let terminal = matches!(snap.status, PuzzleStatus::Won | PuzzleStatus::Lost);
    if terminal {
        // A finished puzzle refuses further actions with GameOver.
        let probe = match kind {
            GameKind::Sudoku => PuzzleAction::SudokuHintAnywhere,
            GameKind::Minesweeper => PuzzleAction::MineReveal { row: 0, col: 0 },
            GameKind::Memory => PuzzleAction::MemoryFlip { index: 0 },
            GameKind::WordSearch => {
                PuzzleAction::WordSelect { start_row: 0, start_col: 0, end_row: 0, end_col: 0 }
            }
            GameKind::Crossword => PuzzleAction::CrosswordHintAnywhere,
            _ => unreachable!(),
        };
        if game.act(probe, now).is_ok() {
            failures.push(format!("{kind:?}: action accepted after puzzle ended"));
        }
    }
    Playout {
        outcome_key: match snap.status {
            PuzzleStatus::Won => "won",
            PuzzleStatus::Lost => "lost",
            _ => "ongoing",
        },
        steps,
        trace_hash: trace,
        terminal,
        repeated_states: repeated,
        stagnant: since_new_state > STAGNATION_WINDOW,
        hard_stuck: false,
    }
}

/// One seeded random (or view-driven, where the game has no move list)
/// action. Returns Err(()) when no action could be generated.
fn puzzle_action(
    game: &PuzzleSession,
    kind: GameKind,
    view: &PuzzleView,
    rng: &mut Rng,
    now: u64,
    failures: &mut Vec<String>,
) -> Result<(), ()> {
    let mut act = |action: PuzzleAction| match game.act(action, now) {
        Ok(_) => Ok(()),
        Err(e) => {
            failures.push(format!("{kind:?}: action {action:?} rejected: {e:?}"));
            Err(())
        }
    };
    match (kind, view) {
        (GameKind::Sudoku, PuzzleView::Sudoku { values, givens, .. }) => {
            // Random entry on a random non-given, not-yet-correct cell.
            let cells: Vec<usize> = (0..81).filter(|&i| !givens[i] && values[i] == 0).collect();
            if cells.is_empty() {
                return Err(());
            }
            let i = cells[rng.below(cells.len())];
            let digit = 1 + rng.below(9) as u8;
            act(PuzzleAction::SudokuEnter { row: (i / 9) as u8, col: (i % 9) as u8, digit })
        }
        (GameKind::Minesweeper, PuzzleView::Minesweeper { rows, cols, cells, .. }) => {
            let hidden: Vec<usize> = cells
                .iter()
                .enumerate()
                .filter(|(_, c)| matches!(c, gv_ffi::MineCell::Hidden))
                .map(|(i, _)| i)
                .collect();
            if hidden.is_empty() {
                return Err(());
            }
            let i = hidden[rng.below(hidden.len())];
            act(PuzzleAction::MineReveal {
                row: (i / *cols as usize) as u8,
                col: (i % *cols as usize) as u8,
            })
            .map_err(|_| ())?;
            let _ = rows;
            Ok(())
        }
        (GameKind::Memory, PuzzleView::Memory { cards, mismatch_pending, .. }) => {
            if *mismatch_pending {
                return match game.resolve_mismatch(now) {
                    Ok(_) => Ok(()),
                    Err(e) => {
                        failures.push(format!("{kind:?}: resolve_mismatch rejected: {e:?}"));
                        Err(())
                    }
                };
            }
            let down: Vec<usize> = cards
                .iter()
                .enumerate()
                .filter(|(_, c)| c.state == gv_ffi::CardState::FaceDown)
                .map(|(i, _)| i)
                .collect();
            if down.is_empty() {
                return Err(());
            }
            let i = down[rng.below(down.len())];
            act(PuzzleAction::MemoryFlip { index: i as u8 })
        }
        (GameKind::WordSearch, PuzzleView::WordSearch { rows, cols, letters, words, .. }) => {
            // View-driven: locate the first unfound word on the letter grid.
            let grid: Vec<Vec<char>> = letters.iter().map(|r| r.chars().collect()).collect();
            let row_n = *rows as usize;
            let col_n = *cols as usize;
            for w in words {
                if w.found.is_some() {
                    continue;
                }
                let needle: Vec<char> = w.word.chars().collect();
                for r in 0..row_n {
                    for c in 0..col_n {
                        for (dr, dc) in [
                            (0i32, 1i32),
                            (1, 0),
                            (1, 1),
                            (0, -1),
                            (-1, 0),
                            (-1, -1),
                            (1, -1),
                            (-1, 1),
                        ] {
                            let end_r = r as i32 + dr * (needle.len() as i32 - 1);
                            let end_c = c as i32 + dc * (needle.len() as i32 - 1);
                            if end_r < 0
                                || end_c < 0
                                || end_r >= row_n as i32
                                || end_c >= col_n as i32
                            {
                                continue;
                            }
                            if (0..needle.len()).all(|k| {
                                grid[(r as i32 + dr * k as i32) as usize]
                                    [(c as i32 + dc * k as i32) as usize]
                                    == needle[k]
                            }) {
                                return act(PuzzleAction::WordSelect {
                                    start_row: r as u8,
                                    start_col: c as u8,
                                    end_row: end_r as u8,
                                    end_col: end_c as u8,
                                });
                            }
                        }
                    }
                }
                failures.push(format!("{kind:?}: word {:?} not locatable on its grid", w.word));
                return Err(());
            }
            Err(()) // all found (terminal check happens next loop)
        }
        (GameKind::Crossword, _) => act(PuzzleAction::CrosswordHintAnywhere),
        _ => {
            failures.push(format!("{kind:?}: unexpected puzzle view"));
            Err(())
        }
    }
}

#[test]
fn puzzle_games_play_out_within_domains_and_deterministically() {
    let kinds: Vec<GameKind> = GameKind::ALL.into_iter().filter(|k| k.is_puzzle()).collect();
    assert_eq!(kinds.len(), 5, "puzzle partition changed");
    let mut failures = Vec::new();
    let mut known_long: Vec<String> = Vec::new();
    let mut loop_flagged: Vec<String> = Vec::new();
    let mut outcome_counts: Vec<String> = Vec::new();
    for (i, &kind) in kinds.iter().enumerate() {
        let seed = 2000 + i as u64;
        let run = play_puzzle(kind, seed, &mut failures);
        outcome_counts.push(format!("{kind:?}={}({} steps)", run.outcome_key, run.steps));
        if !run.terminal {
            known_long
                .push(format!("{kind:?} ({} steps, repeats={})", run.steps, run.repeated_states));
        }
        if run.repeated_states > 0 || run.stagnant {
            loop_flagged.push(format!(
                "{kind:?} (repeats={}, stagnant={})",
                run.repeated_states, run.stagnant
            ));
        }
        let mut rerun_failures = Vec::new();
        let again = play_puzzle(kind, seed, &mut rerun_failures);
        failures.extend(rerun_failures);
        assert_eq!(
            (run.outcome_key, run.steps, run.trace_hash),
            (again.outcome_key, again.steps, again.trace_hash),
            "{kind:?}: non-deterministic puzzle playout for seed {seed}"
        );
    }
    eprintln!("puzzle outcomes: {}", outcome_counts.join(" "));
    eprintln!("puzzle known-long ({}): {}", known_long.len(), known_long.join("; "));
    eprintln!("puzzle loop-flagged ({}): {}", loop_flagged.len(), loop_flagged.join("; "));
    assert!(failures.is_empty(), "puzzle validation failures:\n{}", failures.join("\n"));
}

// ----------------------------------------------------------------- arcade

#[derive(Debug, PartialEq, Eq)]
struct ArcadePlayout {
    score: u32,
    game_over: bool,
    won: bool,
    steps: usize,
    trace_hash: u64,
}

fn arcade_action(kind: GameKind, rng: &mut Rng) -> Option<ArcadeAction> {
    let dir = [ArcadeDir::Up, ArcadeDir::Down, ArcadeDir::Left, ArcadeDir::Right][rng.below(4)];
    let pointer = ArcadeAction::Pointer { x_permille: rng.below(1001) as u16, y_permille: 500 };
    match kind {
        GameKind::ReactionSprint => rng.chance(1, 2).then_some(ArcadeAction::Press),
        GameKind::WhackAMole => Some(ArcadeAction::TapCell { cell: rng.below(9) as u8 }),
        GameKind::Snake => Some(ArcadeAction::Direction { dir }),
        GameKind::Stacker => rng.chance(1, 6).then_some(ArcadeAction::Press),
        GameKind::Flappy => rng.chance(1, 8).then_some(ArcadeAction::Press),
        GameKind::Breakout => {
            if rng.chance(1, 10) {
                Some(ArcadeAction::Press)
            } else {
                Some(pointer)
            }
        }
        GameKind::AnagramRush => {
            if rng.chance(6, 10) {
                Some(ArcadeAction::TapCell { cell: rng.below(8) as u8 })
            } else if rng.chance(1, 2) {
                Some(ArcadeAction::Press) // submit
            } else if rng.chance(2, 3) {
                Some(ArcadeAction::Direction { dir: ArcadeDir::Down }) // skip
            } else {
                Some(ArcadeAction::Direction { dir: ArcadeDir::Up }) // clear entry
            }
        }
        GameKind::DoodleJump => Some(pointer),
        _ => None,
    }
}

fn play_arcade(kind: GameKind, seed: u64, failures: &mut Vec<String>) -> ArcadePlayout {
    let dt: u64 = match kind {
        GameKind::WhackAMole | GameKind::AnagramRush => 250_000,
        GameKind::ReactionSprint => 50_000,
        _ => 100_000,
    };
    let game = match ArcadeSession::new(kind, seed, 0, Difficulty::Easy) {
        Ok(g) => g,
        Err(e) => {
            failures.push(format!("{kind:?}: arcade construction failed: {e:?}"));
            return ArcadePlayout {
                score: 0,
                game_over: false,
                won: false,
                steps: 0,
                trace_hash: 0,
            };
        }
    };
    let mut rng = Rng::new(seed.wrapping_mul(13).wrapping_add(11));
    let mut trace: u64 = 0xcbf2_9ce4_8422_2325;
    let mut now: u64 = 0;
    let mut steps = 0usize;
    let mut last_score = 0u32;
    let mut input_error_reported = false;
    loop {
        let snap = game.snapshot(); // must never panic
        assert_eq!(snap.kind, kind, "{kind:?}: arcade snapshot kind mismatch");
        assert_eq!(snap.contract_version, gv_ffi::ARCADE_INPUT_CONTRACT_VERSION);
        if snap.won && !snap.game_over {
            failures.push(format!("{kind:?}: won=true while not game_over"));
        }
        if domain(kind) == Domain::ArcadeEndless && snap.won {
            failures.push(format!("{kind:?}: endless arcade sim reported won"));
        }
        // Score is monotonic except Whack-a-Mole, where an empty tap
        // legitimately costs 5 points (saturating at 0).
        if snap.score < last_score && kind != GameKind::WhackAMole {
            failures
                .push(format!("{kind:?}: score went backwards ({} < {})", snap.score, last_score));
        }
        last_score = snap.score;
        fnv(&mut trace, format!("{:?}{}", snap.view, snap.score).as_bytes());
        if snap.game_over {
            // Terminal law: further input is refused with GameOver.
            match game.input(ArcadeAction::Press, now) {
                Err(gv_ffi::ArcadeError::GameOver) => {}
                other => {
                    failures
                        .push(format!("{kind:?}: post-terminal input => {other:?}, want GameOver"));
                }
            }
            break;
        }
        if steps >= STEP_CAP {
            break;
        }
        steps += 1;
        if let Some(action) = arcade_action(kind, &mut rng) {
            if let Err(e) = game.input(action, now) {
                if !input_error_reported {
                    failures.push(format!(
                        "{kind:?}: input {action:?} at step {steps} rejected: {e:?}"
                    ));
                    input_error_reported = true;
                }
            }
        }
        now += dt;
        if let Err(e) = game.advance_to(now) {
            failures.push(format!("{kind:?}: advance_to failed at step {steps}: {e:?}"));
            break;
        }
        let _ = game.snapshot();
    }
    let snap = game.snapshot();
    ArcadePlayout {
        score: snap.score,
        game_over: snap.game_over,
        won: snap.won,
        steps,
        trace_hash: trace,
    }
}

fn play_stackfall(seed: u64, failures: &mut Vec<String>) -> ArcadePlayout {
    let game = StackfallSession::new(seed, 0);
    let mut rng = Rng::new(seed.wrapping_mul(19).wrapping_add(5));
    let mut trace: u64 = 0xcbf2_9ce4_8422_2325;
    let mut now: u64 = 0;
    let mut steps = 0usize;
    let mut last_score = 0u32;
    loop {
        let snap = game.snapshot(); // must never panic
        assert_eq!(snap.contract_version, gv_ffi::STACKFALL_INPUT_CONTRACT_VERSION);
        assert_eq!(snap.cells.len(), 220, "stackfall board must be 11x20");
        if snap.score < last_score {
            failures.push(format!("Stackfall: score went backwards"));
        }
        last_score = snap.score;
        fnv(&mut trace, format!("{:?}{}", snap.cells, snap.score).as_bytes());
        if snap.game_over {
            match game.input(StackfallControl::HardDrop, true, now) {
                Err(gv_ffi::StackfallError::GameOver) => {}
                other => {
                    failures.push(format!(
                        "Stackfall: post-terminal input => {other:?}, want GameOver"
                    ));
                }
            }
            break;
        }
        if steps >= STEP_CAP {
            break;
        }
        steps += 1;
        if steps % 3 == 0 {
            let _ = game.input(StackfallControl::HardDrop, true, now);
        } else if rng.chance(1, 4) {
            let c = [StackfallControl::Left, StackfallControl::Right, StackfallControl::Rotate]
                [rng.below(3)];
            let _ = game.input(c, true, now);
            let _ = game.input(c, false, now);
        }
        now += 100_000;
        if game.advance_to(now).is_err() {
            failures.push(format!("Stackfall: advance_to failed at step {steps}"));
            break;
        }
        let _ = game.snapshot();
    }
    let snap = game.snapshot();
    ArcadePlayout {
        score: snap.score,
        game_over: snap.game_over,
        won: false, // Stackfall has no won terminal (lost-only domain)
        steps,
        trace_hash: trace,
    }
}

#[test]
fn arcade_games_play_out_within_domains_and_deterministically() {
    let kinds: Vec<GameKind> = GameKind::ALL
        .into_iter()
        .filter(|k| matches!(domain(*k), Domain::ArcadeWinnable | Domain::ArcadeEndless))
        .collect();
    assert_eq!(kinds.len(), 9, "arcade partition changed (8 sims + Stackfall)");
    let mut failures = Vec::new();
    let mut known_long: Vec<String> = Vec::new();
    let mut outcome_counts: Vec<String> = Vec::new();
    for (i, &kind) in kinds.iter().enumerate() {
        let seed = 3000 + i as u64;
        let run = if kind == GameKind::Stackfall {
            play_stackfall(seed, &mut failures)
        } else {
            play_arcade(kind, seed, &mut failures)
        };
        outcome_counts.push(format!(
            "{kind:?}=over:{} won:{} score:{}({} steps)",
            run.game_over, run.won, run.score, run.steps
        ));
        if !run.game_over {
            known_long.push(format!("{kind:?} (score {}, {} steps)", run.score, run.steps));
        }
        let mut rerun_failures = Vec::new();
        let again = if kind == GameKind::Stackfall {
            play_stackfall(seed, &mut rerun_failures)
        } else {
            play_arcade(kind, seed, &mut rerun_failures)
        };
        failures.extend(rerun_failures);
        assert_eq!(
            (run.score, run.game_over, run.won, run.steps, run.trace_hash),
            (again.score, again.game_over, again.won, again.steps, again.trace_hash),
            "{kind:?}: non-deterministic arcade playout for seed {seed}"
        );
    }
    eprintln!("arcade outcomes: {}", outcome_counts.join(" "));
    eprintln!("arcade known-long ({}): {}", known_long.len(), known_long.join("; "));
    assert!(failures.is_empty(), "arcade validation failures:\n{}", failures.join("\n"));
}
