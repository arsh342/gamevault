//! Dominoes: double-six draw game for two seats.
//!
//! # Rules
//! - 28 tiles, every `(a, b)` with `0 <= a <= b <= 6`. Seven tiles are dealt
//!   to each seat and the remaining 14 form the boneyard. Seat 0 plays first
//!   (any tile), then seats alternate extending a single linear chain by
//!   matching an open end.
//! - A tile may be played only on an end it matches. If the mover has no
//!   playable tile they **must draw one** tile from the boneyard — the drawn
//!   tile is not played on the same turn (house simplification) — and the turn
//!   passes. With an empty boneyard the mover **Pass**es instead. Voluntary
//!   drawing while a play exists is illegal.
//! - Emptying your hand wins at once. A blocked game (non-empty chain, empty
//!   boneyard, neither seat able to play) is settled by fewer tiles in hand,
//!   then fewer pips, then a draw.
//!
//! # Tiles, moves, and replay
//! A packed tile is `(min << 3) | max` (0..=54, sparse: bytes whose ends do
//! not satisfy `min <= max <= 6` are not tiles). Chain tiles are stored
//! oriented as `(left << 3) | right`.
//!
//! [`DominoMove::Play`] encodes as `tile * 2 + end` (`end` 0 = Left,
//! 1 = Right; `< 110`), [`DominoMove::Draw`] as 1000 and
//! [`DominoMove::Pass`] as 1001. `decode_move` returns `None` for codes whose
//! tile byte is not a real packed tile — no clamping.
//!
//! The deck is shuffled once at construction by Fisher–Yates over a `u64`
//! SplitMix64 state carried in the game state (the same stepping as Pig); the
//! post-shuffle state is stored so a position plus its move log rebuilds
//! byte-for-byte.
//!
//! # Hidden information
//! The core state holds both hands; what a UI masks is a presentation choice
//! (the `BoardView` carries both hands, the UI masks the non-human seat in
//! VsAi and shows both hands face-up in local pass-and-play).

use crate::rng::{GameRng, derive_seed};
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};
use rand::RngExt;

/// Fixed seed for `Default`: games constructed without an explicit seed
/// (tests, defaults) still get a deterministic, non-degenerate shuffle.
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

/// Tiles in a double-six set.
pub const TILE_COUNT: usize = 28;

/// Tiles dealt to each seat.
pub const HAND_SIZE: usize = 7;

/// Move code: draw one tile from the boneyard (only when stuck).
pub const MOVE_DRAW: u32 = 1000;

/// Move code: pass the turn (only when stuck with an empty boneyard).
pub const MOVE_PASS: u32 = 1001;

/// One move in a game of Dominoes.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub enum DominoMove {
    /// Play `tile` (a packed tile byte) on `end` (0 = Left, 1 = Right). The
    /// first play of the game is canonicalised to `end = 0`, oriented
    /// `(min, max)` left-to-right.
    Play { tile: u8, end: u8 },
    /// Draw one tile from the boneyard. Legal only when the mover has no
    /// playable tile and the boneyard is non-empty; the drawn tile is not
    /// played this turn and the turn passes.
    Draw,
    /// Pass. Legal only when the mover has no playable tile and the boneyard
    /// is empty; the turn passes.
    Pass,
}

/// One SplitMix64 step (the generator `crate::games::pig` carries): bump by
/// the golden-gamma constant, then the two xor-shift/multiply rounds.
fn splitmix_next(state: &mut u64) -> u64 {
    *state = state.wrapping_add(0x9E37_79B9_7F4A_7C15);
    let mut z = *state;
    z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    z ^ (z >> 31)
}

/// Packs a tile's ends unordered: `(min << 3) | max`. The argument order does
/// not matter; the smaller end becomes the high half.
pub fn pack_tile(a: u8, b: u8) -> u8 {
    debug_assert!(a <= 6 && b <= 6, "domino end out of range {a}/{b}");
    let (min, max) = if a <= b { (a, b) } else { (b, a) };
    (min << 3) | max
}

/// Decodes a packed (or oriented) tile byte into its two ends: the high
/// three bits first (`(min, max)` for a packed tile, `(left, right)` for a
/// chain tile).
pub fn tile_ends(tile: u8) -> (u8, u8) {
    (tile >> 3, tile & 0b111)
}

/// Packs a chain tile in playing order: `(left << 3) | right`.
pub fn oriented(left: u8, right: u8) -> u8 {
    debug_assert!(left <= 6 && right <= 6, "domino end out of range {left}/{right}");
    (left << 3) | right
}

/// Total pips in a hand: the sum of both ends of every tile.
pub fn pip_count(hand: &[u8]) -> u16 {
    hand.iter()
        .map(|&tile| {
            let (a, b) = tile_ends(tile);
            u16::from(a) + u16::from(b)
        })
        .sum()
}

/// Whether `tile` is a real packed double-six tile (`min <= max <= 6`).
fn is_valid_tile(tile: u8) -> bool {
    let (min, max) = tile_ends(tile);
    min <= max && max <= 6
}

/// Whether `tile` matches either open end. `None` ends pass any tile, so an
/// empty chain (both `None`) accepts every tile. Seat-independent: the ends
/// are passed in rather than read from a game.
pub fn tile_matches(tile: u8, left_end: Option<u8>, right_end: Option<u8>) -> bool {
    let (a, b) = tile_ends(tile);
    let matches = |end: Option<u8>| match end {
        None => false,
        Some(value) => a == value || b == value,
    };
    matches(left_end) || matches(right_end) || (left_end.is_none() && right_end.is_none())
}

/// A game of Dominoes between two seats.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Dominoes {
    /// Both hands, packed tiles in deal order (drawn tiles appended; played
    /// tiles removed by identity).
    hands: [Vec<u8>; 2],
    /// The boneyard; `pop()` draws from its end. Stored reversed at deal
    /// time so the first draw is the front of the undealt remainder.
    boneyard: Vec<u8>,
    /// Oriented packed tiles, left to right. Empty = no tile played yet.
    chain: Vec<u8>,
    /// Tile played by the most recent Play move; `None` before the first
    /// play. Draw and Pass leave it unchanged (Crazy Eights pattern:
    /// `last_played` is updated only by a Play).
    last_played: Option<u8>,
    /// End of the last Play: -1 none, 0 Left, 1 Right.
    last_end: i8,
    /// SplitMix64 state after the initial shuffle; carried so the position
    /// (seed + move log) rebuilds byte-for-byte, mirroring Pig. Draws read
    /// the boneyard, never this state.
    rng_state: u64,
    to_move: Seat,
}

impl Default for Dominoes {
    fn default() -> Self {
        Self::new(DEFAULT_SEED)
    }
}

impl Dominoes {
    /// New game from `seed`: shuffle the 28 double-six tiles (built in
    /// `(0,0),(0,1),…,(6,6)` order) by Fisher–Yates; seat 0 gets the first
    /// 7, seat 1 the next 7, and the boneyard is the rest stored reversed so
    /// `pop()` draws from the front of the remainder. The chain starts empty
    /// and seat 0 moves first.
    pub fn new(seed: u64) -> Self {
        let mut rng_state = seed;
        let mut tiles = [0u8; TILE_COUNT];
        let mut i = 0;
        for a in 0..=6u8 {
            for b in a..=6u8 {
                tiles[i] = pack_tile(a, b);
                i += 1;
            }
        }
        debug_assert_eq!(i, TILE_COUNT);
        for i in (1..TILE_COUNT).rev() {
            let j = (splitmix_next(&mut rng_state) % (i as u64 + 1)) as usize;
            tiles.swap(i, j);
        }
        let mut boneyard: Vec<u8> = tiles[HAND_SIZE * 2..].to_vec();
        boneyard.reverse();
        Self {
            hands: [tiles[..HAND_SIZE].to_vec(), tiles[HAND_SIZE..HAND_SIZE * 2].to_vec()],
            boneyard,
            chain: Vec::new(),
            last_played: None,
            last_end: -1,
            rng_state,
            to_move: 0,
        }
    }

    /// Tiles held by `seat`, in hand order. Empty for a bad seat.
    pub fn hand(&self, seat: Seat) -> &[u8] {
        match seat {
            0 => &self.hands[0],
            1 => &self.hands[1],
            _ => &[],
        }
    }

    /// Hand sizes by seat: `[seat0, seat1]`.
    pub fn hand_counts(&self) -> [u8; 2] {
        [
            self.hands[0].len().min(u8::MAX as usize) as u8,
            self.hands[1].len().min(u8::MAX as usize) as u8,
        ]
    }

    /// Tiles left in the boneyard.
    pub fn boneyard_count(&self) -> u8 {
        self.boneyard.len().min(u8::MAX as usize) as u8
    }

    /// The chain: oriented packed tiles, left to right.
    pub fn chain(&self) -> &[u8] {
        &self.chain
    }

    /// Number of tiles on the chain.
    pub fn chain_len(&self) -> usize {
        self.chain.len()
    }

    /// Value at the chain's left end, or `None` before the first play.
    pub fn left_end(&self) -> Option<u8> {
        self.chain.first().map(|&tile| tile >> 3)
    }

    /// Value at the chain's right end, or `None` before the first play.
    pub fn right_end(&self) -> Option<u8> {
        self.chain.last().map(|&tile| tile & 0b111)
    }

    /// Total pips held by `seat`. Zero for a bad seat.
    pub fn pip_count(&self, seat: Seat) -> u16 {
        pip_count(self.hand(seat))
    }

    /// Tile played by the last Play move, if any.
    pub fn last_played(&self) -> Option<u8> {
        self.last_played
    }

    /// End of the last Play: -1 none, 0 Left, 1 Right.
    pub fn last_end(&self) -> i8 {
        self.last_end
    }

    /// SplitMix64 state left behind by the initial shuffle.
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }

    /// Whether `tile` matches either current open end (any tile matches an
    /// empty chain). Seat-independent; ignores whose turn it is.
    pub fn tile_matches(&self, tile: u8) -> bool {
        tile_matches(tile, self.left_end(), self.right_end())
    }

    /// Tiles in `seat`'s hand that can be played on the current chain, in
    /// hand order (every held tile when the chain is empty). Ignores whose
    /// turn it is and whether the game is over. Empty for a bad seat.
    pub fn playable_tiles(&self, seat: Seat) -> Vec<u8> {
        if self.chain.is_empty() {
            return self.hand(seat).to_vec();
        }
        self.hand(seat).iter().copied().filter(|&tile| self.tile_matches(tile)).collect()
    }

    fn pass_turn(&mut self) {
        self.to_move = 1 - self.to_move;
    }

    /// Whether `tile` (already known valid) touches the chosen end of a
    /// non-empty chain.
    fn matches_end(&self, tile: u8, end: u8) -> bool {
        let (a, b) = tile_ends(tile);
        match end {
            0 => self.left_end().is_some_and(|value| a == value || b == value),
            1 => self.right_end().is_some_and(|value| a == value || b == value),
            _ => false,
        }
    }

    /// Legal moves for `seat`, ignoring whose turn it is (shared by
    /// `legal_moves` and the AI): one Play per tile/end that matches, in
    /// hand order with Left before Right per tile; when nothing can be
    /// played, the single forced Draw (boneyard non-empty) or Pass.
    fn legal_moves_for(&self, seat: Seat, out: &mut Vec<DominoMove>) {
        for &tile in self.hand(seat) {
            if self.chain.is_empty() {
                out.push(DominoMove::Play { tile, end: 0 });
            } else {
                if self.matches_end(tile, 0) {
                    out.push(DominoMove::Play { tile, end: 0 });
                }
                if self.matches_end(tile, 1) {
                    out.push(DominoMove::Play { tile, end: 1 });
                }
            }
        }
        if out.is_empty() {
            if self.boneyard.is_empty() {
                out.push(DominoMove::Pass);
            } else {
                out.push(DominoMove::Draw);
            }
        }
    }

    /// Plays of `seat` that win the game on the spot (the seat empties its
    /// hand, or leaves a blocked game it wins), in lowest-tile-byte,
    /// Left-before-Right order.
    fn winning_play(&self, seat: Seat) -> Option<DominoMove> {
        let mut plays = Vec::new();
        self.legal_moves_for(seat, &mut plays);
        plays.retain(|mv| matches!(mv, DominoMove::Play { .. }));
        plays.sort_by_key(|mv| match *mv {
            DominoMove::Play { tile, end } => (tile, end),
            _ => (u8::MAX, u8::MAX),
        });
        plays.into_iter().find(|&mv| {
            let mut clone = self.clone();
            clone.apply(mv);
            clone.outcome() == Outcome::Won(seat)
        })
    }

    /// Medium's choice (also Hard's fallback): a winning play if one exists,
    /// else the playable tile with the highest pip sum (ties: lowest tile
    /// byte, then Left before Right), else the forced Draw/Pass.
    fn medium_choice(&self) -> DominoMove {
        let seat = self.to_move;
        if let Some(mv) = self.winning_play(seat) {
            return mv;
        }
        let mut moves = Vec::new();
        self.legal_moves_for(seat, &mut moves);
        let best_play =
            moves.iter().copied().filter(|mv| matches!(mv, DominoMove::Play { .. })).min_by(
                |&x, &y| {
                    let (x_tile, x_end) = match x {
                        DominoMove::Play { tile, end } => (tile, end),
                        _ => (0, 0),
                    };
                    let (y_tile, y_end) = match y {
                        DominoMove::Play { tile, end } => (tile, end),
                        _ => (0, 0),
                    };
                    pip_count(&[y_tile])
                        .cmp(&pip_count(&[x_tile]))
                        .then_with(|| x_tile.cmp(&y_tile))
                        .then_with(|| x_end.cmp(&y_end))
                },
            );
        if let Some(mv) = best_play {
            return mv;
        }
        moves.into_iter().next().unwrap_or(DominoMove::Pass)
    }
}

impl Rules for Dominoes {
    type Move = DominoMove;

    fn seats(&self) -> u8 {
        2
    }

    fn to_move(&self) -> Seat {
        self.to_move
    }

    fn legal_moves(&self, out: &mut Vec<DominoMove>) {
        if self.outcome().is_over() {
            return;
        }
        self.legal_moves_for(self.to_move, out);
    }

    fn apply(&mut self, mv: DominoMove) {
        if self.outcome().is_over() || !self.is_legal(mv) {
            return;
        }
        debug_assert!(self.is_legal(mv), "illegal dominoes move {mv:?} in {self:?}");
        let seat = self.to_move as usize;
        match mv {
            DominoMove::Play { tile, end } => {
                // Remove the played tile by identity, preserving hand order.
                if let Some(pos) = self.hands[seat].iter().position(|&held| held == tile) {
                    self.hands[seat].remove(pos);
                }
                let (a, b) = tile_ends(tile);
                if self.chain.is_empty() {
                    // First play: canonical orientation (min, max).
                    self.chain.push(oriented(a, b));
                } else if end == 0 {
                    let left = self.left_end().expect("non-empty chain has a left end");
                    let other = if a == left { b } else { a };
                    self.chain.insert(0, oriented(other, left));
                } else {
                    let right = self.right_end().expect("non-empty chain has a right end");
                    let other = if a == right { b } else { a };
                    self.chain.push(oriented(right, other));
                }
                self.last_played = Some(tile);
                self.last_end = end as i8;
                // Emptying the hand wins (derived in `outcome`); the turn
                // stays with the mover so `to_move` names the winner.
                if !self.hands[seat].is_empty() {
                    self.pass_turn();
                }
            }
            DominoMove::Draw => {
                // The drawn tile joins the hand unplayed; the turn passes.
                // `last_played`/`last_end` are updated only by a Play.
                if let Some(tile) = self.boneyard.pop() {
                    self.hands[seat].push(tile);
                }
                self.pass_turn();
            }
            DominoMove::Pass => {
                self.pass_turn();
            }
        }
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // `games_started == 0` is a plain reseed from `seed`. Restarts mix
        // the restart count in (Pig pattern) so a restart never re-deals the
        // identical game.
        if games_started == 0 {
            Self::new(seed)
        } else {
            Self::new(derive_seed(seed, games_started))
        }
    }

    fn outcome(&self) -> Outcome {
        if self.hands[0].is_empty() {
            return Outcome::Won(0);
        }
        if self.hands[1].is_empty() {
            return Outcome::Won(1);
        }
        // Blocked game: nobody can play and nothing can be drawn. Settle by
        // fewer tiles, then fewer pips, then a draw.
        if !self.chain.is_empty()
            && self.boneyard.is_empty()
            && self.playable_tiles(0).is_empty()
            && self.playable_tiles(1).is_empty()
        {
            let key0 = (self.hands[0].len(), self.pip_count(0));
            let key1 = (self.hands[1].len(), self.pip_count(1));
            return match key0.cmp(&key1) {
                std::cmp::Ordering::Less => Outcome::Won(0),
                std::cmp::Ordering::Greater => Outcome::Won(1),
                std::cmp::Ordering::Equal => Outcome::Draw,
            };
        }
        Outcome::Ongoing
    }

    fn is_legal(&self, mv: DominoMove) -> bool {
        if self.outcome().is_over() {
            return false;
        }
        match mv {
            DominoMove::Play { tile, end } => {
                if end > 1 || !is_valid_tile(tile) || !self.hand(self.to_move).contains(&tile) {
                    return false;
                }
                if self.chain.is_empty() { end == 0 } else { self.matches_end(tile, end) }
            }
            DominoMove::Draw => {
                self.playable_tiles(self.to_move).is_empty() && !self.boneyard.is_empty()
            }
            DominoMove::Pass => {
                self.playable_tiles(self.to_move).is_empty() && self.boneyard.is_empty()
            }
        }
    }

    fn encode_move(&self, mv: DominoMove) -> u32 {
        match mv {
            DominoMove::Play { tile, end } => u32::from(tile) * 2 + u32::from(end),
            DominoMove::Draw => MOVE_DRAW,
            DominoMove::Pass => MOVE_PASS,
        }
    }

    fn decode_move(&self, code: u32) -> Option<DominoMove> {
        match code {
            MOVE_DRAW => Some(DominoMove::Draw),
            MOVE_PASS => Some(DominoMove::Pass),
            0..=109 => {
                let tile = (code / 2) as u8;
                let end = (code % 2) as u8;
                if is_valid_tile(tile) { Some(DominoMove::Play { tile, end }) } else { None }
            }
            _ => None,
        }
    }
}

impl AiPlayer for Dominoes {
    /// - Easy: a random legal move (session `GameRng` pick over the legal
    ///   list).
    /// - Medium: a winning play if one exists; else the playable tile with
    ///   the highest pip sum (ties: lowest tile byte, then Left); else the
    ///   forced Draw/Pass.
    /// - Hard: a winning play if one exists; otherwise simulate each legal
    ///   Play on a clone and, among plays that do not lose immediately
    ///   (the clone is not `Won(opponent)`), minimise the opponent's
    ///   playable-tile count next turn. Ties: highest pip sum shed, then
    ///   lowest tile byte, then Left before Right. If every Play loses at
    ///   once, fall back to Medium's choice.
    ///
    /// All difficulties filter to legal moves; a finished game returns the
    /// dummy `Pass` (Session never asks there).
    fn choose_move(&self, difficulty: Difficulty, rng: &mut GameRng) -> DominoMove {
        if self.outcome().is_over() {
            return DominoMove::Pass;
        }
        let seat = self.to_move;
        match difficulty {
            Difficulty::Easy => {
                let mut moves = Vec::new();
                self.legal_moves_for(seat, &mut moves);
                if moves.is_empty() {
                    DominoMove::Pass
                } else {
                    moves[rng.random_range(0..moves.len())]
                }
            }
            Difficulty::Medium => self.medium_choice(),
            Difficulty::Hard => {
                if let Some(mv) = self.winning_play(seat) {
                    return mv;
                }
                let mut moves = Vec::new();
                self.legal_moves_for(seat, &mut moves);
                let plays: Vec<DominoMove> = moves
                    .iter()
                    .copied()
                    .filter(|mv| matches!(mv, DominoMove::Play { .. }))
                    .collect();
                if plays.is_empty() {
                    return self.medium_choice();
                }
                let opponent = 1 - seat;
                // (move, opponent playable count on the clone) for every
                // play that does not lose immediately.
                let mut best: Option<(DominoMove, usize)> = None;
                for mv in plays {
                    let mut clone = self.clone();
                    clone.apply(mv);
                    if clone.outcome() == Outcome::Won(opponent) {
                        continue;
                    }
                    let opp_options = clone.playable_tiles(opponent).len();
                    best = Some(match best {
                        None => (mv, opp_options),
                        Some((best_mv, best_options)) => {
                            if hard_is_better(mv, opp_options, best_mv, best_options) {
                                (mv, opp_options)
                            } else {
                                (best_mv, best_options)
                            }
                        }
                    });
                }
                match best {
                    Some((mv, _)) => mv,
                    None => self.medium_choice(),
                }
            }
        }
    }
}

/// Hard's ordering between a candidate play and the incumbent: fewer
/// opponent options wins, then more pips shed, then the lower tile byte,
/// then Left before Right.
fn hard_is_better(
    candidate: DominoMove,
    candidate_options: usize,
    incumbent: DominoMove,
    incumbent_options: usize,
) -> bool {
    if candidate_options != incumbent_options {
        return candidate_options < incumbent_options;
    }
    let (cand_tile, cand_end) = match candidate {
        DominoMove::Play { tile, end } => (tile, end),
        _ => return false,
    };
    let (inc_tile, inc_end) = match incumbent {
        DominoMove::Play { tile, end } => (tile, end),
        _ => return true,
    };
    pip_count(&[cand_tile]) > pip_count(&[inc_tile])
        || (pip_count(&[cand_tile]) == pip_count(&[inc_tile])
            && (cand_tile, cand_end) < (inc_tile, inc_end))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::rng::seeded;

    fn tile(a: u8, b: u8) -> u8 {
        pack_tile(a, b)
    }

    /// A game staged with explicit hands, chain, and boneyard. `boneyard`
    /// lists tiles in draw order (first drawn first); internally the
    /// boneyard is stored reversed so `pop()` yields that order.
    fn staged(
        h0: &[u8],
        h1: &[u8],
        boneyard_draw_order: &[u8],
        chain: &[u8],
        to_move: Seat,
    ) -> Dominoes {
        let mut g = Dominoes::new(7);
        g.hands = [h0.to_vec(), h1.to_vec()];
        g.boneyard = boneyard_draw_order.iter().rev().copied().collect();
        g.chain = chain.to_vec();
        g.last_played = chain.last().map(|&t| {
            // Stored chain tiles are oriented; staged tests keep the
            // last-played bookkeeping simple by recording the packed tile.
            let (a, b) = tile_ends(t);
            pack_tile(a, b)
        });
        g.last_end = if g.last_played.is_some() { 1 } else { -1 };
        g.to_move = to_move;
        g
    }

    fn all_tiles() -> Vec<u8> {
        let mut tiles = Vec::new();
        for a in 0..=6u8 {
            for b in a..=6u8 {
                tiles.push(pack_tile(a, b));
            }
        }
        tiles
    }

    #[test]
    fn deal_7_7_14_full_double_six_deterministic() {
        let g = Dominoes::new(42);
        assert_eq!(g.seats(), 2);
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.hand_counts(), [7, 7]);
        assert_eq!(g.boneyard_count(), 14);
        assert_eq!(g.chain_len(), 0);
        assert_eq!(g.left_end(), None);
        assert_eq!(g.right_end(), None);
        assert_eq!(g.last_played(), None);
        assert_eq!(g.last_end(), -1);

        // The full double-six set, exactly once across hands and boneyard.
        let mut all: Vec<u8> = Vec::new();
        all.extend_from_slice(g.hand(0));
        all.extend_from_slice(g.hand(1));
        all.extend_from_slice(&g.boneyard);
        all.sort_unstable();
        let mut expected = all_tiles();
        expected.sort_unstable();
        assert_eq!(all, expected);
        assert_eq!(all.len(), TILE_COUNT);

        // Deterministic per seed; a different seed deals differently.
        assert_eq!(g, Dominoes::new(42));
        let other = Dominoes::new(43);
        assert!(other.hand(0) != g.hand(0) || other.boneyard != g.boneyard);

        // Conservation after scripted plays: every tile is somewhere.
        let mut live = Dominoes::new(42);
        for _ in 0..10 {
            if live.outcome().is_over() {
                break;
            }
            let mut moves = Vec::new();
            live.legal_moves(&mut moves);
            if moves.is_empty() {
                break;
            }
            live.apply(moves[0]);
        }
        let mut after: Vec<u8> = Vec::new();
        after.extend_from_slice(live.hand(0));
        after.extend_from_slice(live.hand(1));
        after.extend_from_slice(&live.boneyard);
        after.extend_from_slice(live.chain());
        // Chain tiles are oriented, so pack them back before comparing.
        let mut packed_after: Vec<u8> = after
            .iter()
            .map(|&t| {
                let (a, b) = tile_ends(t);
                pack_tile(a, b)
            })
            .collect();
        packed_after.sort_unstable();
        assert_eq!(packed_after, expected);
    }

    #[test]
    fn first_play_orients_min_left_max_right_and_allows_any_tile() {
        let mut g =
            staged(&[tile(2, 5), tile(3, 3), tile(0, 1)], &[tile(6, 6)], &[tile(0, 0)], &[], 0);
        // Any held tile may open, but only canonically on end 0.
        for &held in g.hand(0) {
            assert!(g.is_legal(DominoMove::Play { tile: held, end: 0 }), "tile {held}");
            assert!(!g.is_legal(DominoMove::Play { tile: held, end: 1 }), "tile {held}");
        }
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert_eq!(
            moves,
            vec![
                DominoMove::Play { tile: tile(2, 5), end: 0 },
                DominoMove::Play { tile: tile(3, 3), end: 0 },
                DominoMove::Play { tile: tile(0, 1), end: 0 },
            ]
        );

        g.apply(DominoMove::Play { tile: tile(5, 2), end: 0 });
        assert_eq!(g.chain(), &[oriented(2, 5)]);
        assert_eq!(g.left_end(), Some(2));
        assert_eq!(g.right_end(), Some(5));
        assert_eq!(g.last_played(), Some(tile(2, 5)));
        assert_eq!(g.last_end(), 0);
        assert_eq!(g.to_move(), 1);
        assert_eq!(g.hand(0), &[tile(3, 3), tile(0, 1)]);

        // A double opens oriented as itself.
        let mut dbl = staged(&[tile(3, 3)], &[tile(6, 6)], &[], &[], 0);
        dbl.apply(DominoMove::Play { tile: tile(3, 3), end: 0 });
        assert_eq!(dbl.chain(), &[oriented(3, 3)]);
        assert_eq!(dbl.left_end(), Some(3));
        assert_eq!(dbl.right_end(), Some(3));
    }

    #[test]
    fn play_must_match_chosen_end() {
        // Chain ends are 2 (left) and 5 (right).
        let chain = [oriented(2, 5)];
        let mut g =
            staged(&[tile(2, 4), tile(5, 6), tile(2, 5)], &[tile(0, 0)], &[tile(1, 1)], &chain, 0);
        // (2,4) touches only the left end; (5,6) only the right.
        assert!(g.is_legal(DominoMove::Play { tile: tile(2, 4), end: 0 }));
        assert!(!g.is_legal(DominoMove::Play { tile: tile(2, 4), end: 1 }));
        assert!(!g.is_legal(DominoMove::Play { tile: tile(5, 6), end: 0 }));
        assert!(g.is_legal(DominoMove::Play { tile: tile(5, 6), end: 1 }));

        // Playing at the wrong end is a no-op.
        let before = g.clone();
        g.apply(DominoMove::Play { tile: tile(2, 4), end: 1 });
        assert_eq!(g, before);

        // (2,5) touches both ends: both codes legal, ends differ afterwards.
        assert!(g.is_legal(DominoMove::Play { tile: tile(2, 5), end: 0 }));
        assert!(g.is_legal(DominoMove::Play { tile: tile(2, 5), end: 1 }));

        let mut left = g.clone();
        left.apply(DominoMove::Play { tile: tile(2, 5), end: 0 });
        assert_eq!(left.chain(), &[oriented(5, 2), oriented(2, 5)]);
        assert_eq!((left.left_end(), left.right_end()), (Some(5), Some(5)));
        assert_eq!(left.last_end(), 0);

        let mut right = g.clone();
        right.apply(DominoMove::Play { tile: tile(2, 5), end: 1 });
        assert_eq!(right.chain(), &[oriented(2, 5), oriented(5, 2)]);
        assert_eq!((right.left_end(), right.right_end()), (Some(2), Some(2)));
        assert_eq!(right.last_end(), 1);
    }

    #[test]
    fn double_tile_extends_with_same_value() {
        let mut g =
            staged(&[tile(5, 5)], &[tile(0, 0), tile(6, 6)], &[tile(1, 1)], &[oriented(2, 5)], 0);
        g.apply(DominoMove::Play { tile: tile(5, 5), end: 1 });
        assert_eq!(g.chain(), &[oriented(2, 5), oriented(5, 5)]);
        assert_eq!(g.right_end(), Some(5), "a double leaves its value open");

        let mut left =
            staged(&[tile(2, 2)], &[tile(0, 0), tile(6, 6)], &[tile(1, 1)], &[oriented(2, 5)], 0);
        left.apply(DominoMove::Play { tile: tile(2, 2), end: 0 });
        assert_eq!(left.chain(), &[oriented(2, 2), oriented(2, 5)]);
        assert_eq!(left.left_end(), Some(2));
    }

    #[test]
    fn draw_only_when_stuck_and_drawn_tile_not_played_same_turn() {
        // Seat 0 holds only (0,1) against ends 2/5 and is stuck; the front
        // boneyard tile (5,6) would match the right end but cannot be
        // played by the same mover on the same turn.
        let mut g =
            staged(&[tile(0, 1)], &[tile(5, 5)], &[tile(5, 6), tile(0, 0)], &[oriented(2, 5)], 0);
        assert!(!g.is_legal(DominoMove::Play { tile: tile(0, 1), end: 0 }));
        assert!(!g.is_legal(DominoMove::Pass), "boneyard is non-empty");
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert_eq!(moves, vec![DominoMove::Draw]);

        g.apply(DominoMove::Draw);
        assert_eq!(g.hand(0), &[tile(0, 1), tile(5, 6)], "drawn tile joins the hand");
        assert_eq!(g.chain(), &[oriented(2, 5)], "drawn tile is not played this turn");
        assert_eq!(g.boneyard_count(), 1);
        assert_eq!(g.last_played(), Some(tile(2, 5)), "a draw is not a play");
        assert_eq!(g.last_end(), 1);
        assert_eq!(g.to_move(), 1, "the turn passes after drawing");

        // With a playable tile in hand, drawing is illegal.
        let mut has_play =
            staged(&[tile(2, 4)], &[tile(5, 5)], &[tile(0, 0)], &[oriented(2, 5)], 0);
        assert!(!has_play.is_legal(DominoMove::Draw));
        assert!(!has_play.is_legal(DominoMove::Pass));
        let before = has_play.clone();
        has_play.apply(DominoMove::Draw);
        assert_eq!(has_play, before);
    }

    #[test]
    fn pass_only_when_boneyard_empty_and_stuck() {
        let mut g = staged(&[tile(0, 1)], &[tile(5, 5)], &[], &[oriented(2, 5)], 0);
        assert_eq!(g.outcome(), Outcome::Ongoing, "seat 1 can still play");
        assert!(!g.is_legal(DominoMove::Draw), "boneyard is empty");
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert_eq!(moves, vec![DominoMove::Pass]);

        g.apply(DominoMove::Pass);
        assert_eq!(g.to_move(), 1);
        assert_eq!(g.hand(0), &[tile(0, 1)]);
        assert_eq!(g.chain(), &[oriented(2, 5)]);
        assert_eq!(g.last_played(), Some(tile(2, 5)), "a pass is not a play");
        assert_eq!(g.last_end(), 1);

        // A playable tile forbids passing even with an empty boneyard.
        let mut has_play = staged(&[tile(5, 6)], &[tile(0, 0)], &[], &[oriented(2, 5)], 0);
        assert!(!has_play.is_legal(DominoMove::Pass));
        assert!(!has_play.is_legal(DominoMove::Draw));
    }

    #[test]
    fn emptying_hand_wins_immediately() {
        let mut g =
            staged(&[tile(2, 5)], &[tile(0, 0), tile(6, 6)], &[tile(1, 1)], &[oriented(2, 5)], 0);
        assert_eq!(g.outcome(), Outcome::Ongoing);
        g.apply(DominoMove::Play { tile: tile(2, 5), end: 0 });

        assert!(g.hand(0).is_empty());
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert_eq!(g.to_move(), 0, "the winner stays to move");
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.is_empty());
        assert!(!g.is_legal(DominoMove::Pass));

        let finished = g.clone();
        g.apply(DominoMove::Play { tile: tile(0, 0), end: 0 });
        assert_eq!(g, finished, "no moves apply after the game ends");
    }

    #[test]
    fn blocked_game_compares_count_then_pips_then_draw() {
        let chain = [oriented(2, 5)];

        // Fewer tiles wins, even with more pips (1 tile/12 pips vs 2 tiles/4).
        let by_count = staged(&[tile(6, 6)], &[tile(0, 1), tile(0, 3)], &[], &chain, 0);
        assert_eq!(by_count.outcome(), Outcome::Won(0));

        // Equal counts: fewer pips wins, in either seat.
        let by_pips = staged(&[tile(0, 1)], &[tile(0, 3)], &[], &chain, 0);
        assert_eq!(by_pips.outcome(), Outcome::Won(0));
        let by_pips_mirror = staged(&[tile(0, 3)], &[tile(0, 1)], &[], &chain, 1);
        assert_eq!(by_pips_mirror.outcome(), Outcome::Won(1));

        // Equal counts and equal pips: a draw.
        let drawn = staged(&[tile(0, 1), tile(3, 4)], &[tile(0, 3), tile(1, 4)], &[], &chain, 0);
        assert_eq!(drawn.outcome(), Outcome::Draw);

        // A boneyard tile or a playable tile either side unblocks the game.
        let drawable = staged(&[tile(0, 1)], &[tile(0, 3)], &[tile(0, 0)], &chain, 0);
        assert_eq!(drawable.outcome(), Outcome::Ongoing);
        let playable = staged(&[tile(0, 1)], &[tile(2, 6)], &[], &chain, 0);
        assert_eq!(playable.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn hands_lose_played_tile_by_identity_not_position() {
        // The played tile sits mid-hand; its neighbours stay, in order.
        let mut g = staged(
            &[tile(0, 1), tile(2, 5), tile(3, 4)],
            &[tile(6, 6), tile(0, 0)],
            &[tile(1, 1)],
            &[oriented(2, 5)],
            0,
        );
        g.apply(DominoMove::Play { tile: tile(2, 5), end: 1 });
        assert_eq!(g.hand(0), &[tile(0, 1), tile(3, 4)]);

        // Tiles sharing an end value are distinct: playing (5,6) leaves
        // the (2,5) untouched even though both name a 5.
        let mut shared = staged(
            &[tile(2, 5), tile(5, 6)],
            &[tile(0, 0), tile(6, 6)],
            &[tile(1, 1)],
            &[oriented(2, 5)],
            0,
        );
        shared.apply(DominoMove::Play { tile: tile(5, 6), end: 1 });
        assert_eq!(shared.hand(0), &[tile(2, 5)]);
    }

    #[test]
    fn medium_picks_highest_pip_play() {
        // (2,3) on the left sheds 5 pips; (5,6) on the right sheds 11.
        let g = staged(
            &[tile(2, 3), tile(5, 6), tile(0, 1)],
            &[tile(0, 0), tile(6, 6)],
            &[tile(1, 1)],
            &[oriented(2, 5)],
            0,
        );
        assert_eq!(
            g.choose_move(Difficulty::Medium, &mut seeded(1)),
            DominoMove::Play { tile: tile(5, 6), end: 1 }
        );

        // Equal pips: (2,6) and (3,5) both shed 8 against ends 2/5. The
        // lowest tile byte wins ((2,6) byte 22 < (3,5) byte 29).
        let equal = staged(
            &[tile(3, 5), tile(2, 6)],
            &[tile(0, 0), tile(6, 6)],
            &[tile(1, 1)],
            &[oriented(2, 5)],
            0,
        );
        assert_eq!(equal.pip_count(0), 8 + 8);
        assert_eq!(
            equal.choose_move(Difficulty::Medium, &mut seeded(1)),
            DominoMove::Play { tile: tile(2, 6), end: 0 }
        );
    }

    #[test]
    fn ai_always_legal_all_difficulties() {
        for seed in 0..50u64 {
            let g = Dominoes::new(seed);
            assert!(!g.outcome().is_over(), "fresh deal {seed}");
            for difficulty in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
                let mv = g.choose_move(difficulty, &mut seeded(seed.wrapping_add(1)));
                assert!(g.is_legal(mv), "seed {seed} {difficulty:?} chose {mv:?}");
            }
        }

        // Stuck with a boneyard: every difficulty draws.
        let stuck_draw = staged(&[tile(0, 1)], &[tile(5, 5)], &[tile(6, 6)], &[oriented(2, 5)], 0);
        for difficulty in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
            assert_eq!(
                stuck_draw.choose_move(difficulty, &mut seeded(3)),
                DominoMove::Draw,
                "{difficulty:?}"
            );
        }

        // Stuck with an empty boneyard (opponent can still play): every
        // difficulty passes.
        let stuck_pass = staged(&[tile(0, 1)], &[tile(5, 5)], &[], &[oriented(2, 5)], 0);
        for difficulty in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
            assert_eq!(
                stuck_pass.choose_move(difficulty, &mut seeded(3)),
                DominoMove::Pass,
                "{difficulty:?}"
            );
        }

        // Finished game: the dummy Pass, never a panic, never asked by
        // Session.
        let mut done = staged(&[tile(2, 5)], &[tile(0, 0)], &[tile(1, 1)], &[oriented(2, 5)], 0);
        done.apply(DominoMove::Play { tile: tile(2, 5), end: 0 });
        assert!(done.outcome().is_over());
        assert_eq!(done.choose_move(Difficulty::Hard, &mut seeded(3)), DominoMove::Pass);
    }

    #[test]
    fn hard_ai_minimises_opponent_options() {
        // AI is seat 1 against ends 2/5 holding (2,3) and (5,6).
        // - (2,3) Left leaves ends 3/5: the opponent's (6,6) and (0,2)
        //   match neither — 0 options — but sheds only 5 pips.
        // - (5,6) Right leaves ends 2/6: both opponent tiles match — 2
        //   options — and sheds 11 pips.
        // Medium takes the pips; Hard must take the shut-out.
        let g = staged(
            &[tile(6, 6), tile(0, 2)],
            &[tile(2, 3), tile(5, 6)],
            &[tile(0, 0)],
            &[oriented(2, 5)],
            1,
        );
        assert_eq!(
            g.choose_move(Difficulty::Medium, &mut seeded(1)),
            DominoMove::Play { tile: tile(5, 6), end: 1 }
        );
        for seed in 0..10u64 {
            assert_eq!(
                g.choose_move(Difficulty::Hard, &mut seeded(seed)),
                DominoMove::Play { tile: tile(2, 3), end: 0 },
                "seed {seed}"
            );
        }
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = Dominoes::new(1);
        // (0,0) = tile 0 → codes 0/1; (6,6) = tile 54 → codes 108/109.
        assert_eq!(tile(0, 0), 0);
        assert_eq!(tile(6, 6), 54);
        assert_eq!(g.encode_move(DominoMove::Play { tile: tile(0, 0), end: 0 }), 0);
        assert_eq!(g.encode_move(DominoMove::Play { tile: tile(0, 0), end: 1 }), 1);
        assert_eq!(g.encode_move(DominoMove::Play { tile: tile(6, 6), end: 0 }), 108);
        assert_eq!(g.encode_move(DominoMove::Play { tile: tile(6, 6), end: 1 }), 109);
        assert_eq!(g.encode_move(DominoMove::Draw), MOVE_DRAW);
        assert_eq!(g.encode_move(DominoMove::Pass), MOVE_PASS);
        assert_eq!(MOVE_DRAW, 1000);
        assert_eq!(MOVE_PASS, 1001);

        // Every real tile round-trips at both ends, all codes ≤ 109.
        for &t in &all_tiles() {
            for end in 0..=1u8 {
                let mv = DominoMove::Play { tile: t, end };
                let code = g.encode_move(mv);
                assert!(code <= 109, "tile {t} end {end} code {code}");
                assert_eq!(code, u32::from(t) * 2 + u32::from(end));
                assert_eq!(g.decode_move(code), Some(mv));
            }
        }
        assert_eq!(g.decode_move(MOVE_DRAW), Some(DominoMove::Draw));
        assert_eq!(g.decode_move(MOVE_PASS), Some(DominoMove::Pass));

        // Codes 110..999 name tile bytes above 54: not tiles, so `None`.
        for code in [110u32, 111, 500, 998, 999] {
            assert_eq!(g.decode_move(code), None, "code {code}");
        }
        // Sparse holes within 0..=109 (e.g. tile 8 = (1,0)) are not tiles.
        assert_eq!(g.decode_move(16), None, "tile byte 8 decodes to (1,0)");
        assert_eq!(g.decode_move(110 - 2 - 1), None, "tile byte 53 = (6,5) is sparse-invalid");

        // Nothing at or above 1002 decodes.
        assert_eq!(g.decode_move(1002), None);
        assert_eq!(g.decode_move(u32::MAX), None);
    }

    #[test]
    fn replay_determinism_same_seed_same_moves() {
        fn first_legal(g: &Dominoes) -> DominoMove {
            let mut moves = Vec::new();
            g.legal_moves(&mut moves);
            moves[0]
        }

        let mut first = Dominoes::new(0xC0FFEE);
        let mut log = Vec::new();
        for _ in 0..500 {
            if first.outcome().is_over() {
                break;
            }
            let mut moves = Vec::new();
            first.legal_moves(&mut moves);
            if moves.is_empty() {
                break;
            }
            let mv = first_legal(&first);
            assert!(first.is_legal(mv));
            log.push(mv);
            first.apply(mv);
        }
        assert!(!log.is_empty());
        assert!(first.outcome().is_over(), "scripted game should settle within the bound");

        let mut replay = Dominoes::new(0xC0FFEE);
        for &mv in &log {
            assert!(replay.is_legal(mv));
            replay.apply(mv);
        }
        assert_eq!(first, replay, "seed + move log rebuilds the state");
        assert_eq!(first.rng_state(), Dominoes::new(0xC0FFEE).rng_state());
    }

    #[test]
    fn fresh_state_redeals() {
        let g = Dominoes::new(9);
        let fresh0 = g.fresh_state(42, 0);
        assert_eq!(fresh0, Dominoes::new(42), "games_started 0 is a plain reseed");
        let fresh1 = g.fresh_state(42, 1);
        let fresh2 = g.fresh_state(42, 2);
        assert_ne!(fresh1.hand(0), fresh2.hand(0), "each restart deals anew");
        assert_ne!(fresh1.boneyard, g.boneyard);
        assert_eq!(fresh1.hand_counts(), [7, 7]);
        assert_eq!(fresh1.boneyard_count(), 14);
        assert_eq!(fresh1.chain_len(), 0);
        assert_eq!(fresh1.to_move(), 0);
    }
}
