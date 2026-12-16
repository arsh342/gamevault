//! Word Search. See PARITY.md §12.
//!
//! # Board
//! | Difficulty | Grid | Words | Word length | Directions |
//! |---|---|---|---|---|
//! | Easy | 8 × 8 | 5 | 3–6 | forward only: →, ↓, ↘, ↗ |
//! | Medium | 10 × 10 | 7 | 4–8 | all 8 |
//! | Hard | 12 × 12 | 9 | 5–11 | all 8 |
//!
//! Easy only uses directions that read left to right or top to bottom, so no
//! word appears backwards. Words come from a themed list ([`Theme`]); the
//! theme is chosen by the caller or by the seed.
//!
//! # Generation
//! Every selected word is placed (the old app silently dropped words that
//! didn't fit). Words go in longest first, each at a random spot among all
//! the spots where it fits (crossing other words on matching letters is
//! allowed). If a word has nowhere to go, the attempt restarts with a fresh
//! word choice and an empty grid. After a bounded number of attempts a simple
//! layout that always fits is used: one word per row, left to right. No chosen
//! word is part of another chosen word (forwards or backwards). Empty cells
//! get random letters A–Z.
//!
//! # Selection
//! [`WordSearch::select`] takes the first and last cell of a drag. Any
//! straight line (horizontal, vertical or 45° diagonal) is accepted, in either
//! direction. If its letters spell a word still to find, that word is marked
//! found with the selected cells. Single cells and lines that don't spell a
//! word just return [`Selection::NotAWord`]; the core keeps no half-finished
//! selection state, so nothing can get stuck (the old app could).

use crate::puzzle::{
    GridSize, PuzzleDifficulty, PuzzleResult, PuzzleStatus, PuzzleTimer, straight_line,
};
use crate::rng::{GameRng, seeded};
use rand::RngExt;
use rand::seq::SliceRandom;
use serde::{Deserialize, Serialize};

/// A grid cell as `(row, col)`.
pub type Pos = (u8, u8);

/// Word lists, all uppercase A–Z and family friendly.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub enum Theme {
    Animals,
    Food,
    Space,
    Sports,
    Nature,
    Ocean,
    Weather,
    Music,
}

impl Theme {
    pub const ALL: [Theme; 8] = [
        Theme::Animals,
        Theme::Food,
        Theme::Space,
        Theme::Sports,
        Theme::Nature,
        Theme::Ocean,
        Theme::Weather,
        Theme::Music,
    ];

    /// Stable id for saving and for the UI to look up a localized title.
    pub fn id(self) -> &'static str {
        match self {
            Theme::Animals => "animals",
            Theme::Food => "food",
            Theme::Space => "space",
            Theme::Sports => "sports",
            Theme::Nature => "nature",
            Theme::Ocean => "ocean",
            Theme::Weather => "weather",
            Theme::Music => "music",
        }
    }

    pub fn words(self) -> &'static [&'static str] {
        match self {
            Theme::Animals => ANIMALS,
            Theme::Food => FOOD,
            Theme::Space => SPACE,
            Theme::Sports => SPORTS,
            Theme::Nature => NATURE,
            Theme::Ocean => OCEAN,
            Theme::Weather => WEATHER,
            Theme::Music => MUSIC,
        }
    }
}

const ANIMALS: &[&str] = &[
    "CAT",
    "DOG",
    "COW",
    "PIG",
    "FOX",
    "OWL",
    "BEAR",
    "LION",
    "WOLF",
    "DEER",
    "FROG",
    "GOAT",
    "HORSE",
    "TIGER",
    "ZEBRA",
    "CAMEL",
    "OTTER",
    "PANDA",
    "RABBIT",
    "MONKEY",
    "BEAVER",
    "DONKEY",
    "GIRAFFE",
    "HAMSTER",
    "PENGUIN",
    "LEOPARD",
    "CHEETAH",
    "KANGAROO",
    "ELEPHANT",
    "HEDGEHOG",
    "TORTOISE",
    "SQUIRREL",
    "CROCODILE",
    "ARMADILLO",
    "PORCUPINE",
    "CHIMPANZEE",
    "RHINOCEROS",
];

const FOOD: &[&str] = &[
    "PIE",
    "JAM",
    "EGG",
    "TEA",
    "BUN",
    "RICE",
    "CAKE",
    "SOUP",
    "BREAD",
    "PASTA",
    "PIZZA",
    "HONEY",
    "MANGO",
    "APPLE",
    "LEMON",
    "BANANA",
    "CARROT",
    "CHEESE",
    "COOKIE",
    "BUTTER",
    "NOODLES",
    "PANCAKE",
    "POPCORN",
    "AVOCADO",
    "PRETZEL",
    "SANDWICH",
    "BROCCOLI",
    "DUMPLING",
    "CUCUMBER",
    "BLUEBERRY",
    "CHOCOLATE",
    "PINEAPPLE",
    "SPAGHETTI",
    "STRAWBERRY",
    "WATERMELON",
];

const SPACE: &[&str] = &[
    "SUN",
    "RAY",
    "MOON",
    "STAR",
    "MARS",
    "AXIS",
    "ORBIT",
    "COMET",
    "VENUS",
    "EARTH",
    "PLUTO",
    "LUNAR",
    "SOLAR",
    "SATURN",
    "PLANET",
    "ROCKET",
    "GALAXY",
    "METEOR",
    "NEBULA",
    "COSMOS",
    "URANUS",
    "LAUNCH",
    "CRATER",
    "JUPITER",
    "MERCURY",
    "NEPTUNE",
    "ECLIPSE",
    "GRAVITY",
    "ASTEROID",
    "UNIVERSE",
    "TELESCOPE",
    "ASTRONAUT",
    "SATELLITE",
    "SPACESHIP",
];

const SPORTS: &[&str] = &[
    "SKI",
    "RUN",
    "NET",
    "BAT",
    "GOLF",
    "POLO",
    "JUDO",
    "SWIM",
    "TEAM",
    "GOAL",
    "PUCK",
    "BALL",
    "RUGBY",
    "RELAY",
    "KARATE",
    "TENNIS",
    "SOCCER",
    "HOCKEY",
    "BOXING",
    "ROWING",
    "DIVING",
    "SPRINT",
    "SLALOM",
    "CRICKET",
    "ARCHERY",
    "CYCLING",
    "FENCING",
    "SURFING",
    "SKATING",
    "SAILING",
    "BOWLING",
    "BASEBALL",
    "FOOTBALL",
    "MARATHON",
    "BADMINTON",
    "VOLLEYBALL",
    "BASKETBALL",
    "GYMNASTICS",
];

const NATURE: &[&str] = &[
    "OAK",
    "ELM",
    "BUD",
    "TREE",
    "LEAF",
    "ROSE",
    "MOSS",
    "FERN",
    "POND",
    "HILL",
    "LAKE",
    "RIVER",
    "DAISY",
    "TULIP",
    "ACORN",
    "BIRCH",
    "FOREST",
    "MEADOW",
    "VALLEY",
    "CANYON",
    "FLOWER",
    "CLOVER",
    "BRANCH",
    "PEBBLE",
    "SUNSET",
    "WILLOW",
    "BLOSSOM",
    "RAINBOW",
    "GLACIER",
    "VOLCANO",
    "MOUNTAIN",
    "MUSHROOM",
    "WATERFALL",
    "SUNFLOWER",
    "BUTTERFLY",
    "WILDFLOWER",
];

const OCEAN: &[&str] = &[
    "SEA",
    "BAY",
    "EEL",
    "COD",
    "REEF",
    "WAVE",
    "TIDE",
    "CRAB",
    "FISH",
    "SEAL",
    "SURF",
    "SAND",
    "SHELL",
    "CORAL",
    "SHARK",
    "WHALE",
    "SQUID",
    "OYSTER",
    "ANCHOR",
    "HARBOR",
    "ISLAND",
    "LAGOON",
    "TURTLE",
    "LOBSTER",
    "DOLPHIN",
    "OCTOPUS",
    "SEAWEED",
    "PELICAN",
    "CURRENT",
    "SNORKEL",
    "STARFISH",
    "SEAHORSE",
    "JELLYFISH",
    "SUBMARINE",
    "LIGHTHOUSE",
];

const WEATHER: &[&str] = &[
    "FOG",
    "DEW",
    "ICE",
    "SNOW",
    "RAIN",
    "HAIL",
    "WIND",
    "MIST",
    "GALE",
    "WARM",
    "COLD",
    "STORM",
    "CLOUD",
    "FROST",
    "SLEET",
    "SUNNY",
    "CHILLY",
    "BREEZE",
    "SHOWER",
    "PUDDLE",
    "ICICLE",
    "THUNDER",
    "DRIZZLE",
    "TORNADO",
    "MONSOON",
    "CLIMATE",
    "RAINBOW",
    "BLIZZARD",
    "UMBRELLA",
    "FORECAST",
    "HUMIDITY",
    "LIGHTNING",
    "HURRICANE",
    "SNOWFLAKE",
    "TEMPERATURE",
];

const MUSIC: &[&str] = &[
    "DRUM",
    "HARP",
    "TUBA",
    "OBOE",
    "SONG",
    "BAND",
    "TUNE",
    "NOTE",
    "BASS",
    "FLUTE",
    "PIANO",
    "CELLO",
    "BANJO",
    "CHOIR",
    "TEMPO",
    "RHYTHM",
    "GUITAR",
    "VIOLIN",
    "MELODY",
    "LYRICS",
    "CHORUS",
    "TRUMPET",
    "HARMONY",
    "CONCERT",
    "UKULELE",
    "CLARINET",
    "TROMBONE",
    "KEYBOARD",
    "SAXOPHONE",
    "ORCHESTRA",
    "XYLOPHONE",
    "ACCORDION",
    "TAMBOURINE",
];

/// Easy's directions: right, down-right, down, up-right.
const FORWARD: [(i8, i8); 4] = [(0, 1), (1, 1), (1, 0), (-1, 1)];

/// Random layouts tried before the one-word-per-row fallback.
const MAX_ATTEMPTS: u32 = 200;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct WordSearchConfig {
    difficulty: PuzzleDifficulty,
    theme: Option<Theme>,
}

impl WordSearchConfig {
    /// Easy, Medium or Hard. `theme: None` lets the seed pick one.
    pub fn new(
        difficulty: PuzzleDifficulty,
        theme: Option<Theme>,
    ) -> Result<Self, WordSearchError> {
        match difficulty {
            PuzzleDifficulty::Easy | PuzzleDifficulty::Medium | PuzzleDifficulty::Hard => {
                Ok(Self { difficulty, theme })
            }
            _ => Err(WordSearchError::UnsupportedDifficulty),
        }
    }

    pub fn difficulty(&self) -> PuzzleDifficulty {
        self.difficulty
    }

    pub fn theme(&self) -> Option<Theme> {
        self.theme
    }

    /// Grid side: 8, 10 or 12.
    pub fn side(&self) -> u8 {
        match self.difficulty {
            PuzzleDifficulty::Easy => 8,
            PuzzleDifficulty::Medium => 10,
            _ => 12,
        }
    }

    /// Words to find: 5, 7 or 9.
    pub fn word_count(&self) -> usize {
        match self.difficulty {
            PuzzleDifficulty::Easy => 5,
            PuzzleDifficulty::Medium => 7,
            _ => 9,
        }
    }

    /// Allowed word lengths.
    pub fn word_lengths(&self) -> std::ops::RangeInclusive<usize> {
        match self.difficulty {
            PuzzleDifficulty::Easy => 3..=6,
            PuzzleDifficulty::Medium => 4..=8,
            _ => 5..=11,
        }
    }

    fn directions(&self) -> &'static [(i8, i8)] {
        if self.difficulty == PuzzleDifficulty::Easy {
            &FORWARD
        } else {
            &crate::puzzle::DIRECTIONS_8
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum WordSearchError {
    UnsupportedDifficulty,
    GameOver,
    /// The game is paused; call [`WordSearch::resume`] first.
    Paused,
    OutOfBounds,
    /// The two cells aren't on one horizontal, vertical or diagonal line.
    NotStraight,
}

/// What a selection did.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Selection {
    /// Found the word at this index of [`WordSearch::words`].
    Found(usize),
    /// Found the last word: the puzzle is solved.
    Solved(usize),
    /// Spells a word that was already found.
    AlreadyFound(usize),
    /// Not a word on the list (including single cells).
    NotAWord,
}

/// A word to find. `found` holds the selected cells (first and last) once found.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct WordEntry {
    pub word: &'static str,
    pub found: Option<(Pos, Pos)>,
}

#[derive(Clone, Debug)]
pub struct WordSearch {
    config: WordSearchConfig,
    theme: Theme,
    size: GridSize,
    letters: Vec<u8>,
    words: Vec<WordEntry>,
    /// Where each word was placed, as (first cell, last cell).
    placements: Vec<(Pos, Pos)>,
    status: PuzzleStatus,
    timer: PuzzleTimer,
    moves: u32,
    result: Option<PuzzleResult>,
}

impl WordSearch {
    /// Builds a puzzle. The same config and seed always give the same puzzle.
    pub fn new(config: WordSearchConfig, seed: u64) -> Self {
        let mut rng = seeded(seed);
        let theme =
            config.theme.unwrap_or_else(|| Theme::ALL[rng.random_range(0..Theme::ALL.len())]);
        let side = config.side();
        let size = GridSize::new(side, side);
        let (mut grid, placed) = (0..MAX_ATTEMPTS)
            .find_map(|_| try_layout(&config, theme, size, &mut rng))
            .unwrap_or_else(|| row_layout(&config, theme, size, &mut rng));
        for cell in grid.iter_mut().filter(|c| **c == 0) {
            *cell = b'A' + rng.random_range(0..26u8);
        }
        Self {
            config,
            theme,
            size,
            letters: grid,
            words: placed.iter().map(|&(word, _, _)| WordEntry { word, found: None }).collect(),
            placements: placed.iter().map(|&(_, a, b)| (a, b)).collect(),
            status: PuzzleStatus::Ready,
            timer: PuzzleTimer::new(),
            moves: 0,
            result: None,
        }
    }

    // ----- Read access for the UI -----

    pub fn config(&self) -> &WordSearchConfig {
        &self.config
    }

    pub fn theme(&self) -> Theme {
        self.theme
    }

    pub fn size(&self) -> GridSize {
        self.size
    }

    /// The letter at `(row, col)`, as an uppercase ASCII byte; out-of-range
    /// coordinates read as 0.
    pub fn letter(&self, row: u8, col: u8) -> u8 {
        if !self.size.contains(row, col) {
            return 0;
        }
        let Some(i) = usize::from(row)
            .checked_mul(usize::from(self.size.cols))
            .and_then(|r| r.checked_add(usize::from(col)))
        else {
            return 0;
        };
        self.letters.get(i).copied().unwrap_or(0)
    }

    /// Every letter, row by row, as uppercase ASCII.
    pub fn letters(&self) -> &[u8] {
        &self.letters
    }

    /// The words to find, in the order to list them (alphabetical), with
    /// the found ones' cells for highlighting.
    pub fn words(&self) -> &[WordEntry] {
        &self.words
    }

    pub fn found_count(&self) -> usize {
        self.words.iter().filter(|w| w.found.is_some()).count()
    }

    /// Where a word was hidden (first and last cell). For revealing the
    /// answers when the player gives up; not needed to play.
    pub fn placement(&self, word_index: usize) -> Option<(Pos, Pos)> {
        self.placements.get(word_index).copied()
    }

    pub fn status(&self) -> PuzzleStatus {
        self.status
    }

    /// Selections tried so far.
    pub fn moves(&self) -> u32 {
        self.moves
    }

    /// Set when every word is found. Abandoned games have no result.
    pub fn result(&self) -> Option<PuzzleResult> {
        self.result
    }

    // ----- Time -----

    /// Starts the timer (otherwise the first selection starts it).
    pub fn start(&mut self, now_ms: u64) {
        if self.status == PuzzleStatus::Ready {
            self.status = PuzzleStatus::Playing;
            self.timer.start(now_ms);
        }
    }

    /// Pauses the timer; selections are refused until [`WordSearch::resume`].
    pub fn pause(&mut self, now_ms: u64) {
        if !self.status.is_over() {
            self.timer.pause(now_ms);
        }
    }

    pub fn resume(&mut self, now_ms: u64) {
        self.timer.resume(now_ms);
    }

    pub fn is_paused(&self) -> bool {
        self.timer.is_paused()
    }

    pub fn elapsed_ms(&self, now_ms: u64) -> u64 {
        self.timer.elapsed_ms(now_ms)
    }

    // ----- Actions -----

    /// Checks the straight line from `start` to `end` (inclusive, either
    /// direction) against the words still to find.
    pub fn select(
        &mut self,
        start: Pos,
        end: Pos,
        now_ms: u64,
    ) -> Result<Selection, WordSearchError> {
        if self.status.is_over() {
            return Err(WordSearchError::GameOver);
        }
        if self.is_paused() {
            return Err(WordSearchError::Paused);
        }
        if !self.size.contains(start.0, start.1) || !self.size.contains(end.0, end.1) {
            return Err(WordSearchError::OutOfBounds);
        }
        let (dr, dc, len) = straight_line(start, end).ok_or(WordSearchError::NotStraight)?;
        self.start(now_ms);
        self.moves += 1;
        let line: Vec<u8> = (0..len as i16)
            .map(|k| {
                let r = (start.0 as i16 + dr as i16 * k) as u8;
                let c = (start.1 as i16 + dc as i16 * k) as u8;
                self.letter(r, c)
            })
            .collect();
        let spells = |w: &str| {
            w.len() == line.len()
                && (w.as_bytes() == line || w.bytes().rev().eq(line.iter().copied()))
        };
        let Some(index) = self.words.iter().position(|w| spells(w.word)) else {
            return Ok(Selection::NotAWord);
        };
        if self.words[index].found.is_some() {
            return Ok(Selection::AlreadyFound(index));
        }
        self.words[index].found = Some((start, end));
        if self.found_count() == self.words.len() {
            self.status = PuzzleStatus::Won;
            self.timer.stop(now_ms);
            self.result = Some(PuzzleResult {
                difficulty: self.config.difficulty,
                won: true,
                elapsed_ms: self.timer.elapsed_ms(now_ms),
                moves: self.moves,
                hints_used: 0,
                mistakes: 0,
            });
            return Ok(Selection::Solved(index));
        }
        Ok(Selection::Found(index))
    }
}

type Placed = Vec<(&'static str, Pos, Pos)>;

/// Picks `config.word_count()` words of allowed length from the theme, none
/// contained in another (forwards or backwards).
fn pick_words(config: &WordSearchConfig, theme: Theme, rng: &mut GameRng) -> Vec<&'static str> {
    let lengths = config.word_lengths();
    let mut pool: Vec<&'static str> =
        theme.words().iter().copied().filter(|w| lengths.contains(&w.len())).collect();
    pool.shuffle(rng);
    // Reverse-containment without allocating a reversed String per comparison.
    fn contains_rev(haystack: &str, needle: &str) -> bool {
        let (h, n) = (haystack.as_bytes(), needle.as_bytes());
        !n.is_empty()
            && n.len() <= h.len()
            && h.windows(n.len()).any(|w| w.iter().rev().eq(n.iter()))
    }
    let contains = |a: &str, b: &str| a.contains(b) || contains_rev(a, b);
    let mut picked: Vec<&'static str> = Vec::with_capacity(config.word_count());
    for &w in &pool {
        if picked.len() == config.word_count() {
            break;
        }
        if picked.iter().all(|p| !contains(p, w) && !contains(w, p)) {
            picked.push(w);
        }
    }
    if picked.len() < config.word_count() {
        // Thin pool: relax containment rather than panicking generation.
        for &w in &pool {
            if picked.len() == config.word_count() {
                break;
            }
            if !picked.contains(&w) {
                picked.push(w);
            }
        }
    }
    picked
}

fn finish_placed(mut placed: Placed) -> Placed {
    placed.sort_by_key(|&(w, _, _)| w);
    placed
}

/// One random layout attempt; `None` if some word had nowhere to go.
fn try_layout(
    config: &WordSearchConfig,
    theme: Theme,
    size: GridSize,
    rng: &mut GameRng,
) -> Option<(Vec<u8>, Placed)> {
    let mut words = pick_words(config, theme, rng);
    words.sort_by_key(|w| std::cmp::Reverse(w.len()));
    let mut grid = vec![0u8; size.len()];
    let mut placed = Vec::with_capacity(words.len());
    for word in words {
        let bytes = word.as_bytes();
        let mut spots: Vec<(Pos, (i8, i8))> = Vec::new();
        for r in 0..size.rows {
            for c in 0..size.cols {
                for &(dr, dc) in config.directions() {
                    if fits(&grid, size, bytes, (r, c), (dr, dc)) {
                        spots.push(((r, c), (dr, dc)));
                    }
                }
            }
        }
        if spots.is_empty() {
            return None;
        }
        let ((r, c), (dr, dc)) = spots[rng.random_range(0..spots.len())];
        let end = write(&mut grid, size, bytes, (r, c), (dr, dc));
        placed.push((word, (r, c), end));
    }
    Some((grid, finish_placed(placed)))
}

/// Can `word` go at `start` heading `dir`, crossing only matching letters?
fn fits(grid: &[u8], size: GridSize, word: &[u8], start: Pos, dir: (i8, i8)) -> bool {
    let mut pos = start;
    for (k, &ch) in word.iter().enumerate() {
        if k > 0 {
            match size.step(pos.0, pos.1, dir.0, dir.1) {
                Some(p) => pos = p,
                None => return false,
            }
        }
        let cell = grid[size.index(pos.0, pos.1)];
        if cell != 0 && cell != ch {
            return false;
        }
    }
    true
}

/// Writes `word` and returns its last cell. The caller checked it fits.
fn write(grid: &mut [u8], size: GridSize, word: &[u8], start: Pos, dir: (i8, i8)) -> Pos {
    let mut pos = start;
    for (k, &ch) in word.iter().enumerate() {
        if k > 0 {
            pos = size.step(pos.0, pos.1, dir.0, dir.1).expect("word fits");
        }
        grid[size.index(pos.0, pos.1)] = ch;
    }
    pos
}

/// Fallback that always fits: one word per row, left to right, at a random
/// column. Every difficulty has more rows than words and longer rows than words.
fn row_layout(
    config: &WordSearchConfig,
    theme: Theme,
    size: GridSize,
    rng: &mut GameRng,
) -> (Vec<u8>, Placed) {
    let words = pick_words(config, theme, rng);
    let mut rows: Vec<u8> = (0..size.rows).collect();
    rows.shuffle(rng);
    let mut grid = vec![0u8; size.len()];
    let mut placed = Vec::with_capacity(words.len());
    for (word, &row) in words.iter().zip(&rows) {
        let col = rng.random_range(0..=(size.cols as usize - word.len())) as u8;
        let end = write(&mut grid, size, word.as_bytes(), (row, col), (0, 1));
        placed.push((*word, (row, col), end));
    }
    (grid, finish_placed(placed))
}

#[cfg(test)]
mod tests {
    use super::*;
    use proptest::prelude::*;

    const LEVELS: [PuzzleDifficulty; 3] =
        [PuzzleDifficulty::Easy, PuzzleDifficulty::Medium, PuzzleDifficulty::Hard];

    fn game(d: PuzzleDifficulty, seed: u64) -> WordSearch {
        WordSearch::new(WordSearchConfig::new(d, None).unwrap(), seed)
    }

    /// The letters along a line, as a string.
    fn read(g: &WordSearch, start: Pos, end: Pos) -> String {
        let (dr, dc, len) = straight_line(start, end).unwrap();
        (0..len as i16)
            .map(|k| {
                g.letter(
                    (start.0 as i16 + dr as i16 * k) as u8,
                    (start.1 as i16 + dc as i16 * k) as u8,
                ) as char
            })
            .collect()
    }

    #[test]
    fn word_lists_are_clean_and_big_enough() {
        for theme in Theme::ALL {
            let words = theme.words();
            for w in words {
                assert!(w.bytes().all(|b| b.is_ascii_uppercase()), "{w}");
                assert!(w.len() >= 3 && w.len() <= 12, "{w}");
            }
            let mut unique = words.to_vec();
            unique.sort_unstable();
            unique.dedup();
            assert_eq!(unique.len(), words.len(), "{theme:?} has duplicates");
            for d in LEVELS {
                let cfg = WordSearchConfig::new(d, Some(theme)).unwrap();
                let n = words.iter().filter(|w| cfg.word_lengths().contains(&w.len())).count();
                assert!(n >= 2 * cfg.word_count(), "{theme:?} {d:?}: only {n} words");
                assert!(*cfg.word_lengths().end() < cfg.side() as usize);
            }
        }
    }

    #[test]
    fn sizes_and_word_counts_match_the_old_app() {
        for (d, side, count) in [
            (PuzzleDifficulty::Easy, 8, 5),
            (PuzzleDifficulty::Medium, 10, 7),
            (PuzzleDifficulty::Hard, 12, 9),
        ] {
            let g = game(d, 1);
            assert_eq!((g.size().rows, g.size().cols), (side, side));
            assert_eq!(g.words().len(), count);
            assert!(g.letters().iter().all(|b| b.is_ascii_uppercase()));
        }
        assert_eq!(
            WordSearchConfig::new(PuzzleDifficulty::Expert, None),
            Err(WordSearchError::UnsupportedDifficulty)
        );
    }

    /// BUG (PARITY §12): words that didn't fit were silently dropped.
    #[test]
    fn every_word_is_placed_even_by_the_fallback() {
        for d in LEVELS {
            let cfg = WordSearchConfig::new(d, Some(Theme::Space)).unwrap();
            let size = GridSize::new(cfg.side(), cfg.side());
            let (grid, placed) = row_layout(&cfg, Theme::Space, size, &mut seeded(3));
            assert_eq!(placed.len(), cfg.word_count());
            for (word, start, end) in placed {
                let (dr, dc, len) = straight_line(start, end).unwrap();
                assert_eq!(len, word.len());
                for (k, ch) in word.bytes().enumerate() {
                    let r = (start.0 as i16 + dr as i16 * k as i16) as u8;
                    let c = (start.1 as i16 + dc as i16 * k as i16) as u8;
                    assert_eq!(grid[size.index(r, c)], ch);
                }
            }
        }
    }

    #[test]
    fn easy_words_only_read_forwards() {
        for seed in 0..30 {
            let g = game(PuzzleDifficulty::Easy, seed);
            for i in 0..g.words().len() {
                let (start, end) = g.placement(i).unwrap();
                let (dr, dc, _) = straight_line(start, end).unwrap();
                assert!(FORWARD.contains(&(dr, dc)), "{dr},{dc}");
            }
        }
    }

    #[test]
    fn hard_uses_backward_directions() {
        let backwards = (0..20).any(|seed| {
            let g = game(PuzzleDifficulty::Hard, seed);
            (0..g.words().len()).any(|i| {
                let (s, e) = g.placement(i).unwrap();
                !FORWARD.contains(&{
                    let (dr, dc, _) = straight_line(s, e).unwrap();
                    (dr, dc)
                })
            })
        });
        assert!(backwards);
    }

    #[test]
    fn theme_comes_from_config_or_seed() {
        let g = WordSearch::new(
            WordSearchConfig::new(PuzzleDifficulty::Medium, Some(Theme::Ocean)).unwrap(),
            4,
        );
        assert_eq!(g.theme(), Theme::Ocean);
        assert!(g.words().iter().all(|w| OCEAN.contains(&w.word)));
        let themes: std::collections::HashSet<Theme> =
            (0..40).map(|s| game(PuzzleDifficulty::Easy, s).theme()).collect();
        assert!(themes.len() > 3);
        assert_eq!(
            game(PuzzleDifficulty::Hard, 8).letters(),
            game(PuzzleDifficulty::Hard, 8).letters()
        );
    }

    #[test]
    fn no_word_contains_another() {
        for seed in 0..30 {
            let g = game(PuzzleDifficulty::Medium, seed);
            for a in g.words() {
                for b in g.words() {
                    if a.word != b.word {
                        let rev: String = b.word.chars().rev().collect();
                        assert!(!a.word.contains(b.word) && !a.word.contains(&rev));
                    }
                }
            }
        }
    }

    #[test]
    fn selecting_a_word_either_way_finds_it() {
        let mut g = game(PuzzleDifficulty::Hard, 2);
        let (s, e) = g.placement(0).unwrap();
        assert_eq!(g.select(e, s, 1_000), Ok(Selection::Found(0)), "backwards selection counts");
        assert_eq!(g.words()[0].found, Some((e, s)));
        assert_eq!(g.select(s, e, 1_000), Ok(Selection::AlreadyFound(0)));
        assert_eq!(g.found_count(), 1);
    }

    /// BUG (PARITY §12): selecting a single cell could leave the selection stuck.
    #[test]
    fn single_cell_and_wrong_selections_dont_get_stuck() {
        let mut g = game(PuzzleDifficulty::Easy, 2);
        assert_eq!(g.select((0, 0), (0, 0), 0), Ok(Selection::NotAWord));
        assert_eq!(g.select((0, 0), (1, 2), 0), Err(WordSearchError::NotStraight));
        assert_eq!(g.select((0, 0), (8, 0), 0), Err(WordSearchError::OutOfBounds));
        // The next real selection works.
        let (s, e) = g.placement(1).unwrap();
        assert_eq!(g.select(s, e, 0), Ok(Selection::Found(1)));
    }

    #[test]
    fn finding_every_word_wins_with_a_result() {
        let mut g = game(PuzzleDifficulty::Medium, 6);
        g.start(1_000);
        g.select((0, 0), (0, 0), 2_000).unwrap();
        let n = g.words().len();
        for i in 0..n {
            let (s, e) = g.placement(i).unwrap();
            let out = g.select(s, e, 41_000).unwrap();
            assert_eq!(out, if i + 1 == n { Selection::Solved(i) } else { Selection::Found(i) });
        }
        assert_eq!(g.status(), PuzzleStatus::Won);
        let r = g.result().unwrap();
        assert!(r.won);
        assert_eq!(r.elapsed_ms, 40_000);
        assert_eq!(r.moves, n as u32 + 1);
        assert_eq!(r.difficulty, PuzzleDifficulty::Medium, "best time is tracked per difficulty");
        assert_eq!(g.select((0, 0), (0, 0), 50_000), Err(WordSearchError::GameOver));
    }

    #[test]
    fn unfinished_games_have_no_result() {
        let mut g = game(PuzzleDifficulty::Easy, 6);
        let (s, e) = g.placement(0).unwrap();
        g.select(s, e, 0).unwrap();
        assert_eq!(g.result(), None);
    }

    #[test]
    fn pause_blocks_selection_and_time() {
        let mut g = game(PuzzleDifficulty::Easy, 6);
        g.start(0);
        g.pause(1_000);
        assert_eq!(g.select((0, 0), (0, 0), 1_000), Err(WordSearchError::Paused));
        g.resume(5_000);
        assert_eq!(g.elapsed_ms(6_000), 2_000);
    }

    #[test]
    fn words_are_listed_alphabetically() {
        let g = game(PuzzleDifficulty::Hard, 11);
        let words: Vec<&str> = g.words().iter().map(|w| w.word).collect();
        let mut sorted = words.clone();
        sorted.sort_unstable();
        assert_eq!(words, sorted);
    }

    #[test]
    fn letter_out_of_range_is_zero_not_a_panic() {
        let g = game(PuzzleDifficulty::Easy, 0);
        let side = g.size().rows;
        assert_eq!(g.letter(0, side), 0);
        assert_eq!(g.letter(side, 0), 0);
        assert_eq!(g.letter(side, side), 0);
        assert_eq!(g.letter(u8::MAX, 0), 0);
        assert_eq!(g.letter(0, u8::MAX), 0);
        assert_eq!(g.letter(u8::MAX, u8::MAX), 0);
        // In-range letters are unchanged.
        assert_eq!(g.letter(0, 0), g.letters()[0]);
        assert_eq!(g.letter(side - 1, side - 1), g.letters()[g.letters().len() - 1]);
    }

    proptest! {
        #![proptest_config(ProptestConfig::with_cases(128))]

        #[test]
        fn prop_every_word_is_at_its_reported_position(seed: u64, level in 0usize..3, theme in 0usize..8) {
            let cfg = WordSearchConfig::new(LEVELS[level], Some(Theme::ALL[theme])).unwrap();
            let mut g = WordSearch::new(cfg, seed);
            prop_assert_eq!(g.words().len(), cfg.word_count());
            for i in 0..g.words().len() {
                let (s, e) = g.placement(i).unwrap();
                let word = g.words()[i].word;
                prop_assert!(cfg.word_lengths().contains(&word.len()));
                prop_assert_eq!(read(&g, s, e), word);
            }
            for i in 0..g.words().len() {
                let (s, e) = g.placement(i).unwrap();
                let out = g.select(s, e, 0).unwrap();
                prop_assert!(matches!(out, Selection::Found(_) | Selection::Solved(_)));
            }
            prop_assert_eq!(g.status(), PuzzleStatus::Won);
        }
    }
}
