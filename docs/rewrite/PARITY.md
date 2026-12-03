# Feature checklist: the old React Native app

This file lists everything the old app does: rules, modes, saved data and known bugs. The native rewrite has to keep every feature listed here and fix every bug marked **BUG**. The section "Bugs that affect several games" lists more bugs at the top. Paths and line numbers refer to the old React Native code at commit `8a059b8`.

## Shared behaviour
- **Sound and haptics** (`hooks/useSoundAndHaptics.ts`):
  - move: move.mp3 + light haptic
  - victory: victory.mp3 + success haptic
  - defeat: defeat.mp3 + error haptic
  - draw: draw.mp3 + warning haptic
  - select: selection haptic only
  - impact: medium haptic; heavyImpact: heavy haptic
- **Ads (DROPPED from the rewrite on 2026-12-03, at the owner's request; the IDs below are kept in case ads come back):** the old app shows an AdMob banner on Home, Leaderboard, Settings and the Tic Tac Toe game screen. Production banner unit `ca-app-pub-1944520057755652/6977249842`. App IDs: Android `ca-app-pub-1944520057755652~4637887036`, iOS `ca-app-pub-1944520057755652~1458007063`.
- **Navigation:** three tabs (Games, Leaderboard, Settings) and 12 game cards on Home.

## Bugs that affect several games
- **BUG:** the Sound switch only works for Tic Tac Toe. Haptics can't be turned off at all.
- **BUG:** Connect 4's saved data is never loaded.
- **BUG:** the Leaderboard shows zeros until each game's screen has been opened.
- **BUG:** "Reset All Scores" only deletes saved data for Tic Tac Toe and Connect 4.
- **BUG:** on first launch, the theme ignores the system's dark mode.
- **BUG:** several stores change nested score objects in place.

## 1. Tic Tac Toe
- **Modes:** vs AI or local 2-player.
  - vs AI: you pick X (moves first) or O (AI moves first).
  - Names are editable; O is called "AI" in vs-AI mode.
- **Difficulty:**
  - Easy: random move.
  - Hard: full minimax with alpha-beta pruning, choosing randomly among the best moves. The AI waits 500 ms before moving.
- **UI:**
  - Winning cells grow and spin.
  - "Play Again" button.
  - Undo exists in the code, but no button shows it.
- **Saved data:**
  - `tic_tac_toe_scores` `{single:{X,O}, multi:{X,O}}`
  - `tic_tac_toe_history` `[{mode, playerXName, playerOName, playerChoice, winner, moves:[{player, position, timestamp}], timestamp}]`
  - `tic_tac_toe_names`
  - `tic_tac_toe_sound` (boolean)
- **BUG:** when the AI plays X, its search still places O, so it isn't optimal.
- **BUG:** the score header assumes you are X.
- **BUG:** Undo doesn't reverse the score.

## 2. Connect 4 (to be renamed "Four in a Row")
- **Board:** 6×7. Modes: vs AI or 2-player. You can play Red or Yellow.
- **Difficulty:**
  - Easy: random column.
  - Medium and Hard are identical: minimax at depth 5.
  - Board scoring: 4 own = 100, 3 own + 1 empty = 5, 2 own + 2 empty = 2, 3 opponent + 1 empty = −4, own piece in the centre column = +3.
- **UI:** winning cells are highlighted. There's no drop animation.
- **Saved data:**
  - `connect4_scores` `{ai:{Red,Yellow}, multiplayer:{Red,Yellow}}`
  - `connect4_history` (moves are `{player, column, row, timestamp}`)
  - `connect4_names`
- **BUG:** if you choose Yellow, the AI never makes the first move.
- **BUG:** Medium and Hard play the same.

## 3. Ludo
- **Players:** 2 to 4, any mix of human and AI.
- **Rules:**
  - Each player has 4 pieces.
  - A 6 is needed to leave home. The piece goes to its start square (1, 14, 27 or 40).
  - The track has 52 cells. Each player turns into a home column of 5 cells, and step 57 is home. An exact roll is needed to finish.
  - Another roll is given on a 6, a capture, or a piece reaching home.
  - There is no three-sixes rule.
  - Safe squares: the 4 start squares and 9, 22, 35, 48.
  - Landing on an occupied unsafe square sends every opponent piece there back home.
  - The first player to bring all 4 pieces home wins.
  - If only one piece can move, it moves automatically.
- **AI:** moves the piece that has travelled furthest.
- **UI:** the dice spins, pieces move step by step, and pieces stacked on one square are drawn stacked.
- **Saved data:**
  - `ludo_scores_v3` `{red, green, yellow, blue}`
  - `ludo_names_v3`
- **BUG:** names typed in the lobby are thrown away.
- **BUG:** in a 2-player game, the second seat is labelled "Green" although it plays as yellow.
- **BUG:** the AI can be asked to roll twice.
- **BUG:** the fireworks are never shown.

## 4. Checkers
- **Board:** 8×8. Red moves first.
- **Rules:**
  - Capturing is compulsory.
  - Multi-jumps continue with the same piece.
  - Kings move one square in any diagonal direction (no flying kings).
  - Being crowned ends the turn.
  - You lose with no pieces or no legal moves.
- **AI:** a random capture if one exists, otherwise a random move.
- **Saved data:** `checkers_scores` `{red, black}`
- **BUG:** the AI doesn't continue its own multi-jumps.
- **BUG:** a player can leave a multi-jump chain by selecting another piece.
- **BUG:** a human can move the AI's pieces during its turn.
- **Missing:** no difficulty levels and no draw rule.

## 5. Memory Match
- **Modes:** solo or 2-player.
- **Grid:** 4 columns × 4/5/6 rows (easy/medium/hard), using emoji pairs from a pool of 32.
- **Rules:**
  - Pairs are checked after 800 ms.
  - A match keeps your turn; a miss passes it.
  - One move = one pair of flips.
- **Saved data:** `memory_best_scores` `{easy, medium, hard}`, the fewest moves (0 = not set).

## 6. Chess
- **Modes:** vs AI (the AI plays black) or local.
- **Rules:**
  - Implemented: en passant, castling, check, checkmate, stalemate.
  - Promotion is always to a queen; there's no choice.
  - No draw rules: no 50-move rule, threefold repetition or insufficient material.
- **AI:** looks one move ahead. It scores moves by captures and centre control with some randomness, then picks from the top 3.
- **UI:**
  - Highlights: last move, legal moves, king in check.
  - Captured pieces are listed.
- **Saved data:** `chess_scores` `{white, black}`
- **BUG:** attack detection uses pawn pushes instead of pawn captures, which affects whether castling is allowed.
- **BUG:** a human can move black during the AI's turn.

## 7. Dots & Boxes
- **Setup:** 3 to 6 boxes per side (default 4). Modes: vs AI or 2-player.
- **Rules:** completing a box gives another turn.
- **AI:**
  - Easy: random line.
  - Medium: takes a box if it can.
  - Hard: also avoids drawing a box's third side.
- **Saved data:**
  - `dotsboxes_scores` `{blue, red}`
  - `dotsboxes_names`

## 8. Sudoku
- **Difficulty:** removes 35 / 45 / 52 / 58 cells (easy / medium / hard / expert).
- **Rules:**
  - 3 mistakes ends the game.
  - Hints are unlimited.
  - Notes (pencil marks) are supported.
- **UI:**
  - Timer.
  - Pause stops the timer but leaves the board visible.
  - Counts of each digit left.
- **Saved data:** `sudoku_scores_v1` `{easy|medium|hard|expert: {best, games, wins}}`
- **BUG:** a puzzle can have more than one solution.
- **BUG:** losses aren't counted.
- **BUG:** finishing with a hint isn't recorded.

## 9. Stackfall (old name "Tetris")
- **How the old version works:**
  - Board: 10×20.
  - Pieces are drawn uniformly at random. No hold and no ghost piece.
  - It rotates clockwise only, with sideways wall kicks.
  - No lock delay.
  - Scoring: 100/300/500/800 × level for 1–4 lines. Soft drop +1 per cell, hard drop +2.
  - Level = lines/10 + 1. Drop speed = max(100, 1000 − (level−1)×100) ms.
  - Controls are on-screen buttons only, with no key repeat.
- **Saved data:** `tetris_highscore_v1` (a whole number).
- **Rewrite:**
  - A real fixed-step game loop in Rust.
  - Delayed auto-shift (DAS: the wait before a held key starts repeating) and auto-repeat rate (ARR), lock delay, gestures and a keyboard.
  - An original look and original rules (see PLAN.md).

## 10. WordHunch (old name "Wordle")
- **Rules:**
  - 548 answer words.
  - **BUG:** there's no dictionary check, so any five letters are accepted.
  - 6 guesses, with two-pass letter scoring.
- **Saved data:** `wordle_stats_v1` `{played, won, currentStreak, maxStreak, guessDistribution[6]}`
- **BUG:** coming back to a finished game reopens the same word.

## 11. Minesweeper
- **Difficulty:** easy 8×8 with 10 mines; medium 12×10 with 25; hard 16×12 with 50.
- **Rules:**
  - The first tap and its 8 neighbours are always safe.
  - Empty areas open automatically.
  - Flag with a long press or with flag mode.
  - No chording (opening all neighbours at once by tapping a number).
- **Saved data:** `minesweeper_stats_v1` `{easy|medium|hard: {played, won, bestTime}}`

## 12. Word Search
- **Difficulty:** easy 8×8 with 5 words; medium 10×10 with 7; hard 12×12 with 9. Words run in 8 directions.
- **Saved data:** `word-search-stats` `{gamesPlayed, gamesWon, bestTime}` (one best time across all difficulties).
- **BUG:** after selecting a single cell, you can get stuck.
- **BUG:** `gamesPlayed` only increases on a win.
- **BUG:** a word that can't be placed is silently dropped.

## Settings and theme
- Theme: Light / System / Dark.
- Saved under `@theme_mode`, `@primary_color`, `@secondary_color`, `@accent_color`.
