//! Everything the app saves on the device, in one versioned JSON file.
//!
//! The whole file is loaded once at startup, so every screen (including the
//! stats screen) sees all games' data immediately. Every change is written
//! straight away with an atomic write (temp file, then rename), so a crash
//! can't leave a half-written file and "reset" can't be undone by a restart.

use crate::legacy;
use crate::stats::{GameResult, StatLine};
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, BTreeSet};
use std::fs;
use std::io::Write;
use std::path::{Path, PathBuf};
use std::sync::Mutex;

const FILE_NAME: &str = "gamevault.json";
const SCHEMA_VERSION: u32 = 1;

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
pub enum ThemeMode {
    #[default]
    System,
    Light,
    Dark,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
pub struct Settings {
    pub theme: ThemeMode,
    pub sound: bool,
    pub haptics: bool,
    pub player_name: String,
}

impl Default for Settings {
    fn default() -> Self {
        Self { theme: ThemeMode::System, sound: true, haptics: true, player_name: "You".into() }
    }
}

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
#[serde(default)]
struct SaveData {
    version: u32,
    settings: Settings,
    /// game id -> bucket -> stats
    stats: BTreeMap<String, BTreeMap<String, StatLine>>,
    /// Raw key/value pairs from the old React Native app, kept unchanged.
    /// Games convert their keys when they're added to the rewrite.
    legacy: Option<BTreeMap<String, String>>,
    /// Legacy keys that have already been converted.
    legacy_converted: BTreeSet<String>,
}

#[derive(Debug, thiserror::Error)]
pub enum StoreError {
    #[error("could not read or write saved data: {0}")]
    Io(#[from] std::io::Error),
    #[error("could not encode saved data: {0}")]
    Encode(#[from] serde_json::Error),
}

pub struct Store {
    path: PathBuf,
    data: Mutex<SaveData>,
}

impl Store {
    /// Opens (or creates) the save file in `dir`. A file that can't be read is
    /// moved aside to `gamevault.json.corrupt` and the app starts fresh rather
    /// than failing to launch.
    pub fn open(dir: impl AsRef<Path>) -> Result<Self, StoreError> {
        let dir = dir.as_ref();
        fs::create_dir_all(dir)?;
        let path = dir.join(FILE_NAME);
        let mut data = match fs::read(&path) {
            Ok(bytes) => match serde_json::from_slice::<SaveData>(&bytes) {
                Ok(d) => d,
                Err(_) => {
                    fs::rename(&path, dir.join(format!("{FILE_NAME}.corrupt")))?;
                    SaveData::default()
                }
            },
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => SaveData::default(),
            Err(e) => return Err(e.into()),
        };
        data.version = SCHEMA_VERSION;
        let store = Self { path, data: Mutex::new(data) };
        // Convert any legacy keys that newer code now understands.
        let converted = {
            let mut guard = store.lock();
            let d = &mut *guard;
            legacy::convert_pending(
                &mut d.legacy,
                &mut d.legacy_converted,
                &mut d.settings,
                &mut d.stats,
            )
        };
        if converted > 0 {
            store.save()?;
        }
        Ok(store)
    }

    fn lock(&self) -> std::sync::MutexGuard<'_, SaveData> {
        // A panic while holding the lock can't corrupt this plain data, so recover.
        self.data.lock().unwrap_or_else(|e| e.into_inner())
    }

    fn save(&self) -> Result<(), StoreError> {
        let bytes = serde_json::to_vec_pretty(&*self.lock())?;
        let tmp = self.path.with_extension("json.tmp");
        {
            let mut f = fs::File::create(&tmp)?;
            f.write_all(&bytes)?;
            f.sync_all()?;
        }
        fs::rename(&tmp, &self.path)?;
        Ok(())
    }

    pub fn settings(&self) -> Settings {
        self.lock().settings.clone()
    }

    pub fn set_settings(&self, settings: Settings) -> Result<(), StoreError> {
        self.lock().settings = settings;
        self.save()
    }

    pub fn stat(&self, game: &str, bucket: &str) -> StatLine {
        self.lock().stats.get(game).and_then(|b| b.get(bucket)).cloned().unwrap_or_default()
    }

    /// All buckets for one game.
    pub fn stats_for(&self, game: &str) -> BTreeMap<String, StatLine> {
        self.lock().stats.get(game).cloned().unwrap_or_default()
    }

    /// Every game's buckets: game id -> bucket -> stats.
    pub fn all_stats(&self) -> BTreeMap<String, BTreeMap<String, StatLine>> {
        self.lock().stats.clone()
    }

    /// Changes one stat line and saves. Returns what `f` returns
    /// (for example whether a new record was set).
    pub fn update_stat<T>(
        &self,
        game: &str,
        bucket: &str,
        f: impl FnOnce(&mut StatLine) -> T,
    ) -> Result<T, StoreError> {
        let out = {
            let mut d = self.lock();
            let line =
                d.stats.entry(game.to_owned()).or_default().entry(bucket.to_owned()).or_default();
            f(line)
        };
        self.save()?;
        Ok(out)
    }

    pub fn record_result(
        &self,
        game: &str,
        bucket: &str,
        result: GameResult,
    ) -> Result<(), StoreError> {
        self.update_stat(game, bucket, |s| s.record(result))
    }

    /// Clears every game's stats (settings are kept). Saved immediately.
    pub fn reset_all_stats(&self) -> Result<(), StoreError> {
        self.lock().stats.clear();
        self.save()
    }

    /// Imports the old app's AsyncStorage key/value pairs. Runs once: later
    /// calls are ignored. Returns how many keys were converted now.
    pub fn import_legacy(&self, pairs: BTreeMap<String, String>) -> Result<usize, StoreError> {
        let converted = {
            let mut d = self.lock();
            if d.legacy.is_some() {
                return Ok(0);
            }
            d.legacy = Some(pairs);
            let d = &mut *d;
            legacy::convert_pending(
                &mut d.legacy,
                &mut d.legacy_converted,
                &mut d.settings,
                &mut d.stats,
            )
        };
        self.save()?;
        Ok(converted)
    }

    pub fn legacy_imported(&self) -> bool {
        self.lock().legacy.is_some()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn saves_and_reloads() {
        let dir = tempfile::tempdir().unwrap();
        {
            let s = Store::open(dir.path()).unwrap();
            s.record_result("tictactoe", "ai:hard", GameResult::Win).unwrap();
            let mut settings = s.settings();
            settings.sound = false;
            s.set_settings(settings).unwrap();
        }
        let s = Store::open(dir.path()).unwrap();
        assert_eq!(s.stat("tictactoe", "ai:hard").won, 1);
        assert!(!s.settings().sound);
    }

    #[test]
    fn reset_survives_a_restart() {
        let dir = tempfile::tempdir().unwrap();
        {
            let s = Store::open(dir.path()).unwrap();
            s.record_result("chess", "ai:easy", GameResult::Loss).unwrap();
            s.reset_all_stats().unwrap();
        }
        let s = Store::open(dir.path()).unwrap();
        assert_eq!(s.stat("chess", "ai:easy"), StatLine::default());
    }

    #[test]
    fn corrupt_file_is_moved_aside() {
        let dir = tempfile::tempdir().unwrap();
        fs::write(dir.path().join(FILE_NAME), b"{not json").unwrap();
        let s = Store::open(dir.path()).unwrap();
        assert_eq!(s.settings(), Settings::default());
        assert!(dir.path().join("gamevault.json.corrupt").exists());
    }
}
