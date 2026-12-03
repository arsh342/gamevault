# GameVault design language: "Tabletop"

GameVault should feel like a well-made games shelf: real boxes, real pieces, a table to play on. Each game is an object you pick up and handle, not a web page.

**Values:** every colour, size, radius and timing comes from `design/tokens.json`. Never hard-code one. Run `scripts/gen-tokens.py` after editing the tokens.

**Research it rests on (Dec 2026):**
- **Apple Liquid Glass:** glass is for controls and navigation only, kept sparing, with content underneath.
- **Material 3 Expressive:** springy motion, shape and tactile response.
- **NYT Games:** a three-tab hub with a strong, colourful identity per game.
- **2026 Apple Design Award puzzle winners:** minimal, readable boards with personality.
- **The 2026 "tactile depth" trend:** chunky, pressable surfaces.

## 1. Principles

1. **The game is the hero.**
   - Chrome (bars, tabs, sheets) is native and quiet.
   - Colour, depth and motion are spent on the board and the pieces.
2. **Everything you can press looks pressable.**
   - Pressable things are raised slabs with a lip, and they physically go down when pressed.
   - Flat things are not pressable.
3. **One brand colour, many inks.**
   - Marigold is GameVault's colour, used sparingly: brand mark, active turn, wins, selected tab indicator.
   - Each game has its own print-ink accent, used on its cover and inside its screen.
   - The UI around both is warm paper and ink.
4. **Native first.**
   - Use platform navigation, sheets, menus, haptics, text scaling and accessibility.
   - Tabletop is a layer on top of native controls, never a replacement for them.
5. **Calm until it matters.**
   - Most of the time the screen is still.
   - Motion marks cause and effect: a piece lands, a line wins, a score ticks up.

## 2. Anti-patterns (what makes an app look "generic AI")

Do not:
- Use violet/indigo brand colours, purple-to-blue gradients, or gradient-filled cards.
- Put an SF Symbol or Material icon on a gradient square as "game art". Each game gets real cover art (§6).
- Make everything frosted glass. Glass is only for floating chrome on iOS 26+ (§9).
- Use shadow soup: big grey drop shadows on every card. Shadows are warm-tinted and small (`elevation`). Dark mode uses a 1px border instead.
- Use emoji as UI or confetti in an emoji font.
- Centre every text block, or show three or more font sizes in one card.
- Use pure black or pure white surfaces. Use paper and ink.
- Use dots or text as a "coming soon" list. Show real covers, dimmed.

## 3. Colour

- **Paper (neutrals):** background, surface, surfaceRaised and surfaceSunken. Warm cream in light mode, warm charcoal in dark mode. These cover about 90% of the screen.
- **Ink:**
  - `textPrimary`, `textSecondary` and `textTertiary` for text.
  - `ink`/`onInk` for primary buttons: a dark slab with cream text in light mode, a cream slab with dark text in dark mode.
- **Brand:** marigold (`brand`/`onBrand`). Use it for:
  - the GameVault mark;
  - the active-turn indicator;
  - the selected tab or rail indicator;
  - win highlights and new-record badges;
  - the focus ring in dark mode.

  Never use it for body text on paper; its contrast is too low.
- **Game ink:** `gameAccent[id]`, with `gameOnAccent[id]` for text or icons on it. Use it on the cover art, the game's primary buttons inside its own screen, and its progress or score highlights.
- **Seats:** `seat[0…3]` (blue, orange-red, yellow, teal). Always pair a seat colour with a shape: X/O, a disc ring, a crown, or a letter.
- **Status:** `success`, `warning` and `danger` always come with an icon or text.
- **Contrast rules (checked):**
  - `textTertiary` may sit on background or surface, but never on `surfaceSunken` (use `textSecondary` there).
  - Text on game ink uses `gameOnAccent`.

## 4. Typography

- **Display face:** rounded and heavy. **Body face:** the system font.
  - **Apple:** `.system(size:weight:design: .rounded)` for display, title, headline and numeric styles.
  - **Android:** bundle **Nunito** as a variable font (SIL OFL) in `res/font` for the rounded styles.
  - Body, callout and caption use SF Pro on Apple and Roboto on Android.
- **Roles** (see `type` in the tokens):
  - `display`: screen titles. Only one display line per screen; on large screens it can sit in the large navigation title.
  - `title`: game name on its screen and section headers.
  - `headline`: card titles and player names.
  - `body` and `callout`: everything else.
  - `caption`: labels and chips; sentence case, never all caps.
  - `numeric`: scores, timers and counts, always with tabular digits.
- **Text size:** everything scales with Dynamic Type / font scale.
  - Boards keep their geometry.
  - Labels move above or below the board instead of shrinking.
- **Tracking:** tight (-0.5 to -1%) on display and title; normal elsewhere.

## 5. Tactile system (the signature)

**Apple platforms only.** The owner decided (2026-12-03) that Android must keep Google's intended Material experience, with no 3D slab buttons; Android's equivalents are in §9. On Apple, build these once in `Design/`; every screen uses only them.

| Component | Look | Press |
|---|---|---|
| **Slab** (base) | A face rounded rectangle with a "lip" of the same shape `lipDepth` below it. The lip is the face colour darkened by `lipDarken` (light) or `lipDarkenDark` (dark). A 1px top highlight in white at `highlightOpacity`. | The face moves down by `lipDepth` and the lip stays put: the slab "clicks". Spring `springResponse`/`springDamping`, plus a light haptic. Disabled slabs are flat (no lip) at 40% opacity. |
| **Button**: primary, secondary, game | Primary: ink slab with onInk label. Secondary: surfaceRaised slab with a border-coloured lip. Game: gameAccent slab with gameOnAccent label. Pill radius, minimum height 52, icon + label. | As Slab. |
| **Icon button** | A 44–48 circular slab (secondary style). | As Slab. |
| **Well** | A recessed area for boards and pads: surfaceSunken with an inner shadow of `wellInset` at the top edge and radius `l`. | Not pressable. |
| **Cell / tile** | A small slab inside a well, for Tic Tac Toe cells, Sudoku cells and number-pad keys, WordHunch keys, Memory cards and Minesweeper cells. | Empty playable cells press down. Filled cells are flat. Illegal taps do a 2-step shake plus an error haptic. |
| **Piece** | A disc or token with lip, highlight and seat colour, plus a shape mark. | Placing: drops from above with `pieceSpring*` (a small overshoot). |
| **Chip** | A flat, pill-shaped surfaceSunken label in caption text. Used for modes and difficulty. | Pressable chips (segmented choices) become mini slabs when selected. |
| **Plaque** (player) | surfaceRaised card: seat token, name (headline) and score/timer (numeric). | The active seat gets a 3px marigold underline bar plus a gentle 1.0→1.03 scale. AI thinking shows three bouncing dots in the plaque. |

**Lip colour rule:** the lip is always darker than its face. In light mode a secondary slab's lip may use `border`; in dark mode, always derive the lip by darkening the face (`lipDarkenDark`), never from `border`, which is lighter than dark faces.

Drawing is flat colour plus the lip only: no gradients except the 1px highlight, and no textures.

## 6. Game cover art

Every game has a cover: a square-ish "box lid" in its game ink.
- **How it's drawn:** in code (SwiftUI `Canvas`/Shapes, Compose `Canvas`), with no bitmaps. It scales to any size and suits light and dark mode.
- **Style:**
  - Paper-cut: 2–4 flat shapes from the game's own pieces, in the game's ink, `onAccent` and one paper tone, with lips on the pieces so they look like real objects.
  - A small amount of overlap or tilt makes it lively.
  - No letters inside the art.

| Game | Cover idea |
|---|---|
| Tic Tac Toe | A 3×3 grid with three pieces, X and O, one X tilted. |
| Four in a Row | Four discs dropping diagonally into a slotted frame. |
| Ludo | Four pawns around a centre cross of four triangles. |
| Checkers | Three checkers in a stack, the top one crowned, on two squares. |
| Memory Match | Two cards fanned, one face-down (pattern back), one face-up (symbol). |
| Chess | A knight silhouette and a pawn on a strip of three squares. |
| Dots & Boxes | A dot grid with three lines and one filled box. |
| Sudoku | A 3×3 box with three digits as rounded blocks (shapes, not letters). |
| Stackfall | Three falling block shapes, one landing. |
| WordHunch | A row of five tiles in three states (hit, near, miss), no letters. |
| Minesweeper | A tile grid with a flag and one opened number region shown as dots. |
| Word Search | A letter-block grid with a rounded highlight pill across a diagonal. |

Covers are used on Home cards, setup-sheet headers, the result card and app shortcuts. Games that aren't playable yet show their cover desaturated by 60%, with a "Coming soon" chip; they are not pressable.

## 7. Screens

### Navigation
Three destinations: **Games**, **Stats**, **Settings**, as NYT Games does.
- **iPhone:** tab bar.
- **iPad and Mac:** sidebar.
- **Android:** navigation bar; a rail from 600dp; a drawer-less layout on large screens.
- The tab bar hides during a game.

### Home (Games)
Top to bottom:
- **Header:**
  - The GameVault wordmark in `display`, with a small marigold tile mark.
  - A greeting with the player name in `callout`.
  - A streak chip once one exists.
- **Continue:** a row of the last game played (cover thumbnail, name, "vs AI · Hard", and a "Play again" button). Only shown once a game has been played.
- **Shelves:** sections by category, each with its title in `title`:
  - **Board** games: Tic Tac Toe, Four in a Row, Checkers, Chess, Ludo, Dots & Boxes.
  - **Puzzles:** Sudoku, Minesweeper, Memory Match.
  - **Words:** WordHunch, Word Search.
  - **Arcade:** Stackfall.
- **Cards:**
  - **Content:** the cover (top 60%), then the name in `headline` and the tagline in `callout`. Mode chips go at the bottom: Vs AI, 2 players, Solo, Daily.
  - **Phone:** a 2-column grid.
  - **iPad and Mac:** adaptive columns, 180–240pt each.
  - **Press:** the whole card is a slab and presses down.

### Game setup
- **Sheet:** a bottom sheet on phone and a centred sheet on iPad and Mac, with the cover header strip in game ink.
- **Content:** segmented slabs for Mode and Difficulty, side picker pieces (X / O as real pieces you tap), and player names.
- **Start:** a primary **Start** button is always visible and pinned to the bottom.

### Game screen anatomy (the same for every game)
1. **Top bar:**
   - A back icon button.
   - The game name in `headline`, with mode and difficulty in caption under it.
   - A "…" menu with How to play, Restart and New setup.
2. **Player plaques:** two to four of them; puzzles show a timer, moves and mistakes plaque instead.
3. **Status line:** e.g. "Your turn", "AI is thinking…", "Red wins". It lives in a fixed-height slot so the layout never jumps.
4. **Board:** in a Well, as large as possible and square where the game is square, centred, respecting safe areas. In landscape the plaques and actions move to the side.
5. **Action dock:** Undo, Hint (puzzles) and Restart as secondary slab buttons with icon and label, thumb-reachable at the bottom.

### Result card
- **When:** it rises after `resultDelay` once the game is over, as a bottom card on phone and centred on large screens.
- **Content:**
  - The cover thumbnail.
  - The headline "You win!", "AI wins" or "Draw" in `display`.
  - A stat line with a delta, e.g. "Streak 3 → 4" or "New best 2:31" with a marigold badge.
  - A primary "Play again" in game ink and a secondary "Change setup".
- **On a win:**
  - A short burst of 20–30 paper-cut shapes in game ink, marigold and a seat colour, lasting under 1s.
  - With Reduce Motion, use a fade instead.

### Stats
- **Per-game cards:** a cover thumbnail, a big `numeric` win rate or best time, and plain-language lines ("Vs AI · Hard: 3 won, 1 lost").
- **Small bar:** a W/D/L split bar in success, textTertiary and danger.
- **Empty state:** the shelf illustration plus "Play a game to see stats here".

### Settings
Native grouped list. Sections:
- **Appearance:** System/Light/Dark.
- **Sound & haptics.**
- **Player name.**
- **Data:** reset, with a confirmation.
- **About:** versions.

Only a tactile accent: the reset button is a danger-coloured secondary slab inside its row.

## 8. Motion and feedback

| Event | Motion | Sound | Haptic |
|---|---|---|---|
| Press a slab | The face sinks by the lip depth (spring). | none | selection or light |
| Place a piece | It drops in with a small overshoot (`pieceSpring*`). | move | light impact |
| Illegal move | A 2-step shake of about 6pt. | none | error/reject |
| AI thinking | Dots bounce in the plaque, with at least `aiThinkingMin`. | none | none |
| Line/box completes | The winning cells pop one after another (40ms stagger), and the line is drawn under the pieces. | victory/defeat/draw | success / warning |
| Score changes | The number rolls (a numeric content transition). | none | none |

- **Reduce Motion:** every movement becomes a 150ms fade.
- **Sound and haptics:** always follow the settings.

## 9. Platform notes

### Apple (SwiftUI, iOS/iPadOS 17+, macOS 14+)
- **Liquid Glass:**
  - On iOS/iPadOS/macOS 26+, system bars and sheets get it automatically.
  - Floating custom chrome (the in-game top bar buttons and the action dock background) uses `glassEffect` behind `if #available(iOS 26, macOS 26, *)`.
  - On older systems, use `.regularMaterial` instead.
  - Never put glass on boards, cards or pieces.
- **Other APIs:**
  - Haptics: `sensoryFeedback`.
  - Score rolls: `.contentTransition(.numericText())`.
  - Icons: SF Symbols at `.semibold` weight, rounded variants where they exist.
- **Mac:** pointer hover lifts slabs 1pt, keyboard shortcuts stay, and the minimum window size keeps the board at least 360pt.

### Android (Compose, API 24+): Material 3 Expressive, as Google intends
Android follows Material Design 3 (Expressive) with standard components and behaviour. Tabletop contributes only content: the game covers, seat colours, the brand mark, copy, and board artwork. No slabs, lips or custom press physics; pressing uses Material state layers, ripples and the components' own shape morphing.

- **Colour:**
  - Dynamic colour (Material You) on Android 12+, on by default, with a Settings switch "Match wallpaper colours".
  - Otherwise, an M3 scheme built from the marigold brand seed using M3 tonal roles (primary, secondary, tertiary, surfaceContainer*, outline…).
  - Game accents and seat colours stay fixed because they are content.
- **Components** (use the real M3 ones; don't restyle them):
  - **Buttons:** `Button`, `FilledTonalButton`, `OutlinedButton` and `TextButton`, with Expressive sizes and shape morph.
  - **Icon buttons and choices:** `IconButton` / `FilledTonalIconButton`, `ButtonGroup` or `SingleChoiceSegmentedButtonRow` for choices, and `FilterChip` / `AssistChip`.
  - **Containers:** `Card` / `ElevatedCard` / `OutlinedCard`, `ModalBottomSheet`, `AlertDialog`, `ListItem`, `Switch`, `Slider`.
  - **Bars and navigation:** `TopAppBar` (or the flexible app bars) and `NavigationSuiteScaffold`.
  - **Game actions:** `HorizontalFloatingToolbar` for the in-game action dock.
  - **AI thinking:** the Expressive `LoadingIndicator`.
- **Shape and motion:** the M3 shape scale, `MotionScheme.expressive()`, and component springs. Pieces can still drop in with a spring; that is content motion, not a control.
- **Elevation:** M3 tonal elevation and surface containers, not custom shadows.
- **Boards:**
  - The board sits on a `surfaceContainerHigh` surface with the large shape.
  - Cells are flat `Surface(onClick)` tiles, `surfaceContainerHighest`, medium shape, with a ripple.
  - Pieces are flat 2D marks in seat colours with no lip.
  - Winning cells use a primaryContainer highlight, and the win line is drawn in onPrimaryContainer (its paired role) so it always contrasts.
- **Covers:** the Tabletop cover illustrations stay; they are artwork, not controls.
- **Typography:** M3 type roles. Nunito, bundled as a variable font, for the display, headline and title roles as the brand face; Roboto for body and label.
- **Icons:** Material Symbols Rounded, weight 600.
- **Haptics:** `HapticFeedbackConstants` (`CONFIRM`/`REJECT` on API 30+, with fallbacks).
- **Navigation:** edge to edge, with predictive back.

## 10. Accessibility (non-negotiable)

- **Contrast:** AA everywhere; the token pairs are pre-checked.
- **Touch targets:** at least 44pt on Apple and 48dp on Android.
- **Labels:** every board cell has a label: "Row 2, column 3, empty" or "…, X".
- **Colour:** never the only signal (§3).
- **Text scaling:** works at the largest sizes; layouts move to vertical stacks instead of truncating.
- **Motion:** Reduce Motion is honoured (§8).
- **Keyboard:** works on Mac, iPad and Android with a keyboard.

## 11. Canonical copy and brand mark (identical on every platform)

Text lives in each platform's localisation system (`String(localized:)` / `strings.xml`), but the English source strings must match this table exactly. The Rust catalog uses the same names and taglines.

| Game | Tagline (no trailing full stop) |
|---|---|
| Tic Tac Toe | Three in a row wins |
| Four in a Row | Drop discs, connect four |
| Checkers | Jump, capture, crown |
| Chess | The classic battle of wits |
| Ludo | Race your pawns home |
| Dots & Boxes | Close a box, go again |
| Sudoku | Every row, column and box |
| Minesweeper | Clear the field, flag the mines |
| Memory Match | Find every matching pair |
| WordHunch | Guess the word in six |
| Word Search | Spot the hidden words |
| Stackfall | Stack blocks, clear lines |

- **Shelf titles:** "Board games", "Puzzles", "Words", "Arcade".
- **Mode chips:** "Vs AI", "2 players", "Solo", "Daily", "Online", "Coming soon".
- **Streak chip:** "Streak N" (shown from 2 wins in a row).
- **Greeting:** "Good morning/afternoon/evening. Pick a game.", or "Good evening, Ana. Pick a game." when a player name is set.
- **Brand mark:**
  - A marigold slab tile, radius 26% of its size, with a lip.
  - A 2×2 grid of `onBrand` pips, each 22% of the size with gaps of 10%.
  - The top-right pip is a circle; the other three are rounded squares at 30% of the pip size.
  - It sits left of the "GameVault" wordmark in `display`.
- **Cover art:** the Apple implementation (`apple/GameVault/Design/GameCover.swift`) is the reference drawing for every game. Other platforms reproduce its shapes, proportions, colours and tilt, not just its idea.

### Memory Match symbols (identical on every platform)
The core deals symbol ids 0–31. Each platform draws the same concept with its own icon set: SF Symbols on Apple, Material Symbols Rounded on Android. Use filled variants, centred, at about 55% of the card face, in the game's ink on a paper face.

| Id | Concept | Id | Concept | Id | Concept | Id | Concept |
|---|---|---|---|---|---|---|---|
| 0 | star | 8 | leaf | 16 | apple | 24 | boat |
| 1 | heart | 9 | flower | 17 | carrot | 25 | bell |
| 2 | moon | 10 | tree | 18 | cake | 26 | key |
| 3 | sun | 11 | fish | 19 | cup | 27 | gift |
| 4 | cloud | 12 | bird | 20 | house | 28 | music note |
| 5 | bolt | 13 | cat | 21 | car | 29 | umbrella |
| 6 | snowflake | 14 | dog | 22 | rocket | 30 | crown |
| 7 | drop | 15 | turtle | 23 | plane | 31 | anchor |

The card back is the game's ink with a small paper-cut diamond pattern on Apple, or a tonal pattern on Android.
