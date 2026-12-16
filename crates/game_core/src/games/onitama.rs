//! Onitama: a 5x5 card-driven duel.
//!
//! Seat 0 (bottom, rows grow downward from seat 1's side) and seat 1 each
//! start with four pawns and a king on their back rank: seat 0 on row 4,
//! seat 1 on row 0, kings in the centre column on their own shrines
//! (seat 0 shrine = cell 22, seat 1 shrine = cell 2). Seat 0 moves first.
//! Cells are `row * 5 + col`, row 0 at the top (seat 1's side).
//!
//! Five of the 16 movement cards are in play: two in seat 0's hand, two in
//! seat 1's hand and one neutral card (`cards[4]`). On a turn the mover
//! picks one of their own cards and moves one of their pieces by one of
//! that card's offsets, read from the mover's point of view (seat 1's
//! offsets are seat 0's rotated 180 degrees). The destination must be on
//! the board and not hold a friendly piece; an enemy piece there is
//! captured. The played card is then exchanged with the neutral card. If
//! neither of the mover's cards gives any piece a move, the mover passes
//! by exchanging one of their cards with the neutral card instead.
//!
//! You win by capturing the enemy king, or by moving your own king onto
//! the enemy shrine (the centre cell of the enemy back rank).
//!
//! **Move encoding (`u16`, also its `u32` code):** a normal move is
//! `(from * 25 + to) * 16 + card_id`, where `from`/`to` are cell indices
//! 0-24 and `card_id` is 0-15 (see [`CARDS`]). A pass is
//! `10000 + card_id`. Codes above 10015 never decode.
//!
//! **BoardView (for the FFI layer):** `cells` is the 25 `i8` codes
//! documented on [`Onitama::cells`]; `cards` is `[seat0_card_a,
//! seat0_card_b, seat1_card_a, seat1_card_b, neutral]`; `last_move` is
//! `[from, to, card_id]`, or `[255, 255, card_id]` for a pass, empty
//! before the first move.
//!
//! **AI:** 1-ply heuristics over the legal moves. Easy plays uniformly at
//! random. Medium scores each resulting position (material, advancement,
//! king-to-shrine distance, mobility) and takes the best. Hard uses the
//! same score plus a large penalty when the opponent would win on the
//! next move, so it does not leave its king en prise.

use crate::ai::pick;
use crate::rng::{GameRng, derive_seed};
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};

pub const SIZE: usize = 5;
pub const CELLS: usize = SIZE * SIZE;
pub const CARD_COUNT: usize = 16;

/// Cell code for an empty square in [`Onitama::cells`].
pub const EMPTY: i8 = 0;
/// Cell code for a seat 0 pawn.
pub const SEAT0_PAWN: i8 = 1;
/// Cell code for the seat 0 king.
pub const SEAT0_KING: i8 = 2;
/// Cell code for a seat 1 pawn.
pub const SEAT1_PAWN: i8 = -1;
/// Cell code for the seat 1 king.
pub const SEAT1_KING: i8 = -2;

/// Seat 0's shrine: the centre cell of row 4 (its king's start).
pub const SEAT0_SHRINE: u8 = 22;
/// Seat 1's shrine: the centre cell of row 0 (its king's start).
pub const SEAT1_SHRINE: u8 = 2;

/// First pass move code; a pass with card `c` is `PASS_BASE + c`.
pub const PASS_BASE: u16 = 10_000;

/// Fixed seed for [`Onitama::new`], so the default game is deterministic.
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

/// One movement card: a name and its `(d_row, d_col)` offsets from seat
/// 0's point of view (forward is `-1` row, toward seat 1's side).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct CardDef {
    pub name: &'static str,
    pub moves: &'static [(i8, i8)],
}

const BOAR: [(i8, i8); 3] = [(0, -1), (-1, 0), (0, 1)];
const COBRA: [(i8, i8); 3] = [(0, -1), (1, 1), (-1, 1)];
const CRAB: [(i8, i8); 3] = [(0, -2), (-1, 0), (0, 2)];
const CRANE: [(i8, i8); 3] = [(1, -1), (-1, 0), (1, 1)];
const DRAGON: [(i8, i8); 4] = [(-1, -2), (1, -1), (-1, 2), (1, 1)];
const EEL: [(i8, i8); 3] = [(1, -1), (-1, -1), (0, 1)];
const ELEPHANT: [(i8, i8); 4] = [(0, -1), (-1, -1), (0, 1), (-1, 1)];
const FROG: [(i8, i8); 3] = [(0, -2), (-1, -1), (1, 1)];
const GOOSE: [(i8, i8); 4] = [(0, -1), (-1, -1), (1, 1), (0, 1)];
const HORSE: [(i8, i8); 3] = [(0, -1), (1, 0), (-1, 0)];
const MANTIS: [(i8, i8); 3] = [(-1, -1), (1, 0), (-1, 1)];
const MONKEY: [(i8, i8); 4] = [(1, -1), (-1, -1), (1, 1), (-1, 1)];
const OX: [(i8, i8); 3] = [(1, 0), (-1, 0), (0, 1)];
const RABBIT: [(i8, i8); 3] = [(1, -1), (-1, 1), (0, 2)];
const ROOSTER: [(i8, i8); 4] = [(1, -1), (0, -1), (0, 1), (-1, 1)];
const TIGER: [(i8, i8); 2] = [(1, 0), (-2, 0)];

/// The 16 standard Onitama movement cards, by card id 0-15. Offsets are
/// `(d_row, d_col)` from seat 0's point of view; seat 1 rotates them 180
/// degrees. Ids: 0 Boar, 1 Cobra, 2 Crab, 3 Crane, 4 Dragon, 5 Eel,
/// 6 Elephant, 7 Frog, 8 Goose, 9 Horse, 10 Mantis, 11 Monkey, 12 Ox,
/// 13 Rabbit, 14 Rooster, 15 Tiger.
pub const CARDS: [CardDef; CARD_COUNT] = [
    CardDef { name: "Boar", moves: &BOAR },
    CardDef { name: "Cobra", moves: &COBRA },
    CardDef { name: "Crab", moves: &CRAB },
    CardDef { name: "Crane", moves: &CRANE },
    CardDef { name: "Dragon", moves: &DRAGON },
    CardDef { name: "Eel", moves: &EEL },
    CardDef { name: "Elephant", moves: &ELEPHANT },
    CardDef { name: "Frog", moves: &FROG },
    CardDef { name: "Goose", moves: &GOOSE },
    CardDef { name: "Horse", moves: &HORSE },
    CardDef { name: "Mantis", moves: &MANTIS },
    CardDef { name: "Monkey", moves: &MONKEY },
    CardDef { name: "Ox", moves: &OX },
    CardDef { name: "Rabbit", moves: &RABBIT },
    CardDef { name: "Rooster", moves: &ROOSTER },
    CardDef { name: "Tiger", moves: &TIGER },
];

/// Name of card `card_id`, or `"Unknown"` when out of range.
pub fn card_name(card_id: u8) -> &'static str {
    CARDS.get(card_id as usize).map_or("Unknown", |c| c.name)
}

/// Seat 0 offsets `(d_row, d_col)` of card `card_id` (empty if out of range).
pub fn card_moves(card_id: u8) -> &'static [(i8, i8)] {
    CARDS.get(card_id as usize).map_or(&[], |c| c.moves)
}

/// Packs a normal move: `(from * 25 + to) * 16 + card_id`.
pub const fn pack_move(from: u8, to: u8, card_id: u8) -> u16 {
    (from as u16 * CELLS as u16 + to as u16) * CARD_COUNT as u16 + card_id as u16
}

/// Packs a pass move exchanging `card_id` with the neutral card.
pub const fn pack_pass(card_id: u8) -> u16 {
    PASS_BASE + card_id as u16
}

/// Unpacks a move code to `(from, to, card_id)`; a pass unpacks with
/// `from == to == u8::MAX`. `None` for codes that are not moves.
pub const fn unpack_move(code: u16) -> Option<(u8, u8, u8)> {
    if code >= PASS_BASE {
        let card = code - PASS_BASE;
        if card < CARD_COUNT as u16 { Some((u8::MAX, u8::MAX, card as u8)) } else { None }
    } else {
        let card = (code % CARD_COUNT as u16) as u8;
        let pair = code / CARD_COUNT as u16;
        Some(((pair / CELLS as u16) as u8, (pair % CELLS as u16) as u8, card))
    }
}

/// The shrine `seat` must reach with its king to win by temple.
pub const fn opponent_shrine(seat: Seat) -> u8 {
    if seat == 0 { SEAT1_SHRINE } else { SEAT0_SHRINE }
}

/// `seat`'s own shrine (its king's starting cell).
pub const fn own_shrine(seat: Seat) -> u8 {
    if seat == 0 { SEAT0_SHRINE } else { SEAT1_SHRINE }
}

/// One SplitMix64 step (the generator `crate::games::pig` carries), used
/// for the construction shuffle only.
fn splitmix_next(state: &mut u64) -> u64 {
    *state = state.wrapping_add(0x9E37_79B9_7F4A_7C15);
    let mut z = *state;
    z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    z ^ (z >> 31)
}

/// Deals five distinct cards from `seed`: seat 0 gets two, seat 1 two,
/// and one is neutral.
fn dealt_cards(seed: u64) -> [u8; 5] {
    let mut state = seed;
    let mut deck = [0u8; CARD_COUNT];
    for (i, id) in deck.iter_mut().enumerate() {
        *id = i as u8;
    }
    for i in (1..CARD_COUNT).rev() {
        let j = (splitmix_next(&mut state) % (i as u64 + 1)) as usize;
        deck.swap(i, j);
    }
    [deck[0], deck[1], deck[2], deck[3], deck[4]]
}

#[inline]
const fn in_board(row: i32, col: i32) -> bool {
    row >= 0 && col >= 0 && row < SIZE as i32 && col < SIZE as i32
}

/// An Onitama position.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub struct Onitama {
    /// 25 cells, `row * 5 + col`: 0 empty, 1/2 seat 0 pawn/king,
    /// -1/-2 seat 1 pawn/king.
    cells: [i8; CELLS],
    /// Five card ids: `[seat0_a, seat0_b, seat1_a, seat1_b, neutral]`.
    cards: [u8; 5],
    to_move: Seat,
    /// `[from, to, card_id]` of the last move (`[255, 255, card]` for a
    /// pass), or `None` before the first move.
    last_move: Option<[u8; 3]>,
    move_count: u16,
}

impl Default for Onitama {
    fn default() -> Self {
        Self::new()
    }
}

impl Onitama {
    /// The default game, dealt from [`DEFAULT_SEED`].
    pub fn new() -> Self {
        Self::with_seed(DEFAULT_SEED)
    }

    /// A fresh game with the five cards dealt from `seed` (see
    /// [`Rules::fresh_state`] for restarts).
    pub fn with_seed(seed: u64) -> Self {
        let mut cells = [EMPTY; CELLS];
        for col in 0..SIZE {
            cells[col] = SEAT1_PAWN;
            cells[(SIZE - 1) * SIZE + col] = SEAT0_PAWN;
        }
        cells[SEAT1_SHRINE as usize] = SEAT1_KING;
        cells[SEAT0_SHRINE as usize] = SEAT0_KING;
        Self { cells, cards: dealt_cards(seed), to_move: 0, last_move: None, move_count: 0 }
    }

    /// Plays `moves` in order from the default game. `None` if any is
    /// illegal (including playing after the game has ended).
    pub fn from_moves(moves: &[u16]) -> Option<Self> {
        let mut g = Self::new();
        for &mv in moves {
            if !g.is_legal(mv) {
                return None;
            }
            g.apply(mv);
        }
        Some(g)
    }

    /// Cell index of `(row, col)`: `row * 5 + col`.
    #[must_use]
    pub const fn cell_index(row: u8, col: u8) -> u8 {
        row * SIZE as u8 + col
    }

    /// Row (0-based from the top) of a cell index.
    #[must_use]
    pub const fn row_of(cell: u8) -> u8 {
        cell / SIZE as u8
    }

    /// Column (0-based from the left) of a cell index.
    #[must_use]
    pub const fn col_of(cell: u8) -> u8 {
        cell % SIZE as u8
    }

    /// Piece code at `index` (see the struct docs), or [`EMPTY`] when
    /// out of range.
    pub fn cell(&self, index: u8) -> i8 {
        self.cells.get(index as usize).copied().unwrap_or(EMPTY)
    }

    /// Piece code at `(row, col)`, or [`EMPTY`] when out of range.
    pub fn cell_at(&self, row: u8, col: u8) -> i8 {
        if row as usize >= SIZE || col as usize >= SIZE {
            return EMPTY;
        }
        self.cells[Self::cell_index(row, col) as usize]
    }

    /// All 25 cells, index `row * 5 + col`.
    pub fn cells(&self) -> [i8; CELLS] {
        self.cells
    }

    /// The five cards in play: `[seat0_a, seat0_b, seat1_a, seat1_b,
    /// neutral]`, each a card id 0-15.
    pub fn cards(&self) -> [u8; 5] {
        self.cards
    }

    /// The two cards held by `seat` (`[0, 0]` for an out-of-range seat).
    pub fn hand(&self, seat: Seat) -> [u8; 2] {
        match seat {
            0 => [self.cards[0], self.cards[1]],
            1 => [self.cards[2], self.cards[3]],
            _ => [0, 0],
        }
    }

    /// The neutral card, which the next played card exchanges with.
    pub fn neutral_card(&self) -> u8 {
        self.cards[4]
    }

    /// `[from, to, card_id]` of the last move (`[255, 255, card]` for a
    /// pass), or `None` before the first move.
    pub fn last_move(&self) -> Option<[u8; 3]> {
        self.last_move
    }

    /// Number of plies played (passes included).
    pub fn move_count(&self) -> u16 {
        self.move_count
    }

    /// Cell of `seat`'s king, or `None` when it has been captured.
    pub fn king_cell(&self, seat: Seat) -> Option<u8> {
        let king = if seat == 0 { SEAT0_KING } else { SEAT1_KING };
        self.cells.iter().position(|&c| c == king).map(|i| i as u8)
    }

    /// Number of pieces (pawns and king) `seat` has on the board.
    pub fn piece_count(&self, seat: Seat) -> u16 {
        let mine = |c: i8| if seat == 0 { c > 0 } else { c < 0 };
        self.cells.iter().filter(|&&c| mine(c)).count() as u16
    }

    /// Number of pawns `seat` has on the board.
    pub fn pawn_count(&self, seat: Seat) -> u16 {
        let pawn = if seat == 0 { SEAT0_PAWN } else { SEAT1_PAWN };
        self.cells.iter().filter(|&&c| c == pawn).count() as u16
    }

    /// Whether the piece at `index` is a king.
    pub fn is_king_at(&self, index: u8) -> bool {
        matches!(self.cell(index), SEAT0_KING | SEAT1_KING)
    }

    /// Hand slots (indices into `cards`) held by `seat`.
    fn hand_slots(seat: Seat) -> [usize; 2] {
        if seat == 0 { [0, 1] } else { [2, 3] }
    }

    fn owns(seat: Seat, piece: i8) -> bool {
        piece != EMPTY && (piece > 0) == (seat == 0)
    }

    /// Every non-pass move `seat` could make with its current hand on
    /// this board, regardless of whose turn it is or whether the game
    /// is over. [`Rules::legal_moves`] adds passes when this is empty.
    pub fn piece_moves_for(&self, seat: Seat) -> Vec<u16> {
        let mut out = Vec::new();
        if seat > 1 {
            return out;
        }
        for slot in Self::hand_slots(seat) {
            let card = self.cards[slot];
            for from in 0..CELLS as u8 {
                if !Self::owns(seat, self.cells[from as usize]) {
                    continue;
                }
                let (row, col) = (Self::row_of(from) as i32, Self::col_of(from) as i32);
                for &(dr, dc) in card_moves(card) {
                    let (dr, dc) = if seat == 0 { (dr, dc) } else { (-dr, -dc) };
                    let (r, c) = (row + dr as i32, col + dc as i32);
                    if !in_board(r, c) {
                        continue;
                    }
                    let to = Self::cell_index(r as u8, c as u8);
                    if Self::owns(seat, self.cells[to as usize]) {
                        continue;
                    }
                    out.push(pack_move(from, to, card));
                }
            }
        }
        out
    }

    /// Whether `seat` has a move that wins immediately on this board.
    fn has_winning_move_for(&self, seat: Seat) -> bool {
        self.piece_moves_for(seat).into_iter().any(|mv| {
            let mut next = *self;
            next.to_move = seat;
            next.apply(mv);
            next.outcome() == Outcome::Won(seat)
        })
    }
}

impl Rules for Onitama {
    type Move = u16;

    fn seats(&self) -> u8 {
        2
    }

    fn to_move(&self) -> Seat {
        self.to_move
    }

    fn legal_moves(&self, out: &mut Vec<u16>) {
        if self.outcome().is_over() {
            return;
        }
        let moves = self.piece_moves_for(self.to_move);
        if moves.is_empty() {
            // No piece can move with either card: pass by exchanging a
            // card with the neutral one.
            out.extend(Self::hand_slots(self.to_move).map(|slot| pack_pass(self.cards[slot])));
        } else {
            out.extend(moves);
        }
    }

    fn apply(&mut self, mv: u16) {
        debug_assert!(self.is_legal(mv), "illegal Onitama move {mv} on {self:?}");
        let Some((from, to, card)) = unpack_move(mv) else {
            return;
        };
        let mover = self.to_move;
        let slot = Self::hand_slots(mover).into_iter().find(|&s| self.cards[s] == card);
        let Some(slot) = slot else {
            return;
        };
        if from == u8::MAX {
            self.last_move = Some([u8::MAX, u8::MAX, card]);
        } else {
            if from == to || !Self::owns(mover, self.cell(from)) {
                return;
            }
            self.cells[to as usize] = self.cells[from as usize];
            self.cells[from as usize] = EMPTY;
            self.last_move = Some([from, to, card]);
        }
        // The played card swaps with the neutral card.
        self.cards.swap(slot, 4);
        self.to_move = 1 - mover;
        self.move_count += 1;
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        if games_started == 0 {
            return Self::with_seed(seed);
        }
        for attempt in 0..1000u64 {
            let candidate = Self::with_seed(derive_seed(
                seed,
                games_started.wrapping_mul(1000).wrapping_add(attempt),
            ));
            if candidate.cards != self.cards {
                return candidate;
            }
        }
        Self::with_seed(derive_seed(seed, games_started))
    }

    fn outcome(&self) -> Outcome {
        // In any reachable position only the mover can have just won:
        // the enemy king is gone, or the mover's king reached the enemy
        // shrine. Checking seat 0 first never misattributes a win.
        if self.king_cell(1).is_none() || self.king_cell(0) == Some(SEAT1_SHRINE) {
            Outcome::Won(0)
        } else if self.king_cell(0).is_none() || self.king_cell(1) == Some(SEAT0_SHRINE) {
            Outcome::Won(1)
        } else {
            Outcome::Ongoing
        }
    }

    fn is_legal(&self, mv: u16) -> bool {
        if self.outcome().is_over() {
            return false;
        }
        let Some((from, to, card)) = unpack_move(mv) else {
            return false;
        };
        let mover = self.to_move;
        if !Self::hand_slots(mover).iter().any(|&s| self.cards[s] == card) {
            return false;
        }
        if from == u8::MAX {
            return self.piece_moves_for(mover).is_empty();
        }
        if !Self::owns(mover, self.cell(from)) || Self::owns(mover, self.cell(to)) {
            return false;
        }
        let (dr, dc) = (
            Self::row_of(to) as i32 - Self::row_of(from) as i32,
            Self::col_of(to) as i32 - Self::col_of(from) as i32,
        );
        card_moves(card).iter().any(|&(mr, mc)| {
            let (mr, mc) = if mover == 0 { (mr, mc) } else { (-mr, -mc) };
            mr as i32 == dr && mc as i32 == dc
        })
    }

    fn move_squares(&self, mv: u16) -> Vec<u8> {
        match unpack_move(mv) {
            Some((from, to, _)) if from != u8::MAX => vec![from, to],
            _ => Vec::new(),
        }
    }

    fn encode_move(&self, mv: u16) -> u32 {
        mv as u32
    }

    fn decode_move(&self, code: u32) -> Option<u16> {
        let mv = u16::try_from(code).ok()?;
        unpack_move(mv).map(|_| mv)
    }
}

/// Static score of `state` from `seat`'s point of view: terminal wins
/// dominate, then material, advancement, king-to-shrine distance and
/// mobility. With `check_threat`, a position that lets the opponent win
/// next move is heavily penalised.
fn evaluate_for(state: &Onitama, seat: Seat, check_threat: bool) -> i32 {
    let opp = 1 - seat;
    match state.outcome() {
        Outcome::Won(winner) => return if winner == seat { 1_000_000 } else { -1_000_000 },
        Outcome::Draw => return 0,
        Outcome::Lost(_) | Outcome::Ongoing => {}
    }
    let mut score = (state.pawn_count(seat) as i32 - state.pawn_count(opp) as i32) * 100;
    for (cell, &piece) in state.cells.iter().enumerate() {
        if piece == EMPTY {
            continue;
        }
        let owner = if piece > 0 { 0 } else { 1 };
        let row = (cell / SIZE) as i32;
        let progress = if owner == 0 { (SIZE - 1) as i32 - row } else { row };
        let weight = if piece.abs() == 2 { 12 } else { 8 };
        score += if owner == seat { progress * weight } else { -progress * weight };
    }
    let king_bonus = |s: Seat| match state.king_cell(s) {
        Some(k) => {
            let target = opponent_shrine(s);
            let dist = (Onitama::row_of(k) as i32 - Onitama::row_of(target) as i32).abs()
                + (Onitama::col_of(k) as i32 - Onitama::col_of(target) as i32).abs();
            (8 - dist) * 15
        }
        None => 0,
    };
    score += king_bonus(seat) - king_bonus(opp);
    score +=
        (state.piece_moves_for(seat).len() as i32 - state.piece_moves_for(opp).len() as i32) * 2;
    if check_threat && state.has_winning_move_for(opp) {
        score -= 50_000;
    }
    score
}

/// Picks a move for the seat to move, or `None` when the game is over.
/// Easy: a uniformly random legal move. Medium: the 1-ply move whose
/// resulting position scores best under [`evaluate_for`] without the
/// threat check. Hard: the same with the threat check. Ties are broken
/// randomly with `rng`.
pub fn choose_move(game: &Onitama, difficulty: Difficulty, rng: &mut GameRng) -> Option<u16> {
    let mut legal = Vec::new();
    game.legal_moves(&mut legal);
    if legal.is_empty() {
        return None;
    }
    match difficulty {
        Difficulty::Easy => Some(pick(rng, &legal)),
        Difficulty::Medium | Difficulty::Hard => {
            let check_threat = difficulty == Difficulty::Hard;
            let seat = game.to_move;
            let mut best_score = i32::MIN;
            let mut best: Vec<u16> = Vec::new();
            for mv in legal {
                let mut next = *game;
                next.apply(mv);
                let score = evaluate_for(&next, seat, check_threat);
                if score > best_score {
                    best_score = score;
                    best.clear();
                    best.push(mv);
                } else if score == best_score {
                    best.push(mv);
                }
            }
            Some(pick(rng, &best))
        }
    }
}

impl AiPlayer for Onitama {
    fn choose_move(&self, difficulty: Difficulty, rng: &mut GameRng) -> u16 {
        choose_move(self, difficulty, rng).unwrap_or(0) // finished game: harmless dummy, see checkers
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::rng::seeded;
    use crate::session::{SeatKind, Session};

    const BOAR_ID: u8 = 0;
    const CRAB_ID: u8 = 2;
    const TIGER_ID: u8 = 15;

    fn cell(row: u8, col: u8) -> u8 {
        Onitama::cell_index(row, col)
    }

    fn legal(g: &Onitama) -> Vec<u16> {
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        moves
    }

    /// A crafted position: `(cell, piece code)` pairs fill the board,
    /// `cards` is the five card ids in board order.
    fn crafted(pieces: &[(u8, i8)], cards: [u8; 5], to_move: Seat) -> Onitama {
        let mut cells = [EMPTY; CELLS];
        for &(index, piece) in pieces {
            cells[index as usize] = piece;
        }
        Onitama { cells, cards, to_move, last_move: None, move_count: 0 }
    }

    /// The standard starting pieces on an otherwise empty board.
    fn starting_pieces() -> Vec<(u8, i8)> {
        let mut pieces = Vec::new();
        for col in 0..SIZE as u8 {
            pieces.push((cell(0, col), SEAT1_PAWN));
            pieces.push((cell(4, col), SEAT0_PAWN));
        }
        pieces.push((SEAT1_SHRINE, SEAT1_KING));
        pieces.push((SEAT0_SHRINE, SEAT0_KING));
        pieces
    }

    #[test]
    fn initial_position_has_four_pawns_and_a_king_per_side() {
        let g = Onitama::new();
        assert_eq!(g.seats(), 2);
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert_eq!(g.last_move(), None);
        assert_eq!(g.move_count(), 0);
        assert_eq!(g.pawn_count(0), 4);
        assert_eq!(g.pawn_count(1), 4);
        assert_eq!(g.piece_count(0), 5);
        assert_eq!(g.piece_count(1), 5);
        assert_eq!(g.king_cell(0), Some(SEAT0_SHRINE));
        assert_eq!(g.king_cell(1), Some(SEAT1_SHRINE));
        assert_eq!(g.cell_at(4, 2), SEAT0_KING);
        assert_eq!(g.cell_at(0, 2), SEAT1_KING);
        assert_eq!(g.cell_at(2, 2), EMPTY);
        assert_eq!(g.cell(25), EMPTY);
        // The five dealt cards are distinct ids in range.
        let cards = g.cards();
        assert_eq!(g.hand(0), [cards[0], cards[1]]);
        assert_eq!(g.hand(1), [cards[2], cards[3]]);
        assert_eq!(g.neutral_card(), cards[4]);
        for (i, &c) in cards.iter().enumerate() {
            assert!((c as usize) < CARD_COUNT, "card {c} out of range");
            assert!(!cards[..i].contains(&c), "card {c} dealt twice");
        }
    }

    #[test]
    fn seeded_deals_are_deterministic() {
        assert_eq!(Onitama::with_seed(42), Onitama::with_seed(42));
        assert_eq!(Onitama::new(), Onitama::with_seed(DEFAULT_SEED));
        assert_ne!(Onitama::with_seed(1).cards(), Onitama::with_seed(2).cards());
    }

    #[test]
    fn card_table_is_the_standard_sixteen() {
        let names: Vec<&str> = CARDS.iter().map(|c| c.name).collect();
        assert_eq!(
            names,
            [
                "Boar", "Cobra", "Crab", "Crane", "Dragon", "Eel", "Elephant", "Frog", "Goose",
                "Horse", "Mantis", "Monkey", "Ox", "Rabbit", "Rooster", "Tiger",
            ]
        );
        for card in CARDS.iter() {
            assert!(!card.moves.is_empty(), "{} has no moves", card.name);
            for (i, &(dr, dc)) in card.moves.iter().enumerate() {
                assert!(
                    (-2..=2).contains(&dr) && (-2..=2).contains(&dc),
                    "{} off the 5x5",
                    card.name
                );
                assert!(dr != 0 || dc != 0, "{} stays put", card.name);
                assert!(!card.moves[..i].contains(&(dr, dc)), "{} repeats a move", card.name);
            }
        }
        // Spot-check the best-known geometries (seat 0 offsets).
        assert_eq!(card_moves(BOAR_ID), &[(0, -1), (-1, 0), (0, 1)]);
        assert_eq!(card_moves(CRAB_ID), &[(0, -2), (-1, 0), (0, 2)]);
        assert_eq!(card_moves(TIGER_ID), &[(1, 0), (-2, 0)]);
        assert_eq!(card_moves(11), &[(1, -1), (-1, -1), (1, 1), (-1, 1)], "Monkey");
        assert_eq!(card_name(15), "Tiger");
        assert_eq!(card_name(16), "Unknown");
        assert!(card_moves(16).is_empty());
    }

    #[test]
    fn horse_and_ox_are_180_degree_rotations() {
        let rotated: Vec<(i8, i8)> = card_moves(9).iter().map(|&(dr, dc)| (-dr, -dc)).collect(); // Horse
        let mut ox = card_moves(12).to_vec(); // Ox
        assert_eq!(rotated.len(), ox.len());
        ox.sort();
        let mut rotated = rotated;
        rotated.sort();
        assert_eq!(rotated, ox);
    }

    #[test]
    fn legal_moves_exchange_with_the_neutral_card() {
        // Seat 0 with Boar + Tiger on the starting board: Boar steps each
        // piece forward (sideways is blocked by its own back rank), Tiger
        // leaps each piece two rows forward: 5 + 5 moves.
        let cards = [BOAR_ID, TIGER_ID, 10, 11, 9];
        let g = crafted(&starting_pieces(), cards, 0);
        let moves = legal(&g);
        assert_eq!(moves.len(), 10, "moves: {moves:?}");
        assert!(moves.contains(&pack_move(cell(4, 0), cell(3, 0), BOAR_ID)));
        assert!(moves.contains(&pack_move(cell(4, 2), cell(2, 2), TIGER_ID)));
        assert!(moves.contains(&pack_move(cell(4, 4), cell(2, 4), TIGER_ID)));
        assert!(!moves.contains(&pack_move(cell(4, 0), cell(4, 1), BOAR_ID)), "own pawn blocks");
        assert!(!moves.contains(&pack_move(cell(4, 0), cell(2, 0), BOAR_ID)), "not a Boar move");
        assert!(!moves.contains(&pack_pass(BOAR_ID)), "no pass while a piece can move");
        // Every generated move is legal and distinct.
        let mut sorted = moves.clone();
        sorted.sort_unstable();
        sorted.dedup();
        assert_eq!(sorted.len(), moves.len());
        for &mv in &moves {
            assert!(g.is_legal(mv), "generated move {mv} must be legal");
        }

        // Seat 1 reads the same cards rotated 180 degrees and mirrors.
        let g1 = crafted(&starting_pieces(), [10, 11, BOAR_ID, TIGER_ID, 9], 1);
        assert_eq!(legal(&g1).len(), 10);
        assert!(g1.is_legal(pack_move(cell(0, 2), cell(1, 2), BOAR_ID)), "Boar rotated steps down");
        assert!(g1.is_legal(pack_move(cell(0, 0), cell(2, 0), TIGER_ID)), "Tiger leaps down two");
        assert!(
            !g1.is_legal(pack_move(cell(0, 2), cell(0, 1), BOAR_ID)),
            "own pawn blocks sideways"
        );
    }

    #[test]
    fn seat_one_offsets_are_rotated_180_degrees() {
        // Seat 1 pawn in the centre with Tiger + Boar: Tiger reaches one
        // row back (up) and two rows forward (down); Boar reaches down,
        // left and right -- never up.
        let pieces = [(cell(2, 2), SEAT1_PAWN), (cell(0, 0), SEAT1_KING), (cell(4, 4), SEAT0_KING)];
        let g = crafted(&pieces, [3, 4, TIGER_ID, BOAR_ID, 5], 1);
        assert!(g.is_legal(pack_move(cell(2, 2), cell(1, 2), TIGER_ID)), "Tiger back step");
        assert!(g.is_legal(pack_move(cell(2, 2), cell(4, 2), TIGER_ID)), "Tiger forward leap");
        assert!(g.is_legal(pack_move(cell(2, 2), cell(3, 2), BOAR_ID)), "Boar forward");
        assert!(g.is_legal(pack_move(cell(2, 2), cell(2, 1), BOAR_ID)), "Boar left");
        assert!(!g.is_legal(pack_move(cell(2, 2), cell(0, 2), TIGER_ID)), "Tiger forward is down");
        assert!(!g.is_legal(pack_move(cell(2, 2), cell(1, 2), BOAR_ID)), "Boar never steps back");
        // The centre pawn is not seat 0's to move.
        assert!(!g.is_legal(pack_move(cell(2, 2), cell(3, 2), 3)));
    }

    #[test]
    fn moving_swaps_the_played_card_with_the_neutral_and_captures() {
        let pieces = [
            (cell(2, 1), SEAT0_PAWN),
            (cell(4, 2), SEAT0_KING),
            (cell(1, 1), SEAT1_PAWN),
            (cell(0, 2), SEAT1_KING),
        ];
        let mut g = crafted(&pieces, [BOAR_ID, CRAB_ID, 10, 11, 9], 0);
        let mv = pack_move(cell(2, 1), cell(1, 1), BOAR_ID);
        assert!(g.is_legal(mv));
        g.apply(mv);
        assert_eq!(g.cell(cell(2, 1)), EMPTY);
        assert_eq!(g.cell(cell(1, 1)), SEAT0_PAWN, "the pawn captures forward");
        assert_eq!(g.pawn_count(1), 0);
        assert_eq!(g.cards(), [9, CRAB_ID, 10, 11, BOAR_ID], "played card swaps with neutral");
        assert_eq!(g.to_move(), 1);
        assert_eq!(g.last_move(), Some([cell(2, 1), cell(1, 1), BOAR_ID]));
        assert_eq!(g.move_count(), 1);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        assert!(!g.is_legal(mv), "Boar is no longer seat 0's card");
    }

    #[test]
    fn capturing_the_king_wins() {
        let pieces = [
            (cell(1, 1), SEAT0_PAWN),
            (cell(4, 2), SEAT0_KING),
            (cell(0, 1), SEAT1_KING),
            (cell(4, 0), SEAT1_PAWN),
        ];
        let mut g = crafted(&pieces, [BOAR_ID, CRAB_ID, 10, 11, 9], 0);
        let mv = pack_move(cell(1, 1), cell(0, 1), BOAR_ID);
        assert!(g.is_legal(mv));
        g.apply(mv);
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert_eq!(g.king_cell(1), None);
        assert!(legal(&g).is_empty());
        assert!(!g.is_legal(pack_move(cell(4, 2), cell(3, 2), CRAB_ID)), "no moves after a win");
    }

    #[test]
    fn reaching_the_enemy_shrine_with_the_king_wins() {
        let pieces = [(cell(1, 2), SEAT0_KING), (cell(0, 0), SEAT1_KING)];
        let mut g = crafted(&pieces, [BOAR_ID, CRAB_ID, 10, 11, 9], 0);
        let mv = pack_move(cell(1, 2), SEAT1_SHRINE, BOAR_ID);
        assert!(g.is_legal(mv));
        g.apply(mv);
        assert_eq!(g.outcome(), Outcome::Won(0));

        // Seat 1 mirrors: its king steps down onto seat 0's shrine.
        let pieces = [(cell(3, 2), SEAT1_KING), (cell(4, 4), SEAT0_KING)];
        let mut g = crafted(&pieces, [3, 4, BOAR_ID, CRAB_ID, 9], 1);
        let mv = pack_move(cell(3, 2), SEAT0_SHRINE, BOAR_ID);
        assert!(g.is_legal(mv), "Boar rotated steps down for seat 1");
        g.apply(mv);
        assert_eq!(g.outcome(), Outcome::Won(1));

        // A pawn on the enemy shrine is not a win.
        let pieces = [(cell(1, 2), SEAT0_PAWN), (cell(0, 0), SEAT1_KING), (cell(4, 2), SEAT0_KING)];
        let mut g = crafted(&pieces, [BOAR_ID, CRAB_ID, 10, 11, 9], 0);
        g.apply(pack_move(cell(1, 2), SEAT1_SHRINE, BOAR_ID));
        assert_eq!(g.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn pass_swaps_a_card_when_no_piece_can_move() {
        // Seat 0 fills the top row with its king among pawns; Boar and
        // Crab only step forward (off the board) or sideways (into its
        // own pieces), so seat 0 must pass.
        let pieces = [
            (cell(0, 0), SEAT0_PAWN),
            (cell(0, 1), SEAT0_KING),
            (cell(0, 2), SEAT0_PAWN),
            (cell(0, 3), SEAT0_PAWN),
            (cell(0, 4), SEAT0_PAWN),
            (cell(4, 4), SEAT1_KING),
        ];
        let mut g = crafted(&pieces, [BOAR_ID, CRAB_ID, 10, 11, 9], 0);
        assert_eq!(legal(&g), vec![pack_pass(BOAR_ID), pack_pass(CRAB_ID)]);
        assert!(!g.is_legal(pack_move(cell(0, 1), cell(0, 0), BOAR_ID)), "own pawn blocks");
        // Passing with Crab exchanges it with the neutral card.
        g.apply(pack_pass(CRAB_ID));
        assert_eq!(g.cards(), [BOAR_ID, 9, 10, 11, CRAB_ID]);
        assert_eq!(g.cell(cell(0, 2)), SEAT0_PAWN, "no piece moved");
        assert_eq!(g.pawn_count(0), 4);
        assert_eq!(g.to_move(), 1);
        assert_eq!(g.last_move(), Some([255, 255, CRAB_ID]));
        assert_eq!(g.move_count(), 1);
        assert_eq!(g.move_squares(pack_pass(CRAB_ID)), Vec::<u8>::new());
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = Onitama::new();
        for mv in legal(&g) {
            assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv));
            let (from, to, card) = unpack_move(mv).expect("a legal move unpacks");
            assert_eq!(g.move_squares(mv), vec![from, to]);
            assert!(g.hand(0).contains(&card) || g.hand(1).contains(&card));
        }
        assert_eq!(pack_move(24, 0, 15), 9615);
        assert_eq!(unpack_move(pack_move(24, 0, 15)), Some((24, 0, 15)));
        assert_eq!(unpack_move(pack_pass(15)), Some((255, 255, 15)));
        assert_eq!(g.decode_move(9615), Some(9615));
        assert_eq!(g.decode_move(pack_pass(3) as u32), Some(pack_pass(3)));
        assert_eq!(g.decode_move(10_016), None);
        assert_eq!(g.decode_move(u32::MAX), None);
        assert_eq!(g.decode_move(100_000), None);
        assert!(!g.is_legal(10_016));
        // from_moves replays the default game.
        assert_eq!(Onitama::from_moves(&[]), Some(Onitama::new()));
        let first = legal(&g)[0];
        assert!(Onitama::from_moves(&[first]).is_some());
        assert_eq!(Onitama::from_moves(&[first, first]), None, "same code twice is illegal");
    }

    #[test]
    fn fresh_state_redeals_deterministically() {
        let g = Onitama::new();
        assert_eq!(g.fresh_state(42, 0), Onitama::with_seed(42));
        let fresh1 = g.fresh_state(42, 1);
        let fresh2 = g.fresh_state(42, 2);
        assert_eq!(fresh1, g.fresh_state(42, 1), "same restart parameters, same deal");
        assert_ne!(fresh1.cards(), g.cards());
        assert_ne!(fresh1.cards(), fresh2.cards());
        assert_eq!(fresh1.to_move(), 0);
        assert_eq!(fresh1.move_count(), 0);
        assert_eq!(fresh1.last_move(), None);
    }

    #[test]
    fn ai_returns_legal_moves_at_every_level() {
        let mut g = Onitama::new();
        for step in 0..30 {
            if g.outcome().is_over() {
                break;
            }
            for d in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
                let mv = choose_move(&g, d, &mut seeded(100 + step)).expect("a move exists");
                assert!(g.is_legal(mv), "{d:?} chose illegal {mv} on {g:?}");
            }
            let mv = choose_move(&g, Difficulty::Hard, &mut seeded(step)).expect("a move");
            g.apply(mv);
        }
    }

    #[test]
    fn medium_and_hard_take_a_king_capture() {
        // Boar and Crab both step the pawn forward onto the enemy king.
        let pieces = [
            (cell(2, 2), SEAT0_PAWN),
            (cell(4, 2), SEAT0_KING),
            (cell(1, 2), SEAT1_KING),
            (cell(0, 0), SEAT1_PAWN),
        ];
        let g = crafted(&pieces, [BOAR_ID, CRAB_ID, 10, 11, 9], 0);
        let winning = [
            pack_move(cell(2, 2), cell(1, 2), BOAR_ID),
            pack_move(cell(2, 2), cell(1, 2), CRAB_ID),
        ];
        for d in [Difficulty::Medium, Difficulty::Hard] {
            for seed in 0..5 {
                let mv = choose_move(&g, d, &mut seeded(seed)).expect("a move");
                assert!(winning.contains(&mv), "{d:?} seed {seed} chose {mv}, want a capture");
            }
        }
    }

    #[test]
    fn medium_and_hard_take_the_temple() {
        let pieces = [(cell(1, 2), SEAT0_KING), (cell(4, 0), SEAT1_KING), (cell(4, 4), SEAT1_PAWN)];
        let g = crafted(&pieces, [BOAR_ID, CRAB_ID, 10, 11, 9], 0);
        for d in [Difficulty::Medium, Difficulty::Hard] {
            let mv = choose_move(&g, d, &mut seeded(3)).expect("a move");
            let (_, to, _) = unpack_move(mv).expect("a move unpacks");
            assert_eq!(to, SEAT1_SHRINE, "{d:?} must step onto the shrine, chose {mv}");
        }
    }

    #[test]
    fn medium_and_hard_prefer_eating_a_pawn_to_advancing() {
        // Boar/Crab step the pawn at (2,1) forward, eating the pawn at
        // (1,1); the king could instead advance from (3,2) to (2,2).
        let pieces = [
            (cell(2, 1), SEAT0_PAWN),
            (cell(3, 2), SEAT0_KING),
            (cell(1, 1), SEAT1_PAWN),
            (cell(0, 4), SEAT1_KING),
        ];
        let g = crafted(&pieces, [BOAR_ID, CRAB_ID, 10, 11, 9], 0);
        let eating = [
            pack_move(cell(2, 1), cell(1, 1), BOAR_ID),
            pack_move(cell(2, 1), cell(1, 1), CRAB_ID),
        ];
        for d in [Difficulty::Medium, Difficulty::Hard] {
            for seed in 0..5 {
                let mv = choose_move(&g, d, &mut seeded(seed)).expect("a move");
                assert!(eating.contains(&mv), "{d:?} seed {seed} chose {mv}, want the capture");
            }
        }
    }

    #[test]
    fn hard_moves_its_king_out_of_a_threat() {
        // Seat 1's pawn at (1,1) captures the seat 0 king at (2,1) next
        // turn with Boar (rotated: down). Seat 0's pawn only advances,
        // so Hard must move the king.
        let pieces = [
            (cell(2, 1), SEAT0_KING),
            (cell(4, 0), SEAT0_PAWN),
            (cell(1, 1), SEAT1_PAWN),
            (cell(0, 4), SEAT1_KING),
        ];
        // Seat 0: Tiger + Monkey; seat 1: Boar + Crab.
        let g = crafted(&pieces, [TIGER_ID, 11, BOAR_ID, CRAB_ID, 9], 0);
        for seed in 0..5 {
            let mv = choose_move(&g, Difficulty::Hard, &mut seeded(seed)).expect("a move");
            let (from, _, _) = unpack_move(mv).expect("a move unpacks");
            assert_eq!(from, cell(2, 1), "Hard must move the king, chose {mv}");
            assert!(g.is_legal(mv));
        }
    }

    #[test]
    fn session_ai_replies_and_undo_replays() {
        let mut s =
            Session::new(Onitama::new(), vec![SeatKind::Human, SeatKind::Ai(Difficulty::Hard)], 42);
        assert!(!s.ai_to_move());
        let first = legal(s.state())[0];
        s.play_human(first).unwrap();
        assert!(s.ai_to_move());
        let reply = s.play_ai().expect("AI replies");
        assert!(s.state().is_legal(reply) || s.history().last() == Some(&reply));
        assert_eq!(s.to_move(), 0);
        assert!(s.can_undo());
        s.undo().unwrap();
        assert_eq!(s.history().len(), 0);
        assert_eq!(s.state().to_move(), 0);
        assert!(!s.can_undo());

        // AI moving first as seat 0.
        let mut s =
            Session::new(Onitama::new(), vec![SeatKind::Ai(Difficulty::Easy), SeatKind::Human], 7);
        assert!(s.ai_to_move());
        assert!(s.play_ai().is_some());
        assert_eq!(s.to_move(), 1);
    }
}
