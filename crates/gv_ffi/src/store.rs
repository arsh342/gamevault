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

/// All stats buckets of one game.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct GameStats {
    /// The game's stable id (see `GameInfo::id`).
    pub game_id: String,
    /// Sorted by bucket name. Empty if the game hasn't been played.
    pub entries: Vec<StatEntry>,
}

fn entries(buckets: BTreeMap<String, gv_client::StatLine>) -> Vec<StatEntry> {
    buckets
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

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum StoreFailure {
    #[error("could not save data: {reason}")]
    Io { reason: String },
}

impl From<gv_client::StoreError> for StoreFailure {
    fn from(e: gv_client::StoreError) -> Self {
        Self::Io { reason: e.to_string() }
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
        entries(self.inner.stats_for(game.id()))
    }

    /// Stats for every game in one call, for the Stats screen: each catalog
    /// game in catalog order (with empty `entries` if it has no stats yet),
    /// then any other game id that has stats, by id.
    pub fn all_stats(&self) -> Vec<GameStats> {
        let mut all = self.inner.all_stats();
        let mut out: Vec<GameStats> = GameKind::ALL
            .iter()
            .map(|k| GameStats {
                game_id: k.id().to_owned(),
                entries: entries(all.remove(k.id()).unwrap_or_default()),
            })
            .collect();
        out.extend(
            all.into_iter()
                .map(|(game_id, buckets)| GameStats { game_id, entries: entries(buckets) }),
        );
        out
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
