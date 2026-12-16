//! Converts data saved by the old React Native app (AsyncStorage keys, listed
//! in docs/rewrite/PARITY.md) into the new save format.
//!
//! The raw pairs are kept in the save file. Each converter runs once per key,
//! so converters for games ported in later milestones still find the old data.
//!
//! ## Legacy import (Android only)
//!
//! The old Android app is `com.boltexpo.tictactoe`, versionCode 22, live on
//! Play. The rewrite ships as an update with the same package name and signing
//! key, versionCode 23+, and imports old data once via `import_legacy()`. The
//! iOS app was never published, so there is no iOS import.
//!
//! The Android side reads the old `RKStorage` SQLite database and hands raw
//! key/value pairs to `Store::import_legacy()`. Rust converts every known key
//! below, exactly once. Unconverted keys are kept for when their game is
//! ported.
//!
//! ## Converter completeness (PARITY.md)
//!
//! The 14 converters below cover every legacy score key, plus the two
//! settings keys:
//!
//! | Legacy key | Converter | New game id | Bucket(s) |
//! |------------|-----------|-------------|-----------|
//! | `@theme_mode` | `theme_mode` | (settings) | `settings.theme` |
//! | `tic_tac_toe_sound` | `sound` | (settings) | `settings.sound` |
//! | `tic_tac_toe_scores` | `tic_tac_toe_scores` | `tictactoe` | `ai:hard`, `local` |
//! | `connect4_scores` | `connect4_scores` | `fourinarow` | `ai:medium`, `local` |
//! | `checkers_scores` | `checkers_scores` | `checkers` | `local` |
//! | `dotsboxes_scores` | `dots_boxes_scores` | `dotsboxes` | `ai:medium` |
//! | `memory_best_scores` | `memory_best_scores` | `memory` | `easy`, `medium`, `hard` |
//! | `sudoku_scores_v1` | `sudoku_scores` | `sudoku` | `easy`, `medium`, `hard`, `expert` |
//! | `minesweeper_stats_v1` | `minesweeper_stats` | `minesweeper` | `easy`, `medium`, `hard` |
//! | `word-search-stats` | `word_search_stats` | `wordsearch` | `easy` |
//! | `chess_scores` | `chess_scores` | `chess` | `local` |
//! | `ludo_scores_v3` | `ludo_scores` | `ludo` | `local` |
//! | `wordle_stats_v1` | `wordle_stats` | `wordhunch` | `local` |
//! | `tetris_highscore_v1` | `tetris_highscore` | `stackfall` | `local` (best score) |
//!
//! Keys intentionally *not* converted: per-game player-name keys
//! (`tic_tac_toe_names`, `connect4_names`, `ludo_names_v3`, `dotsboxes_names`),
//! match-history keys, and the color keys `@primary_color` /
//! `@secondary_color` / `@accent_color` — the new save format has no home for
//! them. Their raw pairs are preserved in `SaveData.legacy`.

use crate::stats::StatLine;
use crate::store::{Settings, ThemeMode};
use serde::Deserialize;
use std::collections::{BTreeMap, BTreeSet};

type Stats = BTreeMap<String, BTreeMap<String, StatLine>>;

/// Runs every converter whose key is present and not yet converted.
/// Returns the number of keys converted.
pub(crate) fn convert_pending(
    legacy: &mut Option<BTreeMap<String, String>>,
    converted: &mut BTreeSet<String>,
    settings: &mut Settings,
    stats: &mut Stats,
) -> usize {
    let Some(pairs) = legacy.as_ref() else { return 0 };
    let mut count = 0;
    for (key, convert) in CONVERTERS {
        if converted.contains(*key) {
            continue;
        }
        if let Some(raw) = pairs.get(*key) {
            // Only mark converted when the payload actually parsed. A failed
            // parse is retried on the next launch (the raw pair is retained
            // either way), so a later app fix can still recover the data
            // instead of the loss being permanent.
            if convert(raw, settings, stats) {
                converted.insert((*key).to_owned());
                count += 1;
            }
        }
    }
    count
}

type Converter = fn(&str, &mut Settings, &mut Stats) -> bool;

const CONVERTERS: &[(&str, Converter)] = &[
    ("@theme_mode", theme_mode),
    ("tic_tac_toe_sound", sound),
    ("tic_tac_toe_scores", tic_tac_toe_scores),
    ("connect4_scores", connect4_scores),
    ("checkers_scores", checkers_scores),
    ("dotsboxes_scores", dots_boxes_scores),
    ("memory_best_scores", memory_best_scores),
    ("sudoku_scores_v1", sudoku_scores),
    ("minesweeper_stats_v1", minesweeper_stats),
    ("word-search-stats", word_search_stats),
    ("chess_scores", chess_scores),
    ("ludo_scores_v3", ludo_scores),
    ("wordle_stats_v1", wordle_stats),
    ("tetris_highscore_v1", tetris_highscore),
];

fn theme_mode(raw: &str, settings: &mut Settings, _: &mut Stats) -> bool {
    settings.theme = match raw.trim_matches('"') {
        "light" => ThemeMode::Light,
        "dark" => ThemeMode::Dark,
        _ => ThemeMode::System,
    };
    true
}

fn sound(raw: &str, settings: &mut Settings, _: &mut Stats) -> bool {
    match serde_json::from_str::<bool>(raw) {
        Ok(on) => {
            settings.sound = on;
            true
        }
        Err(_) => false,
    }
}

/// Looks up or creates the `StatLine` for a game/bucket.
fn line<'a>(stats: &'a mut Stats, game: &str, bucket: &str) -> &'a mut StatLine {
    stats.entry(game.into()).or_default().entry(bucket.into()).or_default()
}

/// `{single:{X,O}, multi:{X,O}}` (win counts).
///
/// The old app didn't save which symbol the player used or the difficulty.
/// X and Hard were the defaults, so single-player X wins count as the
/// player's wins against Hard. Draws were never counted.
fn tic_tac_toe_scores(raw: &str, _: &mut Settings, stats: &mut Stats) -> bool {
    // Counts go through count() like every other converter: JS may save
    // floats (5.0), which a u32 parse would reject wholesale.
    #[derive(Deserialize, Default)]
    #[serde(default)]
    struct Pair {
        #[serde(rename = "X", default)]
        x: f64,
        #[serde(rename = "O", default)]
        o: f64,
    }
    #[derive(Deserialize, Default)]
    #[serde(default)]
    struct Scores {
        single: Pair,
        multi: Pair,
    }
    let Ok(s) = serde_json::from_str::<Scores>(raw) else { return false };
    let (sx, so) = (count(s.single.x), count(s.single.o));
    let ai = line(stats, "tictactoe", "ai:hard");
    ai.won = ai.won.saturating_add(sx);
    ai.lost = ai.lost.saturating_add(so);
    ai.played = ai.played.saturating_add(sx).saturating_add(so);
    let (mx, mo) = (count(s.multi.x), count(s.multi.o));
    let local = line(stats, "tictactoe", "local");
    local.won = local.won.saturating_add(mx);
    local.lost = local.lost.saturating_add(mo);
    local.played = local.played.saturating_add(mx).saturating_add(mo);
    true
}

// Numbers saved by JavaScript may come back as floats, so counts are read as
// f64 and anything negative or not finite counts as zero.

fn count(n: f64) -> u32 {
    if n.is_finite() && n > 0.0 { n.round().min(u32::MAX as f64) as u32 } else { 0 }
}

/// The old app's timers counted whole seconds; 0 or null meant "no best yet".
fn seconds_to_ms(secs: Option<f64>) -> Option<u64> {
    secs.map(count).filter(|&s| s > 0).map(|s| s as u64 * 1000)
}

/// Adds two-player win counts: `won` for seat 0, `lost` for seat 1. Draws
/// were never counted.
fn add_wins(stats: &mut Stats, game: &str, bucket: &str, won: f64, lost: f64) {
    let (won, lost) = (count(won), count(lost));
    let total = won.saturating_add(lost);
    if total == 0 {
        return;
    }
    let l = line(stats, game, bucket);
    l.won = l.won.saturating_add(won);
    l.lost = l.lost.saturating_add(lost);
    l.played = l.played.saturating_add(total);
}

/// Adds a puzzle level's played and won counts and its best time.
fn add_puzzle(
    stats: &mut Stats,
    game: &str,
    bucket: &str,
    played: f64,
    won: f64,
    best: Option<f64>,
) {
    // Some old versions counted only wins, so played is at least won.
    let (played, won) = (count(played).max(count(won)), count(won));
    let best = seconds_to_ms(best);
    if played == 0 && best.is_none() {
        return;
    }
    let l = line(stats, game, bucket);
    l.played = l.played.saturating_add(played);
    l.won = l.won.saturating_add(won);
    l.lost = l.lost.saturating_add(played - won);
    if let Some(ms) = best {
        l.offer_time(ms);
    }
}

#[derive(Deserialize, Default)]
#[serde(default)]
struct Colors {
    #[serde(rename = "Red")]
    red: f64,
    #[serde(rename = "Yellow")]
    yellow: f64,
}

/// Connect 4: `{ai:{Red,Yellow}, multiplayer:{Red,Yellow}}` (win counts by colour).
///
/// The old app didn't save the player's colour or the difficulty per game.
/// Red and Medium were the defaults, so vs-AI Red wins count as the player's
/// wins against Medium. In two-player games Red is seat 0.
///
/// Data is written to game id `"fourinarow"` — the stable id for Four in a Row.
/// This fixes the old bug where Connect 4's saved data was never loaded.
fn connect4_scores(raw: &str, _: &mut Settings, stats: &mut Stats) -> bool {
    #[derive(Deserialize)]
    struct Scores {
        #[serde(default)]
        ai: Colors,
        #[serde(default)]
        multiplayer: Colors,
    }
    let Ok(s) = serde_json::from_str::<Scores>(raw) else { return false };
    add_wins(stats, "fourinarow", "ai:medium", s.ai.red, s.ai.yellow);
    add_wins(stats, "fourinarow", "local", s.multiplayer.red, s.multiplayer.yellow);
    true
}

/// Checkers: `{red, black}` win counts, vs-AI and two-player games together.
/// Two-player was the default mode and the player was always Red, so the
/// counts go to `local` with Red (seat 0) as "won".
fn checkers_scores(raw: &str, _: &mut Settings, stats: &mut Stats) -> bool {
    #[derive(Deserialize)]
    struct Scores {
        #[serde(default)]
        red: f64,
        #[serde(default)]
        black: f64,
    }
    let Ok(s) = serde_json::from_str::<Scores>(raw) else { return false };
    add_wins(stats, "checkers", "local", s.red, s.black);
    true
}

/// Dots & Boxes: `{blue, red}` win counts, vs-AI and two-player together.
/// Vs AI on Medium was the default and the player was always Blue (seat 0),
/// so Blue wins count as the player's wins against Medium.
fn dots_boxes_scores(raw: &str, _: &mut Settings, stats: &mut Stats) -> bool {
    #[derive(Deserialize)]
    struct Scores {
        #[serde(default)]
        blue: f64,
        #[serde(default)]
        red: f64,
    }
    let Ok(s) = serde_json::from_str::<Scores>(raw) else { return false };
    add_wins(stats, "dotsboxes", "ai:medium", s.blue, s.red);
    true
}

/// Memory Match: `{easy, medium, hard}`, the fewest moves of a solo game
/// (0 = not set). Games played weren't saved.
fn memory_best_scores(raw: &str, _: &mut Settings, stats: &mut Stats) -> bool {
    let Ok(s) = serde_json::from_str::<BTreeMap<String, f64>>(raw) else { return false };
    for level in ["easy", "medium", "hard"] {
        let moves = s.get(level).copied().map(count).unwrap_or(0);
        if moves > 0 {
            line(stats, "memory", level).offer_moves(moves);
        }
    }
    true
}

/// Sudoku: `{easy|medium|hard|expert: {best, games, wins}}`; `best` in
/// seconds (0 = not set). The old app only counted won games.
fn sudoku_scores(raw: &str, _: &mut Settings, stats: &mut Stats) -> bool {
    #[derive(Deserialize, Default)]
    #[serde(default)]
    struct Level {
        best: Option<f64>,
        games: f64,
        wins: f64,
    }
    let Ok(s) = serde_json::from_str::<BTreeMap<String, Level>>(raw) else { return false };
    for level in ["easy", "medium", "hard", "expert"] {
        if let Some(l) = s.get(level) {
            add_puzzle(stats, "sudoku", level, l.games, l.wins, l.best);
        }
    }
    true
}

/// Minesweeper: `{easy|medium|hard: {played, won, bestTime}}`; `bestTime` in
/// seconds or null.
fn minesweeper_stats(raw: &str, _: &mut Settings, stats: &mut Stats) -> bool {
    #[derive(Deserialize, Default)]
    #[serde(default)]
    struct Level {
        played: f64,
        won: f64,
        #[serde(rename = "bestTime")]
        best_time: Option<f64>,
    }
    let Ok(s) = serde_json::from_str::<BTreeMap<String, Level>>(raw) else { return false };
    for level in ["easy", "medium", "hard"] {
        if let Some(l) = s.get(level) {
            add_puzzle(stats, "minesweeper", level, l.played, l.won, l.best_time);
        }
    }
    true
}

/// Word Search: `{gamesPlayed, gamesWon, bestTime}`, one set for every
/// difficulty; `bestTime` in seconds or null. Easy was the default, so it all
/// goes to `easy`. (The old app only counted won games.)
fn word_search_stats(raw: &str, _: &mut Settings, stats: &mut Stats) -> bool {
    #[derive(Deserialize, Default)]
    #[serde(default)]
    struct All {
        #[serde(rename = "gamesPlayed")]
        played: f64,
        #[serde(rename = "gamesWon")]
        won: f64,
        #[serde(rename = "bestTime")]
        best_time: Option<f64>,
    }
    let Ok(s) = serde_json::from_str::<All>(raw) else { return false };
    add_puzzle(stats, "wordsearch", "easy", s.played, s.won, s.best_time);
    true
}

/// Chess: `{white, black}` win counts, vs-AI and local together (the old app
/// saved no mode split). White is seat 0, so counts go to `local` like
/// checkers; the default mode was vs AI, so this merges both — documented loss.
fn chess_scores(raw: &str, _: &mut Settings, stats: &mut Stats) -> bool {
    #[derive(Deserialize, Default)]
    #[serde(default)]
    struct Scores {
        white: f64,
        black: f64,
    }
    let Ok(s) = serde_json::from_str::<Scores>(raw) else { return false };
    add_wins(stats, "chess", "local", s.white, s.black);
    true
}

/// Ludo: `{red, green, yellow, blue}` win counts. Red is seat 0; every other
/// colour's wins count as its losses in the seat-0-centric `local` bucket.
fn ludo_scores(raw: &str, _: &mut Settings, stats: &mut Stats) -> bool {
    #[derive(Deserialize, Default)]
    #[serde(default)]
    struct Scores {
        red: f64,
        green: f64,
        yellow: f64,
        blue: f64,
    }
    let Ok(s) = serde_json::from_str::<Scores>(raw) else { return false };
    add_wins(stats, "ludo", "local", s.red, s.green + s.yellow + s.blue);
    true
}

/// WordHunch (old Wordle): `{played, won, currentStreak, maxStreak,
/// guessDistribution}`. The guess distribution has no field in StatLine yet
/// and is dropped (raw value retained in `SaveData.legacy`).
fn wordle_stats(raw: &str, _: &mut Settings, stats: &mut Stats) -> bool {
    #[derive(Deserialize, Default)]
    #[serde(default)]
    struct Stats {
        played: f64,
        won: f64,
        #[serde(rename = "currentStreak")]
        current_streak: f64,
        #[serde(rename = "maxStreak")]
        max_streak: f64,
    }
    let Ok(s) = serde_json::from_str::<Stats>(raw) else { return false };
    let (played, won) = (count(s.played), count(s.won).min(count(s.played)));
    if played == 0 && won == 0 {
        return true;
    }
    let l = line(stats, "wordhunch", "local");
    l.played = l.played.saturating_add(played);
    l.won = l.won.saturating_add(won);
    l.lost = l.lost.saturating_add(played - won);
    l.current_streak = count(s.current_streak);
    l.best_streak = count(s.max_streak).max(l.current_streak);
    true
}

/// Stackfall (old Tetris): the high score saved as a raw decimal string
/// (not JSON), only written at game over. Merges into the best score.
fn tetris_highscore(raw: &str, _: &mut Settings, stats: &mut Stats) -> bool {
    let Ok(score) = raw.trim().parse::<i64>() else { return false };
    if score > 0 {
        line(stats, "stackfall", "local").offer_score(score);
    }
    true
}

#[cfg(test)]
mod tests {
    use crate::store::{Store, ThemeMode};
    use std::collections::BTreeMap;

    fn pairs(items: &[(&str, &str)]) -> BTreeMap<String, String> {
        items.iter().map(|(k, v)| (k.to_string(), v.to_string())).collect()
    }

    #[test]
    fn imports_tic_tac_toe_and_settings_once() {
        let dir = tempfile::tempdir().unwrap();
        let store = Store::open(dir.path()).unwrap();
        let old = pairs(&[
            ("tic_tac_toe_scores", r#"{"single":{"X":5,"O":2},"multi":{"X":1,"O":3}}"#),
            ("tic_tac_toe_sound", "false"),
            ("@theme_mode", "dark"),
            ("chess_scores", r#"{"white":1,"black":0}"#),
        ]);
        assert_eq!(store.import_legacy(old.clone()).unwrap(), 4);
        let ai = store.stat("tictactoe", "ai:hard");
        assert_eq!((ai.played, ai.won, ai.lost), (7, 5, 2));
        assert_eq!(store.stat("tictactoe", "local").lost, 3);
        assert!(!store.settings().sound);
        assert_eq!(store.settings().theme, ThemeMode::Dark);

        // A second import does nothing, so stats are never doubled.
        assert_eq!(store.import_legacy(old).unwrap(), 0);
        assert_eq!(store.stat("tictactoe", "ai:hard").won, 5);

        // The chess key converts too (white = seat 0 wins in `local`), and
        // reopening doesn't convert anything twice.
        assert_eq!(store.stat("chess", "local").won, 1);
        drop(store);
        let store = Store::open(dir.path()).unwrap();
        assert_eq!(store.stat("tictactoe", "ai:hard").won, 5);
        assert_eq!(store.stat("chess", "local").won, 1);
        assert!(store.legacy_imported());
    }

    #[test]
    fn imports_chess_ludo_wordle_and_tetris() {
        let dir = tempfile::tempdir().unwrap();
        let store = Store::open(dir.path()).unwrap();
        store
            .import_legacy(pairs(&[
                ("chess_scores", r#"{"white":4,"black":2}"#),
                ("ludo_scores_v3", r#"{"red":3,"green":1,"yellow":2,"blue":0}"#),
                (
                    "wordle_stats_v1",
                    r#"{"played":10,"won":7,"currentStreak":2,"maxStreak":5,"guessDistribution":[1,2,3,1,0,0]}"#,
                ),
                ("tetris_highscore_v1", "12500"),
            ]))
            .unwrap();

        let chess = store.stat("chess", "local");
        assert_eq!((chess.played, chess.won, chess.lost), (6, 4, 2));

        let ludo = store.stat("ludo", "local");
        assert_eq!((ludo.played, ludo.won, ludo.lost), (6, 3, 3));

        let wordle = store.stat("wordhunch", "local");
        assert_eq!((wordle.played, wordle.won, wordle.lost), (10, 7, 3));
        assert_eq!((wordle.current_streak, wordle.best_streak), (2, 5));

        let tetris = store.stat("stackfall", "local");
        assert_eq!(tetris.best_score, Some(12500));
    }

    #[test]
    fn tetris_highscore_garbage_is_skipped() {
        let dir = tempfile::tempdir().unwrap();
        let store = Store::open(dir.path()).unwrap();
        store
            .import_legacy(pairs(&[("tetris_highscore_v1", "abc"), ("wordle_stats_v1", "null")]))
            .unwrap();
        assert!(store.stats_for("stackfall").is_empty());
        assert!(store.stats_for("wordhunch").is_empty());
    }

    /// Values shaped as the old stores saved them (PARITY.md).
    fn seven_games() -> BTreeMap<String, String> {
        pairs(&[
            (
                "connect4_scores",
                r#"{"ai":{"Red":4,"Yellow":6},"multiplayer":{"Red":2,"Yellow":1}}"#,
            ),
            ("checkers_scores", r#"{"red":3,"black":5}"#),
            ("dotsboxes_scores", r#"{"blue":7,"red":2}"#),
            ("memory_best_scores", r#"{"easy":14,"medium":0,"hard":31}"#),
            (
                "sudoku_scores_v1",
                r#"{"easy":{"best":312,"games":4,"wins":4},"medium":{"best":0,"games":0,"wins":0},"hard":{"best":905,"games":1,"wins":1},"expert":{"best":0,"games":0,"wins":0}}"#,
            ),
            (
                "minesweeper_stats_v1",
                r#"{"easy":{"played":9,"won":5,"bestTime":41},"medium":{"played":2,"won":0,"bestTime":null},"hard":{"played":0,"won":0,"bestTime":null}}"#,
            ),
            ("word-search-stats", r#"{"gamesPlayed":3,"gamesWon":3,"bestTime":95}"#),
        ])
    }

    #[test]
    fn imports_the_seven_ported_games() {
        let dir = tempfile::tempdir().unwrap();
        let store = Store::open(dir.path()).unwrap();
        assert_eq!(store.import_legacy(seven_games()).unwrap(), 7);

        let wl = |game, bucket| {
            let s = store.stat(game, bucket);
            (s.played, s.won, s.lost)
        };
        assert_eq!(wl("fourinarow", "ai:medium"), (10, 4, 6));
        assert_eq!(wl("fourinarow", "local"), (3, 2, 1));
        assert_eq!(wl("checkers", "local"), (8, 3, 5));
        assert_eq!(wl("dotsboxes", "ai:medium"), (9, 7, 2));

        assert_eq!(store.stat("memory", "easy").fewest_moves, Some(14));
        assert_eq!(store.stat("memory", "hard").fewest_moves, Some(31));
        assert!(!store.stats_for("memory").contains_key("medium"), "0 means not set");

        let easy = store.stat("sudoku", "easy");
        assert_eq!((easy.played, easy.won, easy.best_time_ms), (4, 4, Some(312_000)));
        assert_eq!(store.stat("sudoku", "hard").best_time_ms, Some(905_000));
        assert!(!store.stats_for("sudoku").contains_key("medium"), "unplayed levels add nothing");

        let mines = store.stat("minesweeper", "easy");
        assert_eq!((mines.played, mines.won, mines.lost), (9, 5, 4));
        assert_eq!(mines.best_time_ms, Some(41_000));
        let medium = store.stat("minesweeper", "medium");
        assert_eq!((medium.played, medium.lost, medium.best_time_ms), (2, 2, None));

        let words = store.stat("wordsearch", "easy");
        assert_eq!((words.played, words.won, words.best_time_ms), (3, 3, Some(95_000)));
    }

    #[test]
    fn pending_conversions_run_when_the_store_opens() {
        // A save file from a build that only knew Tic Tac Toe: the other
        // games' keys were kept but not converted yet.
        let dir = tempfile::tempdir().unwrap();
        let mut legacy = seven_games();
        legacy.insert(
            "tic_tac_toe_scores".into(),
            r#"{"single":{"X":1,"O":0},"multi":{"X":0,"O":0}}"#.into(),
        );
        let save = serde_json::json!({
            "version": 1,
            "stats": { "tictactoe": { "ai:hard": { "played": 1, "won": 1 } } },
            "legacy": legacy,
            "legacy_converted": ["tic_tac_toe_scores"],
        });
        std::fs::write(dir.path().join("gamevault.json"), save.to_string()).unwrap();

        let store = Store::open(dir.path()).unwrap();
        assert_eq!(store.stat("checkers", "local").played, 8);
        assert_eq!(store.stat("sudoku", "easy").best_time_ms, Some(312_000));
        assert_eq!(store.stat("tictactoe", "ai:hard").won, 1, "not converted twice");

        // Saved straight away, and never converted again.
        drop(store);
        let store = Store::open(dir.path()).unwrap();
        assert_eq!(store.stat("checkers", "local").played, 8);
        assert_eq!(store.stat("fourinarow", "ai:medium").won, 4);
    }

    #[test]
    fn legacy_bests_merge_with_existing_stats() {
        let dir = tempfile::tempdir().unwrap();
        let store = Store::open(dir.path()).unwrap();
        store.update_stat("sudoku", "easy", |s| s.offer_time(200_000)).unwrap();
        store.update_stat("memory", "easy", |s| s.offer_moves(20)).unwrap();
        store
            .import_legacy(pairs(&[
                ("sudoku_scores_v1", r#"{"easy":{"best":312.0,"games":2,"wins":2}}"#),
                ("memory_best_scores", r#"{"easy":14}"#),
                // Fewer games than wins (old counting): played is raised to match.
                ("minesweeper_stats_v1", r#"{"easy":{"played":1,"won":3,"bestTime":-5}}"#),
            ]))
            .unwrap();
        let sudoku = store.stat("sudoku", "easy");
        assert_eq!(
            (sudoku.played, sudoku.best_time_ms),
            (2, Some(200_000)),
            "keeps the better time"
        );
        assert_eq!(store.stat("memory", "easy").fewest_moves, Some(14));
        let mines = store.stat("minesweeper", "easy");
        assert_eq!((mines.played, mines.won, mines.lost, mines.best_time_ms), (3, 3, 0, None));
    }

    #[test]
    fn bad_values_are_skipped() {
        let dir = tempfile::tempdir().unwrap();
        let store = Store::open(dir.path()).unwrap();
        store
            .import_legacy(pairs(&[
                ("tic_tac_toe_scores", "garbage"),
                ("tic_tac_toe_sound", "maybe"),
                ("connect4_scores", "[1,2]"),
                ("sudoku_scores_v1", r#"{"easy":"fast"}"#),
                ("word-search-stats", "null"),
            ]))
            .unwrap();
        assert!(store.stats_for("tictactoe").is_empty());
        assert!(store.stats_for("fourinarow").is_empty());
        assert!(store.stats_for("sudoku").is_empty());
        assert!(store.stats_for("wordsearch").is_empty());
        assert!(store.settings().sound);
    }
}
