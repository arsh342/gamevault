# GameVault 4.0: native rewrite plan

Status: **approved 2026-12-03, with the owner's decisions recorded in §11.** Written 2026-12-03 on branch `rewrite/flutter-rust` (it will be renamed `rewrite/native`).
Companion document: [PARITY.md](PARITY.md) lists every feature of the old app that we keep and every bug we must fix.

## 1. Goals

1. **Remove React Native and Expo completely.** Ship native apps:
   - **Phase 1:** iOS, iPadOS and macOS, written in Swift; Android, written in Kotlin.
   - **Phase 2:** Windows and Linux.
2. **Very fast.** All game logic and AI run in Rust, and every screen is drawn natively. The performance budgets are in §8.
3. **Online multiplayer,** run by a Rust server that uses the **same Rust game library** as the apps, so the rules are written exactly once.
4. **More games** (§5), a **better UI** (§7), and a **real game loop** for the falling-block game (§4.4).
5. **No ads for now.** AdMob and tracking prompts are removed. Ads can be added back later as a separate module.
6. **Keep current users.** The rewrite ships as an update: same app IDs, same signing key, and old scores imported once.

## 2. Architecture

```
                    ┌──────────────────────── crates/ (Rust) ───────────────────────┐
                    │  game_core     rules, AI, puzzle makers, game loops, daily     │
                    │                seeds; network message types (no async, no     │
                    │                I/O, no unsafe code)                            │
                    │  gv_client     saves, stats, settings, old-data import,        │
                    │                online connection (tokio + WebSocket)           │
                    │  gv_ffi        UniFFI export layer (staticlib + cdylib)        │
                    │  server        axum + tokio + Postgres; uses game_core to      │
                    │                check every online move                         │
                    └───────────────────────────────────────────────────────────────┘
                        ▲ UniFFI Swift        ▲ UniFFI Kotlin      ▲ C# (phase 2)  ▲ direct (phase 2)
   apple/ SwiftUI app (iOS, iPadOS, macOS)   android/ Compose app  windows/ WinUI 3  linux/ GTK4 (Rust)
```

**The main rule: the apps only display and take input.**
- Everything that decides an outcome lives in Rust: rules, AI, timers, scoring, stats, saving, networking and the falling-block simulation.
- Each native app draws the state Rust gives it and passes player input back. That keeps the four UIs thin and keeps behaviour identical everywhere.

### 2.1 Repository layout (target)
```
Cargo.toml                 workspace
crates/game_core/          crates/gv_client/   crates/gv_ffi/   crates/server/
apple/GameVault.xcodeproj  apple/Packages/GameCore/ (XCFramework + generated Swift)
android/                   Gradle project, :app module, jniLibs built by cargo-ndk
design/tokens.json         shared colours, type and spacing, generated into Swift and Kotlin
scripts/                   build-apple.sh, build-android.sh, gen-tokens, gen-bindings
docs/rewrite/              PLAN.md, PARITY.md, ADRs (short notes recording each design decision)
legacy/rn/                 old React Native app (moved here in M0, deleted at M5 release)
.github/workflows/         rust.yml, apple.yml, android.yml, server.yml
```

### 2.2 Toolchain, with versions checked 2026-12-03 (Context7, crates.io, Maven, NuGet)

| Area | Choice |
|---|---|
| Rust | 1.100 stable, edition 2024, `#![forbid(unsafe_code)]` in game_core |
| Bridge | **UniFFI 0.32.2, pinned**, proc macros only. The C# generator needed for Windows only supports 0.32; we move to 0.33 later |
| Apple | Xcode 27.2, Swift 6.4, SwiftUI with `@Observable`, one app for iOS, iPadOS and macOS. Minimum versions iOS/iPadOS 17 and macOS 14, the lowest that still have `@Observable` and the macOS display link the game loop needs. Rust is packaged as an XCFramework in a local Swift package |
| Android | AGP 9.5.3, Kotlin 2.5.0 (2.4.21 as fallback), Compose BOM 2026.12.00, Material 3. minSdk 24 (Android 7.0, the same as the current Play Store build, so no existing player loses updates), target and compile SDK 36 |
| Android native | cargo-ndk 4.1.2, NDK 30 (meets Play's 16 KB page-size rule), JNA 5.19.1, Gradle `Exec` tasks run before each build |
| Server | axum 0.8.9 (ws), tokio 1.54, tower-http 0.6.x, sqlx 0.9.1 with Postgres (offline mode), jsonwebtoken 12 (`rust_crypto`), dashmap 6 |
| Network messages | serde + **postcard**: compact binary, versioned. Both apps encode and decode through Rust, so the format can't drift between them |
| Random numbers | rand 0.10 + rand_chacha 0.10 (`ChaCha8Rng`, seeded the same way on every platform, which dice and shuffles need) |
| Tests | cargo test, proptest 1.12, criterion 0.8.2, XCTest/XCUITest, Compose UI tests |
| Deployment | Docker built with cargo-chef; Fly.io (one region first) + managed Postgres |
| Phase 2 | Windows: .NET 10 + WinUI 3 (Windows App SDK 2.7) + uniffi-bindgen-cs 0.12 + Win2D 1.4. Linux: gtk4 0.11.5 + libadwaita 0.9.2 + Flatpak |

## 3. Rust core design

### 3.1 Turn-based games
- **One shared interface:** every turn-based game implements a `Rules` trait:
  - `legal_moves`, `apply`, `undo`, `status`
  - `view_for(seat)`: hides cards and ships the other player can't see
  - `hash` (Zobrist), used by the AI's position cache
- **One `Session` handles everything around the game:** seats (human, AI or online), turn order, undo, history and replays, AI scheduling, results and stats.
- **AI toolkit** (written once, tuned per game):
  - For games without dice or hidden cards: negamax search with alpha-beta pruning, iterative deepening and a position cache. Difficulty is a time limit plus a search depth plus a controlled amount of randomness.
  - For dice and card games: expectimax search (it averages over random outcomes such as dice rolls) or Monte Carlo search.
  - The AI runs on a background thread with a time limit and can be cancelled, so the UI never waits on it.
- **Moves cross the bridge as small numbers,** and each game has its own typed view (a UniFFI enum).
- **Undo, replays and online checking** use the same move log.

### 3.2 Puzzle generators (solo games)
Seeded generators that guarantee each puzzle can be solved:
- Sudoku with **exactly one solution**, graded by the solving techniques it needs
- Minesweeper with a safe first tap and optional "no guessing" boards
- Word search where every word is placed
- Solitaire deals checked by a solver
- Logic puzzles

**Daily challenge:** the date sets the seed, so everyone gets the same daily puzzle.

### 3.3 Real-time games (falling-block game)
- **Rust owns time.** `advance(dt_micros)` keeps a buffer of elapsed time and steps the simulation at a fixed **240 Hz**, using whole microseconds so results are identical everywhere.
- **Input:** key-down and key-up events are timestamped and queued, so held-key repeat (DAS/ARR) and lock delay work the same at any frame rate.
- **Output per frame:** one compact snapshot (packed bytes, plus effect events such as line clears and lock flashes), so the bridge is crossed **once per frame**.

### 3.4 `gv_client`
- **Saved data:** profile, settings and per-game stats are stored as one versioned file, saved atomically in a folder the app chooses. This fixes the old bugs where scores didn't load at startup and reset didn't stick.
- **Old-data import (Android only; the iOS app was never published):** the Android app reads the old `RKStorage` SQLite database and hands raw key/value pairs to `import_legacy()`. Rust converts every known key listed in PARITY.md, once.
- **Online client:** WebSocket with automatic reconnect and resume, ping/latency tracking, and events pushed to the app through a UniFFI callback.

## 4. Games

### 4.1 Existing games (each keeps every PARITY feature, fixes every bug, and gets these upgrades)

| Game | Online | Upgrades |
|---|---|---|
| Tic Tac Toe | ✓ | Perfect AI on either side; Undo button; variants: 4×4 and Ultimate (nine boards in one) |
| Four in a Row (renamed from Connect 4) | ✓ | Bitboard solver, so Hard is near-perfect; real Medium; drop animation; AI can move first |
| Ludo | ✓ 2–4p | Names fixed; smarter AI (captures, safety); optional three-sixes rule; finishing order for every player |
| Checkers | ✓ | AI finishes its own multi-jumps; locked chains; 3 difficulties with search; draw rules |
| Chess | ✓ | Real engine: bitboards, verified by perft (a standard move-count test); promotion choice; 50-move, repetition and insufficient-material draws; clocks; PGN export |
| Dots & Boxes | ✓ | Chain and double-cross strategy for Hard |
| Memory Match | ✓ (turn-based) | Timer; themes |
| Sudoku | – | Exactly one solution; correct stats; pause hides the board; auto-removes notes; daily puzzle |
| Minesweeper | – | Chording; "?" marks; no-guess mode; daily board |
| Word Search | – | No stuck selection; drag to select; themed word lists; correct stats |
| **WordHunch** (Wordle renamed) | – | Dictionary check; new word every round; daily word; original look, see §4.3 |
| **Stackfall** (Tetris renamed) | async score race | Real game loop; original design, see §4.4 |

### 4.2 New games (ranked from the web research; sources are in the research notes)

**Wave A (solo, widest appeal, plus the daily-challenge system):**
1. **Solitaire collection:** Klondike, Spider, FreeCell. Every deal can be won; daily deal.
2. **Tile Match:** mahjong-style tile matching with original tiles and layouts.
3. **Block placement:** an 8×8 grid where you place pieces; clearly different from the falling-block game.
4. **Daily Logic Pack:** Star Battle, Binary (Takuzu), Nonogram, Bridges.

**Wave B (built for online play):**
5. **Backgammon:** dice game for 2 players; expectimax AI.
6. **Dominoes:** Draw, Block, All Fives; 2–4 players.
7. **Spades and Hearts:** one shared trick-taking engine; 4 seats, with bots filling empty ones.
8. **Reversi.**
9. **Crazy Eights:** standard 52-card deck.
10. **Yacht dice:** 1–4 players; daily seed.

**Wave C (phase 2):** Gin Rummy, Gomoku, Sea Battle, Mancala (Kalah), Nine Men's Morris, a letter-wheel word game.

**Shared Rust modules come first** (52-card deck and shuffling, trick-taking engine, dice, daily seeds). They unlock most of Waves A and B.

### 4.3 Names and look (needs your sign-off)
- **Use generic names,** never trademarked ones:
  - "Four in a Row", not Connect 4
  - "Reversi", not Othello
  - "Yacht", not Yahtzee
  - "Sea Battle", not Battleship
  - "Crazy Eights", not Uno
  - "Tile Match", not Shanghai
- **Draw our own art:** cards, tiles and board colours. Don't copy a commercial game's look.
- **Word-guess game:** currently "Wordle", which is the New York Times' game.
  - New name: **"WordHunch"** (approved). It avoids "-dle" names that would look like a copy.
  - It gets its own visual style rather than the green/yellow grid, plus variable word lengths (4–7) and a daily mode.
- **Falling-block game:** currently "Tetris", which is a trademark with a protected look.
  - New name: **"Stackfall"** (approved).
  - It gets its own art and its own twist: a mixed set of 3–5-cell pieces, an 11-wide well, and cascade combos.
- Both changes protect the apps from store takedowns.

### 4.4 Stackfall game loop on each platform
- **Apple:** an `@Observable` model driven by a display link (`CADisplayLink` on iOS; `NSView.displayLink` on macOS 14+) calls `advance(dt)` once per frame, and a SwiftUI `Canvas` draws the snapshot. Runs at 120 Hz on ProMotion screens.
- **Android:** a `withFrameNanos` loop in a `LaunchedEffect` with a Compose `Canvas`; it reads state without rebuilding the screen.
- **Phase 2:** Win2D `CanvasAnimatedControl` on Windows; a GTK tick callback with GPU drawing (`snapshot()`) on Linux.
- **Input:** touch gestures (drag, tap, flick to drop) and on-screen buttons with press/release; hardware keyboards on iPad, Mac and Android; game controllers on Apple (GameController framework) and Android.

## 5. Online multiplayer

- **Accounts:** an anonymous device account (UUID + JWT, with a refresh token stored hashed in Postgres) is created on first launch. Sign in with Apple and Google later links that same account.
- **Ways to play:**
  - **Quick match** by game and skill rating (Glicko-2).
  - **Private rooms** with a 6-character code, plus invite links (Universal Links and Android App Links).
  - **Rematch.**
- **Rooms:**
  - One tokio task runs each room. The server checks every move with `game_core`, so cheating isn't possible.
  - Dice and shuffles come from a seeded random generator on the server, and the seed is revealed after the game so it can be verified.
  - Card games send each player only their own view.
- **Connection handling:** turn timers; a 60-second window to reconnect and resume after a disconnect; bots take over seats that are left empty in 4-player games.
- **Leaderboards:** global and among friends, per game; daily-challenge leaderboards; ratings.
- **Safety:** no free-text chat, only quick emotes. That avoids moderation work and the App Store's user-content requirements. Player names pass a profanity filter. Rate limits apply.
- **Network messages:** postcard binary with a version field. The client and server share the Rust types.
- **Operations:**
  - Request tracing (`tracing`) and Prometheus metrics.
  - Graceful shutdown that drains rooms.
  - A staging environment and a production environment.
  - Fly.io in one region at first. Redis comes in only if we need more than one server instance.

## 6. Development process (agents)

- **Lead (main session):** owns the architecture, the Rust↔app interface (`gv_ffi`), code review and merges.
- **Up to 4 agents in parallel,** each on its own git worktree and branch:
  1. **Core agent(s):** port games into `game_core` in batches. Each batch needs tests against PARITY.md before it's done.
  2. **Server agent:** builds the `server` crate and the integration tests.
  3. **Apple agent:** builds the SwiftUI app.
  4. **Android agent:** builds the Compose app.
- **Every agent uses Context7** for current API docs before writing code that depends on a library.
- **Definition of done for each game:**
  - Rust tests pass, including property tests and a short AI test.
  - Screens exist on iOS, macOS and Android.
  - The PARITY items are checked off.
  - It stays within the performance budgets.
  - The lead has reviewed it.

## 7. UI and UX

- **One design language, native feel:**
  - Shared design tokens (`design/tokens.json`: a colour per game, light and dark palettes, a type scale, spacing, corner radius, motion timing) generated into Swift and Kotlin.
  - Navigation follows each platform:
    - iPhone: a tab bar.
    - iPad and Mac: a sidebar (`NavigationSplitView`).
    - Android: Material 3 adaptive navigation (`NavigationSuiteScaffold`).
- **Home:**
  - "Continue" for games in progress.
  - Today's daily challenges.
  - A grid of all games.
  - Search and filters (solo, online, board, cards, puzzles).
- **Game sheet:** mode, difficulty and seat choice in one place, with your stats and a "Play online" button.
- **In game:**
  - Animated moves (piece slides, four-in-a-row drops, card dealing).
  - Undo and hints where they make sense, and move history.
  - Low-latency sound (AVAudioEngine on Apple, SoundPool on Android) and haptics, with separate on/off switches that actually work.
- **Mac and iPad:**
  - Drag and drop pieces, hover highlights, keyboard shortcuts.
  - On Mac: menu-bar commands and resizable windows.
- **Accessibility:**
  - VoiceOver and TalkBack labels for every board square ("e4, white knight").
  - Dynamic Type, Reduce Motion, high contrast.
  - Colour-blind-safe palettes that also use shapes.
- **Ready for translation:** String Catalogs on Apple, `strings.xml` on Android, English first.
- **Stats screen** (replaces Leaderboard): personal stats per game, online rating, global leaderboards.

## 8. Performance budgets (checked in CI and on real devices)

| Measure | Budget |
|---|---|
| Cold start to interactive Home (mid-range phone) | < 500 ms |
| Tap to on-screen response | next frame (≤ 8.3 ms at 120 Hz, ≤ 16.7 ms at 60 Hz) |
| Stackfall frame | 120 fps on ProMotion with no dropped frames; `advance()` + bridge call < 0.3 ms |
| AI thinking time | Easy < 50 ms, Medium ≤ 300 ms, Hard ≤ 1 s (chess Hard ≤ 2 s), all on a background thread |
| Puzzle generation (Sudoku with one solution) | < 50 ms |
| Download size | iOS < 20 MB, Android < 12 MB per CPU type (App Bundle) |
| Online move round trip within the same region | < 100 ms |

Checks: criterion benchmarks for the core, with a CI alert when one gets slower; Instruments and Android Macrobenchmark for startup and frames; baseline profiles on Android.

## 9. Milestones

**M0 Foundation**
- Move the React Native app to `legacy/rn/`; set up the Cargo workspace and the UniFFI build for Apple (XCFramework) and Android (cargo-ndk).
- Create the SwiftUI and Compose app shells (Home, Settings, Stats); design tokens; CI.
- **Tic Tac Toe working end to end** on iPhone, iPad, Mac and Android.
- *Exit:* Tic Tac Toe is playable on all four targets with its logic in Rust, and CI is green.

**M1 Parity**
- All 12 existing games in Rust and in both apps; every PARITY bug fixed.
- Stackfall game loop; old-data import; sound and haptics.
- *Exit:* every PARITY.md item is checked off.

**M2 Online**
- Server, accounts, quick match, private rooms, reconnect, ratings, leaderboards.
- Online play for Tic Tac Toe, Four in a Row, Checkers, Chess, Dots & Boxes, Ludo and Memory; staging deployment.
- *Exit:* two real devices finish a rated online game, including a dropped connection and resume.

**M3 Wave A**
- Solitaire collection, Tile Match, Block placement, Daily Logic Pack; the daily-challenge hub and its leaderboards.

**M4 Wave B**
- Backgammon, Dominoes, Spades and Hearts, Reversi, Crazy Eights, Yacht, all with online play.

**M5 Release 4.0**
- Store assets, privacy labels (no tracking), TestFlight and Play internal testing.
- Same app IDs; Android versionCode 23 or higher; Mac App Store. The Apple apps are a new listing; the owner can still choose their app ID before the first submission.
- Delete `legacy/rn/`.

**Phase 2**
- Windows (WinUI 3), Linux (GTK4 + Flatpak), Wave C games.
- Build machines: GitHub Actions runners for Windows and Linux, or a VM.

## 10. Risks

| Risk | Mitigation |
|---|---|
| Four UI codebases make each game's UI work four times bigger | Keep the apps thin (§2); shared design tokens; Apple and Android first |
| UniFFI version lock (C# generator) | Pin 0.32.2; upgrade every target together in one PR |
| Kotlin 2.5 / AGP 9.5 too new | Fall back to Kotlin 2.4.21 |
| Old-data import misses edge cases | Import is one-time and never destructive; old data is kept; tested with real saved files |
| Hidden-information and dice games invite cheating | Server is the authority; per-seat views; seeds revealed after the game |
| Trademark complaints from stores | Generic names and original art (§4.3) |
| Server cost and operations | One region, small instances, scale on measured load; no chat to moderate |

## 11. Owner decisions (2026-12-03)

1. **Stackfall** is approved. The word-guess game becomes **WordHunch**.
2. The iOS app was **never published**, so there is no iOS data import. The Android app is live (`com.boltexpo.tictactoe`, versionCode 22), so the rewrite must use the same package name and signing key, a versionCode of 23 or higher, and must import old data.
3. **Minimum OS versions:** the lowest that don't hurt the game. That is iOS/iPadOS 17, macOS 14 and Android API 24.
4. **No ads** for now.
5. Still open: the server hosting account (needed at M2). The wave order stays as written in §4.2 unless the owner changes it.

## 12. One-time machine setup

- Done: command-line tools now point at Xcode 27.2. The iOS Simulator runtime is downloading.
- Already installed: Rust 1.100 with all iOS, macOS and Android targets; Android SDK and NDK 30; Android Studio's JDK.
- Next: `cargo install cargo-ndk`; Docker or OrbStack for local Postgres (M2).
