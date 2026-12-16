use serde::{Deserialize, Serialize};

/// Result of a finished game from the local player's point of view.
/// In local two-player games, "won" means seat 0 won and "lost" means seat 1 won.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum GameResult {
    Win,
    Loss,
    Draw,
}

/// Stats for one game in one bucket (for example `tictactoe` / `ai:hard`).
/// Every game uses the same shape and fills in the fields that apply to it.
///
/// All mutating methods take `&mut self` because the Store layer owns
/// immutability: it clones the existing line, mutates the clone, then stores
/// the clone. This prevents several stores from changing nested score objects
/// in place (PARITY.md bug).
#[derive(Clone, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
pub struct StatLine {
    pub played: u32,
    pub won: u32,
    pub lost: u32,
    pub drawn: u32,
    pub current_streak: u32,
    pub best_streak: u32,
    pub best_time_ms: Option<u64>,
    pub best_score: Option<i64>,
    pub fewest_moves: Option<u32>,
}

impl StatLine {
    /// Records one finished game. Returns nothing; callers can inspect the
    /// mutated line afterwards. The Store clones before calling, so the
    /// stored value is replaced wholesale rather than patched in place.
    pub fn record(&mut self, result: GameResult) {
        self.played = self.played.saturating_add(1);
        match result {
            GameResult::Win => {
                self.won = self.won.saturating_add(1);
                self.current_streak = self.current_streak.saturating_add(1);
                self.best_streak = self.best_streak.max(self.current_streak);
            }
            GameResult::Loss => {
                self.lost = self.lost.saturating_add(1);
                self.current_streak = 0;
            }
            GameResult::Draw => {
                self.drawn = self.drawn.saturating_add(1);
                self.current_streak = 0;
            }
        }
    }

    /// Keeps the lower of the stored and new time. Returns true for a new record.
    pub fn offer_time(&mut self, ms: u64) -> bool {
        let better = self.best_time_ms.is_none_or(|best| ms < best);
        if better {
            self.best_time_ms = Some(ms);
        }
        better
    }

    /// Keeps the higher score. Returns true for a new record.
    pub fn offer_score(&mut self, score: i64) -> bool {
        let better = self.best_score.is_none_or(|best| score > best);
        if better {
            self.best_score = Some(score);
        }
        better
    }

    /// Keeps the fewer moves. Returns true for a new record.
    pub fn offer_moves(&mut self, moves: u32) -> bool {
        let better = self.fewest_moves.is_none_or(|best| moves < best);
        if better {
            self.fewest_moves = Some(moves);
        }
        better
    }

    /// Returns an independent copy with `result` applied, leaving `self`
    /// untouched. Used by callers that want a purely functional update.
    pub fn with_result(mut self, result: GameResult) -> Self {
        self.record(result);
        self
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn streaks_and_records() {
        let mut s = StatLine::default();
        s.record(GameResult::Win);
        s.record(GameResult::Win);
        s.record(GameResult::Draw);
        s.record(GameResult::Win);
        assert_eq!((s.played, s.won, s.drawn), (4, 3, 1));
        assert_eq!((s.current_streak, s.best_streak), (1, 2));
        assert!(s.offer_time(5000));
        assert!(!s.offer_time(5000), "a tie is not a new record");
        assert!(s.offer_time(4000));
        assert_eq!(s.best_time_ms, Some(4000));
    }

    #[test]
    fn with_result_leaves_original_untouched() {
        let base = StatLine::default();
        let updated = base.clone().with_result(GameResult::Win);
        assert_eq!((base.played, base.won), (0, 0), "original is unchanged");
        assert_eq!((updated.played, updated.won), (1, 1));
    }
}
