//! Client-side services shared by every native app: saved settings and stats,
//! and the one-time import of data from the old React Native app.
//! (Online networking will live here too, from milestone M2.)

pub mod legacy;
pub mod stats;
pub mod store;

pub use stats::{GameResult, StatLine};
pub use store::{Settings, Store, StoreError, ThemeMode};
