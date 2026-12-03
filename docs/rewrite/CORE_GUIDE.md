# Rust core conventions (read this before changing `crates/`)

## Crates
- **`game_core`:** rules, AI and puzzle generation.
  - Pure and deterministic: no I/O, no async, no `unsafe` (`#![forbid(unsafe_code)]`), no clocks.
  - Used by the apps (through `gv_ffi`) and by the online server.
- **`gv_client`:** saved settings and stats, and the import of old-app data. Online networking comes later.
- **`gv_ffi`:** the UniFFI interface (pinned to `=0.32.2`), owned by the lead.
  - Game modules don't edit it. The lead wires new games into it.
  - Apps rebuild the bindings with `scripts/build-apple.sh` / `scripts/build-android.sh` (`PROFILE=dev` for fast builds).

## Game ids
Stable forever: they key saved stats, colours in `design/tokens.json`, and the network protocol.

| Game | Id |
|---|---|
| Tic Tac Toe | `tictactoe` |
| Four in a Row | `fourinarow` |
| Ludo | `ludo` |
| Checkers | `checkers` |
| Memory Match | `memory` |
| Chess | `chess` |
| Dots & Boxes | `dotsboxes` |
| Sudoku | `sudoku` |
| Stackfall | `stackfall` |
| WordHunch | `wordhunch` |
| Minesweeper | `minesweeper` |
| Word Search | `wordsearch` |

## Turn-based games
- **Implement `Rules`** (`src/rules.rs`): small `Clone` state, `legal_moves`, `apply`, `outcome`, and `encode_move`/`decode_move` (a `u32` code, which may be an index into the sorted legal-move list).
- **Implement `session::AiPlayer`** (`choose_move(difficulty, rng)`). `Session` provides seats, undo, restart and AI scheduling.
- **Search:**
  - `ai::negamax_best_moves` is a plain alpha-beta negamax.
  - Faster games add their own move ordering, iterative deepening and a transposition table (a cache of positions already searched).
  - The AI must respect the time budgets in PLAN.md §8. It runs on a background thread, but never searches unbounded.
- **Difficulty:** Easy, Medium and Hard must feel clearly different. Hard should be as strong as the budget allows.
- **Randomness:** every random choice uses the `GameRng` passed in (ChaCha8). Never use `rand::rng()` or the system clock.

## Single-player puzzles
- **Shape:** one struct per game, built with `new(config, seed)`. Actions return `Result`.
- **State:** includes everything the UI draws (cells, counts, found words, and so on).
- **Time:** passed in explicitly as `now_ms` (a monotonic millisecond counter from the app), for example in `start(now_ms)`, `pause(now_ms)` and `elapsed_ms(now_ms)`. The core never reads a clock.
- **Result:** when a puzzle ends, expose a result struct (won or lost, `elapsed_ms`, moves, hints used) so the FFI layer can record stats.
- **Shared helpers:** these go in `src/puzzle.rs`.
- **Daily puzzles:** use the seed the caller passes in (the app derives it from the date).

## rand 0.10 notes
- The `Rng` trait is now `RngExt`: use `use rand::RngExt;`, then `rng.random_range(a..b)` and `rng.random::<T>()`.
- For shuffles: `use rand::seq::SliceRandom;` then `slice.shuffle(rng)`.
- Seeding: `rand::SeedableRng` + `rand_chacha::ChaCha8Rng` (see `src/rng.rs`).

## Quality bar for every game
- **Tests:**
  - Unit tests for every rule in PARITY.md for that game.
  - A test for every **BUG** listed there, proving it's fixed.
  - Property tests (proptest), e.g. "every legal move keeps the state valid" and "replaying the move log gives the same state".
  - AI sanity checks, e.g. Hard beats Easy over a set of seeded games, and the AI never plays an illegal move.
- **Benchmarks:** criterion in `crates/game_core/benches/` for AI search and puzzle generation. Results must fit the budgets in PLAN.md §8 in release mode.
- **Clippy:** `cargo clippy --workspace --all-targets` is clean, and `cargo fmt` has been run.
- **Docs:** comments explain rules and move encoding for the people building the UI.
- **Dependencies:** none beyond those already in `Cargo.toml` without asking the lead.

## FFI surface (for the app developers)
Everything is in `crates/gv_ffi`; the doc comments there are the reference. Rule of thumb: the UI draws snapshots and sends codes or actions. Rules, results and stats are decided in Rust.

- **Catalog:**
  - `game_catalog()` lists 8 games in Home order: Tic Tac Toe, Four in a Row, Checkers, Dots & Boxes, Sudoku, Minesweeper, Memory Match, Word Search.
  - `GameKind::is_puzzle` tells which session object a game uses.
  - `puzzle_levels(kind) -> [PuzzleLevel]` gives Easy/Medium/Hard, plus Expert for Sudoku. It's empty for turn-based games.
- **`GameSession` (turn-based games):** unchanged for Tic Tac Toe.
  - `with_options(kind, seats, seed, BoardOptions { rows, cols }, store)` sets the Dots & Boxes size (3–6 each, default 4).
  - New `BoardView` variants:
    - `FourInARow`: 42 cells, index `row*7+col` with row 0 at the bottom; `winning_cells`; and `last_row` for the drop animation.
    - `Checkers`: 32 `CheckerSquare`s, `must_capture`, every legal move as `CheckersMoveView { code, path, captured, crowns }`, and the last move's path and captures. To build a multi-jump tap by tap, filter `moves` by path prefix.
    - `DotsBoxes`: line and box owners (−1 means none), scores, and `last_completed`.
  - Square and line numbering is documented on each variant.
- **`PuzzleSession` (Sudoku, Minesweeper, Memory Match, Word Search):**
  - **Create it** with `new(kind, level, mode, seed, store)`. `with_options` adds `PuzzleOptions { no_guess, question_marks, word_theme }`. `PuzzleMode::TwoPlayer` is for Memory only.
  - **Threading:** building a puzzle (`new`, `with_options`, `restart`) can take tens of ms for Sudoku Hard/Expert, so call those off the main thread. The first Minesweeper reveal with `no_guess` is slow too.
  - **Methods:**
    - `snapshot(now_ms)`
    - `act(PuzzleAction, now_ms)`
    - `start`, `pause`, `resume` (each takes `now_ms`)
    - `restart(seed, now_ms)`
    - `resolve_mismatch(now_ms)` (Memory: call it ~800 ms after a `MemoryMismatch`)
  - **Snapshot contents:** status (Ready/Playing/Paused/Won/Lost), `elapsed_ms` (paused time never counts), moves, hints, mistakes, revision, the action's `outcome` (drives sound and haptics; `NoAction` from `snapshot`) and a `PuzzleView` per game.
- **Stats:** recorded once per finished game.
  - Turn-based games use the buckets `ai:<difficulty>` or `local`.
  - Puzzles use the level id, or `local` for two-player Memory.
  - Puzzle wins also offer the best time; solo Memory wins also offer the fewest moves.
  - Both session objects have `last_record() -> RecordUpdate` (bucket, streak before and after, new best time or fewest moves) for the result card.
  - `VaultStore::all_stats()` returns every game's buckets in catalog order.
- **Old data:** the 7 newly ported games' keys are converted as PARITY.md describes. Conversions still pending run when the store opens.

## Ownership during M1 (parallel agents share one working tree)
| Area | Owner |
|---|---|
| `games/four_in_a_row.rs`, `games/checkers.rs`, `games/dots_boxes.rs`, additions to `ai.rs` | core agent A (board games) |
| `games/memory.rs`, `games/minesweeper.rs`, `games/sudoku.rs`, `games/word_search.rs`, `puzzle.rs` | core agent B (puzzles) |
| everything else in `crates/`, `scripts/`, `design/`, `docs/` | lead |
| `apple/` | Apple agent |
| `android/` | Android agent |

Only edit files you own. If you need a change elsewhere, describe it in your final report. Don't commit; the lead reviews and commits.
