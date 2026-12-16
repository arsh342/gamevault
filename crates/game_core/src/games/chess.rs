//! Chess: bitboard engine with perft-verified move generation. See PARITY.md §6.
//!
//! # Board
//! Standard 8×8, seat 0 is White (moves first), seat 1 is Black.
//! Squares are 0–63 (a1=0, h1=7, a8=56, h8=63).
//!
//! # Rules
//! - En passant, castling, check, checkmate, stalemate all implemented.
//! - Promotion: the mover chooses queen/rook/bishop/knight (PARITY old app
//!   always promoted to queen — fixed here).
//! - Draw rules: 50-move rule, threefold repetition, insufficient material.
//! - BUG fix: attack detection uses pawn captures (not pushes) for castling.
//! - BUG fix: a human can't move the opponent's pieces during the AI's turn
//!   (enforced by Session).
//!
//! # Move encoding
//! A move is (from: u8, to: u8, promotion: u8). Promotion is 0 (none), 1=Q,
//! 2=R, 3=B, 4=N. Code = from * 64 * 5 + to * 5 + promotion, fits in u32.

use crate::rng::GameRng;
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};
use rand::RngExt;

const FILES: [u8; 8] = [1, 2, 4, 8, 16, 32, 64, 128];
const MATE_SCORE: i32 = 1_000_000;
const SEARCH_INFINITY: i32 = MATE_SCORE + 1;
const PIECE_VALUE: [i32; 6] = [100, 320, 330, 500, 900, 0];

#[derive(Clone, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub struct Chess {
    // Bitboards for each piece type and colour: [colour][piece_type].
    // Piece types: 0=pawn, 1=knight, 2=bishop, 3=rook, 4=queen, 5=king.
    boards: [[u64; 6]; 2],
    occupied: [u64; 2], // all pieces of each colour
    all: u64,           // all pieces
    to_move: Seat,
    castling: u8,           // bits: 0=WK,1=WQ,2=BK,3=BQ
    en_passant: Option<u8>, // square of the EP capture target
    halfmove: u16,          // plies since capture or pawn move (50-move rule)
    fullmove: u16,          // starts at 1 and increments after Black moves
    history: Vec<u64>,      // Zobrist-ish position keys for repetition
    last_move: Option<ChessMove>,
}

/// A chess move: from square, to square, optional promotion.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub struct ChessMove {
    pub from: u8,
    pub to: u8,
    pub promotion: u8,
    capture: bool,
    castle: bool,
}

impl ChessMove {
    pub fn from(&self) -> u8 {
        self.from
    }
    pub fn to(&self) -> u8 {
        self.to
    }
    pub fn is_capture(&self) -> bool {
        self.capture
    }
    pub fn is_castle(&self) -> bool {
        self.castle
    }
    pub fn promotion(&self) -> u8 {
        self.promotion
    }
}

impl Default for Chess {
    fn default() -> Self {
        let mut b = [[0u64; 6]; 2];
        // White pawns rank 2 (squares 8-15), black pawns rank 7 (48-55).
        for f in 0..8 {
            b[0][0] |= 1u64 << (8 + f);
            b[1][0] |= 1u64 << (48 + f);
        }
        // White back rank: R N B Q K B N R
        b[0][1] |= (1u64 << 1) | (1u64 << 6); // knights b1, g1
        b[0][2] |= (1u64 << 2) | (1u64 << 5); // bishops c1, f1
        b[0][3] |= 1u64 << 0; // rooks a1
        b[0][3] |= 1u64 << 7; // rooks h1
        b[0][4] |= 1u64 << 3; // queen d1
        b[0][5] |= 1u64 << 4; // king e1
        // Black back rank.
        b[1][1] |= (1u64 << 57) | (1u64 << 62); // knights b8, g8
        b[1][2] |= (1u64 << 58) | (1u64 << 61); // bishops c8, f8
        b[1][3] |= 1u64 << 56; // rooks a8
        b[1][3] |= 1u64 << 63; // rooks h8
        b[1][4] |= 1u64 << 59; // queen d8
        b[1][5] |= 1u64 << 60; // king e8
        let occupied = [b[0].iter().sum::<u64>(), b[1].iter().sum::<u64>()];
        let all = occupied[0] | occupied[1];
        let mut history = Vec::new();
        history.push(position_key(&b, 0, 0b1111, None));
        Self {
            boards: b,
            occupied,
            all,
            to_move: 0,
            castling: 0b1111,
            en_passant: None,
            halfmove: 0,
            fullmove: 1,
            history,
            last_move: None,
        }
    }
}

impl Chess {
    pub fn new() -> Self {
        Self::default()
    }

    /// Packed piece code for square `sq`: bit 7 = seat, bits 0-2 = piece type
    /// (0=pawn, 1=knight, 2=bishop, 3=rook, 4=queen, 5=king).
    /// Returns -1 if empty.
    pub fn piece_at(&self, sq: u8) -> Option<i8> {
        self.piece_at_internal(sq).map(|(c, t)| ((c as i8) << 7) | (t as i8))
    }

    /// Internal: returns (seat, piece_type) for square `sq`.
    fn piece_at_internal(&self, sq: u8) -> Option<(Seat, u8)> {
        if sq >= 64 {
            return None;
        }
        for c in 0..2 {
            for t in 0..6 {
                if self.boards[c][t] & (1u64 << sq) != 0 {
                    return Some((c as Seat, t as u8));
                }
            }
        }
        None
    }

    pub fn castling(&self) -> u8 {
        self.castling
    }

    pub fn en_passant(&self) -> u8 {
        self.en_passant.map_or(255, |sq| sq)
    }

    pub fn halfmove(&self) -> u8 {
        self.halfmove as u8
    }

    pub fn fullmove(&self) -> u16 {
        self.fullmove
    }

    pub fn last_move(&self) -> Option<ChessMove> {
        self.last_move
    }

    /// Legal moves as `ChessMove` values, for the FFI `moves_with_prefix` equivalent.
    pub fn legal_moves_as_chess_moves(&self) -> Vec<ChessMove> {
        // Single filter pass (the same test legal_moves() uses). The previous
        // is_legal-per-move version regenerated the whole legal list per
        // pseudo move: O(moves^2) board clones per snapshot.
        if self.outcome().is_over() {
            return Vec::new();
        }
        let mut moves = Vec::new();
        let mut raw = Vec::new();
        self.pseudo_legal_moves(&mut raw);
        for mv in raw {
            let mut next = self.clone();
            if next.apply_unchecked(mv).is_some() && !next.in_check(self.to_move) {
                moves.push(self.move_view(mv));
            }
        }
        moves
    }

    fn own(&self, seat: Seat) -> u64 {
        self.occupied[seat as usize]
    }
    fn opp(&self, seat: Seat) -> u64 {
        self.occupied[1 - seat as usize]
    }

    fn king_square(&self, seat: Seat) -> u8 {
        self.boards[seat as usize][5].trailing_zeros() as u8
    }

    /// Is `sq` attacked by `attacker`?
    fn attacked_by(&self, sq: u8, attacker: Seat) -> bool {
        if sq >= 64 {
            return false; // e.g. king_square() on a kingless board
        }
        let pawns = self.boards[attacker as usize][0];
        // Pawn attacks: white (seat 0) moves up (sq+7 left, sq+9 right),
        // black (seat 1) moves down (sq-9 left, sq-7 right).
        let pawn_attacks = if attacker == 0 {
            ((pawns & !(FILES[0] as u64)) << 7) | ((pawns & !(FILES[7] as u64)) << 9)
        } else {
            ((pawns & !(FILES[0] as u64)) >> 9) | ((pawns & !(FILES[7] as u64)) >> 7)
        };
        if pawn_attacks & (1u64 << sq) != 0 {
            return true;
        }
        // Knight attacks.
        let knights = self.boards[attacker as usize][1];
        let mut k = knights;
        while k != 0 {
            let ks = k.trailing_zeros() as u8;
            k &= k - 1;
            if knight_attacks(ks) & (1u64 << sq) != 0 {
                return true;
            }
        }
        // Slider attacks (bishop/rook/queen).
        let diag = self.boards[attacker as usize][2] | self.boards[attacker as usize][4];
        let orth = self.boards[attacker as usize][3] | self.boards[attacker as usize][4];
        let blockers = self.all;
        let mut b = diag;
        while b != 0 {
            let s = b.trailing_zeros() as u8;
            b &= b - 1;
            if diagonal_attacks(s, blockers) & (1u64 << sq) != 0 {
                return true;
            }
        }
        let mut o = orth;
        while o != 0 {
            let s = o.trailing_zeros() as u8;
            o &= o - 1;
            if orthogonal_attacks(s, blockers) & (1u64 << sq) != 0 {
                return true;
            }
        }
        // King attacks.
        let king = self.boards[attacker as usize][5];
        if king_attacks(king.trailing_zeros() as u8) & (1u64 << sq) != 0 {
            return true;
        }
        false
    }

    fn in_check(&self, seat: Seat) -> bool {
        let ks = self.king_square(seat);
        self.attacked_by(ks, 1 - seat)
    }

    /// True if the side to move is currently in check (for UI highlights).
    pub fn side_to_move_in_check(&self) -> bool {
        self.in_check(self.to_move)
    }

    /// Position identity for threefold repetition. An en-passant target only
    /// distinguishes a position when the side to move has a legal capture on it.
    fn repetition_key(&self) -> u64 {
        let en_passant = self.en_passant.filter(|&target| {
            let mut pseudo = Vec::new();
            self.pseudo_legal_moves(&mut pseudo);
            pseudo.into_iter().any(|mv| {
                if mv.1 != target || self.piece_at_internal(mv.0).is_none_or(|(_, kind)| kind != 0)
                {
                    return false;
                }
                let mut next = self.clone();
                next.apply_unchecked(mv).is_some() && !next.in_check(self.to_move)
            })
        });
        position_key(&self.boards, self.to_move, self.castling, en_passant)
    }

    fn move_view(&self, mv: (u8, u8, u8)) -> ChessMove {
        let (from, to, promotion) = mv;
        let moving_piece = self.piece_at_internal(from);
        let en_passant_capture = moving_piece.is_some_and(|(seat, kind)| {
            seat == self.to_move
                && kind == 0
                && self.en_passant == Some(to)
                && self.all & (1u64 << to) == 0
        });
        ChessMove {
            from,
            to,
            promotion,
            capture: self.piece_at_internal(to).is_some_and(|(seat, _)| seat != self.to_move)
                || en_passant_capture,
            castle: moving_piece.is_some_and(|(_, kind)| kind == 5) && from.abs_diff(to) == 2,
        }
    }
}

fn knight_attacks(sq: u8) -> u64 {
    let b = 1u64 << sq;
    let mut m = 0u64;
    // (1,2) jumps
    let r = sq / 8;
    let c = sq % 8;
    for (dr, dc) in [(2, 1), (2, -1), (-2, 1), (-2, -1), (1, 2), (1, -2), (-1, 2), (-1, -2)] {
        let nr = r as i8 + dr;
        let nc = c as i8 + dc;
        if nr >= 0 && nr < 8 && nc >= 0 && nc < 8 {
            m |= 1u64 << (nr * 8 + nc);
        }
    }
    m
}

fn king_attacks(sq: u8) -> u64 {
    let r = sq / 8;
    let c = sq % 8;
    let mut m = 0u64;
    for dr in -1..=1 {
        for dc in -1..=1 {
            if dr == 0 && dc == 0 {
                continue;
            }
            let nr = r as i8 + dr;
            let nc = c as i8 + dc;
            if nr >= 0 && nr < 8 && nc >= 0 && nc < 8 {
                m |= 1u64 << (nr * 8 + nc);
            }
        }
    }
    m
}

fn orthogonal_attacks(sq: u8, blockers: u64) -> u64 {
    let r = sq / 8;
    let c = sq % 8;
    let mut m = 0u64;
    // Up
    for nr in (r + 1)..8 {
        let s = nr * 8 + c;
        m |= 1u64 << s;
        if blockers & (1u64 << s) != 0 {
            break;
        }
    }
    // Down
    for nr in (0..r).rev() {
        let s = nr * 8 + c;
        m |= 1u64 << s;
        if blockers & (1u64 << s) != 0 {
            break;
        }
    }
    // Right
    for nc in (c + 1)..8 {
        let s = r * 8 + nc;
        m |= 1u64 << s;
        if blockers & (1u64 << s) != 0 {
            break;
        }
    }
    // Left
    for nc in (0..c).rev() {
        let s = r * 8 + nc;
        m |= 1u64 << s;
        if blockers & (1u64 << s) != 0 {
            break;
        }
    }
    m
}

fn diagonal_attacks(sq: u8, blockers: u64) -> u64 {
    let r = sq / 8;
    let c = sq % 8;
    let mut m = 0u64;
    // Four diagonals
    for (dr, dc) in [(1, 1), (1, -1), (-1, 1), (-1, -1)] {
        let mut nr = r as i8 + dr;
        let mut nc = c as i8 + dc;
        while nr >= 0 && nr < 8 && nc >= 0 && nc < 8 {
            let s = nr * 8 + nc;
            m |= 1u64 << s;
            if blockers & (1u64 << s) != 0 {
                break;
            }
            nr += dr;
            nc += dc;
        }
    }
    m
}

fn position_key(boards: &[[u64; 6]; 2], to_move: Seat, castling: u8, ep: Option<u8>) -> u64 {
    // Position identity includes every right that can change the legal moves.
    let mut key: u64 = 0;
    for c in 0..2 {
        for t in 0..6 {
            let mut pieces = boards[c][t];
            while pieces != 0 {
                let square = pieces.trailing_zeros() as u64;
                pieces &= pieces - 1;
                key ^= mix_position_key(((c * 6 + t) * 64) as u64 + square);
            }
        }
    }
    key ^= mix_position_key(768 + to_move as u64);
    key ^= mix_position_key(770 + castling as u64);
    if let Some(square) = ep {
        key ^= mix_position_key(786 + square as u64);
    }
    key
}

fn mix_position_key(value: u64) -> u64 {
    let mut value = value.wrapping_add(0x9E3779B97F4A7C15);
    value = (value ^ (value >> 30)).wrapping_mul(0xBF58476D1CE4E5B9);
    value = (value ^ (value >> 27)).wrapping_mul(0x94D049BB133111EB);
    value ^ (value >> 31)
}

impl Rules for Chess {
    type Move = (u8, u8, u8);

    fn seats(&self) -> u8 {
        2
    }

    fn to_move(&self) -> Seat {
        self.to_move
    }

    fn legal_moves(&self, out: &mut Vec<(u8, u8, u8)>) {
        if self.outcome().is_over() {
            return;
        }
        let mut raw = Vec::new();
        self.pseudo_legal_moves(&mut raw);
        for mv in raw {
            let mut next = self.clone();
            if next.apply_unchecked(mv).is_some() && !next.in_check(self.to_move) {
                out.push(mv);
            }
        }
    }

    fn apply(&mut self, mv: (u8, u8, u8)) {
        debug_assert!(self.is_legal(mv), "illegal chess move {mv:?}");
        let moving_seat = self.to_move;
        let moving_type = self.piece_at_internal(mv.0).map(|(_, kind)| kind);
        let resets_halfmove = moving_type == Some(0) || self.piece_at_internal(mv.1).is_some();
        self.last_move = Some(self.move_view(mv));
        self.apply_unchecked(mv);
        self.to_move = 1 - self.to_move;
        if moving_seat == 1 {
            self.fullmove = self.fullmove.saturating_add(1);
        }
        self.halfmove = if resets_halfmove { 0 } else { self.halfmove.saturating_add(1) };
        self.history.push(self.repetition_key());
    }

    fn outcome(&self) -> Outcome {
        let mut moves = Vec::new();
        self.pseudo_legal_moves(&mut moves);
        let mut any_legal = false;
        for mv in moves {
            let mut next = self.clone();
            if next.apply_unchecked(mv).is_some() && !next.in_check(self.to_move) {
                any_legal = true;
                break;
            }
        }
        if !any_legal {
            if self.in_check(self.to_move) { Outcome::Won(1 - self.to_move) } else { Outcome::Draw }
        } else if self.is_draw() {
            Outcome::Draw
        } else {
            Outcome::Ongoing
        }
    }

    fn is_legal(&self, mv: (u8, u8, u8)) -> bool {
        let mut moves = Vec::new();
        self.legal_moves(&mut moves);
        moves.contains(&mv)
    }

    fn move_squares(&self, mv: (u8, u8, u8)) -> Vec<u8> {
        vec![mv.0, mv.1]
    }

    fn encode_move(&self, mv: (u8, u8, u8)) -> u32 {
        mv.0 as u32 * 320 + mv.1 as u32 * 5 + mv.2 as u32
    }

    fn decode_move(&self, code: u32) -> Option<(u8, u8, u8)> {
        if code >= 64 * 320 {
            return None;
        }
        let from = (code / 320) as u8;
        let rem = code % 320;
        let to = (rem / 5) as u8;
        let promo = (rem % 5) as u8;
        if from >= 64 || to >= 64 || promo > 4 { None } else { Some((from, to, promo)) }
    }
}

impl Chess {
    fn pseudo_legal_moves(&self, out: &mut Vec<(u8, u8, u8)>) {
        let seat = self.to_move;
        let own = self.own(seat);
        for piece_type in 0..6 {
            let mut b = self.boards[seat as usize][piece_type];
            while b != 0 {
                let from = b.trailing_zeros() as u8;
                b &= b - 1;
                match piece_type {
                    0 => self.pawn_moves(seat, from, out),
                    1 => self.slider_moves(from, knight_attacks(from) & !own, out, 0),
                    2 => self.bishop_moves(from, out),
                    3 => self.rook_moves(from, out),
                    4 => {
                        self.bishop_moves(from, out);
                        self.rook_moves(from, out);
                    }
                    5 => self.king_moves(seat, from, out),
                    _ => {}
                }
            }
        }
    }

    fn pawn_moves(&self, seat: Seat, from: u8, out: &mut Vec<(u8, u8, u8)>) {
        let dir = if seat == 0 { 8 } else { -8 };
        let start_rank = if seat == 0 { 1 } else { 6 };
        let promotion_rank = if seat == 0 { 7 } else { 0 };
        let one = (from as i32 + dir) as u8;
        if one < 64 && (self.all & (1u64 << one)) == 0 {
            if one / 8 == promotion_rank {
                // Promotion.
                for promo in 1..=4 {
                    out.push((from, one, promo));
                }
            } else {
                out.push((from, one, 0));
            }
            let two = (from as i32 + 2 * dir) as u8;
            if from / 8 == start_rank && (self.all & (1u64 << two)) == 0 {
                out.push((from, two, 0));
            }
        }
        // Captures are independent of whether the square ahead is occupied.
        for dc in [-1i8, 1] {
            let c = from % 8;
            if (dc == -1 && c == 0) || (dc == 1 && c == 7) {
                continue;
            }
            let cap = (from as i32 + dir + dc as i32) as u8;
            if cap < 64 {
                if self.opp(seat) & (1u64 << cap) != 0 {
                    if cap / 8 == promotion_rank {
                        for promo in 1..=4 {
                            out.push((from, cap, promo));
                        }
                    } else {
                        out.push((from, cap, 0));
                    }
                } else if Some(cap) == self.en_passant {
                    out.push((from, cap, 0));
                }
            }
        }
    }

    fn slider_moves(&self, from: u8, targets: u64, out: &mut Vec<(u8, u8, u8)>, _pt: u8) {
        let mut b = targets;
        while b != 0 {
            let to = b.trailing_zeros() as u8;
            b &= b - 1;
            out.push((from, to, 0));
        }
    }

    fn bishop_moves(&self, from: u8, out: &mut Vec<(u8, u8, u8)>) {
        let blockers = self.all;
        let targets = diagonal_attacks(from, blockers) & !self.own(self.to_move);
        self.slider_moves(from, targets, out, 2);
    }

    fn rook_moves(&self, from: u8, out: &mut Vec<(u8, u8, u8)>) {
        let blockers = self.all;
        let targets = orthogonal_attacks(from, blockers) & !self.own(self.to_move);
        self.slider_moves(from, targets, out, 3);
    }

    fn king_moves(&self, seat: Seat, from: u8, out: &mut Vec<(u8, u8, u8)>) {
        let targets = king_attacks(from) & !self.own(seat);
        self.slider_moves(from, targets, out, 5);
        // Castling.
        let king_rank = if seat == 0 { 0 } else { 7 };
        if from == king_rank * 8 + 4 && !self.in_check(seat) {
            if self.castling & (if seat == 0 { 1 } else { 4 }) != 0 {
                // Kingside: e1/g1 or e8/g8. Path f1/f2 clear, rook at h1/h8.
                let f = king_rank * 8 + 5;
                let g = king_rank * 8 + 6;
                let h = king_rank * 8 + 7;
                if (self.all & ((1u64 << f) | (1u64 << g))) == 0
                    && self.boards[seat as usize][3] & (1u64 << h) != 0
                    && !self.attacked_by(f, 1 - seat)
                    && !self.attacked_by(g, 1 - seat)
                {
                    out.push((from, g, 0));
                }
            }
            if self.castling & (if seat == 0 { 2 } else { 8 }) != 0 {
                let d = king_rank * 8 + 3;
                let c = king_rank * 8 + 2;
                let b = king_rank * 8 + 1;
                let a = king_rank * 8 + 0;
                if (self.all & ((1u64 << d) | (1u64 << c) | (1u64 << b))) == 0
                    && self.boards[seat as usize][3] & (1u64 << a) != 0
                    && !self.attacked_by(d, 1 - seat)
                    && !self.attacked_by(c, 1 - seat)
                {
                    out.push((from, c, 0));
                }
            }
        }
    }

    fn apply_unchecked(&mut self, mv: (u8, u8, u8)) -> Option<()> {
        let (from, to, promo) = mv;
        if from >= 64 || to >= 64 {
            return None;
        }
        let seat = self.to_move;
        let (_, pt) = self.piece_at_internal(from)?;
        // Validate promotion before mutating anything. Wire promotion codes
        // are Q/R/B/N (1–4); bitboards are indexed P/N/B/R/Q/K (0–5).
        let final_pt = match promo {
            0 => pt,
            1 => 4,
            2 => 3,
            3 => 2,
            4 => 1,
            _ => return None,
        };
        // Clear from. (`occupied` must be cleared too: `own()` reads it, so a
        // stale bit would keep the vacated square "own" — blocking moves
        // back to it and letting pawns capture ghosts on it.)
        self.boards[seat as usize][pt as usize] &= !(1u64 << from);
        self.all &= !(1u64 << from);
        self.occupied[seat as usize] &= !(1u64 << from);
        // Capture.
        if let Some((osc, opt)) = self.piece_at_internal(to) {
            if osc == 1 - seat {
                if opt == 3 {
                    match to {
                        0 => self.castling &= !2,
                        7 => self.castling &= !1,
                        56 => self.castling &= !8,
                        63 => self.castling &= !4,
                        _ => {}
                    }
                }
                self.boards[osc as usize][opt as usize] &= !(1u64 << to);
                self.all &= !(1u64 << to);
                self.occupied[osc as usize] &= !(1u64 << to);
                self.halfmove = 0;
            }
        }
        // Set to (final_pt was validated above, before any mutation).
        self.boards[seat as usize][final_pt as usize] |= 1u64 << to;
        self.all |= 1u64 << to;
        self.occupied[seat as usize] |= 1u64 << to;
        // Pawn move or capture resets halfmove.
        if pt == 0 {
            self.halfmove = 0;
        }
        // En passant capture removal.
        if pt == 0 && Some(to) == self.en_passant {
            let cap_rank = if seat == 0 { to - 8 } else { to + 8 };
            self.boards[1 - seat as usize][0] &= !(1u64 << cap_rank);
            self.all &= !(1u64 << cap_rank);
            self.occupied[1 - seat as usize] &= !(1u64 << cap_rank);
        }
        self.en_passant = None;
        // Double pawn push sets EP.
        if pt == 0 && (from as i32 - to as i32).abs() == 16 {
            self.en_passant = Some((from + to) / 2);
        }
        // Castling rook move.
        if pt == 5 {
            let king_rank = if seat == 0 { 0 } else { 7 };
            if from == king_rank * 8 + 4 && to == king_rank * 8 + 6 {
                // Kingside: rook h->f.
                self.boards[seat as usize][3] &= !(1u64 << (king_rank * 8 + 7));
                self.all &= !(1u64 << (king_rank * 8 + 7));
                self.occupied[seat as usize] &= !(1u64 << (king_rank * 8 + 7));
                self.boards[seat as usize][3] |= 1u64 << (king_rank * 8 + 5);
                self.all |= 1u64 << (king_rank * 8 + 5);
                self.occupied[seat as usize] |= 1u64 << (king_rank * 8 + 5);
            } else if from == king_rank * 8 + 4 && to == king_rank * 8 + 2 {
                // Queenside: rook a->d.
                self.boards[seat as usize][3] &= !(1u64 << (king_rank * 8 + 0));
                self.all &= !(1u64 << (king_rank * 8 + 0));
                self.occupied[seat as usize] &= !(1u64 << (king_rank * 8 + 0));
                self.boards[seat as usize][3] |= 1u64 << (king_rank * 8 + 3);
                self.all |= 1u64 << (king_rank * 8 + 3);
                self.occupied[seat as usize] |= 1u64 << (king_rank * 8 + 3);
            }
            // Castling rights lost for this side.
            if seat == 0 {
                self.castling &= 0b1100;
            } else {
                self.castling &= 0b0011;
            }
        }
        // Castling rights lost only when the original rook leaves its home square.
        if pt == 3 {
            match (seat, from) {
                (0, 0) => self.castling &= !2,
                (0, 7) => self.castling &= !1,
                (1, 56) => self.castling &= !8,
                (1, 63) => self.castling &= !4,
                _ => {}
            }
        }
        Some(())
    }

    fn is_draw(&self) -> bool {
        // 50-move rule.
        if self.halfmove >= 100 {
            return true;
        }
        // Insufficient material.
        if self.insufficient_material() {
            return true;
        }
        // Threefold repetition: current position key appears 3 times in history.
        let last = *self.history.last().unwrap();
        let count = self.history.iter().filter(|&&k| k == last).count();
        if count >= 3 {
            return true;
        }
        false
    }

    fn insufficient_material(&self) -> bool {
        // Count only knights and bishops; pawns, rooks and queens prevent this test.
        let mut w_total = 0u8;
        let mut b_total = 0u8;
        for c in 0..2 {
            for t in 0..6 {
                let n = self.boards[c][t].count_ones();
                if n > 0 && (t == 0 || t == 3 || t == 4) {
                    return false; // pawn, rook, queen = material
                }
                if t == 1 || t == 2 {
                    if c == 0 {
                        w_total += n as u8;
                    } else {
                        b_total += n as u8;
                    }
                }
            }
        }
        let total = w_total + b_total;
        if total <= 1 {
            return true;
        }

        // Bishops confined to one square colour cannot produce mate.
        let bishops = self.boards[0][2] | self.boards[1][2];
        let knights = self.boards[0][1] | self.boards[1][1];
        if knights == 0 {
            let light = 0x55AA55AA55AA55AAu64;
            return bishops & light == 0 || bishops & !light == 0;
        }
        false
    }
}

impl AiPlayer for Chess {
    fn choose_move(&self, difficulty: Difficulty, rng: &mut GameRng) -> (u8, u8, u8) {
        let mut legal = Vec::new();
        self.legal_moves(&mut legal);
        if legal.is_empty() {
            return (0, 0, 0);
        }
        match difficulty {
            Difficulty::Easy => legal[rng.random_range(0..legal.len())],
            Difficulty::Medium => {
                // Prefer captures, then checks.
                let mut best = legal[0];
                let mut best_score = i32::MIN;
                for &mv in &legal {
                    let mut score = 0;
                    if let Some((osc, _)) = self.piece_at_internal(mv.1) {
                        if osc == 1 - self.to_move {
                            score += 100;
                        }
                    }
                    // Rough check detection: after move, opponent in check.
                    let mut next = self.clone();
                    next.apply_unchecked(mv).unwrap();
                    next.to_move = 1 - next.to_move;
                    if next.in_check(next.to_move) {
                        score += 50;
                    }
                    score += rng.random_range(0..10) as i32;
                    if score > best_score {
                        best_score = score;
                        best = mv;
                    }
                }
                best
            }
            Difficulty::Hard => {
                // Search three plies, resolving terminal positions before the
                // material/placement evaluation so forced mates and draws win.
                let mut best_moves = Vec::new();
                let mut best_score = -SEARCH_INFINITY;
                for &mv in &legal {
                    let mut next = self.clone();
                    next.apply_search_move(mv);
                    let score = -next.search_score(2, 1, -SEARCH_INFINITY, SEARCH_INFINITY);
                    if score > best_score {
                        best_score = score;
                        best_moves.clear();
                        best_moves.push(mv);
                    } else if score == best_score {
                        best_moves.push(mv);
                    }
                }
                best_moves[rng.random_range(0..best_moves.len())]
            }
        }
    }
}

impl Chess {
    fn search_score(&self, depth: u8, ply: i32, mut alpha: i32, beta: i32) -> i32 {
        match self.outcome() {
            Outcome::Won(seat) => {
                return if seat == self.to_move { MATE_SCORE - ply } else { -MATE_SCORE + ply };
            }
            Outcome::Lost(seat) => {
                return if seat == self.to_move { -MATE_SCORE + ply } else { MATE_SCORE - ply };
            }
            Outcome::Draw => return 0,
            Outcome::Ongoing => {}
        }
        if depth == 0 {
            return self.evaluate_for_to_move();
        }

        let mut pseudo = Vec::new();
        self.pseudo_legal_moves(&mut pseudo);
        let mut moves = Vec::with_capacity(pseudo.len());
        for mv in pseudo {
            let mut next = self.clone();
            if next.apply_unchecked(mv).is_some() && !next.in_check(self.to_move) {
                moves.push(mv);
            }
        }
        moves.sort_by_key(|&mv| std::cmp::Reverse(self.move_order_score(mv)));
        let mut best = -SEARCH_INFINITY;
        for mv in moves {
            let mut next = self.clone();
            next.apply_search_move(mv);
            let score = -next.search_score(depth - 1, ply + 1, -beta, -alpha);
            best = best.max(score);
            alpha = alpha.max(score);
            if alpha >= beta {
                break;
            }
        }
        best
    }

    fn move_order_score(&self, mv: (u8, u8, u8)) -> i32 {
        let moving = self.piece_at_internal(mv.0).map_or(0, |(_, kind)| PIECE_VALUE[kind as usize]);
        let captured = self
            .piece_at_internal(mv.1)
            .map(|(_, kind)| PIECE_VALUE[kind as usize])
            .or_else(|| {
                (moving == PIECE_VALUE[0] && self.en_passant == Some(mv.1))
                    .then_some(PIECE_VALUE[0])
            })
            .unwrap_or(0);
        let promotion = match mv.2 {
            1 => PIECE_VALUE[4],
            2 => PIECE_VALUE[3],
            3 => PIECE_VALUE[2],
            4 => PIECE_VALUE[1],
            _ => 0,
        };
        captured * 10 - moving + promotion * 8
    }

    fn apply_search_move(&mut self, mv: (u8, u8, u8)) {
        let moving_seat = self.to_move;
        let moving_type = self.piece_at_internal(mv.0).map(|(_, kind)| kind);
        let resets_halfmove = moving_type == Some(0) || self.piece_at_internal(mv.1).is_some();
        self.last_move = Some(self.move_view(mv));
        let _ = self.apply_unchecked(mv);
        self.to_move = 1 - self.to_move;
        if moving_seat == 1 {
            self.fullmove = self.fullmove.saturating_add(1);
        }
        self.halfmove = if resets_halfmove { 0 } else { self.halfmove.saturating_add(1) };
        self.history.push(self.repetition_key());
    }

    fn evaluate_for_to_move(&self) -> i32 {
        let mut score = 0;
        for seat in 0..2 {
            let sign = if seat as Seat == self.to_move { 1 } else { -1 };
            for (kind, &value) in PIECE_VALUE.iter().enumerate() {
                let mut pieces = self.boards[seat][kind];
                while pieces != 0 {
                    let square = pieces.trailing_zeros() as u8;
                    pieces &= pieces - 1;
                    let file = (square % 8) as i32;
                    let rank = (square / 8) as i32;
                    let advance = if seat == 0 { rank } else { 7 - rank };
                    let center = 7 - ((2 * file - 7).abs() + (2 * rank - 7).abs()) / 2;
                    let placement = match kind {
                        0 => advance * 4,
                        1 | 2 => center * 5,
                        3 | 4 => center,
                        5 => -center * 2,
                        _ => 0,
                    };
                    score += sign * (value + placement);
                }
            }
        }
        score
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn initial_position_and_turns() {
        let g = Chess::new();
        assert_eq!(g.to_move(), 0);
        assert!(!g.outcome().is_over());
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert_eq!(moves.len(), 20);
    }

    #[test]
    fn pawn_double_push_and_en_passant() {
        let mut g = Chess::new();
        // e2-e4 = (12, 28, 0) - double push, EP target is e3 (square 20)
        g.apply((12, 28, 0));
        assert_eq!(g.en_passant, Some(20));
        // e7-e5 = (52, 36, 0) - double push, EP target is e6 (square 44)
        g.apply((52, 36, 0));
        assert_eq!(g.en_passant, Some(44));
    }

    #[test]
    fn encode_decode_round_trip() {
        let g = Chess::new();
        for from in 0..64u8 {
            for to in 0..64u8 {
                for promo in 0..5u8 {
                    let code = g.encode_move((from, to, promo));
                    assert_eq!(g.decode_move(code), Some((from, to, promo)));
                }
            }
        }
    }

    fn put(g: &mut Chess, seat: usize, pt: usize, sq: u8) {
        g.boards[seat][pt] |= 1u64 << sq;
        g.occupied[seat] |= 1u64 << sq;
        g.all |= 1u64 << sq;
    }

    fn bare(kings: bool) -> Chess {
        let mut g = Chess::new();
        g.boards = [[0; 6]; 2];
        g.occupied = [0; 2];
        g.all = 0;
        g.castling = 0;
        g.en_passant = None;
        g.halfmove = 0;
        g.history.clear();
        if kings {
            put(&mut g, 0, 5, 4); // Ke1
            put(&mut g, 1, 5, 60); // Ke8
        }
        g.history.push(position_key(&g.boards, g.to_move, g.castling, g.en_passant));
        g
    }

    #[test]
    fn pawn_capture_allowed_when_blocked_ahead() {
        // White pawn e4(28) blocked by Black pawn e5(36); Black knight d5(35) must still be capturable.
        let mut g = bare(true);
        put(&mut g, 0, 0, 28);
        put(&mut g, 1, 0, 36);
        put(&mut g, 1, 1, 35);
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.contains(&(28, 35, 0)), "exd5 missing from {moves:?}");
    }

    #[test]
    fn en_passant_allowed_when_blocked_ahead() {
        // White pawn e5(36) blocked by Black bishop e6(44); Black just played d7-d5, EP target d6(43).
        let mut g = bare(true);
        put(&mut g, 0, 0, 36);
        put(&mut g, 1, 2, 44);
        put(&mut g, 1, 0, 35);
        g.en_passant = Some(43);
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.contains(&(36, 43, 0)), "exd6 e.p. missing from {moves:?}");
    }

    #[test]
    fn promotion_capture_allowed_when_blocked_ahead() {
        // White pawn b7(49) blocked by Black pawn b8(57); capturing Ra8(56) must promote.
        let mut g = bare(true);
        put(&mut g, 0, 0, 49);
        put(&mut g, 1, 0, 57);
        put(&mut g, 1, 3, 56);
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        for promo in 1..=4 {
            assert!(moves.contains(&(49, 56, promo)), "promo {promo} missing");
        }
    }

    #[test]
    fn promoted_rook_move_keeps_castling_rights() {
        // bxa8=R then Ra8-a7 must not clear White queenside rights (Ra1 never moved).
        let mut g = bare(true);
        put(&mut g, 0, 3, 0); // Ra1
        g.castling = 0b0010; // WQ only
        put(&mut g, 0, 0, 49); // pawn b7
        put(&mut g, 1, 3, 56); // rook a8
        g.apply((49, 56, 2)); // bxa8=R, Black to move
        g.apply((60, 52, 0)); // Ke8-e7 (legal filler; apply is unchecked-sequenced)
        g.apply((56, 48, 0)); // Ra8-a7
        assert_ne!(g.castling & 0b0010, 0, "WQ rights wrongly cleared by promoted rook");
    }

    #[test]
    fn king_in_check_cannot_castle() {
        // Without attacker, O-O is legal; with Re8 attacking e1, it is not.
        let mut g = bare(true);
        put(&mut g, 0, 3, 7); // Rh1
        g.castling = 0b0001; // WK
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.contains(&(4, 6, 0)), "O-O should be legal without check");
        let mut g2 = bare(true);
        put(&mut g2, 0, 3, 7);
        g2.castling = 0b0001;
        put(&mut g2, 1, 3, 60); // Re8 — own king also on 60, replace: move black king aside
        g2.boards[1][5] &= !(1u64 << 60);
        g2.occupied[1] &= !(1u64 << 60);
        g2.all &= !(1u64 << 60);
        put(&mut g2, 1, 5, 59); // Kd8
        let mut moves2 = Vec::new();
        g2.legal_moves(&mut moves2);
        assert!(!moves2.contains(&(4, 6, 0)), "O-O must be illegal while in check");
    }

    #[test]
    fn perft_from_the_start_position() {
        // Known node counts: depth 2 = 400, depth 3 = 8902. Exercises the
        // whole move generator (castling rights, double pushes, captures).
        fn perft(g: &Chess, depth: u8) -> u64 {
            if depth == 0 {
                return 1;
            }
            let mut moves = Vec::new();
            g.legal_moves(&mut moves);
            if depth == 1 {
                return moves.len() as u64;
            }
            moves
                .iter()
                .map(|&mv| {
                    let mut next = g.clone();
                    next.apply(mv);
                    perft(&next, depth - 1)
                })
                .sum()
        }
        assert_eq!(perft(&Chess::new(), 2), 400);
        assert_eq!(perft(&Chess::new(), 3), 8902);
    }

    #[test]
    fn moves_back_to_a_vacated_square_are_legal() {
        // Regression: the e2 origin bit stayed set in `occupied` after
        // 1.e4, so Be2/Qe2/Ke2 were wrongly suppressed (perft(3) was
        // 8182 instead of 8902). Same for Nb1 after 1.Nc3.
        let mut g = Chess::new();
        g.apply((12, 28, 0)); // e2-e4
        g.apply((52, 36, 0)); // e7-e5
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.contains(&(5, 12, 0)), "Be2 missing from {moves:?}");
        assert!(moves.contains(&(3, 12, 0)), "Qe2 missing");
        assert!(moves.contains(&(4, 12, 0)), "Ke2 missing");

        let mut g = Chess::new();
        g.apply((1, 18, 0)); // Nb1-c3
        g.apply((48, 40, 0)); // a7-a6
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.contains(&(18, 1, 0)), "Nc3-b1 return missing from {moves:?}");
        // No phantom pawn capture onto Black's vacated e7 square either:
        // after 1.e4 d5, White's e-pawn captures the d5 pawn for real.
        let mut g = Chess::new();
        g.apply((12, 28, 0));
        g.apply((51, 35, 0)); // d7-d5
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.contains(&(28, 35, 0)), "exd5 missing");
    }

    #[test]
    fn fools_mate_is_checkmate_not_stalemate() {
        let mut g = Chess::new();
        g.apply((13, 21, 0)); // f2-f3
        g.apply((52, 36, 0)); // e7-e5
        g.apply((14, 30, 0)); // g2-g4
        g.apply((59, 31, 0)); // Qd8-h4#
        assert!(g.side_to_move_in_check());
        assert_eq!(g.outcome(), Outcome::Won(1));
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.is_empty(), "mated side has no legal moves");
        assert!(!g.is_legal((4, 12, 0)));
    }

    #[test]
    fn stalemate_is_a_draw_not_a_win() {
        // Black king a8, White king c6 + queen b6, Black to move: every
        // flight square is covered but a8 itself is not attacked.
        let mut g = bare(false);
        put(&mut g, 1, 5, 56); // Black king a8
        put(&mut g, 0, 5, 42); // White king c6
        put(&mut g, 0, 4, 41); // White queen b6
        g.to_move = 1;
        assert!(!g.side_to_move_in_check());
        assert_eq!(g.outcome(), Outcome::Draw);
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.is_empty());
    }

    #[test]
    fn promotion_placement_is_the_chosen_piece() {
        for (promo, piece_code) in [(1, 4), (2, 3), (3, 2), (4, 1)] {
            let mut g = bare(true);
            put(&mut g, 0, 0, 48); // White pawn a7
            let mut moves = Vec::new();
            g.legal_moves(&mut moves);
            assert!(moves.contains(&(48, 56, promo)), "push promo {promo} missing");
            g.apply((48, 56, promo));
            // Seat 0 piece codes are the bare piece type (pawn 0 .. king 5).
            assert_eq!(g.piece_at(56), Some(piece_code), "promo {promo}");
            assert_eq!(g.piece_at(48), None);
        }
    }

    #[test]
    fn castling_moves_the_rook_and_clears_rights() {
        let mut g = bare(true);
        put(&mut g, 0, 3, 0);
        put(&mut g, 0, 3, 7);
        g.castling = 0b0011;
        g.apply((4, 6, 0)); // O-O
        assert_eq!(g.piece_at(6), Some(5), "king on g1");
        assert_eq!(g.piece_at(5), Some(3), "rook on f1");
        assert_eq!(g.castling & 0b0011, 0, "White rights spent");

        let mut g = bare(true);
        put(&mut g, 0, 3, 0);
        put(&mut g, 0, 3, 7);
        g.castling = 0b0011;
        g.apply((4, 2, 0)); // O-O-O
        assert_eq!(g.piece_at(2), Some(5), "king on c1");
        assert_eq!(g.piece_at(3), Some(3), "rook on d1");
        assert_eq!(g.castling & 0b0011, 0);
    }

    #[test]
    fn queenside_castle_b1_attack_allows_but_d1_attack_forbids() {
        // Rook on b8 attacks b1 only: O-O-O stays legal (b1 need not be safe).
        let mut g = bare(true);
        put(&mut g, 0, 3, 0);
        g.castling = 0b0010;
        put(&mut g, 1, 3, 57); // Rb8
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.contains(&(4, 2, 0)), "b1 attacked still allows O-O-O");
        // Rook on d8 attacks d1, the king's transit square: illegal.
        let mut g2 = bare(true);
        put(&mut g2, 0, 3, 0);
        g2.castling = 0b0010;
        put(&mut g2, 1, 3, 59); // Rd8
        let mut moves2 = Vec::new();
        g2.legal_moves(&mut moves2);
        assert!(!moves2.contains(&(4, 2, 0)), "d1 attacked forbids O-O-O");
    }

    #[test]
    fn en_passant_that_exposes_the_king_is_illegal() {
        // Ra5 pins along rank 5: WK h5, WP e5, BP d5 (just played d7-d5).
        // exd6 e.p. removes both rank-5 pawns and opens the rook's line.
        let mut g = bare(false);
        put(&mut g, 0, 5, 39); // WK h5
        put(&mut g, 1, 5, 60); // BK e8
        put(&mut g, 1, 3, 32); // BR a5
        put(&mut g, 1, 0, 35); // BP d5
        put(&mut g, 0, 0, 36); // WP e5
        g.en_passant = Some(43); // d6
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(!moves.contains(&(36, 43, 0)), "pinned en passant must be illegal");
        assert!(moves.contains(&(36, 44, 0)), "e6 push keeps the screen");
    }

    #[test]
    fn bare_kings_and_fifty_quiet_moves_are_draws() {
        let g = bare(true);
        assert_eq!(g.outcome(), Outcome::Draw, "K vs K cannot mate");
        let mut g = bare(true);
        put(&mut g, 0, 3, 0); // Ra1 keeps mating material alive
        g.halfmove = 100;
        assert_eq!(g.outcome(), Outcome::Draw, "100 halfmoves without pawn/capture");
    }

    #[test]
    fn ai_chooses_legal_move() {
        let g = Chess::new();
        let mv = g.choose_move(Difficulty::Easy, &mut crate::rng::seeded(1));
        assert!(g.is_legal(mv));
    }
}
