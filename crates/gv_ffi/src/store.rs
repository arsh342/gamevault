//! `VaultStore`: saved settings and stats, shared by every screen.

use crate::catalog::GameKind;
use std::collections::{BTreeMap, HashMap};
use std::sync::Arc;

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum Theme {
    System,
    Light,
    Dark,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct AppSettings {
    pub theme: Theme,
    pub sound: bool,
    pub haptics: bool,
    pub player_name: String,
}

/// Stats for one game in one bucket. Buckets:
/// - `ai:easy`, `ai:medium`, `ai:hard`: against the AI; won/lost are the player's.
/// - `local`: two people on one device; won = seat 0 wins, lost = seat 1 wins.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct StatEntry {
    pub bucket: String,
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

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum StoreFailure {
    #[error("could not save data: {message}")]
    Io { message: String },
}

impl From<gv_client::StoreError> for StoreFailure {
    fn from(e: gv_client::StoreError) -> Self {
        Self::Io { message: e.to_string() }
    }
}

#[derive(uniffi::Object)]
pub struct VaultStore {
    pub(crate) inner: gv_client::Store,
}

#[uniffi::export]
impl VaultStore {
    /// Opens the save file in `dir` (the app's Application Support folder on
    /// Apple, `filesDir` on Android). Open it once at launch and share it.
    #[uniffi::constructor]
    pub fn open(dir: String) -> Result<Arc<Self>, StoreFailure> {
        Ok(Arc::new(Self { inner: gv_client::Store::open(dir)? }))
    }

    pub fn settings(&self) -> AppSettings {
        let s = self.inner.settings();
        AppSettings {
            theme: match s.theme {
                gv_client::ThemeMode::System => Theme::System,
                gv_client::ThemeMode::Light => Theme::Light,
                gv_client::ThemeMode::Dark => Theme::Dark,
            },
            sound: s.sound,
            haptics: s.haptics,
            player_name: s.player_name,
        }
    }

    pub fn set_settings(&self, settings: AppSettings) -> Result<(), StoreFailure> {
        Ok(self.inner.set_settings(gv_client::Settings {
            theme: match settings.theme {
                Theme::System => gv_client::ThemeMode::System,
                Theme::Light => gv_client::ThemeMode::Light,
                Theme::Dark => gv_client::ThemeMode::Dark,
            },
            sound: settings.sound,
            haptics: settings.haptics,
            player_name: settings.player_name,
        })?)
    }

    /// Every stats bucket for a game, sorted by bucket name.
    pub fn stats(&self, game: GameKind) -> Vec<StatEntry> {
        self.inner
            .stats_for(game.id())
            .into_iter()
            .map(|(bucket, s)| StatEntry {
                bucket,
                played: s.played,
                won: s.won,
                lost: s.lost,
                drawn: s.drawn,
                current_streak: s.current_streak,
                best_streak: s.best_streak,
                best_time_ms: s.best_time_ms,
                best_score: s.best_score,
                fewest_moves: s.fewest_moves,
            })
            .collect()
    }

    /// Clears all games' stats. Settings are kept.
    pub fn reset_all_stats(&self) -> Result<(), StoreFailure> {
        Ok(self.inner.reset_all_stats()?)
    }

    /// One-time import of the old React Native app's AsyncStorage data
    /// (Android only: read every key/value from the `catalystLocalStorage`
    /// table of the `RKStorage` database). Later calls do nothing.
    /// Returns how many keys were converted.
    pub fn import_legacy(&self, pairs: HashMap<String, String>) -> Result<u32, StoreFailure> {
        let pairs: BTreeMap<String, String> = pairs.into_iter().collect();
        Ok(self.inner.import_legacy(pairs)? as u32)
    }

    pub fn legacy_imported(&self) -> bool {
        self.inner.legacy_imported()
    }
}
