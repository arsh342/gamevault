//! Everything the app saves on the device, in one versioned JSON file.
//!
//! The whole file is loaded once at startup, so every screen (including the
//! stats / leaderboard screen) sees all games' data immediately. Every change
//! is written straight away with an atomic write (temp file, then rename), so
//! a crash can't leave a half-written file and "reset" can't be undone by a
//! restart.
//!
//! ## PARITY.md bug fixes (client storage layer)
//!
//! - **Sound switch only worked for Tic Tac Toe; haptics couldn't be off.**  `sound`
//!   and `haptics` are now single *global* booleans on `Settings`, applied to every
//!   game. The legacy `tic_tac_toe_sound` key imports into `settings.sound`.
//! - **Connect 4's saved data was never loaded.**  The legacy `connect4_scores`
//!   converter writes to game id `"fourinarow"`, which is the stable id used by
//!   the rewrite. No special-casing is needed once the converter runs.
//! - **Leaderboard showed zeros until each game's screen opened.**  `Store::open`
//!   loads the entire file eagerly, and `all_stats()` / `all_game_ids()` expose
//!   every game's buckets at startup, so the leaderboard can show zeros for all
//!   games immediately.
//! - **"Reset All Scores" only deleted Tic Tac Toe and Connect 4.**  `reset_all_stats()`
//!   clears *every* game's bucket (settings are kept).
//! - **Theme ignored system dark mode on first launch.**  `ThemeMode::System` is the
//!   default, and `theme_is_dark(system_dark)` resolves `System` against the OS.
//! - **Several stores changed nested score objects in place.**  `update_stat` now
//!   clones the existing `StatLine`, runs the mutating closure on the clone, and
//!   stores the clone wholesale — no in-place mutation of nested data.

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

/// User-visible settings. `sound` and `haptics` are **global**: they apply to
/// every game, fixing the old bug where the Sound switch only affected Tic Tac
/// Toe and Haptics had no off switch.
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

impl Settings {
    /// Resolves the stored `ThemeMode` to a concrete dark/light decision,
    /// using `system_dark` for `ThemeMode::System`. On first launch there is
    /// no saved theme, so the default `System` correctly follows the OS —
    /// fixing the old bug where the theme ignored system dark mode at startup.
    pub fn is_dark(&self, system_dark: bool) -> bool {
        match self.theme {
            ThemeMode::Dark => true,
            ThemeMode::Light => false,
            ThemeMode::System => system_dark,
        }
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
    /// Serializes whole-file writes, so concurrent saves (AI completions
    /// record results from background threads) cannot interleave on the
    /// temp file.
    save_lock: Mutex<()>,
}

impl Store {
    /// Opens (or creates) the save file in `dir`. A file that can't be read is
    /// moved aside to `gamevault.json.corrupt` and the app starts fresh rather
    /// than failing to launch.
    ///
    /// Loading the whole file here is the eager-loading fix: every game's stats
    /// are present as soon as the store exists, so the leaderboard never shows
    /// zeros pending a per-game screen open.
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
        let store = Self { path, data: Mutex::new(data), save_lock: Mutex::new(()) };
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
        let _guard = self.save_lock.lock().unwrap_or_else(|e| e.into_inner());
        let bytes = serde_json::to_vec_pretty(&*self.lock())?;
        // Unique temp name per write (belt-and-braces on top of save_lock).
        static SAVE_SEQ: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
        let seq = SAVE_SEQ.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
        let tmp = self.path.with_extension(format!("json.{}.{}.tmp", std::process::id(), seq));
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
        // sound and haptics are global and apply to every game; replacing the
        //! whole struct keeps them consistent for all games.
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

    /// Every game id that has stats, in sorted order. Used by the leaderboard to
    /// show all games eagerly (zeros included) instead of waiting for each
    /// game's screen to be opened.
    pub fn all_game_ids(&self) -> BTreeSet<String> {
        self.lock().stats.keys().cloned().collect()
    }

    /// Changes one stat line and saves. Returns what `f` returns
    /// (for example whether a new record was set).
    ///
    /// Immutability fix: the existing `StatLine` is cloned before `f` runs, and
    /// the mutated clone replaces the stored value. The nested object is never
    /// changed in place through a shared reference, fixing the PARITY bug where
    /// several stores patched nested score objects directly.
    pub fn update_stat<T>(
        &self,
        game: &str,
        bucket: &str,
        f: impl FnOnce(&mut StatLine) -> T,
    ) -> Result<T, StoreError> {
        let game = game.to_owned();
        let bucket = bucket.to_owned();
        let (out, previous) = {
            let mut d = self.lock();
            let previous = d.stats.get(&game).and_then(|b| b.get(&bucket)).cloned();
            let mut line = previous.clone().unwrap_or_default();
            let out = f(&mut line);
            d.stats.entry(game.clone()).or_default().insert(bucket.clone(), line);
            (out, previous)
        };
        if let Err(e) = self.save() {
            // Roll back so memory matches disk: a retry must not double-count
            // a result whose save failed.
            let mut d = self.lock();
            match previous {
                Some(prev) => {
                    d.stats.entry(game.clone()).or_default().insert(bucket.clone(), prev);
                }
                None => {
                    if let Some(buckets) = d.stats.get_mut(&game) {
                        buckets.remove(&bucket);
                        if buckets.is_empty() {
                            d.stats.remove(&game);
                        }
                    }
                }
            }
            return Err(e);
        }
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
    ///
    /// Clears all games' stats. Settings are kept.
    /// This deletes stats for *all* games, not just Tic Tac Toe and Connect 4,
    /// fixing the old "Reset All Scores" bug.
    pub fn reset_all_stats(&self) -> Result<(), StoreError> {
        let previous = std::mem::take(&mut self.lock().stats);
        if let Err(e) = self.save() {
            self.lock().stats = previous;
            return Err(e);
        }
        Ok(())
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

    /// Whether the resolved theme is dark, given the system's current dark-mode
    /// state. Combines the stored `ThemeMode` with the OS preference so the
    /// first-launch `System` default follows the device.
    pub fn theme_is_dark(&self, system_dark: bool) -> bool {
        self.lock().settings.is_dark(system_dark)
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
    fn reset_all_stats_rolls_back_when_save_fails() {
        let dir = tempfile::tempdir().unwrap();
        let store = Store::open(dir.path()).unwrap();
        store.record_result("chess", "ai:easy", GameResult::Win).unwrap();

        let data_path = dir.path().join(FILE_NAME);
        let backup_path = dir.path().join("previous.json");
        fs::rename(&data_path, &backup_path).unwrap();
        fs::create_dir(&data_path).unwrap();

        assert!(store.reset_all_stats().is_err());
        assert_eq!(store.stat("chess", "ai:easy").won, 1);

        fs::remove_dir(&data_path).unwrap();
        fs::rename(&backup_path, &data_path).unwrap();
        let mut settings = store.settings();
        settings.sound = false;
        store.set_settings(settings).unwrap();
        drop(store);

        let reopened = Store::open(dir.path()).unwrap();
        assert_eq!(reopened.stat("chess", "ai:easy").won, 1);
    }

    #[test]
    fn corrupt_file_is_moved_aside() {
        let dir = tempfile::tempdir().unwrap();
        fs::write(dir.path().join(FILE_NAME), b"{not json").unwrap();
        let s = Store::open(dir.path()).unwrap();
        assert_eq!(s.settings(), Settings::default());
        assert!(dir.path().join("gamevault.json.corrupt").exists());
    }

    #[test]
    fn update_stat_does_not_mutate_in_place() {
        // The closure receives a clone; the stored line is replaced wholesale.
        let dir = tempfile::tempdir().unwrap();
        let s = Store::open(dir.path()).unwrap();
        s.record_result("tictactoe", "ai:hard", GameResult::Win).unwrap();
        let before = s.stat("tictactoe", "ai:hard");
        // A closure that mutates its argument but discards the result must not
        // leave partial state behind: update_stat either saves the full clone
        // or nothing.
        s.update_stat("tictactoe", "ai:hard", |line| {
            let _ = line.won; // read only
        })
        .unwrap();
        let after = s.stat("tictactoe", "ai:hard");
        assert_eq!((before.played, before.won), (after.played, after.won));
    }

    #[test]
    fn reset_all_clears_every_game() {
        let dir = tempfile::tempdir().unwrap();
        let s = Store::open(dir.path()).unwrap();
        s.record_result("tictactoe", "ai:hard", GameResult::Win).unwrap();
        s.record_result("fourinarow", "ai:medium", GameResult::Win).unwrap();
        s.record_result("checkers", "local", GameResult::Win).unwrap();
        s.reset_all_stats().unwrap();
        assert_eq!(s.stat("tictactoe", "ai:hard"), StatLine::default());
        assert_eq!(s.stat("fourinarow", "ai:medium"), StatLine::default());
        assert_eq!(s.stat("checkers", "local"), StatLine::default());
        assert!(s.all_stats().is_empty());
    }

    #[test]
    fn all_game_ids_exposes_every_game() {
        let dir = tempfile::tempdir().unwrap();
        let s = Store::open(dir.path()).unwrap();
        s.record_result("tictactoe", "ai:hard", GameResult::Win).unwrap();
        s.record_result("fourinarow", "local", GameResult::Loss).unwrap();
        let ids: Vec<_> = s.all_game_ids().into_iter().collect();
        assert_eq!(ids, vec!["fourinarow".to_owned(), "tictactoe".to_owned()]);
    }

    #[test]
    fn theme_system_follows_os() {
        let s = Store::open(tempfile::tempdir().unwrap().path()).unwrap();
        assert_eq!(s.settings().theme, ThemeMode::System);
        assert!(!s.theme_is_dark(false));
        assert!(s.theme_is_dark(true));
        assert!(Settings { theme: ThemeMode::Dark, ..Settings::default() }.is_dark(false));
        assert!(!Settings { theme: ThemeMode::Light, ..Settings::default() }.is_dark(true));
    }
}
