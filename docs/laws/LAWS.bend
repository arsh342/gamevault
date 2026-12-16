# LAWS.bend — GameVault invariants formalised as executable spec.
# The Rust core is the implementation; these laws pin the intended semantics
# of the P0 bug fixes (2026-12-09) in ambiguity-free form. Mirrored by Rust
# unit tests in crates/game_core. Human-owned: edit laws, not proofs.

import Base

# --- Spec models (each mirrors one Rust core predicate) ---

# Chess pawn captures: a diagonal capture exists iff the diagonal square holds
# an opponent (or is the en-passant target), regardless of whether the square
# directly ahead is occupied. Mirrors pawn_moves() in chess.rs after the fix:
# captures are generated outside the forward-empty branch.
def pawnCaptures(fwdBlocked: Bool, diagOccupied: Bool) -> Bool:
  match diagOccupied:
    case True{}:
      True{}
    case False{}:
      False{}

# Ludo home column: a pawn at offset k (0 = first home-column cell) may move
# `r` steps iff k + r <= 4 (cell 52+k+r never overshoots home at offset 4/56).
# Mirrors legal_moves_for_roll() in ludo.rs after the fix.
def homeLegal(k: Nat, r: Nat) -> Bool:
  Nat.is_le(Nat.add(k, r), 4n)

# Ludo two-player starts are opposite (1 and 27), as in the legacy RN app.
def ludoStart2P(seat: Nat) -> Nat:
  match seat:
    case 0n:
      1n
    case 1n+p:
      match p:
        case 0n:
          27n
        case 1n+q:
          0n

# Seat count for session construction: max(min_players, seat label count).
# WordHunch is solo (min 1, no labels) and must yield exactly 1 seat.
def seatCount(minPlayers: Nat, labels: Nat) -> Nat:
  Nat.max(minPlayers, labels)

# Stackfall lock-delay resets are capped at 15 per landed piece.
def cappedResets(n: Nat) -> Nat:
  Nat.min(n, 15n)

# --- Laws ---

# LAW: pawn captures never depend on the square ahead being blocked.
law chess_captures_ignore_blocked_ahead:
  for fwd: Bool
  for diag: Bool
  {pawnCaptures(fwd, diag) == diag : Bool}

# LAW: the first home-column step (52 -> 53 on a roll of 1) is legal.
law ludo_home_column_first_step_legal:
  {homeLegal(0n, 1n) == True{} : Bool}

# LAW: the exact finishing step from the last home-column cell is legal.
law ludo_home_column_exact_finish_legal:
  {homeLegal(3n, 1n) == True{} : Bool}

# LAW: overshooting home from the last home-column cell is illegal.
law ludo_home_column_overshoot_illegal:
  {homeLegal(3n, 2n) == False{} : Bool}

# LAW: in two-player Ludo the second seat starts opposite (square 27).
law ludo_two_player_second_start_is_27:
  {ludoStart2P(1n) == 27n : Nat}

# LAW: a solo game with no seat labels gets exactly one seat.
law seat_count_solo_wordhunch_is_one:
  {seatCount(1n, 0n) == 1n : Nat}

# LAW: lock-delay resets never exceed the cap of 15.
law lock_resets_capped_at_15:
  {cappedResets(100n) == 15n : Nat}

# LAW: resets below the cap pass through unchanged.
law lock_resets_below_cap_pass_through:
  {cappedResets(3n) == 3n : Nat}

# --- All-games coverage ---
# The 68 catalog games (crates/gv_ffi/src/catalog.rs GameKind::ALL) split
# by runner: GameSession (54 turn-based: 23 multi-seat + 31 solo),
# PuzzleSession (5 puzzles) and the real-time arcade sessions (8
# ArcadeSession sims + StackfallSession). The laws below pin, per class,
# the seat count and the outcome domain; the terminal-state and
# deterministic-replay laws then apply to every class. Mirrored by the
# all-games validation tests in crates/gv_ffi/tests/.

# --- Seat counts per catalog class ---
# seatCount above is max(min_players, seat label count) from the catalog
# info. The solo case (1, 0) -> 1 is seat_count_solo_wordhunch_is_one
# above; it covers all 44 solo catalog entries (40 solo-seat turn/arcade
# kinds plus Sudoku, Minesweeper, WordSearch and Crossword).

# LAW: the 22 fixed two-seat games get exactly two seats. They are
# TicTacToe, FourInARow, Checkers, DotsBoxes, Chess, Reversi, Gomoku,
# Mancala, Pig, NineMensMorris, Backgammon, UltimateTicTacToe, Farkle,
# GoFish, CrazyEights, LiarsDice, Dominoes, DicePoker, Battleship,
# GinRummy, Quoridor and Onitama (each min 2, two seat labels).
law seat_count_two_seat_games_is_two:
  {seatCount(2n, 2n) == 2n : Nat}

# LAW: Ludo's catalog entry has four seat labels, so the full-table
# default is four seats; a session may still be built with 2 to 4 seats
# (the build_session range check in gv_ffi), seat 0 still moving first.
law seat_count_ludo_catalog_is_four:
  {seatCount(2n, 4n) == 4n : Nat}

# LAW: Memory is the only puzzle with seat labels (Player 1/Player 2,
# min 1): its catalog capacity is two seats. A solo PuzzleSession still
# plays one player; two-player mode uses both labels.
law seat_count_memory_catalog_labels_are_two:
  {seatCount(1n, 2n) == 2n : Nat}

# --- Seat validity of Won/Lost outcomes ---
# game_core::Outcome::Won(seat)/Lost(seat) must name a seat that exists:
# seat < seats. Modelled as seat + 1 <= seats.

def seatInRange(seat: Nat, seats: Nat) -> Bool:
  Nat.is_le(Nat.add(seat, 1n), seats)

# LAW: in every solo class (solo turn games, puzzles, arcade sims) the
# only seat a terminal outcome can name is seat 0.
law solo_seat_zero_is_in_range:
  {seatInRange(0n, 1n) == True{} : Bool}

# LAW: a solo game can never report seat 1 (or higher) as Won/Lost.
law solo_seat_one_is_out_of_range:
  {seatInRange(1n, 1n) == False{} : Bool}

# LAW: the second seat is in range for the 22 two-seat games.
law two_seat_second_seat_is_in_range:
  {seatInRange(1n, 2n) == True{} : Bool}

# LAW: no two-seat game can report a third seat.
law two_seat_seat_two_is_out_of_range:
  {seatInRange(2n, 2n) == False{} : Bool}

# LAW: the fourth seat is in range at a full Ludo table.
law ludo_fourth_seat_is_in_range:
  {seatInRange(3n, 4n) == True{} : Bool}

# LAW: even Ludo has no fifth seat.
law ludo_seat_four_is_out_of_range:
  {seatInRange(4n, 4n) == False{} : Bool}

# --- Outcome domains ---
# Outcome tags mirror game_core::Outcome (and PuzzleStatus / the arcade
# (game_over, won) pair): 0 ongoing, 1 won, 2 lost, 3 draw. Each def is
# the allowed-tag predicate of one outcome class; tags >= 4 are closed
# out by construction (see the representative laws below).

def twoSeatDrawOutcomeOk(tag: Nat) -> Bool:
  match tag:
    case 0n:
      True{}
    case 1n:
      True{}
    case 2n:
      False{}
    case 3n+p:
      match p:
        case 0n:
          True{}
        case 1n+q:
          False{}

def multiSeatNoDrawOutcomeOk(tag: Nat) -> Bool:
  match tag:
    case 0n:
      True{}
    case 1n:
      True{}
    case 2n+p:
      False{}

def soloWonLostOutcomeOk(tag: Nat) -> Bool:
  match tag:
    case 0n:
      True{}
    case 1n:
      True{}
    case 2n:
      True{}
    case 3n+p:
      False{}

def soloWonOnlyOutcomeOk(tag: Nat) -> Bool:
  match tag:
    case 0n:
      True{}
    case 1n:
      True{}
    case 2n+p:
      False{}

def soloLostOnlyOutcomeOk(tag: Nat) -> Bool:
  match tag:
    case 0n:
      True{}
    case 1n:
      False{}
    case 2n:
      True{}
    case 3n+p:
      False{}

def soloWonLostDrawOutcomeOk(tag: Nat) -> Bool:
  match tag:
    case 0n:
      True{}
    case 1n:
      True{}
    case 2n:
      True{}
    case 3n:
      True{}
    case 4n+p:
      False{}

# Arcade sims expose (game_over, won) instead of an Outcome; this is the
# tag encoding of that pair (not-over dominates, as in ArcadeSnapshot).
def arcadeOutcomeTag(gameOver: Bool, won: Bool) -> Nat:
  match gameOver:
    case False{}:
      0n
    case True{}:
      match won:
        case True{}:
          1n
        case False{}:
          2n

# Class A — multi-seat games that can draw (13): TicTacToe, FourInARow,
# Checkers, DotsBoxes, Chess, Reversi, Gomoku, Mancala,
# UltimateTicTacToe, GoFish, CrazyEights, LiarsDice, Dominoes.
# Their outcome() returns Won/Draw/Ongoing and never Lost.

# LAW: class A games start and stay ongoing.
law two_seat_draw_class_allows_ongoing:
  {twoSeatDrawOutcomeOk(0n) == True{} : Bool}

# LAW: class A games can be won by either seat.
law two_seat_draw_class_allows_won:
  {twoSeatDrawOutcomeOk(1n) == True{} : Bool}

# LAW: class A games have no Lost outcome; a loss is Won(opponent).
law two_seat_draw_class_forbids_lost:
  {twoSeatDrawOutcomeOk(2n) == False{} : Bool}

# LAW: class A games can be drawn.
law two_seat_draw_class_allows_draw:
  {twoSeatDrawOutcomeOk(3n) == True{} : Bool}

# LAW: the outcome domain is closed — tag 4 is not an outcome.
law two_seat_draw_class_forbids_unknown_tag:
  {twoSeatDrawOutcomeOk(4n) == False{} : Bool}

# Class B — multi-seat games with no draw (10): Pig, NineMensMorris,
# Backgammon, Farkle, DicePoker, Battleship, GinRummy, Quoridor, Onitama
# (two seats) and Ludo (2–4 seats). Their outcome() returns Won/Ongoing.

# LAW: class B games start and stay ongoing.
law multi_seat_no_draw_class_allows_ongoing:
  {multiSeatNoDrawOutcomeOk(0n) == True{} : Bool}

# LAW: class B games are decided by a win.
law multi_seat_no_draw_class_allows_won:
  {multiSeatNoDrawOutcomeOk(1n) == True{} : Bool}

# LAW: class B games have no Lost outcome.
law multi_seat_no_draw_class_forbids_lost:
  {multiSeatNoDrawOutcomeOk(2n) == False{} : Bool}

# LAW: class B games cannot be drawn (even a full Ludo board is played
# out: Ludo's outcome is Won(finishing order's first)).
law multi_seat_no_draw_class_forbids_draw:
  {multiSeatNoDrawOutcomeOk(3n) == False{} : Bool}

# Class C — solo games that can be won or lost (15 GameSession solos):
# Tiles2048, WordHunch, Hangman, PegSolitaire, WordScramble, WordLadder,
# Mastermind, Simon, NumberGuess, HigherOrLower, TriPeaks, Connections,
# WaterSort, Match3Swap, MahjongSolitaire. The same domain covers the
# Sudoku, Minesweeper and Crossword puzzles (PuzzleStatus Won/Lost) and
# the winnable arcade sims via arcadeOutcomeTag (AnagramRush, Breakout,
# ReactionSprint, Snake, Stacker, WhackAMole).

# LAW: class C games start and stay ongoing.
law solo_won_lost_class_allows_ongoing:
  {soloWonLostOutcomeOk(0n) == True{} : Bool}

# LAW: class C games can be won (seat 0).
law solo_won_lost_class_allows_won:
  {soloWonLostOutcomeOk(1n) == True{} : Bool}

# LAW: class C games can be lost (seat 0).
law solo_won_lost_class_allows_lost:
  {soloWonLostOutcomeOk(2n) == True{} : Bool}

# LAW: class C games cannot be drawn (Blackjack below excepted).
law solo_won_lost_class_forbids_draw:
  {soloWonLostOutcomeOk(3n) == False{} : Bool}

# Class D — solo games that can only be won (12 GameSession solos):
# Hanoi, Nonogram, LightsOut, FifteenPuzzle, Flow, Yahtzee, SetGame,
# Klondike, FreeCell, Sokoban, Tangram, SpellingBee. The same domain
# covers the WordSearch and Memory puzzles, whose status is never Lost
# (Memory's two-player winner/draw is decided by scores in its result,
# while its terminal status is Won).

# LAW: class D games start and stay ongoing.
law solo_won_only_class_allows_ongoing:
  {soloWonOnlyOutcomeOk(0n) == True{} : Bool}

# LAW: class D games can be won (seat 0) — the only terminal outcome.
law solo_won_only_class_allows_won:
  {soloWonOnlyOutcomeOk(1n) == True{} : Bool}

# LAW: class D games have no Lost outcome; an unsolved board is ongoing,
# not lost.
law solo_won_only_class_forbids_lost:
  {soloWonOnlyOutcomeOk(2n) == False{} : Bool}

# LAW: class D games cannot be drawn.
law solo_won_only_class_forbids_draw:
  {soloWonOnlyOutcomeOk(3n) == False{} : Bool}

# Class E — solo games that can only be lost (3 GameSession solos):
# BlockBlast, VideoPoker, EmojiGuess. The same domain covers the endless
# arcade sims Flappy, DoodleJump and Stackfall, whose won() is always
# false (Stackfall has no won terminal at all): the run ends only lost.

# LAW: class E games start and stay ongoing.
law solo_lost_only_class_allows_ongoing:
  {soloLostOnlyOutcomeOk(0n) == True{} : Bool}

# LAW: class E games are never won (EmojiGuess states this explicitly).
law solo_lost_only_class_forbids_won:
  {soloLostOnlyOutcomeOk(1n) == False{} : Bool}

# LAW: class E games end lost (seat 0).
law solo_lost_only_class_allows_lost:
  {soloLostOnlyOutcomeOk(2n) == True{} : Bool}

# LAW: class E games cannot be drawn.
law solo_lost_only_class_forbids_draw:
  {soloLostOnlyOutcomeOk(3n) == False{} : Bool}

# Class F — Blackjack, the only solo game with a draw: equal totals are
# a push (Outcome::Draw), between its Won(0) and Lost(0) terminals.

# LAW: Blackjack starts and stays ongoing.
law blackjack_allows_ongoing:
  {soloWonLostDrawOutcomeOk(0n) == True{} : Bool}

# LAW: Blackjack can be won (seat 0).
law blackjack_allows_won:
  {soloWonLostDrawOutcomeOk(1n) == True{} : Bool}

# LAW: Blackjack can be lost (seat 0).
law blackjack_allows_lost:
  {soloWonLostDrawOutcomeOk(2n) == True{} : Bool}

# LAW: Blackjack alone among solo games can draw (a push).
law blackjack_allows_draw_push:
  {soloWonLostDrawOutcomeOk(3n) == True{} : Bool}

# LAW: Blackjack's domain is closed too — tag 4 is not an outcome.
law blackjack_forbids_unknown_tag:
  {soloWonLostDrawOutcomeOk(4n) == False{} : Bool}

# LAW: an arcade run that is not over is ongoing, whatever won() says.
law arcade_running_game_is_ongoing_tag:
  {arcadeOutcomeTag(False{}, True{}) == 0n : Nat}

# LAW: a finished won arcade run encodes as Won.
law arcade_finished_won_game_is_won_tag:
  {arcadeOutcomeTag(True{}, True{}) == 1n : Nat}

# LAW: a finished unwon arcade run encodes as Lost.
law arcade_finished_unwon_game_is_lost_tag:
  {arcadeOutcomeTag(True{}, False{}) == 2n : Nat}

# --- Terminal state (every class) ---
# Mirrors Rules::is_legal's default in game_core (a finished game
# accepts no move) and the FFI snapshots (legal moves are only listed
# while ongoing; puzzle/arcade actions after the end are GameOver).

def acceptsMove(isOver: Bool, listedLegal: Bool) -> Bool:
  match isOver:
    case True{}:
      False{}
    case False{}:
      listedLegal

def legalMovesShown(isOver: Bool, listedCount: Nat) -> Nat:
  match isOver:
    case True{}:
      0n
    case False{}:
      listedCount

# LAW: a finished game rejects every move, listed or not.
law terminal_game_rejects_every_move:
  for listed: Bool
  {acceptsMove(True{}, listed) == False{} : Bool}

# LAW: an ongoing game accepts exactly the listed legal moves.
law ongoing_game_accepts_exactly_listed_moves:
  for listed: Bool
  {acceptsMove(False{}, listed) == listed : Bool}

# LAW: a finished game's snapshot lists no legal moves.
law terminal_game_shows_no_legal_moves:
  for count: Nat
  {legalMovesShown(True{}, count) == 0n : Nat}

# LAW: an ongoing game's snapshot lists every legal move.
law ongoing_game_shows_listed_move_count:
  for count: Nat
  {legalMovesShown(False{}, count) == count : Nat}

# --- Deterministic replay (every turn-based class) ---
# Session::rebuild in game_core clones the initial state and applies
# the recorded history in order; the initial state itself is a pure
# function of the session seed (and the restart counter). The step is
# abstracted as addition on codes — the claim pinned here is only that
# the result is a function of (initial state, move log): no hidden
# inputs. The same holds for seeded puzzle boards and arcade sims.

def replayStep(state: Nat, code: Nat) -> Nat:
  Nat.add(state, code)

def replayAll(moves: List<Nat>, state: Nat) -> Nat:
  match moves:
    case Nil{}:
      state
    case Con{head, tail}:
      replayAll(tail, replayStep(state, head))

# LAW: replaying the same initial state with the same move log always
# reaches the same state.
law deterministic_replay_same_inputs_same_result:
  for state: Nat
  for moves: List<Nat>
  {replayAll(moves, state) == replayAll(moves, state) : Nat}

# LAW: an empty move log leaves the initial state untouched.
law replay_empty_log_keeps_initial_state:
  for state: Nat
  {replayAll(Nil{}, state) == state : Nat}

# LAW: every recorded code is applied as the fold reaches it.
law replay_log_accumulates_each_step:
  {replayAll([3n, 4n], 0n) == 7n : Nat}

# --- Playout budget ---
# The step cap used by the all-games validation playouts (random legal
# moves, bounded at 500 steps per game), in the cappedResets idiom.

def cappedPlayoutSteps(n: Nat) -> Nat:
  Nat.min(n, 500n)

# LAW: a validation playout never exceeds 500 steps.
law playout_steps_capped_at_500:
  {cappedPlayoutSteps(10000n) == 500n : Nat}

# LAW: playouts at or below the cap pass through unchanged.
law playout_steps_below_cap_pass_through:
  {cappedPlayoutSteps(250n) == 250n : Nat}
