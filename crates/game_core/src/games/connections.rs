//! Connections (Word Groups): sort 16 words into 4 hidden groups of 4.
//!
//! # Rules
//! - One seat (solo). A puzzle is dealt from the embedded pool
//!   (`data/connections/connections_data.txt`, original puzzles): 16 words in 4
//!   categories of 4, shuffled into a fixed deal order at construction.
//! - Tap words to toggle-select them (at most four at once), then
//!   Submit. A correct submit solves that category; a wrong submit
//!   costs one mistake and keeps the selection so it can be adjusted.
//!   [`MAX_MISTAKES`] wrong submits loses; solving all four groups wins.
//! - Category names and groupings are the solution: they never appear
//!   in the board view until a group is solved or the game ends
//!   (Hangman answer-masking precedent). Shuffle is cosmetic and
//!   UI-side only, so it is not a core move.
//!
//! # Moves
//! [`ConnectionsMove::Toggle`] is code `position` (0..16, the word's
//! index in deal order), [`ConnectionsMove::Submit`] is code 16 and
//! [`ConnectionsMove::ClearSelection`] is code 17.
//!
//! # Dice and replay
//!
//! The puzzle pick and the deal shuffle happen only in
//! [`Connections::new`] and [`Rules::fresh_state`], from a SplitMix64
//! generator whose state is carried in the game state (like Hangman's
//! word pick), so a position plus its move log rebuilds byte-for-byte.
//! Play consumes no RNG. It is not `crate::rng::GameRng`, whose ChaCha8
//! mid-stream state cannot be carried in a single `u64`.

use std::collections::HashSet;
use std::sync::OnceLock;

use crate::rng::derive_seed;
use crate::rules::{Outcome, Rules, Seat};

/// Wrong submits that lose the game.
pub const MAX_MISTAKES: u8 = 4;

/// Words in a puzzle (4 groups of 4).
pub const WORD_COUNT: usize = 16;

/// Categories in a puzzle.
pub const GROUP_COUNT: usize = 4;

/// Words per category.
pub const WORDS_PER_GROUP: usize = 4;

/// `solved` sentinel for a word whose group the player has not solved.
pub const UNSOLVED: u8 = 255;

/// Move code: submit the selected four words.
pub const MOVE_SUBMIT: u8 = 16;

/// Move code: clear the current selection.
pub const MOVE_CLEAR: u8 = 17;

/// Fixed seed for [`Connections::default`]: games constructed without an
/// explicit seed (tests, defaults) still get a deterministic puzzle.
pub const DEFAULT_SEED: u64 = 0x9E37_79B9_7F4A_7C15;

const DATA: &str = include_str!("../../data/connections/connections_data.txt");

/// One category of a puzzle: its label plus its four solution words.
#[derive(Clone, Debug, PartialEq, Eq)]
struct CategoryDef {
    name: String,
    words: [String; WORDS_PER_GROUP],
}

/// One puzzle: four categories in solution order (group ids 0..4,
/// easiest first in the data file).
#[derive(Clone, Debug, PartialEq, Eq)]
struct PuzzleDef {
    categories: [CategoryDef; GROUP_COUNT],
}

impl PuzzleDef {
    /// The solution word at solution index `0..WORD_COUNT`
    /// (`group * WORDS_PER_GROUP + slot`).
    fn word(&self, solution_index: u8) -> &str {
        &self.categories[(solution_index as usize) / WORDS_PER_GROUP].words
            [(solution_index as usize) % WORDS_PER_GROUP]
    }
}

/// Whether `word` is a well-formed pool word: one uppercase token of
/// 2–24 bytes: A–Z, `'` or `-`, starting with a letter.
fn is_valid_word(word: &str) -> bool {
    (2..=24).contains(&word.len())
        && word.bytes().next().is_some_and(|b| b.is_ascii_uppercase())
        && word.bytes().all(|b| b.is_ascii_uppercase() || b == b'\'' || b == b'-')
}

/// Whether `label` is a well-formed category label: non-empty printable
/// ASCII of at most 48 bytes.
fn is_valid_label(label: &str) -> bool {
    !label.is_empty() && label.len() <= 48 && label.bytes().all(|b| (0x20..=0x7E).contains(&b))
}

/// Parse the embedded puzzle pool. See the header of
/// `data/connections/connections_data.txt` for the format. Malformed blocks (wrong
/// category/word counts, duplicate words or labels, invalid tokens)
/// are dropped whole, so a bad line can never deal a broken puzzle.
fn parse_puzzles(data: &str) -> Vec<PuzzleDef> {
    let mut puzzles = Vec::new();
    let mut categories: Vec<CategoryDef> = Vec::new();
    let mut in_block = false;
    let mut bad = false;
    for raw_line in data.lines() {
        let line = raw_line.trim();
        if line.is_empty() || line.starts_with('#') {
            continue;
        }
        if line.split_whitespace().next() == Some("PUZZLE") {
            in_block = true;
            bad = false;
            categories.clear();
            continue;
        }
        if line == "END" {
            if in_block && !bad && categories.len() == GROUP_COUNT {
                let words: HashSet<&str> = categories
                    .iter()
                    .flat_map(|category| category.words.iter().map(String::as_str))
                    .collect();
                let labels: HashSet<&str> =
                    categories.iter().map(|category| category.name.as_str()).collect();
                if words.len() == WORD_COUNT && labels.len() == GROUP_COUNT {
                    if let Ok(categories) =
                        <[CategoryDef; GROUP_COUNT]>::try_from(std::mem::take(&mut categories))
                    {
                        puzzles.push(PuzzleDef { categories });
                    }
                }
            }
            in_block = false;
            categories.clear();
            continue;
        }
        if !in_block {
            continue;
        }
        let Some((label, rest)) = line.split_once("::") else {
            bad = true;
            continue;
        };
        let label = label.trim();
        let tokens: Vec<&str> = rest.split_whitespace().collect();
        if !is_valid_label(label)
            || tokens.len() != WORDS_PER_GROUP
            || !tokens.iter().all(|word| is_valid_word(word))
        {
            bad = true;
            continue;
        }
        let mut words = [String::new(), String::new(), String::new(), String::new()];
        for (slot, word) in tokens.into_iter().enumerate() {
            words[slot] = word.to_string();
        }
        categories.push(CategoryDef { name: label.to_string(), words });
    }
    puzzles
}

/// The puzzle pool, parsed once and cached. The data file ships twelve
/// puzzles, difficulty-ranked easiest first.
fn puzzle_pool() -> &'static [PuzzleDef] {
    static POOL: OnceLock<Vec<PuzzleDef>> = OnceLock::new();
    POOL.get_or_init(|| parse_puzzles(DATA))
}

/// Next SplitMix64 output, advancing `rng_state` (the same step and
/// finaliser as Pig's dice, Hangman's word pick and
/// `crate::rng::derive_seed`).
fn next_u64(rng_state: &mut u64) -> u64 {
    *rng_state = rng_state.wrapping_add(0x9E37_79B9_7F4A_7C15);
    let mut z = *rng_state;
    z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    z ^ (z >> 31)
}

/// Whether a deal accidentally presents the words grouped by category
/// in consecutive blocks of four; such a deal is reshuffled.
fn is_grouped_deal(deal: &[u8; WORD_COUNT]) -> bool {
    (0..GROUP_COUNT).all(|group| {
        (0..WORDS_PER_GROUP)
            .all(|slot| deal[group * WORDS_PER_GROUP + slot] as usize / WORDS_PER_GROUP == group)
    })
}

/// A move in Connections: toggle one word's selection, submit the
/// selected four, or clear the selection.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub enum ConnectionsMove {
    /// Toggle the selection of the word at deal position `0..16`.
    /// Code is the position itself.
    Toggle(u8),
    /// Submit the selected four words: solves their group when they
    /// share one, otherwise costs one mistake. Code [`MOVE_SUBMIT`].
    Submit,
    /// Deselect every selected word. Code [`MOVE_CLEAR`].
    ClearSelection,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub struct Connections {
    /// Index into the embedded puzzle pool.
    puzzle_index: u16,
    /// Display position -> solution index (`group * 4 + slot`), the
    /// deal order fixed at construction.
    deal: [u8; WORD_COUNT],
    /// Selected words, bit `p` set means deal position `p` is selected.
    selected_mask: u32,
    /// Group id (0..4) per solved word by deal position, [`UNSOLVED`]
    /// while unsolved.
    solved: [u8; WORD_COUNT],
    /// Wrong submits remaining before the game is lost.
    mistakes_left: u8,
    /// SplitMix64 state, advanced only at construction/restart.
    rng_state: u64,
}

impl Default for Connections {
    fn default() -> Self {
        Self::new(DEFAULT_SEED)
    }
}

impl Connections {
    /// New game: pick a puzzle from `seed` by one SplitMix64 step and
    /// shuffle its sixteen words into deal order by continued steps.
    pub fn new(seed: u64) -> Self {
        let puzzles = puzzle_pool();
        debug_assert!(!puzzles.is_empty(), "the embedded pool must not be empty");
        let mut rng_state = seed;
        let puzzle_index = (next_u64(&mut rng_state) % puzzles.len() as u64) as u16;
        let mut deal: [u8; WORD_COUNT] = std::array::from_fn(|i| i as u8);
        for _attempt in 0..100 {
            for i in (1..WORD_COUNT).rev() {
                let j = (next_u64(&mut rng_state) % (i as u64 + 1)) as usize;
                deal.swap(i, j);
            }
            if !is_grouped_deal(&deal) {
                break;
            }
        }
        Self {
            puzzle_index,
            deal,
            selected_mask: 0,
            solved: [UNSOLVED; WORD_COUNT],
            mistakes_left: MAX_MISTAKES,
            rng_state,
        }
    }

    fn puzzle(&self) -> &PuzzleDef {
        &puzzle_pool()[self.puzzle_index as usize]
    }

    /// Number of puzzles in the embedded pool.
    pub fn puzzle_count() -> usize {
        puzzle_pool().len()
    }

    /// Index of the dealt puzzle in the embedded pool (pool order is
    /// difficulty rank, easiest first).
    pub fn puzzle_index(&self) -> u16 {
        self.puzzle_index
    }

    /// The sixteen words in deal (display) order, uppercase as authored.
    pub fn words(&self) -> Vec<String> {
        (0..WORD_COUNT as u8).map(|pos| self.word_at(pos).expect("pos < 16").to_string()).collect()
    }

    /// The word at deal position `pos`, or `None` outside `0..16`.
    pub fn word_at(&self, pos: u8) -> Option<&str> {
        let solution_index = *self.deal.get(pos as usize)?;
        Some(self.puzzle().word(solution_index))
    }

    /// The deal order: solution index per display position.
    pub fn deal(&self) -> [u8; WORD_COUNT] {
        self.deal
    }

    /// Selected words as a 16-bit mask over deal positions.
    pub fn selected_mask(&self) -> u32 {
        self.selected_mask
    }

    /// Whether deal position `pos` is currently selected.
    pub fn is_selected(&self, pos: u8) -> bool {
        pos < WORD_COUNT as u8 && (self.selected_mask >> pos) & 1 == 1
    }

    /// How many words are selected (0..4).
    pub fn selected_count(&self) -> u8 {
        self.selected_mask.count_ones() as u8
    }

    /// Selected deal positions, ascending.
    pub fn selected_positions(&self) -> Vec<u8> {
        (0..WORD_COUNT as u8).filter(|&pos| self.is_selected(pos)).collect()
    }

    /// Group id per word by deal position: 0..4 once the player has
    /// solved that word's group, [`UNSOLVED`] while unsolved. This is
    /// the player-progress view; use [`Connections::answer_groups`]
    /// for the full solution reveal once the game is over.
    pub fn solved(&self) -> [u8; WORD_COUNT] {
        self.solved
    }

    /// Whether every word of `group` has been solved by the player.
    pub fn is_group_solved(&self, group: u8) -> bool {
        (group as usize) < GROUP_COUNT && self.solved_groups()[group as usize]
    }

    /// Which of the four groups the player has solved, by group id.
    pub fn solved_groups(&self) -> [bool; GROUP_COUNT] {
        let mut solved = [false; GROUP_COUNT];
        for &group in &self.solved {
            if group != UNSOLVED {
                solved[group as usize] = true;
            }
        }
        solved
    }

    /// How many groups the player has solved (0..4).
    pub fn solved_group_count(&self) -> u8 {
        self.solved_groups().iter().filter(|&&solved| solved).count() as u8
    }

    /// Wrong submits remaining before the game is lost.
    pub fn mistakes_left(&self) -> u8 {
        self.mistakes_left
    }

    /// Wrong submits that lose the game ([`MAX_MISTAKES`]).
    pub fn max_mistakes(&self) -> u8 {
        MAX_MISTAKES
    }

    /// All four category names in group-id order. Core-only
    /// (the solution): the board view must expose only
    /// [`Connections::revealed_categories`] while play continues.
    pub fn category_names(&self) -> Vec<String> {
        self.puzzle().categories.iter().map(|category| category.name.clone()).collect()
    }

    /// Category names revealed to the player: the solved groups'
    /// names in group-id order while playing, and all four names
    /// once the game is over. Unsolved groups' names never appear
    /// here during play.
    pub fn revealed_categories(&self) -> Vec<String> {
        if self.outcome().is_over() {
            return self.category_names();
        }
        self.solved_groups()
            .into_iter()
            .zip(self.puzzle().categories.iter())
            .filter(|&(solved, _)| solved)
            .map(|(_, category)| category.name.clone())
            .collect()
    }

    /// The true group id per word by deal position (the full
    /// solution). For the board-view reveal once the game is over;
    /// never expose it while play continues.
    pub fn answer_groups(&self) -> [u8; WORD_COUNT] {
        std::array::from_fn(|pos| self.deal[pos] / WORDS_PER_GROUP as u8)
    }

    /// The solution words of `group` in authored order, or an empty
    /// vec for a group outside `0..4`. For the game-over reveal.
    pub fn solution_words(&self, group: u8) -> Vec<String> {
        match self.puzzle().categories.get(group as usize) {
            Some(category) => category.words.to_vec(),
            None => Vec::new(),
        }
    }

    /// Current SplitMix64 state (advanced only at construction/restart;
    /// puzzle choice and shuffling never happen during play).
    pub fn rng_state(&self) -> u64 {
        self.rng_state
    }
}

impl Rules for Connections {
    type Move = ConnectionsMove;

    fn seats(&self) -> u8 {
        1
    }

    fn to_move(&self) -> Seat {
        0
    }

    fn legal_moves(&self, out: &mut Vec<ConnectionsMove>) {
        if self.outcome().is_over() {
            return;
        }
        let count = self.selected_count();
        for pos in 0..WORD_COUNT as u8 {
            if self.solved[pos as usize] == UNSOLVED && (self.is_selected(pos) || count < 4) {
                out.push(ConnectionsMove::Toggle(pos));
            }
        }
        if count > 0 {
            out.push(ConnectionsMove::ClearSelection);
        }
        if count == 4 {
            out.push(ConnectionsMove::Submit);
        }
    }

    fn apply(&mut self, mv: ConnectionsMove) {
        // An over or illegal move is a no-op (house style): the caller
        // checks `is_legal`; this guards the raw-entry paths too.
        if !self.is_legal(mv) {
            return;
        }
        match mv {
            ConnectionsMove::Toggle(pos) => {
                self.selected_mask ^= 1u32 << pos;
            }
            ConnectionsMove::ClearSelection => {
                self.selected_mask = 0;
            }
            ConnectionsMove::Submit => {
                let positions = self.selected_positions();
                let group = self.answer_groups()[positions[0] as usize];
                if positions.iter().all(|&pos| self.answer_groups()[pos as usize] == group) {
                    for &pos in &positions {
                        self.solved[pos as usize] = group;
                    }
                    for &pos in &positions {
                        self.selected_mask &= !(1u32 << pos);
                    }
                } else {
                    // Wrong guess: one mistake spent, selection kept
                    // so the player can adjust a single word.
                    self.mistakes_left = self.mistakes_left.saturating_sub(1);
                }
            }
        }
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        // Each restart deals a new puzzle (never the current game's),
        // deriving the pick from the restart count as Hangman does.
        for attempt in 0..1000u64 {
            let candidate = Connections::new(derive_seed(
                seed,
                games_started.wrapping_mul(1000).wrapping_add(attempt),
            ));
            if candidate.puzzle_index() != self.puzzle_index() {
                return candidate;
            }
        }
        Connections::new(derive_seed(seed, games_started))
    }

    fn outcome(&self) -> Outcome {
        if self.solved_group_count() as usize == GROUP_COUNT {
            Outcome::Won(0)
        } else if self.mistakes_left == 0 {
            Outcome::Lost(0)
        } else {
            Outcome::Ongoing
        }
    }

    fn is_legal(&self, mv: ConnectionsMove) -> bool {
        if self.outcome().is_over() {
            return false;
        }
        match mv {
            ConnectionsMove::Toggle(pos) => {
                pos < WORD_COUNT as u8
                    && self.solved[pos as usize] == UNSOLVED
                    && (self.is_selected(pos) || self.selected_count() < 4)
            }
            ConnectionsMove::Submit => self.selected_count() == 4,
            ConnectionsMove::ClearSelection => self.selected_count() > 0,
        }
    }

    fn encode_move(&self, mv: ConnectionsMove) -> u32 {
        match mv {
            ConnectionsMove::Toggle(pos) => u32::from(pos),
            ConnectionsMove::Submit => u32::from(MOVE_SUBMIT),
            ConnectionsMove::ClearSelection => u32::from(MOVE_CLEAR),
        }
    }

    fn decode_move(&self, code: u32) -> Option<ConnectionsMove> {
        match code {
            0..=15 => Some(ConnectionsMove::Toggle(code as u8)),
            16 => Some(ConnectionsMove::Submit),
            17 => Some(ConnectionsMove::ClearSelection),
            _ => None,
        }
    }

    fn move_squares(&self, mv: ConnectionsMove) -> Vec<u8> {
        match mv {
            ConnectionsMove::Toggle(pos) => vec![pos],
            ConnectionsMove::Submit | ConnectionsMove::ClearSelection => self.selected_positions(),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::HashSet;

    fn legal_moves(g: &Connections) -> Vec<ConnectionsMove> {
        let mut moves = Vec::new();
        g.legal_moves(&mut moves);
        moves
    }

    /// Deal positions whose solution belongs to `group`.
    fn positions_for_group(g: &Connections, group: u8) -> Vec<u8> {
        g.answer_groups()
            .iter()
            .enumerate()
            .filter(|&(_, &owner)| owner == group)
            .map(|(pos, _)| pos as u8)
            .collect()
    }

    fn select(g: &mut Connections, positions: &[u8]) {
        for &pos in positions {
            let mv = ConnectionsMove::Toggle(pos);
            assert!(g.is_legal(mv), "toggle {pos} must be legal while selecting");
            g.apply(mv);
        }
    }

    fn solve_group(g: &mut Connections, group: u8) {
        let positions = positions_for_group(g, group);
        assert_eq!(positions.len(), WORDS_PER_GROUP);
        select(g, &positions);
        assert!(g.is_legal(ConnectionsMove::Submit));
        g.apply(ConnectionsMove::Submit);
    }

    /// Two words from group 0 and two from group 1: never a solution.
    fn mixed_positions(g: &Connections) -> Vec<u8> {
        let mut positions = positions_for_group(g, 0);
        positions.truncate(2);
        positions.extend_from_slice(&positions_for_group(g, 1)[..2]);
        positions
    }

    #[test]
    fn pool_is_twelve_well_formed_puzzles_ranked_easiest_first() {
        assert_eq!(Connections::puzzle_count(), 12);
        assert_eq!(puzzle_pool().len(), 12);
        // The pool is exactly the data file's blocks, in file order.
        assert_eq!(puzzle_pool(), parse_puzzles(DATA).as_slice());
        // Difficulty ranks run 1..=12 in file order.
        let ranks: Vec<&str> = DATA
            .lines()
            .map(str::trim)
            .filter(|line| line.split_whitespace().next() == Some("PUZZLE"))
            .collect();
        let expected: Vec<String> = (1..=12).map(|rank| format!("PUZZLE {rank}")).collect();
        assert_eq!(ranks, expected.iter().map(String::as_str).collect::<Vec<_>>());
        for puzzle in puzzle_pool() {
            let words: HashSet<&str> = puzzle
                .categories
                .iter()
                .flat_map(|category| category.words.iter().map(String::as_str))
                .collect();
            assert_eq!(words.len(), WORD_COUNT, "16 distinct words per puzzle");
            let labels: HashSet<&str> =
                puzzle.categories.iter().map(|category| category.name.as_str()).collect();
            assert_eq!(labels.len(), GROUP_COUNT, "distinct labels per puzzle");
            for category in &puzzle.categories {
                assert!(is_valid_label(&category.name), "label {:?}", category.name);
                for word in &category.words {
                    assert!(is_valid_word(word), "word {word:?} must be one uppercase token");
                }
            }
        }
    }

    #[test]
    fn new_game_deals_sixteen_distinct_words_with_full_mistakes() {
        for seed in 0..20u64 {
            let g = Connections::new(seed);
            assert_eq!(g.seats(), 1);
            assert_eq!(g.to_move(), 0);
            let words = g.words();
            assert_eq!(words.len(), WORD_COUNT);
            let distinct: HashSet<&String> = words.iter().collect();
            assert_eq!(distinct.len(), WORD_COUNT, "seed {seed}: dealt words distinct");
            assert_eq!(g.selected_mask(), 0);
            assert_eq!(g.selected_count(), 0);
            assert!(g.solved().iter().all(|&group| group == UNSOLVED));
            assert_eq!(g.mistakes_left(), MAX_MISTAKES);
            assert_eq!(g.max_mistakes(), MAX_MISTAKES);
            assert_eq!(g.outcome(), Outcome::Ongoing);
            assert!(g.revealed_categories().is_empty(), "no solution leak at deal");
            assert_eq!(g.category_names().len(), GROUP_COUNT);
            // Every dealt word is one of the puzzle's solution words.
            let solution: HashSet<String> =
                (0..GROUP_COUNT as u8).flat_map(|group| g.solution_words(group)).collect();
            assert_eq!(solution.len(), WORD_COUNT);
            assert!(words.iter().all(|word| solution.contains(word)));
        }
    }

    #[test]
    fn deal_is_not_grouped_by_category() {
        for seed in 0..50u64 {
            let g = Connections::new(seed);
            assert!(!is_grouped_deal(&g.deal()), "seed {seed}: deal groups the words visibly");
        }
    }

    #[test]
    fn deterministic_per_seed() {
        let first = Connections::new(42);
        let second = Connections::new(42);
        assert_eq!(first, second);
        assert_eq!(first.words(), second.words());
        assert_eq!(first.puzzle_index(), second.puzzle_index());
        assert_eq!(first.rng_state(), second.rng_state());
    }

    #[test]
    fn toggle_selects_and_deselects() {
        let mut g = Connections::new(7);
        let mv = ConnectionsMove::Toggle(3);
        assert!(g.is_legal(mv));
        assert!(legal_moves(&g).contains(&mv));
        g.apply(mv);
        assert!(g.is_selected(3));
        assert_eq!(g.selected_mask(), 1u32 << 3);
        assert_eq!(g.selected_count(), 1);
        assert!(g.is_legal(mv), "a selected word can always be deselected");
        g.apply(mv);
        assert!(!g.is_selected(3));
        assert_eq!(g.selected_mask(), 0);
        assert_eq!(g.mistakes_left(), MAX_MISTAKES, "toggling is free");
        assert_eq!(g.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn selection_is_capped_at_four() {
        let mut g = Connections::new(7);
        select(&mut g, &[0, 1, 2, 3]);
        assert_eq!(g.selected_count(), 4);
        let fifth = ConnectionsMove::Toggle(4);
        assert!(!g.is_legal(fifth), "a fifth word cannot be selected");
        assert!(!legal_moves(&g).contains(&fifth));
        let before = g;
        g.apply(fifth);
        assert_eq!(g, before, "an over-cap toggle is a harmless no-op");
        // Deselecting one frees a slot again.
        g.apply(ConnectionsMove::Toggle(0));
        assert!(g.is_legal(fifth));
    }

    #[test]
    fn submit_requires_exactly_four_selected() {
        let mut g = Connections::new(7);
        assert!(!g.is_legal(ConnectionsMove::Submit));
        select(&mut g, &[0, 1, 2]);
        assert!(!g.is_legal(ConnectionsMove::Submit));
        assert!(!legal_moves(&g).contains(&ConnectionsMove::Submit));
        let before = g;
        g.apply(ConnectionsMove::Submit);
        assert_eq!(g, before, "an early submit changes nothing");
        g.apply(ConnectionsMove::Toggle(3));
        assert!(g.is_legal(ConnectionsMove::Submit));
    }

    #[test]
    fn correct_submit_solves_the_group_and_clears_its_selection() {
        let mut g = Connections::new(5);
        solve_group(&mut g, 2);
        for pos in positions_for_group(&g, 2) {
            assert_eq!(g.solved()[pos as usize], 2, "solved words carry their group id");
            assert!(!g.is_selected(pos));
            assert!(!g.is_legal(ConnectionsMove::Toggle(pos)), "solved words are inert");
        }
        assert!(g.is_group_solved(2));
        assert_eq!(g.solved_groups(), [false, false, true, false]);
        assert_eq!(g.solved_group_count(), 1);
        assert_eq!(g.selected_mask(), 0);
        assert_eq!(g.mistakes_left(), MAX_MISTAKES, "a correct submit costs nothing");
        assert_eq!(g.outcome(), Outcome::Ongoing);
        // Only the solved group's name is revealed, in group-id order.
        assert_eq!(g.revealed_categories(), vec![g.category_names()[2].clone()]);
    }

    #[test]
    fn wrong_submit_costs_one_mistake_and_keeps_the_selection() {
        let mut g = Connections::new(5);
        let mixed = mixed_positions(&g);
        select(&mut g, &mixed);
        let before_mask = g.selected_mask();
        assert!(g.is_legal(ConnectionsMove::Submit));
        g.apply(ConnectionsMove::Submit);
        assert_eq!(g.mistakes_left(), MAX_MISTAKES - 1);
        assert_eq!(g.selected_mask(), before_mask, "the player can adjust one word");
        assert!(g.solved().iter().all(|&group| group == UNSOLVED));
        assert!(g.revealed_categories().is_empty());
        assert_eq!(g.outcome(), Outcome::Ongoing);
    }

    #[test]
    fn four_wrong_submits_lose_and_reveal_everything() {
        let mut g = Connections::new(5);
        let mixed = mixed_positions(&g);
        select(&mut g, &mixed);
        for expected_left in (0..MAX_MISTAKES).rev() {
            assert!(g.is_legal(ConnectionsMove::Submit));
            g.apply(ConnectionsMove::Submit);
            assert_eq!(g.mistakes_left(), expected_left);
        }
        assert_eq!(g.outcome(), Outcome::Lost(0));
        assert!(legal_moves(&g).is_empty(), "no moves after a loss");
        assert!(!g.is_legal(ConnectionsMove::Toggle(0)));
        // The full solution is revealed only now that the game is over.
        assert_eq!(g.revealed_categories(), g.category_names());
        let before = g;
        g.apply(ConnectionsMove::Submit);
        g.apply(ConnectionsMove::Toggle(0));
        assert_eq!(g, before, "moves after a loss are harmless no-ops");
    }

    #[test]
    fn solving_all_four_groups_wins() {
        let mut g = Connections::new(5);
        for group in 0..GROUP_COUNT as u8 {
            solve_group(&mut g, group);
        }
        assert_eq!(g.outcome(), Outcome::Won(0));
        assert_eq!(g.solved_group_count(), GROUP_COUNT as u8);
        assert_eq!(g.solved(), g.answer_groups(), "every word carries its group id");
        assert_eq!(g.revealed_categories(), g.category_names());
        assert!(legal_moves(&g).is_empty(), "no moves after a win");
        assert!(!g.is_legal(ConnectionsMove::Submit));
    }

    #[test]
    fn clear_selection_empties_the_mask() {
        let mut g = Connections::new(7);
        assert!(!g.is_legal(ConnectionsMove::ClearSelection), "nothing to clear when empty");
        select(&mut g, &[1, 4]);
        assert!(g.is_legal(ConnectionsMove::ClearSelection));
        assert!(legal_moves(&g).contains(&ConnectionsMove::ClearSelection));
        g.apply(ConnectionsMove::ClearSelection);
        assert_eq!(g.selected_mask(), 0);
        assert_eq!(g.mistakes_left(), MAX_MISTAKES, "clearing is free");
        assert!(!g.is_legal(ConnectionsMove::ClearSelection));
    }

    #[test]
    fn revealed_categories_stay_in_group_id_order() {
        let mut g = Connections::new(9);
        solve_group(&mut g, 2);
        solve_group(&mut g, 0);
        let names = g.category_names();
        assert_eq!(g.revealed_categories(), vec![names[0].clone(), names[2].clone()]);
    }

    #[test]
    fn moves_round_trip_through_codes() {
        let g = Connections::new(1);
        for pos in 0..WORD_COUNT as u8 {
            let mv = ConnectionsMove::Toggle(pos);
            assert_eq!(g.encode_move(mv), u32::from(pos));
            assert_eq!(g.decode_move(g.encode_move(mv)), Some(mv));
        }
        assert_eq!(g.encode_move(ConnectionsMove::Submit), u32::from(MOVE_SUBMIT));
        assert_eq!(g.decode_move(u32::from(MOVE_SUBMIT)), Some(ConnectionsMove::Submit));
        assert_eq!(g.encode_move(ConnectionsMove::ClearSelection), u32::from(MOVE_CLEAR));
        assert_eq!(g.decode_move(u32::from(MOVE_CLEAR)), Some(ConnectionsMove::ClearSelection));
        assert_eq!(g.decode_move(u32::from(MOVE_CLEAR) + 1), None);
        assert_eq!(g.decode_move(u32::MAX), None);
        assert!(!g.is_legal(ConnectionsMove::Toggle(WORD_COUNT as u8)));
    }

    #[test]
    fn move_squares_highlight_the_touched_words() {
        let mut g = Connections::new(7);
        assert_eq!(g.move_squares(ConnectionsMove::Toggle(5)), vec![5]);
        select(&mut g, &[2, 5, 9]);
        assert_eq!(g.move_squares(ConnectionsMove::ClearSelection), vec![2, 5, 9]);
        g.apply(ConnectionsMove::Toggle(12));
        assert_eq!(g.move_squares(ConnectionsMove::Submit), vec![2, 5, 9, 12]);
    }

    #[test]
    fn fresh_state_deals_a_new_puzzle_with_full_mistakes() {
        let mut g = Connections::new(11);
        select(&mut g, &[0]);
        let fresh = g.fresh_state(123, 3);
        assert_ne!(fresh.puzzle_index(), g.puzzle_index(), "a restart deals a new puzzle");
        assert_eq!(fresh, g.fresh_state(123, 3), "fresh_state is deterministic");
        assert_eq!(fresh.mistakes_left(), MAX_MISTAKES);
        assert_eq!(fresh.selected_mask(), 0);
        assert!(fresh.solved().iter().all(|&group| group == UNSOLVED));
        assert_eq!(fresh.outcome(), Outcome::Ongoing);
        assert_eq!(fresh.seats(), 1);
    }

    #[test]
    fn replay_from_seed_and_move_log_rebuilds_the_position() {
        let mut first = Connections::new(9);
        let mixed = mixed_positions(&first);
        let group3 = positions_for_group(&first, 3);
        let moves = [
            ConnectionsMove::Toggle(mixed[0]),
            ConnectionsMove::Toggle(mixed[1]),
            ConnectionsMove::Toggle(mixed[2]),
            ConnectionsMove::Toggle(mixed[3]),
            ConnectionsMove::Submit,
            ConnectionsMove::ClearSelection,
            ConnectionsMove::Toggle(group3[0]),
            ConnectionsMove::Toggle(group3[1]),
            ConnectionsMove::Toggle(group3[2]),
            ConnectionsMove::Toggle(group3[3]),
            ConnectionsMove::Submit,
        ];
        let mut second = Connections::new(9);
        for &mv in &moves {
            assert!(first.is_legal(mv), "move {mv:?} is legal in the replay");
            first.apply(mv);
            second.apply(mv);
        }
        assert_eq!(first, second);
        assert_eq!(first.mistakes_left(), MAX_MISTAKES - 1);
        assert!(first.is_group_solved(3));
    }
}
