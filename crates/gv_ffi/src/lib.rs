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

uniffi::setup_scaffolding!();

mod catalog;
mod session;
mod store;

pub use catalog::*;
pub use session::*;
pub use store::*;

/// Version of the core library, shown in Settings.
#[uniffi::export]
pub fn core_version() -> String {
    env!("CARGO_PKG_VERSION").to_owned()
}
