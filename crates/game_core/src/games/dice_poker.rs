//! Dice Poker: two seats race to win 10 rounds of poker-dice showdowns.
//!
//! # Rules
//! - Two seats. Both hands (five dice each) are dealt at the start of a
//!   round, seat 0's dice first; the starter is seat 0 in round 1 and the
//!   previous round's loser afterwards (seat 0 again after a drawn round).
//! - The starter takes a full turn first: up to three rolls in total (the
//!   initial deal counts as roll 1, so at most two rerolls of any subset),
//!   then **Stands**. The other seat then does the same.
//! - When both seats have stood, showdown compares the two final hands
//!   with [`hand_rank`]: the winner's round-win count increments (a drawn
//!   round increments nobody). The round winner (seat 0 on a draw) then
//!   sends **NextRound** to deal the next round.
//! - The first seat to win [`WIN_ROUNDS`] (10) rounds wins the game.
//!   There are no chips or bets — the score race is the whole meta-game.
//!
//! # Hand ranking
//! Standard poker-dice order: high card < pair < two pair < three of a
//! kind < straight < full house < four of a kind < five of a kind. See
//! [`hand_rank`] for the exact tiebreak vectors.
//!
//! # Moves and replay
//! [`DicePokerMove::RollAgain`] encodes as its keep mask (0–31, bit *i*
//! keeps die *i* of the mover), [`DicePokerMove::Stand`] as 100 and
//! [`DicePokerMove::NextRound`] as 101. Dice draw from a `u64` SplitMix64
//! state carried inside the game state (the Pig pattern), so replaying
//! the move log on the same seed rebuilds the position byte-for-byte.
//!
//! # Hidden information
//! The core state holds both hands; masking the opponent's dice (until
//! showdown in VsAi) is a presentation choice, as in Liar's Dice.

use crate::rng::{GameRng, derive_seed};
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};
use rand::RngExt;

/// Fixed seed for [`DicePoker::default`]: games constructed without an
/// explicit seed (tests, defaults) still get a deterministic dice stream.
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

/// Round wins that end the game (score race, no chips).
pub const WIN_ROUNDS: u8 = 10;

/// Dice per seat per round.
pub const DICE_COUNT: usize = 5;

/// Phase 0: seats are taking their rolling turns.
pub const PHASE_ROLLING: u8 = 0;
/// Phase 1: both seats stood; the showdown result is showing and the
/// round winner (seat 0 on a draw) deals the next round.
pub const PHASE_SHOWDOWN: u8 = 1;

/// Hand categories, weakest to strongest (poker-dice order).
pub const CAT_HIGH: u8 = 0;
/// One pair.
pub const CAT_PAIR: u8 = 1;
/// Two pair.
pub const CAT_TWO_PAIR: u8 = 2;
/// Three of a kind.
pub const CAT_THREE: u8 = 3;
/// Five distinct faces in a row: 1–5 or 2–6.
pub const CAT_STRAIGHT: u8 = 4;
/// Three of one face plus a pair of another.
pub const CAT_FULL_HOUSE: u8 = 5;
/// Four of a kind.
pub const CAT_FOUR: u8 = 6;
/// Five of a kind.
pub const CAT_FIVE: u8 = 7;

/// Category display names, in rank order (hosts/FFI consumers copy these).
pub const CATEGORY_NAMES: [&str; 8] = [
    "High card",
    "Pair",
    "Two pair",
    "Three of a kind",
    "Straight",
    "Full house",
    "Four of a kind",
    "Five of a kind",
];

/// Move code for [`DicePokerMove::Stand`].
pub const MOVE_STAND: u32 = 100;
/// Move code for [`DicePokerMove::NextRound`].
pub const MOVE_NEXT_ROUND: u32 = 101;

/// `last_winner` before any round has been decided.
pub const LAST_WINNER_NONE: i8 = -1;
/// `last_winner` for a drawn round (exact tie; nobody scored).
pub const LAST_WINNER_DRAW: i8 = 2;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub enum DicePokerMove {
    /// Reroll every die whose bit is clear in `keep_mask`
    /// (bit *i* keeps die *i* of the mover; masks are 0–31).
    RollAgain { keep_mask: u8 },
    /// End the turn with the current hand.
    Stand,
    /// Deal the next round. Legal only in the showdown phase.
    NextRound,
}

/// Comparable poker-dice rank of a five-dice hand: `(category, tiebreak)`,
/// ordered lexicographically so plain tuple comparison decides showdowns.
///
/// Category is one of the `CAT_*` constants. Tiebreaks, built explicitly
/// per category:
/// - Straight (`{1,2,3,4,5}` or `{2,3,4,5,6}`): `[high, 0, 0, 0, 0]`
///   with `high` ∈ {5, 6} — the 2–6 straight beats the 1–5 straight.
/// - Made hands: group faces by (count desc, face desc); the tiebreak is
///   the group faces in that order, then the remaining kickers' faces
///   descending, zero-padded to five. E.g. a pair of 4s with kickers
///   6, 3, 1 ⇒ `[4, 6, 3, 1, 0]`; a full house ⇒ `[trip, pair, 0, 0, 0]`;
///   two pair ⇒ `[high_pair, low_pair, kicker, 0, 0]`; high card ⇒ the
///   five faces descending.
///
/// Faces outside 1–6 are ignored (defensive; dealt dice are always 1–6).
pub fn hand_rank(dice: [u8; 5]) -> (u8, [u8; 5]) {
    let mut counts = [0u8; 7];
    let mut sorted: Vec<u8> = Vec::with_capacity(5);
    for &face in dice.iter() {
        if (1..=6).contains(&face) {
            counts[face as usize] += 1;
            sorted.push(face);
        }
    }
    sorted.sort_unstable();
    match sorted.as_slice() {
        [1, 2, 3, 4, 5] => return (CAT_STRAIGHT, [5, 0, 0, 0, 0]),
        [2, 3, 4, 5, 6] => return (CAT_STRAIGHT, [6, 0, 0, 0, 0]),
        _ => {}
    }

    // Groups as (count, face), sorted by count desc then face desc.
    let mut groups: Vec<(u8, u8)> = counts
        .iter()
        .enumerate()
        .skip(1)
        .filter(|&(_, &count)| count > 0)
        .map(|(face, &count)| (count, face as u8))
        .collect();
    groups.sort_by(|a, b| b.cmp(a));

    let pattern: Vec<u8> = groups.iter().map(|group| group.0).collect();
    let category = match pattern.as_slice() {
        [5] => CAT_FIVE,
        [4, 1] => CAT_FOUR,
        [3, 2] => CAT_FULL_HOUSE,
        [3, 1, 1] => CAT_THREE,
        [2, 2, 1] => CAT_TWO_PAIR,
        [2, 1, 1, 1] => CAT_PAIR,
        _ => CAT_HIGH,
    };

    // Group faces in (count desc, face desc) order — the made group(s)
    // first, then kickers descending — zero-padded to five. For high card
    // every count is 1, so this is simply the faces descending.
    let mut tiebreak = [0u8; 5];
    for (index, group) in groups.iter().enumerate().take(5) {
        tiebreak[index] = group.1;
    }
    (category, tiebreak)
}

/// The keep mask the AI rerolls with: keep the dice of the largest group
/// (count ≥ 2; ties go to the highest face). Failing that, if four
/// distinct dice form a straight draw — the subsets `{1,2,3,4}`,
/// `{2,3,4,5}` or `{3,4,5,6}`, checked in that order — keep those four.
/// Otherwise keep only the highest die.
pub fn greedy_keep_mask(dice: [u8; 5]) -> u8 {
    let mut counts = [0u8; 7];
    for &face in dice.iter() {
        if (1..=6).contains(&face) {
            counts[face as usize] += 1;
        }
    }

    // Largest group: a strictly greater count wins, and `>=` while
    // scanning faces ascending makes the highest face win ties.
    let mut best_face: Option<u8> = None;
    let mut best_count: u8 = 0;
    for face in 1..=6u8 {
        let count = counts[face as usize];
        if count >= 2 && count >= best_count {
            best_face = Some(face);
            best_count = count;
        }
    }

    let mask_for = |keep: &dyn Fn(u8) -> bool| -> u8 {
        let mut mask = 0u8;
        for (index, &face) in dice.iter().enumerate() {
            if keep(face) {
                mask |= 1 << index;
            }
        }
        mask
    };

    if let Some(face) = best_face {
        return mask_for(&|die| die == face);
    }

    const STRAIGHT_DRAWS: [[u8; 4]; 3] = [[1, 2, 3, 4], [2, 3, 4, 5], [3, 4, 5, 6]];
    for draw in STRAIGHT_DRAWS {
        if draw.iter().all(|&face| counts[face as usize] > 0) {
            return mask_for(&|die| draw.contains(&die));
        }
    }

    // Keep only the highest die (first showing it; with all-distinct
    // faces there is exactly one).
    let highest = dice.iter().copied().max().unwrap_or(0);
    let mut mask = 0u8;
    for (index, &face) in dice.iter().enumerate() {
        if face == highest {
            mask = 1 << index;
            break;
        }
    }
    mask
}

/// A game of Dice Poker between two seats.
#[derive(Clone, Debug, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
pub struct DicePoker {
    /// Die faces per seat, 1–6, dealt at round start (both seats).
    hands: [[u8; 5]; 2],
    /// [`PHASE_ROLLING`] or [`PHASE_SHOWDOWN`].
    phase: u8,
    /// Rolls used by the seat to move this turn, 1–3 (the deal is roll 1).
    rolls_used: u8,
    /// Whether each seat has stood this round.
    stood: [bool; 2],
    /// Rounds won per seat; first to [`WIN_ROUNDS`] wins the game.
    round_wins: [u8; 2],
    /// 1-based round counter.
    round_number: u16,
    /// -1 = none yet, 0/1 = winning seat, 2 = drawn round. Persists
    /// across the round break so the UI can narrate the last showdown.
    last_winner: i8,
    /// SplitMix64 state for the dice; advanced on every (re-)roll.
    rng_state: u64,
    /// Seat to move: the rolling seat, then the showdown winner
    /// (seat 0 on a draw) while the phase is [`PHASE_SHOWDOWN`].
    to_move: Seat,
}

impl Default for DicePoker {
    fn default() -> Self {
        Self::new(DEFAULT_SEED)
    }
}

impl DicePoker {
    /// New game from `seed`: round 1, no rounds won yet, both hands dealt
    /// (seat 0's five dice first, then seat 1's), seat 0 to move with the
    /// deal counting as roll 1.
    pub fn new(seed: u64) -> Self {
        let mut game = Self {
            hands: [[0; 5]; 2],
            phase: PHASE_ROLLING,
            rolls_used: 1,
            stood: [false; 2],
            round_wins: [0; 2],
            round_number: 1,
            last_winner: LAST_WINNER_NONE,
            rng_state: seed,
            to_move: 0,
        };
        game.roll_both_hands();
        game
    }

    /// Alias for [`DicePoker::new`] (the Pig/Farkle constructor naming).
    pub fn with_seed(seed: u64) -> Self {
        Self::new(seed)
    }

    /// Both hands (die faces per seat). For the FFI snapshot; UIs mask
    /// the opponent's hand in VsAi until showdown (see the module docs).
    pub fn hands(&self) -> [[u8; 5]; 2] {
        self.hands
    }

    /// Dice held by `seat` (`[0; 5]` for a bad seat).
    pub fn hand(&self, seat: Seat) -> [u8; 5] {
        match seat {
            0 => self.hands[0],
            1 => self.hands[1],
            _ => [0; 5],
        }
    }

    /// Current phase: [`PHASE_ROLLING`] or [`PHASE_SHOWDOWN`].
    pub fn phase(&self) -> u8 {
        self.phase
    }

    /// Rolls used by the seat to move this turn, 1–3.
    pub fn rolls_used(&self) -> u8 {
        self.rolls_used
    }

    /// Whether each seat has stood this round: `[seat0, seat1]`.
    pub fn stood(&self) -> [bool; 2] {
        self.stood
    }

    /// Rounds won per seat: `[seat0, seat1]`.
    pub fn round_wins(&self) -> [u8; 2] {
        self.round_wins
    }

    /// 1-based round counter.
    pub fn round_number(&self) -> u16 {
        self.round_number
    }

    /// Winner of the last decided round: -1 none yet, 0/1 seat, 2 drawn.
    pub fn last_winner(&self) -> i8 {
        self.last_winner
    }

    /// Hand category (one of the `CAT_*` constants) of `seat`'s current
    /// hand; [`CAT_HIGH`] for a bad seat.
    pub fn category(&self, seat: Seat) -> u8 {
        match seat {
            0 | 1 => hand_rank(self.hands[seat as usize]).0,
            _ => CAT_HIGH,
        }
    }

    /// SplitMix64 state the next roll advances from.
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }

    /// Next SplitMix64 output (Pig's generator, verbatim).
    fn next_u64(&mut self) -> u64 {
        self.rng_state = self.rng_state.wrapping_add(0x9E37_79B9_7F4A_7C15);
        let mut z = self.rng_state;
        z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
        z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
        z ^ (z >> 31)
    }

    fn next_die(&mut self) -> u8 {
        1 + (self.next_u64() % 6) as u8
    }

    /// Rolls both hands from the in-state stream (seat 0 first, so the
    /// stream order is fixed). Called at construction and on NextRound.
    fn roll_both_hands(&mut self) {
        for seat in 0..2 {
            for index in 0..DICE_COUNT {
                self.hands[seat][index] = self.next_die();
            }
        }
    }

    /// Seat that starts the next round: the loser of the last round,
    /// seat 0 on a draw (or before any round was decided).
    fn next_starter(&self) -> Seat {
        match self.last_winner {
            0 => 1,
            1 => 0,
            _ => 0,
        }
    }
}

impl Rules for DicePoker {
    type Move = DicePokerMove;

    fn seats(&self) -> u8 {
        2
    }

    fn to_move(&self) -> Seat {
        self.to_move
    }

    fn legal_moves(&self, out: &mut Vec<DicePokerMove>) {
        if self.outcome().is_over() {
            return;
        }
        match self.phase {
            PHASE_ROLLING => {
                if self.rolls_used < 3 {
                    for keep_mask in 0..=31u8 {
                        out.push(DicePokerMove::RollAgain { keep_mask });
                    }
                }
                out.push(DicePokerMove::Stand);
            }
            PHASE_SHOWDOWN => out.push(DicePokerMove::NextRound),
            _ => {}
        }
    }

    fn apply(&mut self, mv: DicePokerMove) {
        // Illegal moves (and any move once the game is decided) are no-ops.
        if self.outcome().is_over() || !self.is_legal(mv) {
            return;
        }
        let mover = self.to_move as usize;
        match mv {
            DicePokerMove::RollAgain { keep_mask } => {
                for index in 0..DICE_COUNT {
                    if keep_mask & (1 << index) == 0 {
                        self.hands[mover][index] = self.next_die();
                    }
                }
                self.rolls_used += 1;
            }
            DicePokerMove::Stand => {
                self.stood[mover] = true;
                let other = 1 - mover;
                if !self.stood[other] {
                    // The starter stood first: the other seat takes its
                    // turn (its initial deal already counts as roll 1).
                    self.to_move = other as Seat;
                    self.rolls_used = 1;
                } else {
                    // Showdown: compare the two final hands.
                    let rank0 = hand_rank(self.hands[0]);
                    let rank1 = hand_rank(self.hands[1]);
                    let winner: i8 = match rank0.cmp(&rank1) {
                        std::cmp::Ordering::Greater => 0,
                        std::cmp::Ordering::Less => 1,
                        std::cmp::Ordering::Equal => LAST_WINNER_DRAW,
                    };
                    if winner == 0 || winner == 1 {
                        let seat = winner as usize;
                        self.round_wins[seat] = self.round_wins[seat].saturating_add(1);
                    }
                    self.last_winner = winner;
                    self.phase = PHASE_SHOWDOWN;
                    self.to_move = if winner == LAST_WINNER_DRAW { 0 } else { winner as Seat };
                }
            }
            DicePokerMove::NextRound => {
                let starter = self.next_starter();
                self.round_number = self.round_number.saturating_add(1);
                self.stood = [false; 2];
                self.roll_both_hands();
                self.phase = PHASE_ROLLING;
                self.rolls_used = 1;
                self.to_move = starter;
            }
        }
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // `games_started == 0` is a plain reseed from `seed`. Restarts mix
        // the restart count in (Pig pattern) so a restarted game never
        // deals the identical dice.
        if games_started == 0 {
            Self::new(seed)
        } else {
            Self::new(derive_seed(seed, games_started))
        }
    }

    fn outcome(&self) -> Outcome {
        if self.round_wins[0] >= WIN_ROUNDS {
            Outcome::Won(0)
        } else if self.round_wins[1] >= WIN_ROUNDS {
            Outcome::Won(1)
        } else {
            Outcome::Ongoing
        }
    }

    fn is_legal(&self, mv: DicePokerMove) -> bool {
        if self.outcome().is_over() {
            return false;
        }
        match mv {
            DicePokerMove::RollAgain { keep_mask } => {
                self.phase == PHASE_ROLLING && self.rolls_used < 3 && keep_mask & !0b11111u8 == 0
            }
            DicePokerMove::Stand => self.phase == PHASE_ROLLING,
            // Only the seat to move can send it (moves carry no seat);
            // reaching WIN_ROUNDS ends the game above, so a showdown
            // NextRound is legal exactly while the game is ongoing.
            DicePokerMove::NextRound => self.phase == PHASE_SHOWDOWN,
        }
    }

    fn encode_move(&self, mv: DicePokerMove) -> u32 {
        match mv {
            DicePokerMove::RollAgain { keep_mask } => u32::from(keep_mask),
            DicePokerMove::Stand => MOVE_STAND,
            DicePokerMove::NextRound => MOVE_NEXT_ROUND,
        }
    }

    fn decode_move(&self, code: u32) -> Option<DicePokerMove> {
        match code {
            0..=31 => Some(DicePokerMove::RollAgain { keep_mask: code as u8 }),
            100 => Some(DicePokerMove::Stand),
            101 => Some(DicePokerMove::NextRound),
            _ => None,
        }
    }
}

/// Picks a Dice Poker move for the seat to move. Every difficulty only
/// ever returns a legal move; a finished game returns `None`.
///
/// - Easy: a random legal move (session `GameRng` pick over the legal
///   list).
/// - Medium and Hard: in showdown, `NextRound`. Otherwise stand pat on
///   any made hand of a straight or better (at any roll, so a made
///   straight is never broken by the draw mask); below that, reroll with
///   [`greedy_keep_mask`] while rolls remain, then `Stand`.
pub fn choose_move(
    game: &DicePoker,
    difficulty: Difficulty,
    rng: &mut GameRng,
) -> Option<DicePokerMove> {
    if game.outcome().is_over() {
        return None;
    }
    let mut legal = Vec::new();
    game.legal_moves(&mut legal);
    if legal.is_empty() {
        return None;
    }

    let seat = game.to_move as usize;
    let category = hand_rank(game.hands[seat]).0;
    let mv = match difficulty {
        Difficulty::Easy => legal[rng.random_range(0..legal.len())],
        Difficulty::Medium | Difficulty::Hard => {
            if game.phase == PHASE_SHOWDOWN {
                DicePokerMove::NextRound
            } else if category >= CAT_STRAIGHT {
                DicePokerMove::Stand
            } else if game.rolls_used < 3 {
                DicePokerMove::RollAgain { keep_mask: greedy_keep_mask(game.hands[seat]) }
            } else {
                DicePokerMove::Stand
            }
        }
    };

    // A strategy bug must never surface as an illegal move.
    Some(if legal.contains(&mv) { mv } else { legal[0] })
}

impl AiPlayer for DicePoker {
    fn choose_move(&self, difficulty: Difficulty, rng: &mut GameRng) -> DicePokerMove {
        // A finished game has no move to choose; `Stand` is the harmless
        // dummy there (Session never asks once the outcome is over, and
        // would reject the move if it did).
        crate::games::dice_poker::choose_move(self, difficulty, rng).unwrap_or(DicePokerMove::Stand)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::rng::{derive_seed, seeded};
    use crate::session::{SeatKind, Session};

    /// A game staged with explicit hands, seat to move and rolls used,
    /// at the start of a round (nobody stood, no rounds won yet).
    fn staged(hands: [[u8; 5]; 2], to_move: Seat, rolls_used: u8) -> DicePoker {
        let mut g = DicePoker::new(7);
        g.hands = hands;
        g.to_move = to_move;
        g.rolls_used = rolls_used;
        g.phase = PHASE_ROLLING;
        g.stood = [false; 2];
        g
    }

    fn roll_again(keep_mask: u8) -> DicePokerMove {
        DicePokerMove::RollAgain { keep_mask }
    }

    #[test]
    fn new_game_deals_both_hands_seat0_starts() {
        let g = DicePoker::new(42);
        assert_eq!(g.seats(), 2);
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.phase(), PHASE_ROLLING);
        assert_eq!(g.rolls_used(), 1, "the deal counts as roll 1");
        assert_eq!(g.round_number(), 1);
        assert_eq!(g.round_wins(), [0, 0]);
        assert_eq!(g.last_winner(), LAST_WINNER_NONE);
        assert_eq!(g.stood(), [false, false]);
        assert!(g.hands().iter().flatten().all(|&die| (1..=6).contains(&die)));
        assert_eq!(g.category(0), hand_rank(g.hand(0)).0);
        assert_eq!(g.category(2), CAT_HIGH, "bad seat reads as high card");
        assert_eq!(g.hand(2), [0; 5], "bad seat reads as an empty hand");
        assert_eq!(g.outcome(), Outcome::Ongoing);

        // Deterministic per seed; a different seed deals a different stream.
        assert_eq!(g, DicePoker::new(42));
        assert_eq!(g, DicePoker::with_seed(42));
        assert_eq!(DicePoker::default(), DicePoker::new(DEFAULT_SEED));
        assert_ne!(g.rng_state(), DicePoker::new(43).rng_state());
    }

    #[test]
    fn category_ordering_and_tiebreaks() {
        // The full ladder, strongest first (spec §10 test table).
        let five_sixes = hand_rank([6, 6, 6, 6, 6]);
        let four_sixes = hand_rank([6, 6, 6, 6, 2]);
        let full_house_sixes = hand_rank([6, 6, 6, 2, 2]);
        let straight_high = hand_rank([2, 3, 4, 5, 6]);
        let straight_low = hand_rank([1, 2, 3, 4, 5]);
        let three_sixes = hand_rank([6, 6, 6, 4, 2]);
        let two_pair_sixes_fives = hand_rank([6, 6, 5, 5, 3]);
        let pair_sixes = hand_rank([6, 6, 5, 4, 2]);
        let high_card = hand_rank([6, 5, 4, 3, 1]);
        assert!(five_sixes > four_sixes);
        assert!(four_sixes > full_house_sixes);
        assert!(full_house_sixes > straight_high);
        assert!(straight_high > straight_low);
        assert!(straight_low > three_sixes);
        assert!(three_sixes > two_pair_sixes_fives);
        assert!(two_pair_sixes_fives > pair_sixes);
        assert!(pair_sixes > high_card);

        // Exact category + tiebreak vectors.
        assert_eq!(five_sixes, (CAT_FIVE, [6, 0, 0, 0, 0]));
        assert_eq!(four_sixes, (CAT_FOUR, [6, 2, 0, 0, 0]));
        assert_eq!(full_house_sixes, (CAT_FULL_HOUSE, [6, 2, 0, 0, 0]));
        assert_eq!(straight_high, (CAT_STRAIGHT, [6, 0, 0, 0, 0]));
        assert_eq!(straight_low, (CAT_STRAIGHT, [5, 0, 0, 0, 0]));
        assert_eq!(three_sixes, (CAT_THREE, [6, 4, 2, 0, 0]));
        assert_eq!(two_pair_sixes_fives, (CAT_TWO_PAIR, [6, 5, 3, 0, 0]));
        assert_eq!(pair_sixes, (CAT_PAIR, [6, 5, 4, 2, 0]));
        assert_eq!(high_card, (CAT_HIGH, [6, 5, 4, 3, 1]));

        // Spec example: pair of 4s with kickers 6, 3, 1.
        assert_eq!(hand_rank([4, 4, 6, 3, 1]), (CAT_PAIR, [4, 6, 3, 1, 0]));
        // Kickers break pair ties, descending (first kicker, then last).
        assert!(hand_rank([4, 4, 6, 3, 1]) > hand_rank([4, 4, 5, 3, 1]));
        assert!(hand_rank([4, 4, 6, 3, 2]) > hand_rank([4, 4, 6, 3, 1]));
        // Two-pair kicker decides.
        assert!(hand_rank([5, 5, 2, 2, 6]) > hand_rank([5, 5, 2, 2, 4]));
        assert_eq!(hand_rank([5, 5, 2, 2, 6]), (CAT_TWO_PAIR, [5, 2, 6, 0, 0]));
        // Full house: the trip face decides before the pair face.
        assert!(hand_rank([6, 6, 6, 2, 2]) > hand_rank([2, 2, 2, 6, 6]));
        assert_eq!(hand_rank([2, 2, 2, 6, 6]), (CAT_FULL_HOUSE, [2, 6, 0, 0, 0]));
        // Exact ties compare equal (drawn round).
        assert_eq!(hand_rank([4, 4, 3, 2, 1]), hand_rank([1, 2, 3, 4, 4]));
    }

    #[test]
    fn straight_detection_both_windows_only() {
        assert_eq!(hand_rank([1, 2, 3, 4, 5]).0, CAT_STRAIGHT);
        assert_eq!(hand_rank([2, 3, 4, 5, 6]).0, CAT_STRAIGHT);
        // Order on the table does not matter.
        assert_eq!(hand_rank([5, 1, 4, 2, 3]), (CAT_STRAIGHT, [5, 0, 0, 0, 0]));
        assert_eq!(hand_rank([6, 2, 5, 3, 4]), (CAT_STRAIGHT, [6, 0, 0, 0, 0]));
        // Near misses are high card, not straights.
        assert_eq!(hand_rank([1, 2, 3, 4, 6]), (CAT_HIGH, [6, 4, 3, 2, 1]));
        assert_eq!(hand_rank([1, 2, 3, 5, 6]).0, CAT_HIGH);
        assert_eq!(hand_rank([1, 2, 4, 5, 6]).0, CAT_HIGH);
        // A duplicated face breaks the straight into its pair.
        assert_eq!(hand_rank([1, 2, 3, 4, 4]).0, CAT_PAIR);
    }

    #[test]
    fn reroll_replaces_only_unkept_dice_in_index_order() {
        let mut g = staged([[6, 6, 1, 2, 3], [5, 4, 3, 2, 1]], 0, 1);
        let opponent_before = g.hand(1);
        // Predict the stream: unkept dice draw in index order.
        let mut probe = g.clone();
        let expected = [probe.next_die(), probe.next_die(), probe.next_die()];
        assert!(g.is_legal(roll_again(0b00011)));
        g.apply(roll_again(0b00011));
        assert_eq!(g.hand(0)[..2], [6, 6], "kept dice are unchanged");
        assert_eq!(g.hand(0)[2..], expected, "unkept dice draw in index order");
        assert_eq!(g.hand(1), opponent_before, "the other hand is untouched");
        assert_eq!(g.rolls_used(), 2);
        assert_eq!(g.rng_state(), probe.rng_state(), "exactly the unkept draws were consumed");

        // Keeping everything is legal: it spends a roll but draws nothing.
        let rng_before = g.rng_state();
        assert!(g.is_legal(roll_again(31)));
        g.apply(roll_again(31));
        assert_eq!(g.rolls_used(), 3);
        assert_eq!(g.rng_state(), rng_before);
        assert_eq!(g.hand(0)[..2], [6, 6]);

        // No fourth roll exists.
        assert!(!g.is_legal(roll_again(0)));
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert_eq!(moves, vec![DicePokerMove::Stand]);
        let before = g.clone();
        g.apply(roll_again(0));
        assert_eq!(g, before, "an illegal reroll is a no-op");
    }

    #[test]
    fn stand_passes_turn_then_showdown_scores_round() {
        // Seat 0 (starter) holds a pair of 6s; seat 1 a pair of 4s.
        let mut g = staged([[6, 6, 3, 2, 1], [4, 4, 3, 2, 1]], 0, 2);
        g.apply(DicePokerMove::Stand);
        assert_eq!(g.stood(), [true, false]);
        assert_eq!(g.to_move(), 1, "the turn passes to the other seat");
        assert_eq!(g.rolls_used(), 1, "their deal counts as their roll 1");
        assert_eq!(g.phase(), PHASE_ROLLING);
        assert_eq!(g.round_wins(), [0, 0]);
        assert_eq!(g.last_winner(), LAST_WINNER_NONE);

        g.apply(DicePokerMove::Stand);
        assert_eq!(g.stood(), [true, true]);
        assert_eq!(g.phase(), PHASE_SHOWDOWN);
        assert_eq!(g.round_wins(), [1, 0]);
        assert_eq!(g.last_winner(), 0);
        assert_eq!(g.to_move(), 0, "the round winner deals the next round");
        assert_eq!(g.outcome(), Outcome::Ongoing);

        // At showdown the only legal move is NextRound.
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert_eq!(moves, vec![DicePokerMove::NextRound]);
        assert!(!g.is_legal(DicePokerMove::Stand));
        assert!(!g.is_legal(roll_again(0)));
    }

    #[test]
    fn drawn_round_increments_nobody_and_starter_is_seat0() {
        let mut g = staged([[4, 4, 3, 2, 1], [1, 2, 3, 4, 4]], 0, 1);
        g.apply(DicePokerMove::Stand);
        g.apply(DicePokerMove::Stand);
        assert_eq!(g.phase(), PHASE_SHOWDOWN);
        assert_eq!(g.last_winner(), LAST_WINNER_DRAW);
        assert_eq!(g.round_wins(), [0, 0], "a drawn round scores nobody");
        assert_eq!(g.to_move(), 0, "seat 0 sends NextRound on a draw");

        g.apply(DicePokerMove::NextRound);
        assert_eq!(g.round_number(), 2);
        assert_eq!(g.to_move(), 0, "seat 0 starts again after a draw");
        assert_eq!(g.phase(), PHASE_ROLLING);
        assert_eq!(g.rolls_used(), 1);
        assert_eq!(g.stood(), [false, false]);
        assert!(g.hands().iter().flatten().all(|&die| (1..=6).contains(&die)));
    }

    #[test]
    fn round_loser_starts_next_round() {
        // Seat 0 wins the round, so seat 1 (the loser) starts the next.
        let mut g = staged([[6, 6, 3, 2, 1], [4, 4, 3, 2, 1]], 0, 1);
        g.apply(DicePokerMove::Stand);
        g.apply(DicePokerMove::Stand);
        assert_eq!(g.last_winner(), 0);
        // NextRound re-deals seat 0's five dice first, then seat 1's.
        let mut probe = g.clone();
        let expected0 = [
            probe.next_die(),
            probe.next_die(),
            probe.next_die(),
            probe.next_die(),
            probe.next_die(),
        ];
        let expected1 = [
            probe.next_die(),
            probe.next_die(),
            probe.next_die(),
            probe.next_die(),
            probe.next_die(),
        ];
        g.apply(DicePokerMove::NextRound);
        assert_eq!(g.hand(0), expected0);
        assert_eq!(g.hand(1), expected1);
        assert_eq!(g.round_number(), 2);
        assert_eq!(g.to_move(), 1, "the loser starts the next round");
        assert_eq!(g.round_wins(), [1, 0], "the score carries across rounds");

        // Mirror: seat 1 wins, so seat 0 starts the next round.
        let mut g = staged([[4, 4, 3, 2, 1], [6, 6, 3, 2, 1]], 0, 1);
        g.apply(DicePokerMove::Stand);
        g.apply(DicePokerMove::Stand);
        assert_eq!(g.last_winner(), 1);
        assert_eq!(g.to_move(), 1, "the round winner sends NextRound");
        g.apply(DicePokerMove::NextRound);
        assert_eq!(g.to_move(), 0, "the loser starts the next round");
        assert_eq!(g.round_wins(), [0, 1]);
    }

    #[test]
    fn race_to_ten_round_wins_ends_game() {
        let mut g = staged([[6, 6, 6, 6, 6], [6, 5, 4, 3, 1]], 0, 1);
        g.round_wins = [9, 9];
        g.apply(DicePokerMove::Stand);
        g.apply(DicePokerMove::Stand);
        assert_eq!(g.round_wins(), [10, 9]);
        assert_eq!(g.phase(), PHASE_SHOWDOWN);
        assert_eq!(g.outcome(), Outcome::Won(0));

        // The game is over: no legal moves, NextRound included.
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        assert!(moves.is_empty());
        assert!(!g.is_legal(DicePokerMove::NextRound));
        assert!(!g.is_legal(DicePokerMove::Stand));
        assert!(!g.is_legal(roll_again(0)));
        let before = g.clone();
        g.apply(DicePokerMove::NextRound);
        assert_eq!(g, before, "no moves apply after the game ends");

        // Seat 1 reaching 10 wins for seat 1.
        let mut g = staged([[6, 5, 4, 3, 1], [6, 6, 6, 6, 6]], 1, 3);
        g.round_wins = [9, 9];
        g.stood = [true, false];
        g.apply(DicePokerMove::Stand);
        assert_eq!(g.outcome(), Outcome::Won(1));
    }

    #[test]
    fn illegal_moves_are_noops() {
        // NextRound during the rolling phase.
        let mut g = staged([[6, 6, 3, 2, 1], [4, 4, 3, 2, 1]], 0, 1);
        let before = g.clone();
        assert!(!g.is_legal(DicePokerMove::NextRound));
        g.apply(DicePokerMove::NextRound);
        assert_eq!(g, before);

        // Keep masks with bits outside the five dice.
        assert!(!g.is_legal(roll_again(32)));
        assert!(!g.is_legal(roll_again(255)));
        g.apply(roll_again(255));
        assert_eq!(g, before);

        // Stand during showdown (the winner to move cannot stand again).
        g.apply(DicePokerMove::Stand);
        g.apply(DicePokerMove::Stand);
        let before = g.clone();
        assert_eq!(g.phase(), PHASE_SHOWDOWN);
        assert!(!g.is_legal(DicePokerMove::Stand));
        g.apply(DicePokerMove::Stand);
        assert_eq!(g, before);
        assert!(!g.is_legal(roll_again(0)));
        g.apply(roll_again(0));
        assert_eq!(g, before);
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = DicePoker::new(1);
        assert_eq!(g.encode_move(roll_again(0)), 0);
        assert_eq!(g.encode_move(roll_again(31)), 31);
        assert_eq!(g.encode_move(DicePokerMove::Stand), 100);
        assert_eq!(g.encode_move(DicePokerMove::NextRound), 101);
        assert_eq!(MOVE_STAND, 100);
        assert_eq!(MOVE_NEXT_ROUND, 101);
        for mask in [0u8, 1, 31] {
            let mv = roll_again(mask);
            assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv));
        }
        assert_eq!(g.decode_move(100), Some(DicePokerMove::Stand));
        assert_eq!(g.decode_move(101), Some(DicePokerMove::NextRound));
        // The gap between the mask codes and Stand/NextRound, and beyond.
        for code in 32..100u32 {
            assert_eq!(g.decode_move(code), None, "code {code}");
        }
        for code in [102u32, 1000, u32::MAX] {
            assert_eq!(g.decode_move(code), None, "code {code}");
        }
    }

    #[test]
    fn greedy_keep_mask_groups_straight_draws_and_high_die() {
        // Largest group, keep all dice of that face.
        assert_eq!(greedy_keep_mask([4, 4, 6, 3, 1]), 0b00011);
        // Two pair: only the highest pair is kept.
        assert_eq!(greedy_keep_mask([6, 6, 5, 5, 3]), 0b00011);
        assert_eq!(greedy_keep_mask([5, 5, 6, 6, 1]), 0b01100);
        // Full house: the trip (count 3) beats the pair.
        assert_eq!(greedy_keep_mask([2, 2, 6, 6, 6]), 0b11100);
        // Five of a kind keeps everything.
        assert_eq!(greedy_keep_mask([5, 5, 5, 5, 5]), 31);
        // Straight draws, subsets checked in spec order.
        assert_eq!(greedy_keep_mask([1, 2, 3, 4, 6]), 0b01111);
        assert_eq!(greedy_keep_mask([1, 3, 4, 5, 6]), 0b11110);
        assert_eq!(greedy_keep_mask([2, 3, 4, 5, 6]), 0b01111);
        assert_eq!(greedy_keep_mask([1, 2, 3, 4, 5]), 0b01111);
        // No draw: keep only the highest die.
        assert_eq!(greedy_keep_mask([1, 2, 3, 5, 6]), 0b10000);
        assert_eq!(greedy_keep_mask([6, 1, 2, 3, 5]), 0b00001);
    }

    #[test]
    fn ai_always_legal_all_difficulties_and_phases() {
        for seed in 0..50u64 {
            let g = DicePoker::new(seed);
            assert!(!g.outcome().is_over(), "fresh game {seed}");
            for difficulty in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
                let mv = g.choose_move(difficulty, &mut seeded(seed.wrapping_add(1)));
                assert!(g.is_legal(mv), "seed {seed} {difficulty:?} chose {mv:?}");
                let mv = choose_move(&g, difficulty, &mut seeded(seed.wrapping_add(2)))
                    .expect("live game has a move");
                assert!(g.is_legal(mv), "seed {seed} {difficulty:?} chose {mv:?}");
            }
        }

        // Third roll spent: Stand is the only legal move, every difficulty.
        let g = staged([[6, 6, 3, 2, 1], [4, 4, 3, 2, 1]], 0, 3);
        for difficulty in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
            for seed in 0..10u64 {
                assert_eq!(
                    g.choose_move(difficulty, &mut seeded(seed)),
                    DicePokerMove::Stand,
                    "{difficulty:?} seed {seed}"
                );
            }
        }

        // Showdown: Medium/Hard send NextRound; Easy's legal list has
        // only NextRound, so it lands there too.
        let mut g = staged([[6, 6, 3, 2, 1], [4, 4, 3, 2, 1]], 1, 3);
        g.phase = PHASE_SHOWDOWN;
        g.stood = [true, true];
        g.last_winner = 1;
        for difficulty in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
            for seed in 0..10u64 {
                assert_eq!(
                    g.choose_move(difficulty, &mut seeded(seed)),
                    DicePokerMove::NextRound,
                    "{difficulty:?} seed {seed}"
                );
            }
        }

        // Finished game: the free function has no move; the trait version
        // returns the Stand dummy without panicking.
        let mut done = staged([[6, 6, 6, 6, 6], [6, 5, 4, 3, 1]], 0, 1);
        done.round_wins = [10, 0];
        done.phase = PHASE_SHOWDOWN;
        assert!(done.outcome().is_over());
        for difficulty in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
            assert_eq!(choose_move(&done, difficulty, &mut seeded(3)), None);
            assert_eq!(done.choose_move(difficulty, &mut seeded(3)), DicePokerMove::Stand);
        }
    }

    #[test]
    fn medium_and_hard_stand_on_made_straight_or_better() {
        // Made straight-or-better hands are stood on at any roll: rerolling
        // a made straight with the greedy straight-draw mask would break it.
        for (hand, category) in [
            ([1, 2, 3, 4, 5], CAT_STRAIGHT),
            ([2, 3, 4, 5, 6], CAT_STRAIGHT),
            ([3, 3, 3, 5, 5], CAT_FULL_HOUSE),
            ([6, 6, 6, 6, 2], CAT_FOUR),
            ([5, 5, 5, 5, 5], CAT_FIVE),
        ] {
            for rolls in 1..=3u8 {
                let g = staged([hand, [1, 2, 3, 4, 6]], 0, rolls);
                assert_eq!(g.category(0), category);
                for difficulty in [Difficulty::Medium, Difficulty::Hard] {
                    assert_eq!(
                        g.choose_move(difficulty, &mut seeded(1)),
                        DicePokerMove::Stand,
                        "{hand:?} at {difficulty:?} roll {rolls} must stand pat"
                    );
                }
            }
        }
    }

    #[test]
    fn medium_and_hard_still_draw_below_a_straight() {
        // Pair: keep both dice and draw three.
        let pair = staged([[6, 6, 3, 2, 1], [1, 2, 3, 4, 6]], 0, 1);
        for difficulty in [Difficulty::Medium, Difficulty::Hard] {
            assert_eq!(
                pair.choose_move(difficulty, &mut seeded(1)),
                roll_again(0b00011),
                "{difficulty:?} keeps the pair"
            );
        }
        // Three of a kind: keep the trip and draw two.
        let trip = staged([[3, 3, 3, 5, 2], [1, 2, 3, 4, 6]], 0, 1);
        for difficulty in [Difficulty::Medium, Difficulty::Hard] {
            assert_eq!(
                trip.choose_move(difficulty, &mut seeded(1)),
                roll_again(0b00111),
                "{difficulty:?} keeps the trip"
            );
        }
    }

    #[test]
    fn replay_determinism_same_seed_same_moves() {
        // Scripted game: reroll greedily on roll 1, stand on roll 2,
        // NextRound at every showdown (draws included). The race to 10
        // must finish well inside the guard.
        fn strategy(g: &DicePoker) -> DicePokerMove {
            match g.phase() {
                PHASE_SHOWDOWN => DicePokerMove::NextRound,
                _ if g.rolls_used() == 1 => roll_again(greedy_keep_mask(g.hand(g.to_move()))),
                _ => DicePokerMove::Stand,
            }
        }

        let mut first = DicePoker::new(0xC0FFEE);
        let mut log: Vec<DicePokerMove> = Vec::new();
        for _ in 0..10_000 {
            if first.outcome().is_over() {
                break;
            }
            let mv = strategy(&first);
            assert!(first.is_legal(mv), "{mv:?} in {first:?}");
            log.push(mv);
            first.apply(mv);
        }
        assert!(first.outcome().is_over(), "scripted game should finish");
        assert!(log.contains(&DicePokerMove::Stand));
        assert!(log.contains(&DicePokerMove::NextRound));
        assert!(
            log.iter().any(|mv| matches!(mv, DicePokerMove::RollAgain { .. })),
            "mid-game reroll draws are part of the log"
        );
        // Replaying the move log on a fresh game with the same seed
        // rebuilds the identical state, including every reroll draw.
        let mut replay = DicePoker::new(0xC0FFEE);
        for &mv in &log {
            assert!(replay.is_legal(mv), "replay move {mv:?} illegal in {replay:?}");
            replay.apply(mv);
        }
        assert_eq!(first, replay);
    }

    #[test]
    fn fresh_state_reseeds_and_mixes_restarts() {
        let g = DicePoker::new(9);
        assert_eq!(g.fresh_state(42, 0), DicePoker::new(42), "games_started 0 is a plain reseed");
        let fresh1 = g.fresh_state(42, 1);
        assert_eq!(fresh1, DicePoker::new(derive_seed(42, 1)));
        assert_ne!(
            fresh1.rng_state(),
            g.fresh_state(42, 2).rng_state(),
            "each restart deals fresh dice"
        );
        assert_eq!(fresh1.phase(), PHASE_ROLLING);
        assert_eq!(fresh1.round_number(), 1);
        assert_eq!(fresh1.round_wins(), [0, 0]);
        assert_eq!(fresh1.to_move(), 0);
    }

    #[test]
    fn session_ai_takes_its_turn_and_restart_resets() {
        let mut s = Session::new(
            DicePoker::new(11),
            vec![SeatKind::Human, SeatKind::Ai(Difficulty::Hard)],
            7,
        );
        assert_eq!(s.to_move(), 0);
        assert!(!s.ai_to_move());

        // The human starter stands at once; the AI must then play its
        // whole turn (rerolls, stand, and NextRound if it won the round)
        // one prompted move at a time.
        s.play_human(DicePokerMove::Stand).unwrap();
        assert!(s.ai_to_move());
        let mut guard = 0;
        while s.ai_to_move() && guard < 1_000 {
            assert!(s.play_ai().is_some());
            guard += 1;
        }
        assert!(!s.ai_to_move() || s.outcome().is_over(), "AI turn should end");

        s.restart();
        assert_eq!(s.state(), &DicePoker::new(derive_seed(7, 1)));
        assert_eq!(s.state().round_number(), 1);
        assert_eq!(s.state().round_wins(), [0, 0]);
        assert_eq!(s.state().phase(), PHASE_ROLLING);
        assert_eq!(s.to_move(), 0);
    }
}
