use super::*;

/// Game-specific board state.
#[derive(Clone, Debug, PartialEq, uniffi::Enum)]
pub enum BoardView {
    /// 9 cells, row by row. Move code = cell index 0–8.
    /// `winning_line` holds the 3 winning cells, or is empty.
    TicTacToe { cells: Vec<Mark>, winning_line: Vec<u8> },
    /// Four in a Row: 7 columns × 6 rows. Seat 0 is Red and moves first.
    ///
    /// Move code = column 0–6 (left to right); the piece lands on the lowest
    /// empty cell.
    FourInARow {
        /// 42 cells, index `row * 7 + col`, **row 0 at the bottom**. −1 is
        /// empty, otherwise the seat whose piece is there.
        cells: Vec<i8>,
        /// Cell indices (same numbering) of every winning line, or empty.
        winning_cells: Vec<u8>,
        /// The row the last piece landed in (its column is `last_move`), for
        /// the drop animation. `None` before the first move.
        last_row: Option<u8>,
    },
    /// Checkers (American rules, 8×8). Seat 0 is Red (bottom, moves up and
    /// first); seat 1 is Black (top, moves down).
    ///
    /// **Squares:** the 32 dark squares are numbered 0–31 row by row from the
    /// top-left. Square `s` is on row `s / 4` (row 0 = top, Black's side) and
    /// column `2 * (s % 4) + 1` on even rows or `2 * (s % 4)` on odd rows
    /// (columns 0–7 left to right).
    ///
    /// **Moves:** a move is a whole path, multi-jumps included. Its code is
    /// its index in `moves`. To build one tap by tap, keep the moves whose
    /// `path` starts with the squares tapped so far; when one is left, play
    /// its `code`. Captures are compulsory, so when `must_capture` is true
    /// every move in `moves` is a capture.
    Checkers {
        /// 32 squares, index = square number.
        squares: Vec<CheckerSquare>,
        must_capture: bool,
        /// Every legal move for the seat to move. Empty when the game is over.
        moves: Vec<CheckersMoveView>,
        /// The last move's path and captured squares (empty before the first
        /// move), for animating it, including the AI's multi-jumps.
        last_path: Vec<u8>,
        last_captured: Vec<u8>,
    },
    /// Dots & Boxes: `rows × cols` boxes, `(rows + 1) × (cols + 1)` dots.
    /// Completing a box gives the same seat another move.
    ///
    /// **Lines (move code = line index):**
    /// - Horizontal lines first. The line on dot row `r` (`0..=rows`, 0 = top)
    ///   between dot columns `c` and `c + 1` (`0..cols`) is `r * cols + c`.
    /// - Then vertical lines. With `H = (rows + 1) * cols`, the line in box
    ///   row `r` (`0..rows`) on dot column `c` (`0..=cols`, 0 = left) is
    ///   `H + r * (cols + 1) + c`.
    /// - Box `(r, c)` has index `r * cols + c`. Its sides are top `r*cols + c`,
    ///   bottom `(r+1)*cols + c`, left `H + r*(cols+1) + c` and right that + 1.
    DotsBoxes {
        rows: u8,
        cols: u8,
        /// Who drew each line (−1 = not drawn), by line index.
        lines: Vec<i8>,
        /// Who claimed each box (−1 = nobody yet), by box index.
        boxes: Vec<i8>,
        /// Boxes claimed by seat 0 and seat 1.
        scores: Vec<u8>,
        /// Boxes completed by the last move, for the claim animation.
        last_completed: Vec<u8>,
    },
    /// Ludo: 2–4 players race 4 pawns each around the track and up the home
    /// column. Seat order is Red(0), Green(1), Yellow(2), Blue(3).
    ///
    /// **Move code:** the pawn index (0–3) to move by the rolled die value.
    Ludo {
        /// 4 players × 4 pawns = 16 entries. Board position 0–51 on the track,
        /// −1 = in base, 52–55 = home column (distance from home), 56 = home.
        pawns: Vec<i8>,
        /// Player to move (0–3).
        to_move: u8,
        /// Last die roll (1–6), 0 before the first roll of the game.
        dice: u8,
        /// True when a die has been rolled and the player must pick a pawn.
        roll_pending: bool,
        /// Players who have finished, in finishing order.
        finished: Vec<u8>,
    },
    /// Chess: 8×8 board. Seat 0 is White and moves first.
    ///
    /// **Squares:** index `row * 8 + col`, row 0 = rank 8 (Black's back rank),
    /// col 0 = file a. −1 = empty. Otherwise a packed piece code: bit 7 is the
    /// seat (0 = White, 1 = Black), bits 0–2 are the piece type
    /// (0=pawn, 1=knight, 2=bishop, 3=rook, 4=queen, 5=king).
    ///
    /// **Move code:** packed `from * 320 + to * 5 + promotion`
    /// (promotion: 0 none, 1=Q, 2=R, 3=B, 4=N), as in `ChessMoveView.code`.
    Chess {
        /// 64 squares, index `row * 8 + col`.
        squares: Vec<i8>,
        /// Last move: (from_square, to_square), for animation. Empty before the
        /// first move.
        last_from: Option<u8>,
        last_to: Option<u8>,
        /// Castling rights: bit 0 = White kingside, bit 1 = White queenside,
        /// bit 2 = Black kingside, bit 3 = Black queenside.
        castling: u8,
        /// En passant square (0–63), or 255 if none.
        en_passant: u8,
        /// Halfmove clock (since last capture or pawn move).
        halfmove: u8,
        /// Fullmove number (starts at 1).
        fullmove: u16,
        /// Every legal move for the side to move. Empty when the game is over.
        moves: Vec<ChessMoveView>,
        /// True if the side to move is in check.
        in_check: bool,
        /// Piece codes (packed as in `squares`) captured BY seat 0 / seat 1.
        /// Derived from missing pieces vs the initial set; promotions make
        /// this approximate (a promoted piece can mask a missing pawn).
        captured_by_seat0: Vec<i8>,
        captured_by_seat1: Vec<i8>,
    },
    /// WordHunch: guess the five-letter word in 6 tries. Solo game, seat 0.
    ///
    /// **Move code:** the submitted word encoded as five bits per letter.
    WordHunch {
        /// 6 rows by the five-letter answer length, row-major. Each cell holds a
        /// letter code: 0 = empty, 1–26 = A–Z.
        letters: Vec<u8>,
        /// Cell states matching `letters`: 0 = absent, 1 = present, 2 = correct.
        states: Vec<u8>,
        /// The row currently being filled (0–5).
        row: u8,
        /// The number of letters entered in the current row (0–5).
        col: u8,
        /// Answer length (5).
        word_length: u8,
        /// Dictionary words accepted by the core, alphabetical.
        words: Vec<String>,
        /// The hidden word. Clients must only reveal it once the game is over.
        answer: String,
    },
    /// Reversi (Othello): 8×8 board. Seat 0 is Black and moves first.
    ///
    /// **Move code:** the cell index to place on (0–63, `row * 8 + col`,
    /// row 0 at the top). A placement must bracket at least one opponent
    /// disc; a seat with no placement passes automatically.
    Reversi {
        /// 64 cells, row-major. −1 is empty, otherwise the seat owning
        /// the disc on that cell.
        cells: Vec<i8>,
        /// Legal placements for the seat to move. Empty when the game
        /// is over.
        legal_moves: Vec<u8>,
        /// The cell the last move placed on, or `None` before the first
        /// move.
        last_move: Option<u8>,
        /// Discs flipped by the last move (excluding the placed disc),
        /// for the flip animation. Empty before the first move.
        flipped: Vec<u8>,
        /// Disc counts by seat: `[seat 0, seat 1]`.
        scores: Vec<u16>,
    },
    /// Gomoku (Five in a Row, free-style): 15×15 board. Seat 0 places
    /// the first stone.
    ///
    /// **Move code:** the cell index (0–224, `row * 15 + col`, row 0 at
    /// the top). Five or more stones in an unbroken line wins.
    Gomoku {
        /// 225 cells, row-major. −1 is empty, otherwise the seat whose
        /// stone is there.
        cells: Vec<i8>,
        /// The last cell played, or `None` before the first move.
        last_move: Option<u16>,
        /// Every cell in a winning run of five or more, or empty.
        winning_line: Vec<u16>,
    },
    /// Mancala (Kalah): six small pits and one store per seat.
    ///
    /// **Move code:** the pit index to sow from (seat 0: 0–5, seat 1:
    /// 7–12; the stores at 6 and 13 are never moves).
    Mancala {
        /// Stone counts for all 14 positions, in sowing order: 0–5 are
        /// seat 0's pits, 6 is seat 0's store, 7–12 are seat 1's pits
        /// and 13 is seat 1's store.
        pits: Vec<i8>,
        /// The pit the last move sowed from, or `None` before the first
        /// move.
        last_move: Option<u8>,
    },
    /// Pig: race to 100 with a single die. Seat 0 rolls first.
    ///
    /// **Move codes:** 0 = Roll, 1 = Hold (bank the turn total; illegal
    /// at a turn total of 0). Rolling a 1 busts and loses the turn total.
    Pig {
        /// Banked scores by seat: `[seat 0, seat 1]`.
        scores: Vec<u16>,
        /// Points rolled this turn but not yet banked (lost on a bust).
        turn_total: u16,
        /// Last die face: 0 = nothing rolled this turn, else 1–6.
        dice: u8,
    },
    /// Tower of Hanoi: move the whole stack from peg 0 to peg 2, one
    /// disc at a time, never placing a larger disc on a smaller one.
    /// Solo game, seat 0.
    ///
    /// **Move code:** `(from_peg << 2) | to_peg` (pegs 0–2); the moving
    /// disc is always the top (smallest) disc on the source peg.
    Hanoi {
        /// Peg (0, 1 or 2) of each disc, smallest first:
        /// `peg_of_disc[i]` is disc `i`'s peg.
        peg_of_disc: Vec<u8>,
        /// Number of discs in this game (length of `peg_of_disc`).
        disc_count: u8,
        /// Fewest moves that solve this tower (`2^n − 1`).
        min_moves: u16,
    },
    /// 2048: slide tiles to merge equal neighbours; reaching a 2048
    /// tile wins. Solo game, seat 0.
    ///
    /// **Move code:** direction — 0 = Up, 1 = Right, 2 = Down, 3 = Left.
    /// Only slides that change the board are legal (and spawn a tile).
    Tiles2048 {
        /// 16 tile values, row-major. 0 is empty, otherwise the tile's
        /// face value (2, 4, 8, …).
        cells: Vec<u16>,
        /// Total score from merges so far.
        score: u32,
    },
    /// Nine Men's Morris: 24 points on three concentric squares. Seat 0
    /// places first.
    ///
    /// **Move codes:** place on point `p` = `p` (0–23); slide `from` → `to`
    /// = `100 + from * 24 + to`; capture the stone on `p` (after forming a
    /// mill) = `1000 + p`.
    NineMensMorris {
        /// 24 points. −1 is empty, otherwise the seat owning the stone.
        points: Vec<i8>,
        /// Phase of the seat to move: 0 = placing, 1 = moving (slide to an
        /// adjacent point), 2 = flying (slide to any empty point).
        phase: u8,
        /// Stones still to place, by seat: `[seat 0, seat 1]`.
        hand: Vec<u8>,
        /// True while the seat to move formed a mill and must capture
        /// before the turn passes.
        must_capture: bool,
        /// Encoded code of the last move, or `None` before the first move.
        last_move: Option<u16>,
    },
    /// Backgammon: 24 points. Seat 0 (positive counts) moves toward point 0
    /// and bears off past it; seat 1 moves the other way.
    ///
    /// **Move codes:** 0 = roll the dice; a checker move is
    /// `(from + 1) * 32 + (to + 1)`, where `from` = 24 is the bar and
    /// `to` = 24 is borne off.
    Backgammon {
        /// Signed checker counts for all 24 points, index = point:
        /// `+n` = `n` seat 0 checkers, `−n` = `n` seat 1 checkers.
        points: Vec<i8>,
        /// Checkers on the bar, by seat: `[seat 0, seat 1]`.
        bar: Vec<u8>,
        /// Checkers borne off, by seat: `[seat 0, seat 1]`.
        borne_off: Vec<u8>,
        /// Remaining dice moves this turn, in rolled order (empty between
        /// turns; four entries on doubles).
        dice: Vec<u8>,
        /// Code of the most recent checker move, or `None` before the
        /// first one (rolls leave this unchanged).
        last_move: Option<u16>,
    },
    /// Ultimate Tic Tac Toe: a 3×3 meta-board of 3×3 sub-boards. Seat 0
    /// (X) plays first.
    ///
    /// **Move code:** the cell `0..81` — sub-board `cell / 9`, inner cell
    /// `cell % 9` (both row-major).
    UltimateTicTacToe {
        /// 81 cells, row-major by sub-board then inner cell. −1 is empty,
        /// otherwise the seat owning the mark.
        cells: Vec<i8>,
        /// 9 sub-board results: −1 while open, the winning seat once won,
        /// or 2 once full with no line (drawn).
        sub_results: Vec<i8>,
        /// Sub-board the seat to move must play in, or −1 when any
        /// unfinished sub-board may be played in.
        active_board: i8,
        /// The three meta sub-boards of the winning line, or empty.
        winning_line: Vec<u8>,
    },
    /// Hangman: guess the hidden word one letter at a time. Solo game,
    /// seat 0.
    ///
    /// **Move code:** the letter index (0 = a, …, 25 = z).
    Hangman {
        /// One byte per letter of the word: 0 while hidden, otherwise the
        /// revealed lowercase ASCII letter byte.
        pattern: Vec<u8>,
        /// Letters guessed so far, as sorted lowercase ASCII letter bytes.
        guessed: Vec<u8>,
        /// Wrong guesses so far.
        misses: u8,
        /// Wrong guesses that lose the game.
        max_misses: u8,
        /// The full word, only once the game is over; empty while playing.
        answer: String,
    },
    /// Blackjack: one solo hand against the automated dealer. Seat 0 is
    /// the player; the dealer plays inside the move that settles the hand.
    ///
    /// **Move codes:** 0 = Hit, 1 = Stand. A card byte is
    /// `rank * 4 + suit` (rank 1–13, 1 = ace; suit 0–3).
    Blackjack {
        /// Player cards, in deal order.
        player: Vec<u8>,
        /// Dealer cards, in deal order (upcard first, hole card second);
        /// includes the hole card even while it is hidden — mask it from
        /// `hole_hidden`.
        dealer: Vec<u8>,
        /// True while the dealer's hole card is still face down.
        hole_hidden: bool,
        /// Best player total (aces demoted from 11 to 1 as needed).
        player_value: u8,
        /// Dealer total of the visible cards: only the upcard while the
        /// hole is hidden, the full hand once revealed.
        dealer_value: u8,
    },
    /// Farkle: race to 1000 with five dice. Seat 0 rolls first.
    ///
    /// **Move codes:** 0 = Roll, 1 = Bank, `100 + mask` = Keep the dice
    /// selected by `mask` (bit `i` = die `i`, masks 1–31).
    Farkle {
        /// Banked scores by seat: `[seat 0, seat 1]`.
        scores: Vec<u16>,
        /// Points kept this turn but not yet banked (lost on a Farkle).
        turn_total: u16,
        /// Die faces by position. 0 = not in play (not rolled this roll,
        /// or set aside by a keep — see `kept`).
        dice: Vec<u8>,
        /// Per-die flags for dice set aside by keeps this turn.
        kept: Vec<bool>,
        /// Current phase: 0 = must roll, 1 = must keep, 2 = roll or bank.
        phase: u8,
    },
    /// Nonogram: paint cells to match the number clues. Solo game, seat 0.
    ///
    /// **Move codes:** `0..rows*cols-1` = toggle filled on that cell
    /// (row-major); `1000 + cell` = toggle cross on that cell.
    Nonogram {
        rows: u8,
        cols: u8,
        /// Player marks, len `rows*cols`, row-major: 0 empty, 1 filled,
        /// 2 cross.
        cells: Vec<u8>,
        /// Clue runs flattened: len `rows*8`, 0-padded at the end of each
        /// line (an all-empty line is `[0]` then padding).
        row_clues: Vec<u8>,
        /// Column clues, same flattening: len `cols*8`.
        col_clues: Vec<u8>,
        /// Whether each row's filled runs already match its clue.
        row_done: Vec<bool>,
        /// Whether each column's filled runs already match its clue.
        col_done: Vec<bool>,
    },
    /// Lights Out: press cells to turn every light off. Solo game, seat 0.
    ///
    /// **Move code:** the cell pressed (0–24, row-major).
    LightsOut {
        /// Len 25, row-major: whether each light is on.
        lights: Vec<bool>,
        /// Presses played this game (the initial scramble is not counted).
        presses: u16,
    },
    /// Peg Solitaire: jump pegs over neighbours into empty holes on the
    /// 33-hole English board. Solo game, seat 0.
    ///
    /// **Move code:** `from * 33 + to` (hole indices 0–32, row-major over
    /// the valid cells of the 7×7 lattice).
    PegSolitaire {
        /// Len 33, by hole index: whether a peg sits there.
        pegs: Vec<bool>,
        /// Pegs remaining.
        pegs_left: u8,
        /// From-hole of the last jump, or `None` before the first move.
        last_from: Option<u8>,
        /// To-hole of the last jump, or `None` before the first move.
        last_to: Option<u8>,
    },
    /// 15 Puzzle: slide tiles into order, blank ending bottom-right.
    /// Solo game, seat 0.
    ///
    /// **Move code:** the position tapped (0–15, row-major); legal only
    /// for a tile orthogonally adjacent to the blank.
    FifteenPuzzle {
        /// Len 16, row-major: 0 = blank, else tile number 1–15.
        tiles: Vec<u8>,
        /// Slides played this game (the initial scramble is not counted).
        moves: u16,
    },
    /// Flow: draw a path between each pair of matching endpoints.
    /// Solo game, seat 0.
    ///
    /// **Move codes:** the tapped cell (0..rows*cols-1), or 255 to clear
    /// the path currently being drawn.
    Flow {
        rows: u8,
        cols: u8,
        /// Flattened endpoints: `[pair0a, pair0b, pair1a, pair1b, …]`.
        endpoints: Vec<u8>,
        /// Len `rows*cols`: −1 empty, else the owning pair index (path
        /// cells and endpoints alike).
        owner: Vec<i8>,
        /// Pair being drawn: −1 when none is selected.
        selected: i8,
        /// Whether each pair is connected end to end.
        completed: Vec<bool>,
        pair_count: u8,
    },
    /// Word Scramble: rearrange the tiles to spell the hidden word.
    /// Solo game, seat 0.
    ///
    /// **Move codes:** 0 = submit (check the arrangement);
    /// `1 + from*8 + to` = swap the tiles at positions `from` and `to`.
    WordScramble {
        /// Current letters, lowercase, in tile order.
        tiles: String,
        /// Number of tiles.
        word_length: u8,
        /// Wrong submits so far.
        wrong: u8,
        /// Wrong submits that lose the game.
        max_wrong: u8,
        /// The hidden word, only once the game is over; empty while
        /// playing.
        answer: String,
    },
    /// Word Ladder: reach the target word one letter at a time.
    /// Solo game, seat 0.
    ///
    /// **Move code:** the submitted word packed 5 bits per letter
    /// (letter codes 1–26 for a–z, slot `i` at shift `5*i`).
    WordLadder {
        /// Current word, lowercase.
        current: String,
        /// Goal word, lowercase (public — it is the point of the game).
        target: String,
        /// First word, lowercase.
        start: String,
        /// Submissions used so far.
        steps: u16,
        /// Optimal ladder length in submissions.
        par: u8,
        /// Submissions allowed.
        max_steps: u8,
        /// Words visited incl. the start word, in order.
        used: Vec<String>,
        /// Full dictionary, alphabetical.
        words: Vec<String>,
    },
    /// Go Fish: ask for a rank you hold, make books of four. Seat 0
    /// moves first. A card byte is `rank * 4 + suit` (rank 1–13,
    /// suit 0–3).
    ///
    /// **Move codes:** 0 = draw from the pond (empty-hand case only);
    /// `rank` (1–13) = ask the opponent for that rank.
    GoFish {
        /// Seat 0's cards, sorted by (rank, suit).
        hand0: Vec<u8>,
        /// Seat 1's cards, sorted by (rank, suit).
        hand1: Vec<u8>,
        /// Cards left in the pond.
        pond_count: u8,
        /// Books laid down, `[seat 0, seat 1]`.
        books: Vec<u8>,
        /// Rank of the last ask: 0 = none yet, else 1–13.
        last_ask_rank: u8,
        /// Cards taken by the last ask (0 = "go fish").
        last_caught: u8,
        /// Card drawn by the last Go Fish / Draw move: −1 = none, else
        /// the card byte.
        last_drew: i8,
    },
    /// Crazy Eights: match the discard top by suit or rank, or play an
    /// 8 (wild — choose the new suit in the same move). Seat 0 moves
    /// first. A card byte is `rank * 4 + suit` (rank 1–13, suit 0–3).
    ///
    /// **Move codes:** `card*4 + suit` = play `card` (the suit is the
    /// chosen active suit after the play); 1000 = draw from the pile;
    /// 1001 = pass (stuck: nothing playable and nothing to draw).
    CrazyEights {
        /// Seat 0's cards, sorted by (suit, rank).
        hand0: Vec<u8>,
        /// Seat 1's cards, sorted by (suit, rank).
        hand1: Vec<u8>,
        /// Suit to match (0–3).
        active_suit: u8,
        /// Discard top card byte.
        top_card: u8,
        /// Cards left in the draw pile.
        pond_count: u8,
        /// Most recently played card byte: −1 = none yet.
        last_played: i8,
    },
    /// Mastermind: crack the hidden four-colour code. Solo game, seat 0.
    ///
    /// **Move code:** the guess packed base-six,
    /// `((c0 * 6 + c1) * 6 + c2) * 6 + c3` (colours 0–5), 0–1295.
    Mastermind {
        /// Guesses made so far, flattened four pegs per guess, in order.
        guesses: Vec<u8>,
        /// Feedback per guess, flattened as (black, white) pairs, in order.
        feedback: Vec<u8>,
        /// Guesses that lose the game.
        max_guesses: u8,
        /// The hidden code, only once the game is over; empty while playing.
        code: Vec<u8>,
    },
    /// Yahtzee: roll five dice (three rolls per turn), keep dice, and
    /// score each category once. Solo game, seat 0.
    ///
    /// **Move codes:** 0 = roll the unkept dice; `10 + die` = toggle
    /// keeping die `die` (0–4); `100 + category` = score in that
    /// category (0–12).
    Yahtzee {
        /// Die faces by position; 0 = not yet rolled this turn.
        dice: Vec<u8>,
        /// Per-die keep flags for the next roll.
        kept: Vec<bool>,
        /// Rolls remaining this turn.
        rolls_left: u8,
        /// Scorecard by category: −1 = still open, else points scored.
        scores: Vec<i16>,
        /// Total score, including the upper-section bonus once earned.
        total: u16,
    },
    /// Liar's Dice: bid on how many dice (both hands together) show a
    /// face, or challenge the standing bid as a lie. Seat 0 bids first.
    ///
    /// **Move codes:** `count * 8 + face` = bid (count 1–10, face 1–6);
    /// 255 = challenge the standing bid.
    LiarsDice {
        /// Seat 0's dice (faces 1–6).
        hand0: Vec<u8>,
        /// Seat 1's dice (faces 1–6).
        hand1: Vec<u8>,
        /// Dice remaining per seat: `[seat 0, seat 1]`.
        dice_counts: Vec<u8>,
        /// The standing bid as `[count, face]`, or empty when none stands.
        current_bid: Vec<u8>,
        /// Seat that made the standing bid: −1 = none.
        last_bidder: i8,
        /// Seat that challenged to resolve the previous round: −1 = none yet.
        last_challenger: i8,
    },
    /// Card Bluff: bid on how many hidden cards (both hands together) are
    /// of a rank, or challenge the standing bid as a bluff. Seat 0 bids
    /// first. A card byte is `rank_index * 4 + suit` (rank_index 0–12 =
    /// Ace–King, suit 0–3), i.e. 0–51 sorted by rank then suit.
    ///
    /// **Move codes:** `count * 16 + rank` = bid (count 1–10, rank 1–13);
    /// 255 = challenge the standing bid.
    CardBluff {
        /// Seat 0's cards (codes 0–51).
        hand0: Vec<u8>,
        /// Seat 1's cards (codes 0–51).
        hand1: Vec<u8>,
        /// Cards remaining per seat: `[seat 0, seat 1]`.
        card_counts: Vec<u8>,
        /// The standing bid as `[count, rank]`, or empty when none stands.
        current_bid: Vec<u8>,
        /// Seat that made the standing bid: −1 = none.
        last_bidder: i8,
        /// Seat that challenged to resolve the previous round: −1 = none yet.
        last_challenger: i8,
    },
    /// Set: tap three cards that form a set (same or different on every
    /// attribute). Solo game, seat 0.
    ///
    /// **Move code:** the board position tapped (0–20).
    SetGame {
        /// Board slots in position order: a card id 0–80, or 255 for a
        /// claimed slot that could not be refilled.
        cards: Vec<u8>,
        /// One flag per board slot, aligned with `cards`: whether tapped.
        selected: Vec<bool>,
        /// Sets claimed so far.
        sets_found: u16,
        /// Wrong three-card claims so far.
        mistakes: u16,
        /// Cards still in the deck (not yet dealt to the board).
        deck_count: u16,
    },
    /// Klondike solitaire: build the foundations up by suit. Solo game,
    /// seat 0. A card byte is `rank * 4 + suit` (rank 1–13, suit 0–3).
    ///
    /// **Move codes:** 0 = draw/recycle; `100 + col` = waste to tableau;
    /// 200 = waste to foundation; `300 + col` = tableau to foundation;
    /// `1000 + (from * 7 + to) * 16 + count` = tableau to tableau;
    /// `4000 + suit * 7 + to` = foundation to tableau.
    Klondike {
        /// Stock cards, bottom to top (the last card is drawn next).
        stock: Vec<u8>,
        /// Waste cards, bottom to top (the last card is playable).
        waste: Vec<u8>,
        /// Foundation top cards by suit, 4 entries; 255 = empty pile.
        foundations: Vec<u8>,
        /// Cards on each foundation by suit: `[suit 0..3]`.
        foundation_counts: Vec<u8>,
        /// All tableau cards flattened in pile order (pile 0 first, each
        /// pile bottom to top); slice it with `tableau_counts`.
        tableau: Vec<u8>,
        /// Tableau pile sizes, in pile order (7 entries).
        tableau_counts: Vec<u8>,
        /// Face-up card count at the top of each tableau pile (7 entries).
        face_up: Vec<u8>,
    },
    /// FreeCell: build the foundations up by suit. Solo game, seat 0.
    /// A card byte is `rank * 4 + suit` (rank 1–13, suit 0–3); 255 marks
    /// an empty free cell or foundation.
    ///
    /// **Move code:** packed — `kind << 13 | from_zone << 9 | to_zone << 5
    /// | count << 1` (tableau zones 0–7, free-cell zones 8–11, foundation
    /// zones 12–15; kind 0 = tableau to tableau, 1 = tableau to free
    /// cell, 2 = free cell to tableau, 3 = tableau to foundation,
    /// 4 = free cell to foundation, 5 = foundation to tableau).
    FreeCell {
        /// All tableau cards flattened in column order (column 0 first,
        /// each column bottom to top); slice it with `tableau_counts`.
        tableau: Vec<u8>,
        /// Cards per tableau column (8 entries).
        tableau_counts: Vec<u8>,
        /// Free-cell cards by index (4 entries); 255 = unoccupied.
        free_cells: Vec<u8>,
        /// Foundation top cards by suit (4 entries); 255 = empty.
        foundations: Vec<u8>,
        /// Cards on each foundation by suit: `[suit 0..3]`.
        foundation_counts: Vec<u8>,
    },
    /// Simon: repeat the growing colour sequence. Solo game, seat 0.
    ///
    /// **Move codes:** 0..`pad_count` = press that pad (Easy 0–3:
    /// red, green, blue, yellow; Medium adds 4–5; Hard adds 6–7);
    /// 255 = begin input once playback finishes.
    Simon {
        /// Difficulty tier: 0 = Easy, 1 = Medium, 2 = Hard.
        level: u8,
        /// Pads in play at this level (4 / 6 / 8): how many pads to
        /// draw and which move codes are presses.
        pad_count: u8,
        /// Rounds that must be completed to win at this level
        /// (20 / 28 / 36).
        target: u16,
        /// The full sequence to repeat, colour codes `0..pad_count`.
        sequence: Vec<u8>,
        /// Colours correctly pressed in the current round so far.
        input_pos: u16,
        /// Current phase: 0 = showing, 1 = input, 2 = over.
        phase: u8,
        /// Rounds completed so far.
        score: u16,
    },
    /// Number Guess: find the secret number. Solo game, seat 0.
    ///
    /// **Move code:** the guessed value itself (`min_guess..=max_guess`).
    NumberGuess {
        min_guess: u16,
        max_guess: u16,
        /// Last guess submitted, or 0 before the first guess.
        last_guess: u16,
        /// Feedback of the last guess: 0 none, 1 too low, 2 too high,
        /// 3 correct.
        last_feedback: u8,
        /// 0 none, 1 warmer, 2 colder, 3 same distance as the previous guess.
        warmth: u8,
        /// 0 none, 1 hot, 2 warm, 3 cold (of the last guess).
        proximity: u8,
        guesses_used: u8,
        max_guesses: u8,
        /// Guesses in submission order.
        history: Vec<u16>,
        /// The secret, only once the game is over; 0 while playing.
        secret: u16,
    },
    /// Higher or Lower: call whether the next card ranks higher or lower.
    /// Solo game, seat 0. A card byte is `rank * 4 + suit` (rank 1–13,
    /// suit 0–3).
    ///
    /// **Move codes:** 0 = Higher, 1 = Lower.
    HigherOrLower {
        current_card: u8,
        /// −1 before the first call, else the previous current card.
        prev_card: i8,
        streak: u8,
        best_streak: u8,
        lives: u8,
        score: u16,
        cards_left: u8,
        /// −1 none, 0 higher, 1 lower.
        last_call: i8,
        /// 0 none, 1 correct, 2 wrong, 3 tie.
        last_result: u8,
    },
    /// Sokoban: push every box onto a goal. Solo game, seat 0. Cells are
    /// `row * cols + col`, row-major.
    ///
    /// **Move code:** direction — 0 = Up, 1 = Right, 2 = Down, 3 = Left.
    Sokoban {
        rows: u8,
        cols: u8,
        /// Len `rows*cols`: whether each cell is a wall.
        walls: Vec<bool>,
        /// Len `rows*cols`: whether each cell is a goal.
        goals: Vec<bool>,
        /// Box cells, sorted.
        boxes: Vec<u8>,
        player: u8,
        moves: u16,
        pushes: u16,
        /// −1 none, else the direction code (0–3) of the last applied move.
        last_dir: i8,
    },
    /// TriPeaks Solitaire: clear the three peaks onto the waste. Solo
    /// game, seat 0. A card byte is `rank * 4 + suit` (rank 1–13,
    /// suit 0–3). Positions are `peak*6 + offset` (0 = top).
    ///
    /// **Move codes:** 0 = Draw; `1 + pos` = Play the face-up card at
    /// position `pos` (1–18).
    TriPeaks {
        /// Len 18 card bytes (face-down ones render as backs via `face_up`).
        tableau: Vec<u8>,
        removed: Vec<bool>,
        face_up: Vec<bool>,
        /// Waste bottom→top (the last card is playable).
        waste: Vec<u8>,
        stock_count: u8,
        score: u16,
        removed_count: u8,
    },
    /// Dominoes: match ends to empty your hand (double-six). Seat 0
    /// plays first. A tile byte is `(min << 3) | max`; chain tiles are
    /// oriented `(left << 3) | right`.
    ///
    /// **Move codes:** `tile*2 + end` = Play `tile` on `end`
    /// (0 = Left, 1 = Right; the first play of the game uses end 0);
    /// 1000 = Draw; 1001 = Pass.
    Dominoes {
        hand0: Vec<u8>,
        hand1: Vec<u8>,
        boneyard_count: u8,
        /// Oriented chain tiles, left→right.
        chain: Vec<u8>,
        /// −1 if the chain is empty, else 0–6.
        left_end: i8,
        /// −1 if the chain is empty, else 0–6.
        right_end: i8,
        /// −1 none, else the last played packed tile byte.
        last_played: i8,
        /// −1 none, 0 left, 1 right.
        last_end: i8,
    },
    /// Dice Poker: reroll poker dice across rounds, first to ten round
    /// wins takes the game. Seat 0 starts round 1. Dice are faces 1–6.
    ///
    /// **Move codes:** keep-mask 0–31 = RollAgain (bit `i` keeps die `i`
    /// of the mover); 100 = Stand; 101 = NextRound.
    DicePoker {
        hand0: Vec<u8>,
        hand1: Vec<u8>,
        /// 0 rolling, 1 showdown.
        phase: u8,
        /// Current seat's rolls this turn (1–3).
        rolls_used: u8,
        /// `[seat 0, seat 1]` rounds won.
        round_wins: Vec<u8>,
        round_number: u16,
        /// −1 none yet, 0/1 winning seat, 2 drawn round.
        last_winner: i8,
        /// `[cat0, cat1]` hand categories 0–7 (names in the core consts).
        categories: Vec<u8>,
    },
    /// Tangram: fit the seven tans onto the silhouette. Solo game,
    /// seat 0. Board cells are row-major over the `width × height` grid.
    ///
    /// **Move codes:** generic `piece*8 + action` (action 0 = Rotate,
    /// 1 = Flip, 2–5 = Nudge Up/Right/Down/Left), 0–55;
    /// `100 + piece*80 + cell` = PlaceAt (100–659).
    Tangram {
        width: u8,
        height: u8,
        /// Len `width*height` silhouette cells.
        target: Vec<bool>,
        /// Len `width*height`: −1 empty, else the lowest covering piece id.
        owner: Vec<i8>,
        /// Len `width*height`: whether ≥2 pieces cover the cell.
        overlap: Vec<bool>,
        /// Anchor x per piece (7 entries).
        piece_x: Vec<i8>,
        /// Anchor y per piece (7 entries; 8 = tray row).
        piece_y: Vec<i8>,
        /// Rotation 0–3 per piece.
        piece_rot: Vec<u8>,
        /// Flip bit per piece.
        piece_flip: Vec<bool>,
        moves: u16,
    },
    // Wave-7 variants below keep doc comments short on purpose: the
    // UniFFI metadata buffer for this enum is size-limited (E0080).
    /// Block Blast. Solo. Moves: slot*100+anchor, 300+slot rotate, 310+slot flip.
    BlockBlast {
        cells: Vec<u8>,
        tray: Vec<u8>,
        tray_rot: Vec<u8>,
        tray_flip: Vec<bool>,
        score: u32,
        lines: u32,
        last_cleared: Vec<u8>,
    },
    /// Connections. Solo. Moves: 0-15 toggle, 16 submit, 17 clear.
    Connections {
        words: Vec<String>,
        selected_mask: u32,
        solved: Vec<u8>,
        mistakes_left: u8,
        solved_categories: Vec<String>,
    },
    /// Water Sort. Solo. Move: from*16+to pour.
    WaterSort { tubes: Vec<u8>, tube_len: Vec<u8>, capacity: u8, moves: u16, completed: u8 },
    /// Battleship. Moves: 0-99 fire; place 1000+(ship-1)*200+anchor*2+vertical.
    Battleship {
        phase: u8,
        fleet0: Vec<u8>,
        fleet1: Vec<u8>,
        shots0: Vec<u8>,
        shots1: Vec<u8>,
        sunk0: Vec<u8>,
        sunk1: Vec<u8>,
        turn: u8,
        last_shooter: i8,
        last_cell: i16,
        last_result: u8,
        last_sunk_ship: u8,
    },
    /// Match 3 Swap. Solo. Move: lo*64+hi swap.
    Match3 {
        gems: Vec<u8>,
        selected: i8,
        last_swapped: Vec<u8>,
        last_cleared: Vec<u8>,
        moves_left: u16,
        score: u32,
        target: u32,
    },
    /// Gin Rummy. Moves: 0 stock, 1 discard-pile, 2 knock, 3 next hand, 100+card discard.
    GinRummy {
        hand0: Vec<u8>,
        hand1: Vec<u8>,
        stock_count: u8,
        discard_top: i16,
        phase: u8,
        deadwood: Vec<i8>,
        hand_scores: Vec<u16>,
        match_scores: Vec<u16>,
    },
    /// Quoridor. Moves: 0-80 pawn cell; walls via wall_move (>=128).
    Quoridor { pawns: Vec<u8>, walls: Vec<u16>, walls_left: Vec<u8>, last_wall: i16 },
    /// Spelling Bee. Solo. Moves: 0-6 tap, 7 delete, 8 submit, 9 shuffle, 10 hint, 11 finish.
    SpellingBee {
        letters: Vec<u8>,
        current: Vec<u8>,
        found: Vec<String>,
        score: u32,
        invalid: u8,
        last_invalid: u8,
        pangram_found: bool,
        hints_used: u8,
        hint_length: u8,
    },
    /// Video Poker. Solo. Moves: 0-4 hold, 10 draw, 20 deal, 100+bet.
    VideoPoker {
        hand: Vec<u8>,
        held_mask: u8,
        credits: u32,
        bet: u8,
        phase: u8,
        last_category: u8,
        last_payout: u32,
    },
    /// Onitama. Moves: pack_move(from,to,card) / pack_pass(card).
    Onitama { cells: Vec<i8>, cards: Vec<u8>, last_move: Vec<u8> },
    /// Mahjong Solitaire. Solo. Move: tile id 0-143.
    MahjongSolitaire {
        xs: Vec<u8>,
        ys: Vec<u8>,
        zs: Vec<u8>,
        faces: Vec<u8>,
        removed: Vec<bool>,
        free: Vec<bool>,
        selected: i16,
        layout: u8,
    },
    /// Emoji Guess. Solo. Moves: 0-3 pick; after a pick any 0-3 advances.
    EmojiGuess {
        emojis: String,
        category: String,
        options: Vec<String>,
        answer_index: u8,
        round: u32,
        score: u32,
        streak: u32,
        lives_left: u32,
        picked: i8,
        picked_correct: bool,
    },
}

pub(super) fn board_view(session: &AnySession) -> BoardView {
    match session {
        AnySession::TicTacToe(s) => {
            let g = s.state();
            BoardView::TicTacToe {
                cells: g
                    .cells()
                    .iter()
                    .map(|c| match c {
                        tictactoe::Mark::Empty => Mark::Empty,
                        tictactoe::Mark::X => Mark::X,
                        tictactoe::Mark::O => Mark::O,
                    })
                    .collect(),
                winning_line: g.winning_line().map(|l| l.to_vec()).unwrap_or_default(),
            }
        }
        AnySession::FourInARow(s) => {
            let g = s.state();
            BoardView::FourInARow {
                cells: g.cells().iter().map(|&c| seat_or_empty(c)).collect(),
                winning_cells: g
                    .winning_cells()
                    .into_iter()
                    .map(|(col, row)| row * four_in_a_row::COLS + col)
                    .collect(),
                last_row: s.history().last().map(|&col| g.height(col) - 1),
            }
        }
        AnySession::Checkers(s) => {
            let g = s.state();
            let moves = if s.outcome().is_over() {
                Vec::new()
            } else {
                g.moves_with_prefix(&[])
                    .iter()
                    .enumerate()
                    .map(|(code, m)| CheckersMoveView {
                        // Codes are indices into this sorted list (see
                        // Checkers::encode_move): no per-move regeneration.
                        code: code as u32,
                        path: m.path().to_vec(),
                        captured: m.captured_squares(),
                        crowns: g.crowns(m),
                    })
                    .collect()
            };
            let last = s.history().last();
            BoardView::Checkers {
                squares: g
                    .squares()
                    .iter()
                    .map(|p| match p {
                        None => CheckerSquare::Empty,
                        Some(checkers::Piece { seat, king }) => {
                            CheckerSquare::Piece { seat: *seat, king: *king }
                        }
                    })
                    .collect(),
                must_capture: moves.first().is_some_and(|m| !m.captured.is_empty()),
                moves,
                last_path: last.map(|m| m.path().to_vec()).unwrap_or_default(),
                last_captured: last.map(|m| m.captured_squares()).unwrap_or_default(),
            }
        }
        AnySession::DotsBoxes(s) => {
            let g = s.state();
            BoardView::DotsBoxes {
                rows: g.rows(),
                cols: g.cols(),
                lines: (0..g.line_count()).map(|l| seat_or_empty(g.line_owner(l))).collect(),
                boxes: (0..g.box_count()).map(|b| seat_or_empty(g.box_owner(b))).collect(),
                scores: g.scores().to_vec(),
                last_completed: g.last_completed_boxes(),
            }
        }
        AnySession::Ludo(s) => {
            let g = s.state();
            BoardView::Ludo {
                pawns: (0..16).map(|i| g.pawn_position(i)).collect(),
                to_move: g.to_move(),
                dice: g.dice(),
                roll_pending: g.roll_pending(),
                finished: g.finished(),
            }
        }
        AnySession::Chess(s) => {
            let g = s.state();
            let last = g.last_move();
            let squares: Vec<i8> = (0..64).map(|i| g.piece_at(i as u8).unwrap_or(-1)).collect();
            // Captured trays: opponent pieces missing vs the initial set.
            const INITIAL: [u32; 6] = [8, 2, 2, 2, 1, 1];
            let captured = |capturer: u8| -> Vec<i8> {
                let opp = 1 - capturer;
                let mut out = Vec::new();
                for t in 0..5u8 {
                    let present = squares
                        .iter()
                        .filter(|&&c| c != -1 && ((c as u8) >> 7) == opp && ((c as u8) & 7) == t)
                        .count() as u32;
                    let missing = INITIAL[t as usize].saturating_sub(present);
                    for _ in 0..missing {
                        out.push(((opp << 7) | t) as i8);
                    }
                }
                out
            };
            let captured0 = captured(0);
            let captured1 = captured(1);
            BoardView::Chess {
                squares,
                last_from: last.map(|m| m.from),
                last_to: last.map(|m| m.to),
                castling: g.castling(),
                en_passant: g.en_passant(),
                halfmove: g.halfmove(),
                fullmove: g.fullmove(),
                moves: g
                    .legal_moves_as_chess_moves()
                    .iter()
                    .map(|m| ChessMoveView {
                        code: g.encode_move((m.from, m.to, m.promotion)),
                        from: m.from,
                        to: m.to,
                        capture: m.is_capture(),
                        castle: m.is_castle(),
                        promotion: m.promotion,
                    })
                    .collect(),
                in_check: g.side_to_move_in_check(),
                captured_by_seat0: captured0,
                captured_by_seat1: captured1,
            }
        }
        AnySession::WordHunch(s) => {
            let g = s.state();
            let word_length = g.word_length();
            let cell_count = usize::from(word_length) * 6;
            BoardView::WordHunch {
                letters: (0..cell_count).map(|i| g.letter(i as u8)).collect(),
                states: (0..cell_count).map(|i| g.cell_state(i as u8) as u8).collect(),
                row: g.row(),
                col: g.col(),
                word_length,
                words: g.valid_words(),
                answer: String::from_utf8_lossy(g.answer()).into_owned(),
            }
        }
        AnySession::Reversi(s) => {
            let g = s.state();
            let history = s.history();
            let last_move = history.last().copied();
            // The flipped discs aren't stored in the position, so replay
            // the log up to the last move and ask that position (same
            // seat to move) what the last placement flips.
            let flipped = match last_move {
                Some(last) => {
                    let mut replay = Reversi::new();
                    for &mv in &history[..history.len() - 1] {
                        replay.apply(mv);
                    }
                    replay.flips_for_move(last)
                }
                None => Vec::new(),
            };
            BoardView::Reversi {
                cells: g.cells().to_vec(),
                legal_moves: if s.outcome().is_over() {
                    Vec::new()
                } else {
                    g.legal_moves_for(g.to_move())
                },
                last_move,
                flipped,
                scores: g.scores().to_vec(),
            }
        }
        AnySession::Gomoku(s) => {
            let g = s.state();
            BoardView::Gomoku {
                cells: g.cells().iter().map(|&c| seat_or_empty(c)).collect(),
                last_move: g.last_move(),
                winning_line: g.winning_line(),
            }
        }
        AnySession::Mancala(s) => {
            let g = s.state();
            BoardView::Mancala {
                pits: g.pits().iter().map(|&p| p as i8).collect(),
                last_move: s.history().last().copied(),
            }
        }
        AnySession::Pig(s) => {
            let g = s.state();
            BoardView::Pig {
                scores: g.scores().to_vec(),
                turn_total: g.turn_total(),
                dice: g.dice(),
            }
        }
        AnySession::Hanoi(s) => {
            let g = s.state();
            BoardView::Hanoi {
                peg_of_disc: g.peg_of().to_vec(),
                disc_count: g.discs(),
                min_moves: g.min_moves(),
            }
        }
        AnySession::Tiles2048(s) => {
            let g = s.state();
            BoardView::Tiles2048 { cells: g.cells().to_vec(), score: g.score() }
        }
        AnySession::NineMensMorris(s) => {
            let g = s.state();
            BoardView::NineMensMorris {
                points: g.points().to_vec(),
                phase: g.phase_code(),
                hand: g.hand_counts().to_vec(),
                must_capture: g.must_capture(),
                last_move: g.last_move_code(),
            }
        }
        AnySession::Backgammon(s) => {
            let g = s.state();
            BoardView::Backgammon {
                points: g.points().to_vec(),
                bar: g.bar().to_vec(),
                borne_off: g.borne_off().to_vec(),
                dice: g.dice().to_vec(),
                last_move: g.last_move(),
            }
        }
        AnySession::UltimateTicTacToe(s) => {
            let g = s.state();
            BoardView::UltimateTicTacToe {
                cells: g.cells().to_vec(),
                sub_results: g.sub_results().to_vec(),
                active_board: seat_or_empty(g.active_board()),
                winning_line: g.winning_line(),
            }
        }
        AnySession::Hangman(s) => {
            let g = s.state();
            BoardView::Hangman {
                pattern: g.pattern(),
                guessed: g
                    .guessed()
                    .iter()
                    .enumerate()
                    .filter(|&(_, &guessed)| guessed)
                    .map(|(i, _)| b'a' + i as u8)
                    .collect(),
                misses: g.misses(),
                max_misses: g.max_misses(),
                // Reveal the word only once the game is over.
                answer: if s.outcome().is_over() {
                    String::from_utf8_lossy(g.answer()).into_owned()
                } else {
                    String::new()
                },
            }
        }
        AnySession::Blackjack(s) => {
            let g = s.state();
            BoardView::Blackjack {
                player: g.player().to_vec(),
                dealer: g.dealer().to_vec(),
                hole_hidden: g.dealer_hole_hidden(),
                player_value: g.player_value(),
                dealer_value: g.dealer_value(),
            }
        }
        AnySession::Farkle(s) => {
            let g = s.state();
            BoardView::Farkle {
                scores: g.scores().to_vec(),
                turn_total: g.turn_total(),
                // Kept dice are cleared to 0 by the core; pass faces as-is
                // (the `kept` flags mark the set-aside dice).
                dice: g.dice().to_vec(),
                kept: g.kept().to_vec(),
                phase: g.phase(),
            }
        }
        AnySession::Nonogram(s) => {
            let g = s.state();
            // Flatten each line's clue runs into fixed `CLUE_SLOTS`-wide
            // rows, 0-padded (the `[0]` empty-line clue rides along).
            let flatten = |lines: Vec<Vec<u8>>| -> Vec<u8> {
                let mut out = Vec::with_capacity(lines.len() * nonogram::CLUE_SLOTS);
                for line in &lines {
                    for slot in 0..nonogram::CLUE_SLOTS {
                        out.push(line.get(slot).copied().unwrap_or(0));
                    }
                }
                out
            };
            BoardView::Nonogram {
                rows: g.rows(),
                cols: g.cols(),
                cells: g.cells().to_vec(),
                row_clues: flatten(g.row_clues()),
                col_clues: flatten(g.col_clues()),
                row_done: (0..g.rows()).map(|r| g.row_done(r)).collect(),
                col_done: (0..g.cols()).map(|c| g.col_done(c)).collect(),
            }
        }
        AnySession::LightsOut(s) => {
            let g = s.state();
            BoardView::LightsOut { lights: g.lights().to_vec(), presses: g.presses() }
        }
        AnySession::PegSolitaire(s) => {
            let g = s.state();
            // The core stores no last-move accessor; decode it from the
            // history's last code (`from * 33 + to`).
            let last = s.history().last().copied();
            BoardView::PegSolitaire {
                pegs: g.pegs().to_vec(),
                pegs_left: g.pegs_left(),
                last_from: last.map(|code| (code / 33) as u8),
                last_to: last.map(|code| (code % 33) as u8),
            }
        }
        AnySession::FifteenPuzzle(s) => {
            let g = s.state();
            BoardView::FifteenPuzzle { tiles: g.tiles().to_vec(), moves: g.moves() }
        }
        AnySession::Flow(s) => {
            let g = s.state();
            BoardView::Flow {
                rows: g.rows(),
                cols: g.cols(),
                endpoints: g.endpoints().iter().flat_map(|&(a, b)| [a, b]).collect(),
                owner: (0..g.cells()).map(|cell| g.owner(cell)).collect(),
                selected: seat_or_empty(g.selected()),
                completed: (0..g.pair_count()).map(|p| g.is_completed(p)).collect(),
                pair_count: g.pair_count(),
            }
        }
        AnySession::WordScramble(s) => {
            let g = s.state();
            BoardView::WordScramble {
                tiles: String::from_utf8_lossy(g.tiles()).into_owned(),
                word_length: g.word_length(),
                wrong: g.wrong(),
                max_wrong: g.max_wrong(),
                // Reveal the word only once the game is over.
                answer: if s.outcome().is_over() {
                    String::from_utf8_lossy(g.answer()).into_owned()
                } else {
                    String::new()
                },
            }
        }
        AnySession::WordLadder(s) => {
            let g = s.state();
            let word = |bytes: &[u8]| String::from_utf8_lossy(bytes).into_owned();
            BoardView::WordLadder {
                current: word(g.current()),
                target: word(g.target()),
                start: word(g.start()),
                steps: u16::from(g.steps_used()),
                par: g.par(),
                max_steps: g.max_steps(),
                used: g.used_words(),
                words: g.dictionary(),
            }
        }
        AnySession::GoFish(s) => {
            let g = s.state();
            BoardView::GoFish {
                hand0: g.hand(0).to_vec(),
                hand1: g.hand(1).to_vec(),
                pond_count: g.pond_count(),
                books: g.books().to_vec(),
                last_ask_rank: g.last_ask_rank(),
                last_caught: g.last_caught(),
                last_drew: g.last_drew().map_or(-1, |card| card as i8),
            }
        }
        AnySession::CrazyEights(s) => {
            let g = s.state();
            BoardView::CrazyEights {
                hand0: g.hand(0).to_vec(),
                hand1: g.hand(1).to_vec(),
                active_suit: g.active_suit(),
                top_card: g.top_card(),
                pond_count: g.pond_count(),
                last_played: g.last_played().map_or(-1, |card| card as i8),
            }
        }
        AnySession::Mastermind(s) => {
            let g = s.state();
            BoardView::Mastermind {
                guesses: g.guesses().iter().flat_map(|guess| guess.iter().copied()).collect(),
                feedback: g.feedback().iter().flat_map(|&(black, white)| [black, white]).collect(),
                max_guesses: g.max_guesses(),
                // Reveal the code only once the game is over.
                code: if s.outcome().is_over() { g.secret().to_vec() } else { Vec::new() },
            }
        }
        AnySession::Yahtzee(s) => {
            let g = s.state();
            BoardView::Yahtzee {
                dice: g.dice().to_vec(),
                kept: g.kept().to_vec(),
                rolls_left: g.rolls_left(),
                scores: g.scores().to_vec(),
                total: g.total(),
            }
        }
        AnySession::LiarsDice(s) => {
            let g = s.state();
            BoardView::LiarsDice {
                hand0: g.hand(0).to_vec(),
                hand1: g.hand(1).to_vec(),
                dice_counts: g.dice_counts().to_vec(),
                current_bid: g
                    .current_bid()
                    .map(|(count, face)| vec![count, face])
                    .unwrap_or_default(),
                last_bidder: seat_or_empty(g.last_bidder()),
                last_challenger: seat_or_empty(g.last_challenger()),
            }
        }
        AnySession::CardBluff(s) => {
            let g = s.state();
            BoardView::CardBluff {
                hand0: g.hand(0).to_vec(),
                hand1: g.hand(1).to_vec(),
                card_counts: g.card_counts().to_vec(),
                current_bid: g
                    .current_bid()
                    .map(|(count, rank)| vec![count, rank])
                    .unwrap_or_default(),
                last_bidder: seat_or_empty(g.last_bidder()),
                last_challenger: seat_or_empty(g.last_challenger()),
            }
        }
        AnySession::SetGame(s) => {
            let g = s.state();
            BoardView::SetGame {
                cards: g.board().to_vec(),
                selected: g.selected_flags(),
                sets_found: g.sets_found(),
                mistakes: g.mistakes(),
                deck_count: g.deck_count(),
            }
        }
        AnySession::Klondike(s) => {
            let g = s.state();
            BoardView::Klondike {
                stock: g.stock().to_vec(),
                waste: g.waste().to_vec(),
                foundations: g.foundation_tops(),
                foundation_counts: g.foundation_counts().to_vec(),
                tableau: g.tableau().iter().flat_map(|pile| pile.iter().copied()).collect(),
                tableau_counts: g.tableau_counts().to_vec(),
                face_up: g.face_up_counts().to_vec(),
            }
        }
        AnySession::FreeCell(s) => {
            let g = s.state();
            BoardView::FreeCell {
                tableau: g.tableau_flattened(),
                tableau_counts: g.tableau_counts().to_vec(),
                free_cells: g.free_cells().to_vec(),
                foundations: g.foundations().to_vec(),
                foundation_counts: g.foundation_counts().to_vec(),
            }
        }
        AnySession::Simon(s) => {
            let g = s.state();
            BoardView::Simon {
                level: g.level(),
                pad_count: g.pad_count(),
                target: g.target(),
                sequence: g.sequence().to_vec(),
                input_pos: g.input_pos() as u16,
                phase: g.phase_code(),
                score: g.score(),
            }
        }
        AnySession::NumberGuess(s) => {
            let g = s.state();
            BoardView::NumberGuess {
                min_guess: g.min_guess(),
                max_guess: g.max_guess(),
                last_guess: g.last_guess(),
                last_feedback: g.last_feedback(),
                warmth: g.warmth(),
                proximity: g.proximity_band(),
                guesses_used: g.guesses_used(),
                max_guesses: g.max_guesses(),
                history: g.guess_history().to_vec(),
                // Reveal the secret only once the game is over.
                secret: if s.outcome().is_over() { g.secret() } else { 0 },
            }
        }
        AnySession::HigherOrLower(s) => {
            let g = s.state();
            BoardView::HigherOrLower {
                current_card: g.current_card(),
                prev_card: g.prev_card().map_or(-1, |card| card as i8),
                streak: g.streak(),
                best_streak: g.best_streak(),
                lives: g.lives(),
                score: g.score(),
                cards_left: g.cards_left(),
                last_call: g.last_call(),
                last_result: g.last_result(),
            }
        }
        AnySession::Sokoban(s) => {
            let g = s.state();
            let cells = g.rows() * g.cols();
            BoardView::Sokoban {
                rows: g.rows(),
                cols: g.cols(),
                walls: (0..cells).map(|cell| g.is_wall(cell)).collect(),
                goals: (0..cells).map(|cell| g.is_goal(cell)).collect(),
                boxes: g.box_cells(),
                player: g.player(),
                moves: g.moves(),
                pushes: g.pushes(),
                // The core stores no last-direction accessor; decode it
                // from the history tail (`Move` is the direction code).
                last_dir: s.history().last().map_or(-1, |&dir| dir as i8),
            }
        }
        AnySession::TriPeaks(s) => {
            let g = s.state();
            BoardView::TriPeaks {
                tableau: g.tableau().to_vec(),
                removed: (0..18u8).map(|pos| g.removed(pos)).collect(),
                face_up: (0..18u8).map(|pos| g.is_face_up(pos)).collect(),
                waste: g.waste().to_vec(),
                stock_count: g.stock_count(),
                score: g.score(),
                removed_count: g.removed_count(),
            }
        }
        AnySession::Dominoes(s) => {
            let g = s.state();
            BoardView::Dominoes {
                hand0: g.hand(0).to_vec(),
                hand1: g.hand(1).to_vec(),
                boneyard_count: g.boneyard_count(),
                chain: g.chain().to_vec(),
                left_end: g.left_end().map_or(-1, |end| end as i8),
                right_end: g.right_end().map_or(-1, |end| end as i8),
                last_played: g.last_played().map_or(-1, |tile| tile as i8),
                last_end: g.last_end(),
            }
        }
        AnySession::DicePoker(s) => {
            let g = s.state();
            BoardView::DicePoker {
                hand0: g.hand(0).to_vec(),
                hand1: g.hand(1).to_vec(),
                phase: g.phase(),
                rolls_used: g.rolls_used(),
                round_wins: g.round_wins().to_vec(),
                round_number: g.round_number(),
                last_winner: g.last_winner(),
                categories: vec![g.category(0), g.category(1)],
            }
        }
        AnySession::Tangram(s) => {
            let g = s.state();
            // One-pass grids: per-cell cell_owner/cell_overlap rasterised
            // every piece (with a fresh Vec) for every cell.
            let (owner, overlap) = g.owner_overlap_grids();
            BoardView::Tangram {
                width: g.width(),
                height: g.height(),
                target: g.target_cells().to_vec(),
                owner: owner.to_vec(),
                overlap: overlap.to_vec(),
                piece_x: (0..7u8).map(|piece| g.piece_anchor(piece).0).collect(),
                piece_y: (0..7u8).map(|piece| g.piece_anchor(piece).1).collect(),
                piece_rot: (0..7u8).map(|piece| g.piece_rot(piece)).collect(),
                piece_flip: (0..7u8).map(|piece| g.piece_flip(piece)).collect(),
                moves: g.moves(),
            }
        }
        AnySession::BlockBlast(s) => {
            let g = s.state();
            BoardView::BlockBlast {
                cells: g.cells().to_vec(),
                tray: g.tray().to_vec(),
                tray_rot: g.tray_rot().to_vec(),
                tray_flip: g.tray_flip().to_vec(),
                score: g.score(),
                lines: g.lines(),
                last_cleared: g.last_cleared().to_vec(),
            }
        }
        AnySession::Connections(s) => {
            let g = s.state();
            let over = s.outcome().is_over();
            BoardView::Connections {
                words: g.words(),
                selected_mask: g.selected_mask(),
                // While playing this is the player's progress (255 =
                // unsolved); once over, reveal the true group ids.
                solved: if over { g.answer_groups().to_vec() } else { g.solved().to_vec() },
                mistakes_left: g.mistakes_left(),
                // Compacted in group-id order: solved groups only
                // while ongoing, all four once over (core contract).
                solved_categories: g.revealed_categories(),
            }
        }
        AnySession::WaterSort(s) => {
            let g = s.state();
            BoardView::WaterSort {
                tubes: g.tubes_flattened(),
                tube_len: g.tube_len(),
                capacity: g.capacity(),
                moves: g.moves(),
                completed: g.completed(),
            }
        }
        AnySession::Battleship(s) => {
            let g = s.state();
            BoardView::Battleship {
                phase: g.phase_code(),
                fleet0: g.fleet(0).to_vec(),
                fleet1: g.fleet(1).to_vec(),
                shots0: g.shots(0).to_vec(),
                shots1: g.shots(1).to_vec(),
                sunk0: g.sunk_ships(0),
                sunk1: g.sunk_ships(1),
                turn: g.to_move(),
                last_shooter: g.last_shooter(),
                last_cell: g.last_cell(),
                last_result: g.last_result(),
                last_sunk_ship: g.last_sunk_ship(),
            }
        }
        AnySession::Match3Swap(s) => {
            let g = s.state();
            BoardView::Match3 {
                gems: g.gems().to_vec(),
                selected: g.selected(),
                last_swapped: g.last_swapped().to_vec(),
                last_cleared: g.last_cleared().to_vec(),
                moves_left: g.moves_left(),
                score: g.score(),
                target: g.target(),
            }
        }
        AnySession::GinRummy(s) => {
            let g = s.state();
            BoardView::GinRummy {
                hand0: g.hand(0).to_vec(),
                hand1: g.hand(1).to_vec(),
                stock_count: g.stock_count(),
                discard_top: g.discard_top().map_or(-1, |card| i16::from(card)),
                phase: g.phase(),
                deadwood: g.deadwood_pair().to_vec(),
                hand_scores: g.hand_scores().to_vec(),
                match_scores: g.match_scores().to_vec(),
            }
        }
        AnySession::Quoridor(s) => {
            let g = s.state();
            BoardView::Quoridor {
                pawns: g.pawns().to_vec(),
                walls: g.walls(),
                walls_left: g.walls_left_by_seat().to_vec(),
                last_wall: g.last_wall(),
            }
        }
        AnySession::SpellingBee(s) => {
            let g = s.state();
            BoardView::SpellingBee {
                letters: g.letters().to_vec(),
                current: g.current().to_vec(),
                found: g.found_words().to_vec(),
                score: g.score(),
                invalid: g.invalid(),
                last_invalid: g.last_invalid(),
                pangram_found: g.pangram_found(),
                hints_used: g.hints_used(),
                hint_length: g.hint_length(),
            }
        }
        AnySession::VideoPoker(s) => {
            let g = s.state();
            BoardView::VideoPoker {
                hand: g.hand().to_vec(),
                held_mask: g.held_mask(),
                credits: g.credits(),
                bet: g.bet(),
                phase: g.phase(),
                last_category: g.last_category(),
                last_payout: g.last_payout(),
            }
        }
        AnySession::Onitama(s) => {
            let g = s.state();
            BoardView::Onitama {
                cells: g.cells().to_vec(),
                cards: g.cards().to_vec(),
                last_move: g.last_move().map(|mv| mv.to_vec()).unwrap_or_default(),
            }
        }
        AnySession::MahjongSolitaire(s) => {
            let g = s.state();
            let positions = g.positions();
            BoardView::MahjongSolitaire {
                xs: positions.iter().map(|&(x, _, _)| x).collect(),
                ys: positions.iter().map(|&(_, y, _)| y).collect(),
                zs: positions.iter().map(|&(_, _, z)| z).collect(),
                faces: g.faces().to_vec(),
                removed: g.removed().to_vec(),
                free: g.free_mask(),
                selected: g.selected_id(),
                layout: g.layout(),
            }
        }
        AnySession::EmojiGuess(s) => {
            let g = s.state();
            BoardView::EmojiGuess {
                emojis: g.emojis().to_owned(),
                category: g.category().to_owned(),
                options: g.options().to_vec(),
                answer_index: g.answer_index(),
                round: g.round(),
                score: g.score(),
                streak: g.streak(),
                lives_left: g.lives_left(),
                picked: g.picked(),
                picked_correct: g.picked_correct(),
            }
        }
    }
}
