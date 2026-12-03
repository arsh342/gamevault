use serde::{Deserialize, Serialize};
use std::fmt::Debug;

/// Index of a seat (player position) in a game. Seat 0 moves first unless a game says otherwise.
pub type Seat = u8;

/// The result of a game, as far as it has got.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub enum Outcome {
    Ongoing,
    Won(Seat),
    Draw,
}

impl Outcome {
    pub fn is_over(self) -> bool {
        !matches!(self, Outcome::Ongoing)
    }
}

/// Rules of a turn-based game with perfect information.
///
/// Implementations are small `Copy`/`Clone` value types, so search can clone
/// positions cheaply and sessions can rebuild any earlier position from the
/// move log (used for undo, replays and checking online games).
pub trait Rules: Clone + Debug + Send + Sync + 'static {
    /// A move, kept small: it crosses the FFI boundary and the network.
    type Move: Copy + Eq + Debug + Send + Sync + 'static;

    /// Number of seats in this game.
    fn seats(&self) -> u8;

    /// Seat whose turn it is. Only meaningful while the game is ongoing.
    fn to_move(&self) -> Seat;

    /// Appends every legal move to `out` (which the caller clears).
    fn legal_moves(&self, out: &mut Vec<Self::Move>);

    /// Applies a move. The caller must have checked it with [`Rules::is_legal`].
    fn apply(&mut self, mv: Self::Move);

    fn outcome(&self) -> Outcome;

    fn is_legal(&self, mv: Self::Move) -> bool {
        if self.outcome().is_over() {
            return false;
        }
        let mut moves = Vec::new();
        self.legal_moves(&mut moves);
        moves.contains(&mv)
    }

    /// Encodes a move in this position as a `u32` for the FFI and the network
    /// protocol. Games whose moves fit in 32 bits encode them directly; games
    /// with long moves (e.g. a checkers multi-jump) may use the move's index
    /// in their sorted list of legal moves, which is why this takes `&self`.
    fn encode_move(&self, mv: Self::Move) -> u32;

    /// Decodes a code produced by [`Rules::encode_move`] for this position.
    /// Returns `None` for codes that can't be a move here (the move is still
    /// checked for legality separately).
    fn decode_move(&self, code: u32) -> Option<Self::Move>;
}
