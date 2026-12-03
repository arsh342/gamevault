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

## Ownership during M1 (parallel agents share one working tree)
| Area | Owner |
|---|---|
| `games/four_in_a_row.rs`, `games/checkers.rs`, `games/dots_boxes.rs`, additions to `ai.rs` | core agent A (board games) |
| `games/memory.rs`, `games/minesweeper.rs`, `games/sudoku.rs`, `games/word_search.rs`, `puzzle.rs` | core agent B (puzzles) |
| everything else in `crates/`, `scripts/`, `design/`, `docs/` | lead |
| `apple/` | Apple agent |
| `android/` | Android agent |

Only edit files you own. If you need a change elsewhere, describe it in your final report. Don't commit; the lead reviews and commits.
