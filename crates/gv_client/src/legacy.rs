//! Converts data saved by the old React Native app (AsyncStorage keys, listed
//! in docs/rewrite/PARITY.md) into the new save format.
//!
//! The raw pairs are kept in the save file. Each converter runs once per key,
//! so converters for games ported in later milestones still find the old data.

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
            // A value we can't parse is skipped but still marked, so it isn't retried forever.
            convert(raw, settings, stats);
            converted.insert((*key).to_owned());
            count += 1;
        }
    }
    count
}

type Converter = fn(&str, &mut Settings, &mut Stats);

const CONVERTERS: &[(&str, Converter)] = &[
    ("@theme_mode", theme_mode),
    ("tic_tac_toe_sound", sound),
    ("tic_tac_toe_scores", tic_tac_toe_scores),
];

fn theme_mode(raw: &str, settings: &mut Settings, _: &mut Stats) {
    settings.theme = match raw.trim_matches('"') {
        "light" => ThemeMode::Light,
        "dark" => ThemeMode::Dark,
        _ => ThemeMode::System,
    };
}

fn sound(raw: &str, settings: &mut Settings, _: &mut Stats) {
    if let Ok(on) = serde_json::from_str::<bool>(raw) {
        settings.sound = on;
    }
}

fn line<'a>(stats: &'a mut Stats, game: &str, bucket: &str) -> &'a mut StatLine {
    stats.entry(game.into()).or_default().entry(bucket.into()).or_default()
}

/// `{single:{X,O}, multi:{X,O}}` (win counts).
///
/// The old app didn't save which symbol the player used or the difficulty.
/// X and Hard were the defaults, so single-player X wins count as the
/// player's wins against Hard. Draws were never counted.
fn tic_tac_toe_scores(raw: &str, _: &mut Settings, stats: &mut Stats) {
    #[derive(Deserialize)]
    struct Pair {
        #[serde(rename = "X", default)]
        x: u32,
        #[serde(rename = "O", default)]
        o: u32,
    }
    #[derive(Deserialize)]
    struct Scores {
        single: Pair,
        multi: Pair,
    }
    let Ok(s) = serde_json::from_str::<Scores>(raw) else { return };
    let ai = line(stats, "tictactoe", "ai:hard");
    ai.won += s.single.x;
    ai.lost += s.single.o;
    ai.played += s.single.x + s.single.o;
    let local = line(stats, "tictactoe", "local");
    local.won += s.multi.x;
    local.lost += s.multi.o;
    local.played += s.multi.x + s.multi.o;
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
        assert_eq!(store.import_legacy(old.clone()).unwrap(), 3);
        let ai = store.stat("tictactoe", "ai:hard");
        assert_eq!((ai.played, ai.won, ai.lost), (7, 5, 2));
        assert_eq!(store.stat("tictactoe", "local").lost, 3);
        assert!(!store.settings().sound);
        assert_eq!(store.settings().theme, ThemeMode::Dark);

        // A second import does nothing, so stats are never doubled.
        assert_eq!(store.import_legacy(old).unwrap(), 0);
        assert_eq!(store.stat("tictactoe", "ai:hard").won, 5);

        // The unconverted chess key is kept for when chess is ported, and
        // reopening doesn't convert anything twice.
        drop(store);
        let store = Store::open(dir.path()).unwrap();
        assert_eq!(store.stat("tictactoe", "ai:hard").won, 5);
        assert!(store.legacy_imported());
    }

    #[test]
    fn bad_values_are_skipped() {
        let dir = tempfile::tempdir().unwrap();
        let store = Store::open(dir.path()).unwrap();
        store
            .import_legacy(pairs(&[
                ("tic_tac_toe_scores", "garbage"),
                ("tic_tac_toe_sound", "maybe"),
            ]))
            .unwrap();
        assert!(store.stats_for("tictactoe").is_empty());
        assert!(store.settings().sound);
    }
}
