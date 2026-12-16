//! Mancala (Kalah): six small pits and one store per seat.
//!
//! **Layout** (14 positions, in sowing order):
//! - `0..=5`: seat 0's small pits
//! - `6`: seat 0's store
//! - `7..=12`: seat 1's small pits
//! - `13`: seat 1's store
//!
//! Sowing proceeds in increasing index order (counterclockwise around the
//! board), wrapping from 13 back to 0 and skipping the opponent's store.
//! Each small pit starts with four stones; both stores start empty.
//!
//! **Rules:**
//! - Pick up all stones from one of your own non-empty small pits and sow
//!   them one per pit/store, counterclockwise, skipping the opponent's store.
//! - If the last stone lands in your own store, you move again.
//! - If the last stone lands in one of your own small pits that was empty
//!   just before that stone was placed, capture that stone plus every stone
//!   in the opposite pit into your store. (Opposite pairs are `0↔12`,
//!   `1↔11`, …, `5↔7`, i.e. `12 - pit`.)
//! - The game ends as soon as either side's small pits are all empty. The
//!   stones left on the other side are then swept into that side's store.
//!   The sweep happens inside [`Rules::apply`] (so the stored position is
//!   already final), while [`Rules::outcome`] stays pure: it derives the
//!   same effective store totals without mutating, so an unswept position
//!   built with [`Mancala::from_pits`] still scores correctly.
//!
//! **Move encoding:** a move is the pit index (`u8`); its `u32` code is the
//! same number. Codes 6 and 13 (the stores) decode but are never legal.
//!
//! **AI:**
//! - Easy: a uniformly random legal move.
//! - Medium: greedy — one-ply search on store difference (which rewards
//!   landing in the store and captures), ties broken randomly.
//! - Hard: greedy plus a 2-ply lookahead — simulate your move, then the
//!   opponent's best reply (or your own again, after an extra turn), scored
//!   by store difference from your point of view.

use crate::ai::pick;
use crate::rng::GameRng;
use crate::rules::{Outcome, Rules, Seat};
use crate::session::{AiPlayer, Difficulty};

/// Number of small pits per seat.
pub const PITS_PER_SIDE: usize = 6;
/// Total positions on the board (2 × (6 pits + 1 store)).
pub const BOARD_LEN: usize = 14;
/// Stones seeded into each small pit at the start of a game.
pub const START_STONES: u8 = 4;

/// Index of `seat`'s store.
fn store_index(seat: Seat) -> u8 {
    match seat {
        0 => 6,
        _ => 13,
    }
}

/// The small pits belonging to `seat`, in board order.
fn pit_range(seat: Seat) -> std::ops::Range<u8> {
    match seat {
        0 => 0..6,
        _ => 7..13,
    }
}

/// True if `pit` is one of `seat`'s own small pits.
fn is_own_pit(seat: Seat, pit: u8) -> bool {
    pit_range(seat).contains(&pit)
}

/// The pit opposite `pit` (only meaningful for small pits): `12 - pit`.
fn opposite(pit: u8) -> u8 {
    12 - pit
}

/// A Mancala position: stone counts for all 14 positions, plus whose turn
/// it is (only meaningful while the game is ongoing).
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub struct Mancala {
    pits: [u8; BOARD_LEN],
    turn: Seat,
}

impl Default for Mancala {
    fn default() -> Self {
        Self::new()
    }
}

impl Mancala {
    /// The initial position: four stones in every small pit, empty stores,
    /// seat 0 to move.
    pub fn new() -> Self {
        Self { pits: [4, 4, 4, 4, 4, 4, 0, 4, 4, 4, 4, 4, 4, 0], turn: 0 }
    }

    /// Builds a position from explicit stone counts and the seat to move.
    /// `turn` values other than 0 are treated as seat 1. The position is
    /// stored as given (no end-game sweep is applied), but
    /// [`Rules::outcome`] still scores a one-sided-empty position by
    /// sweeping the remaining stones hypothetically.
    pub fn from_pits(pits: [u8; BOARD_LEN], turn: Seat) -> Self {
        Self { pits, turn: if turn == 0 { 0 } else { 1 } }
    }

    /// Plays `moves` in order from the initial position. `None` if any
    /// move is illegal at the point it is played.
    pub fn from_moves(moves: &[u8]) -> Option<Self> {
        let mut game = Self::new();
        for &mv in moves {
            if !game.is_legal(mv) {
                return None;
            }
            game.apply(mv);
        }
        Some(game)
    }

    /// Stone counts for all 14 positions, in board order (see the module
    /// docs for the layout).
    pub fn pits(&self) -> [u8; BOARD_LEN] {
        self.pits
    }

    /// Stones in position `index` (0–13), or 0 if `index` is out of range.
    pub fn pit(&self, index: u8) -> u8 {
        self.pits.get(index as usize).copied().unwrap_or(0)
    }

    /// Stones collected in `seat`'s store.
    pub fn store(&self, seat: Seat) -> u8 {
        self.pits[store_index(seat) as usize]
    }

    /// Stones in both stores, `[seat 0, seat 1]`.
    pub fn stores(&self) -> [u8; 2] {
        [self.store(0), self.store(1)]
    }

    /// Stones still sitting in `seat`'s small pits.
    pub fn side_stones(&self, seat: Seat) -> u8 {
        pit_range(seat).map(|pit| self.pits[pit as usize]).sum()
    }

    /// Effective final totals: each store plus the stones still in that
    /// seat's pits. Equal to the stores themselves once the end-game sweep
    /// in [`Rules::apply`] has run; before that (a hand-built position with
    /// one empty side) it is the score the sweep would produce.
    fn effective_scores(&self) -> [u32; 2] {
        [0u8, 1].map(|seat| {
            self.store(seat) as u32
                + pit_range(seat).map(|pit| self.pits[pit as usize] as u32).sum::<u32>()
        })
    }

    /// The sequence of positions a sow from `mv` drops stones into, in
    /// order, skipping the opponent's store. Empty if `mv` holds no stones.
    fn sow_path(&self, mv: u8) -> Vec<u8> {
        if mv as usize >= BOARD_LEN || self.pits[mv as usize] == 0 {
            return Vec::new();
        }
        let opponent_store = store_index(1 - self.turn);
        let mut stones = self.pits[mv as usize];
        let mut idx = mv;
        let mut path = Vec::with_capacity(stones as usize);
        while stones > 0 {
            idx = (idx + 1) % 14;
            if idx == opponent_store {
                continue;
            }
            path.push(idx);
            stones -= 1;
        }
        path
    }

    /// End-of-game sweep: every stone left in a small pit goes to the store
    /// of the seat whose side it is on, and the pits are cleared.
    fn sweep_remaining(&mut self) {
        for seat in [0u8, 1] {
            let remaining: u8 = self.side_stones(seat);
            self.pits[store_index(seat) as usize] += remaining;
            for pit in pit_range(seat) {
                self.pits[pit as usize] = 0;
            }
        }
    }
}

impl Rules for Mancala {
    type Move = u8;

    fn seats(&self) -> u8 {
        2
    }

    fn to_move(&self) -> Seat {
        self.turn
    }

    fn legal_moves(&self, out: &mut Vec<u8>) {
        if self.outcome().is_over() {
            return;
        }
        out.extend(pit_range(self.turn).filter(|&pit| self.pits[pit as usize] > 0));
    }

    fn apply(&mut self, mv: u8) {
        debug_assert!(self.is_legal(mv), "pit {mv} is not a legal move");
        let mover = self.turn;
        let own_store = store_index(mover);
        let opponent_store = store_index(1 - mover);

        // Pick up every stone from the chosen pit, then sow one at a time
        // counterclockwise, skipping the opponent's store.
        let mut stones = self.pits[mv as usize];
        self.pits[mv as usize] = 0;
        let mut idx = mv;
        let mut last_idx = mv;
        let mut last_was_empty = false;
        while stones > 0 {
            idx = (idx + 1) % 14;
            if idx == opponent_store {
                continue;
            }
            // Whether the pit we are about to drop the final stone into was
            // empty decides the capture below, so record it per placement.
            last_was_empty = self.pits[idx as usize] == 0;
            self.pits[idx as usize] += 1;
            last_idx = idx;
            stones -= 1;
        }

        let mut extra_turn = last_idx == own_store;

        // Capture: the last stone landed in an own small pit that was empty
        // just before it was placed. Take that stone and the opposite pit's
        // stones into our store.
        if last_idx != own_store && is_own_pit(mover, last_idx) && last_was_empty {
            let opp_pit = opposite(last_idx);
            let captured = self.pits[last_idx as usize] + self.pits[opp_pit as usize];
            self.pits[last_idx as usize] = 0;
            self.pits[opp_pit as usize] = 0;
            self.pits[own_store as usize] += captured;
            extra_turn = false;
        }

        // End of the game: as soon as either side is out of small-pit
        // stones, the other side's remaining stones are swept into its
        // store right now, so the stored position shows the final scores.
        if self.side_stones(0) == 0 || self.side_stones(1) == 0 {
            self.sweep_remaining();
            self.turn = mover;
            return;
        }

        if !extra_turn {
            self.turn = 1 - mover;
        }
    }

    fn outcome(&self) -> Outcome {
        // Pure: no mutation. While both sides still hold stones the game is
        // ongoing; once a side is empty the effective (post-sweep) store
        // totals decide it, whether or not `apply` has already swept.
        if self.side_stones(0) > 0 && self.side_stones(1) > 0 {
            return Outcome::Ongoing;
        }
        let [score0, score1] = self.effective_scores();
        match score0.cmp(&score1) {
            std::cmp::Ordering::Greater => Outcome::Won(0),
            std::cmp::Ordering::Less => Outcome::Won(1),
            std::cmp::Ordering::Equal => Outcome::Draw,
        }
    }

    fn is_legal(&self, mv: u8) -> bool {
        mv < 14
            && is_own_pit(self.turn, mv)
            && self.pits[mv as usize] > 0
            && !self.outcome().is_over()
    }

    fn move_squares(&self, mv: u8) -> Vec<u8> {
        self.sow_path(mv)
    }

    fn encode_move(&self, mv: u8) -> u32 {
        mv as u32
    }

    fn decode_move(&self, code: u32) -> Option<u8> {
        (code < BOARD_LEN as u32).then_some(code as u8)
    }
}

impl AiPlayer for Mancala {
    fn choose_move(&self, difficulty: Difficulty, rng: &mut GameRng) -> u8 {
        choose_with(self, difficulty, rng).unwrap_or(0) // finished game: harmless dummy, see checkers
    }
}

/// Picks a move for the seat to move, or `None` if there are no legal moves.
///
/// Easy: uniformly random legal move. Medium: greedy one-ply search on
/// store difference (preferring moves that land in the store or capture),
/// ties broken randomly. Hard: the same greedy score plus a 2-ply
/// lookahead — your move, then the opponent's best reply (or your own best
/// follow-up when your move earns an extra turn).
pub fn choose_move(game: &Mancala, difficulty: Difficulty, rng: &mut GameRng) -> Option<u8> {
    choose_with(game, difficulty, rng)
}

fn choose_with(game: &Mancala, difficulty: Difficulty, rng: &mut GameRng) -> Option<u8> {
    let mut legal = Vec::new();
    game.legal_moves(&mut legal);
    if legal.is_empty() {
        return None;
    }
    let seat = game.turn;
    match difficulty {
        Difficulty::Easy => Some(pick(rng, &legal)),
        Difficulty::Medium => Some(pick_best_by(game, &legal, seat, rng, evaluate_for)),
        Difficulty::Hard => Some(pick_best_by(game, &legal, seat, rng, hard_score_after)),
    }
}

/// The legal move whose resulting position scores highest under `score`
/// (from `seat`'s point of view), ties broken randomly.
fn pick_best_by<F: Fn(&Mancala, Seat) -> i32>(
    game: &Mancala,
    legal: &[u8],
    seat: Seat,
    rng: &mut GameRng,
    score: F,
) -> u8 {
    let mut best_score = i32::MIN;
    let mut best: Vec<u8> = Vec::new();
    for &mv in legal {
        let mut next = *game;
        next.apply(mv);
        let s = score(&next, seat);
        if s > best_score {
            best_score = s;
            best.clear();
            best.push(mv);
        } else if s == best_score {
            best.push(mv);
        }
    }
    pick(rng, &best)
}

/// Static score of `next` from `seat`'s point of view, after `seat` has
/// just moved. A finished game dominates; otherwise the store difference
/// (×10, so store landings and captures lead) plus the small-pit stone
/// difference and a small tempo bonus for still being to move (an extra
/// turn) break the remaining ties.
fn evaluate_for(next: &Mancala, seat: Seat) -> i32 {
    let opp = 1 - seat;
    let [mine, theirs] = {
        let scores = next.effective_scores();
        [scores[seat as usize] as i32, scores[opp as usize] as i32]
    };
    let store_diff = next.store(seat) as i32 - next.store(opp) as i32;
    match next.outcome() {
        Outcome::Won(winner) => {
            let sign = if winner == seat { 1 } else { -1 };
            sign * 100_000 + (mine - theirs) * 100
        }
        Outcome::Lost(loser) => {
            let sign = if loser == seat { -1 } else { 1 };
            sign * 100_000 + (mine - theirs) * 100
        }
        Outcome::Draw => (mine - theirs) * 100,
        Outcome::Ongoing => {
            let pit_diff = next.side_stones(seat) as i32 - next.side_stones(opp) as i32;
            let tempo = if next.to_move() == seat { 2 } else { 0 };
            store_diff * 10 + pit_diff + tempo
        }
    }
}

/// Hard's 2-ply score for the position after `seat`'s move: the opponent's
/// best reply (the one that leaves `seat` worst off by store difference),
/// or `seat`'s own best follow-up when the first move earned an extra turn.
fn hard_score_after(after_first: &Mancala, seat: Seat) -> i32 {
    if after_first.outcome().is_over() {
        return evaluate_for(after_first, seat);
    }
    let mut replies = Vec::new();
    after_first.legal_moves(&mut replies);
    if replies.is_empty() {
        return evaluate_for(after_first, seat);
    }
    if after_first.to_move() == seat {
        // Extra turn: we move again, so take our best follow-up.
        replies
            .iter()
            .map(|&mv| {
                let mut next = *after_first;
                next.apply(mv);
                evaluate_for(&next, seat)
            })
            .max()
            .unwrap_or_else(|| evaluate_for(after_first, seat))
    } else {
        // The opponent replies so as to minimise our store-based score.
        replies
            .iter()
            .map(|&mv| {
                let mut next = *after_first;
                next.apply(mv);
                evaluate_for(&next, seat)
            })
            .min()
            .unwrap_or_else(|| evaluate_for(after_first, seat))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::rng::seeded;
    use crate::session::{SeatKind, Session};

    fn total_stones(g: &Mancala) -> u32 {
        g.pits().iter().map(|&n| n as u32).sum()
    }

    #[test]
    fn initial_position_and_legal_moves() {
        let g = Mancala::new();
        assert_eq!(g.pits(), [4, 4, 4, 4, 4, 4, 0, 4, 4, 4, 4, 4, 4, 0]);
        assert_eq!(g.stores(), [0, 0]);
        assert_eq!(g.seats(), 2);
        assert_eq!(g.to_move(), 0);
        assert_eq!(g.outcome(), Outcome::Ongoing);

        let mut legal = Vec::new();
        g.legal_moves(&mut legal);
        assert_eq!(legal, vec![0, 1, 2, 3, 4, 5]);

        // Own non-empty small pits only: no stores, no opponent pits.
        assert!(g.is_legal(0) && g.is_legal(5));
        assert!(!g.is_legal(6), "own store is not a move");
        assert!(!g.is_legal(13), "opponent store is not a move");
        assert!(!g.is_legal(7) && !g.is_legal(12), "opponent pits are not moves");
        assert!(!g.is_legal(14));
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = Mancala::new();
        for mv in 0..14u8 {
            assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv));
        }
        assert_eq!(g.decode_move(14), None);
        assert_eq!(g.decode_move(u32::MAX), None);
    }

    #[test]
    fn sowing_sequence_from_the_start() {
        // Pit 0's four stones land one each in pits 1, 2, 3 and 4.
        let mut g = Mancala::new();
        assert_eq!(g.move_squares(0), vec![1, 2, 3, 4]);
        g.apply(0);
        assert_eq!(g.pits(), [0, 5, 5, 5, 5, 4, 0, 4, 4, 4, 4, 4, 4, 0]);
        assert_eq!(g.to_move(), 1, "no extra turn: the last stone stopped in a pit");
        assert_eq!(total_stones(&g), 48);
    }

    #[test]
    fn sowing_skips_the_opponents_store() {
        // Seat 0 sows 8 stones from pit 5: own store, across seat 1's pits,
        // *past* seat 1's store (13) without dropping, and finishes in pit 0
        // (which already held 2 stones, so no capture fires).
        let mut g = Mancala::from_pits([2, 0, 0, 0, 0, 8, 0, 1, 1, 1, 1, 1, 1, 0], 0);
        assert_eq!(g.move_squares(5), vec![6, 7, 8, 9, 10, 11, 12, 0]);
        g.apply(5);
        assert_eq!(g.pits(), [3, 0, 0, 0, 0, 0, 1, 2, 2, 2, 2, 2, 2, 0]);
        assert_eq!(g.store(1), 0, "the opponent's store was skipped");
        assert_eq!(g.to_move(), 1);
        // Hand-simulation conserves stones: the starting position holds
        // 2 (pit 0) + 8 (pit 5) + 6×1 (seat 1's pits) = 16 stones. Sowing
        // 8 stones (6, 7, 8, 9, 10, 11, 12, skipping 13, then 0) only
        // redistributes them — the last stone lands in non-empty pit 0, so
        // no capture fires, and neither side empties, so no sweep — giving
        // the board above, which also sums to 3 + 1 + 6×2 = 16.
        assert_eq!(total_stones(&g), 16);
    }

    #[test]
    fn last_stone_in_own_store_grants_an_extra_turn() {
        // From the start, pit 2's four stones land in 3, 4, 5 and the store.
        let mut g = Mancala::new();
        assert_eq!(g.move_squares(2), vec![3, 4, 5, 6]);
        g.apply(2);
        assert_eq!(g.pits(), [4, 4, 0, 5, 5, 5, 1, 4, 4, 4, 4, 4, 4, 0]);
        assert_eq!(g.store(0), 1);
        assert_eq!(g.to_move(), 0, "seat 0 moves again");
    }

    #[test]
    fn capture_takes_the_last_stone_and_the_opposite_pit() {
        // Pit 0's single stone drops into the empty pit 1; opposite pit 11
        // holds 4 stones, so 1 + 4 = 5 stones go to seat 0's store. Pit 5
        // keeps seat 0's side non-empty, so the game does not end.
        let mut g = Mancala::from_pits([1, 0, 0, 0, 0, 2, 0, 4, 4, 4, 4, 4, 4, 0], 0);
        g.apply(0);
        assert_eq!(g.pits(), [0, 0, 0, 0, 0, 2, 5, 4, 4, 4, 4, 0, 4, 0]);
        assert_eq!(g.store(0), 5);
        assert_eq!(g.pit(1), 0, "the capturing pit is emptied into the store");
        assert_eq!(g.pit(11), 0, "the opposite pit is emptied into the store");
        assert_eq!(g.to_move(), 1, "a capture grants no extra turn");
        assert_eq!(g.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn no_capture_when_the_landing_pit_was_not_empty() {
        // Pit 0's stone lands in pit 1, which already holds a stone.
        let mut g = Mancala::from_pits([1, 1, 0, 0, 0, 0, 3, 4, 4, 4, 4, 4, 4, 0], 0);
        g.apply(0);
        assert_eq!(g.pit(1), 2);
        assert_eq!(g.store(0), 3, "nothing captured");
        assert_eq!(g.pit(11), 4, "the opposite pit is untouched");
    }

    #[test]
    fn end_game_sweep_and_scoring() {
        // Seat 0's last small-pit stone lands in its store, emptying its
        // side. Seat 1's two remaining stones are swept into seat 1's store.
        let mut g = Mancala::from_pits([0, 0, 0, 0, 0, 1, 20, 2, 0, 0, 0, 0, 0, 10], 0);
        g.apply(5);
        assert_eq!(g.pits(), [0, 0, 0, 0, 0, 0, 21, 0, 0, 0, 0, 0, 0, 12]);
        assert_eq!(g.stores(), [21, 12]);
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert_eq!(total_stones(&g), 33, "the sweep conserves stones");

        // No moves remain, for either the rules or the AI.
        let mut legal = Vec::new();
        g.legal_moves(&mut legal);
        assert!(legal.is_empty());
        assert!(!g.is_legal(5));
        for difficulty in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
            assert_eq!(choose_move(&g, difficulty, &mut seeded(1)), None);
        }
    }

    #[test]
    fn outcome_scores_an_unswept_terminal_position_without_mutating() {
        // Seat 0's side is already empty but nothing has been swept yet:
        // outcome() must still score seat 1's remaining stones for seat 1
        // (24 effective stores apiece here), and must not change the board.
        let g = Mancala::from_pits([0, 0, 0, 0, 0, 0, 24, 2, 0, 0, 0, 0, 0, 22], 1);
        assert_eq!(g.outcome(), Outcome::Draw);
        assert_eq!(g.pits(), [0, 0, 0, 0, 0, 0, 24, 2, 0, 0, 0, 0, 0, 22]);

        // Seat 1's side empty: seat 0's pit stone counts toward seat 0.
        let g = Mancala::from_pits([1, 0, 0, 0, 0, 0, 10, 0, 0, 0, 0, 0, 0, 20], 0);
        assert_eq!(g.outcome(), Outcome::Won(1));
    }

    #[test]
    fn easy_ai_always_picks_a_legal_move() {
        let g = Mancala::new();
        for seed in 0..32 {
            let mv = choose_move(&g, Difficulty::Easy, &mut seeded(seed)).unwrap();
            assert!(g.is_legal(mv), "Easy picked {mv} from seed {seed}");
        }
    }

    #[test]
    fn medium_ai_takes_a_capture() {
        // The capture position above: pit 0 captures 5 stones into the
        // store, far more than pit 5's sow (one store stone) is worth.
        let g = Mancala::from_pits([1, 0, 0, 0, 0, 2, 0, 4, 4, 4, 4, 4, 4, 0], 0);
        for seed in 0..16 {
            assert_eq!(
                choose_move(&g, Difficulty::Medium, &mut seeded(seed)),
                Some(0),
                "Medium seed {seed} should take the capture"
            );
        }
    }

    #[test]
    fn hard_ai_takes_the_winning_last_stone() {
        // Pit 5 ends the game 21–12 for seat 0 (see the sweep test). The
        // only other legal move, pit 0, leaves the game running, so no
        // 2-ply store-difference score can rival the finished win.
        let g = Mancala::from_pits([4, 0, 0, 0, 0, 1, 20, 2, 0, 0, 0, 0, 0, 10], 0);
        for seed in 0..16 {
            assert_eq!(
                choose_move(&g, Difficulty::Hard, &mut seeded(seed)),
                Some(5),
                "Hard seed {seed} should finish the game"
            );
        }
    }

    #[test]
    fn random_playout_ends_and_conserves_all_48_stones() {
        let mut rng = seeded(42);
        let mut g = Mancala::new();
        for _ in 0..1000 {
            if g.outcome().is_over() {
                break;
            }
            assert_eq!(total_stones(&g), 48);
            let mv = choose_move(&g, Difficulty::Easy, &mut rng).expect("a move exists");
            assert!(g.is_legal(mv), "Easy chose illegal move {mv} in {g:?}");
            g.apply(mv);
        }
        assert!(g.outcome().is_over(), "the playout did not finish: {g:?}");
        assert_eq!(total_stones(&g), 48);
        assert_eq!(Mancala::from_moves(&[]), Some(Mancala::new()));
    }

    #[test]
    fn session_ai_moves_first_when_it_plays_seat_0() {
        let mut s =
            Session::new(Mancala::new(), vec![SeatKind::Ai(Difficulty::Hard), SeatKind::Human], 7);
        assert!(s.ai_to_move());
        let mv = s.play_ai().expect("AI opens the game");
        assert!(matches!(mv, 0..=5));
        assert_eq!(total_stones(s.state()), 48);
        assert!(!s.history().is_empty());
    }
}
