//! The interface the native apps use, exported with UniFFI (Swift, Kotlin,
//! and later C#). It stays thin: it converts types and delegates to
//! `game_core` and `gv_client`.
//!
//! Conventions for the apps:
//! - Every call that changes a game returns a fresh [`GameSnapshot`]; the UI
//!   just draws it. The UI never decides rules, results or stats.
//! - `GameSession::play_ai` is async and searches on a background thread, so
//!   it never blocks the UI. Pacing (a short pause before showing the AI's
//!   move) is up to the UI.
//! - Moves are `u32` codes; each game documents its encoding in [`BoardView`].
//! - Puzzles use [`PuzzleSession`]: actions are [`PuzzleAction`]s, and time
//!   is passed in as `now_ms` (the core never reads a clock).
//! - Both session objects record the finished game in stats once, and report
//!   what changed through `last_record()` for the result card.

uniffi::setup_scaffolding!();

mod arcade;
mod catalog;
mod puzzle;
mod record;
mod session;
mod store;

pub use arcade::*;
pub use catalog::*;
pub use puzzle::*;
pub use record::*;
pub use session::*;
pub use store::*;

/// Version of the core library, shown in Settings.
#[uniffi::export]
pub fn core_version() -> String {
    env!("CARGO_PKG_VERSION").to_owned()
}
