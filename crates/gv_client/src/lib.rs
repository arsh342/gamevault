//! Client-side services shared by every native app: saved settings and stats,
//! and the one-time import of data from the old React Native app.
//! GameVault is offline-only: this crate is the legacy import plus the
//! settings/stats store used by Android; there is no online networking
//! (it was dropped).

pub mod legacy;
pub mod stats;
pub mod store;

pub use stats::{GameResult, StatLine};
pub use store::{Settings, Store, StoreError, ThemeMode};
