//! Recording a finished game in stats, with feedback for the result card.

use crate::catalog::GameKind;
use crate::store::VaultStore;
use gv_client::GameResult;

/// What recording a finished game changed, for the result card ("3 wins in a
/// row", "New best time!"). Read it with `last_record()` on a session.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct RecordUpdate {
    /// The stats bucket the game went into (e.g. `ai:hard`, `local`, `easy`).
    pub bucket: String,
    /// Win streak in that bucket before and after this game.
    pub streak_before: u32,
    pub streak_after: u32,
    /// This game set a new best time (puzzle wins only; a tie isn't a record).
    pub new_best_time: bool,
    /// This game set a new fewest-moves record (solo Memory wins only).
    pub new_fewest_moves: bool,
    /// The bucket's best time after this game.
    pub best_time_ms: Option<u64>,
    /// The bucket's fewest moves after this game.
    pub fewest_moves: Option<u32>,
}

/// Records one finished game. `time_ms` and `moves` are offered as new
/// records when given. Returns `None` if the save failed (the game goes on;
/// the result just isn't shown as recorded).
pub(crate) fn record(
    store: &VaultStore,
    game: GameKind,
    bucket: &str,
    result: GameResult,
    time_ms: Option<u64>,
    moves: Option<u32>,
) -> Option<RecordUpdate> {
    record_with_score(store, game, bucket, result, time_ms, moves, None)
}

/// Like [`record`], additionally offering `score` as the bucket's new best
/// score when given. The score is not surfaced in [`RecordUpdate`]: the
/// score games' clients read `best_score` from the store directly, so this
/// keeps the FFI record shape unchanged.
pub(crate) fn record_with_score(
    store: &VaultStore,
    game: GameKind,
    bucket: &str,
    result: GameResult,
    time_ms: Option<u64>,
    moves: Option<u32>,
    score: Option<i64>,
) -> Option<RecordUpdate> {
    match store.inner.update_stat(game.id(), bucket, |line| {
        let streak_before = line.current_streak;
        line.record(result);
        let new_best_time = time_ms.is_some_and(|t| line.offer_time(t));
        let new_fewest_moves = moves.is_some_and(|m| line.offer_moves(m));
        if let Some(score) = score {
            line.offer_score(score);
        }
        RecordUpdate {
            bucket: bucket.to_owned(),
            streak_before,
            streak_after: line.current_streak,
            new_best_time,
            new_fewest_moves,
            best_time_ms: line.best_time_ms,
            fewest_moves: line.fewest_moves,
        }
    }) {
        Ok(update) => Some(update),
        Err(e) => {
            eprintln!("gamevault: could not save result to stats: {e}");
            None
        }
    }
}
