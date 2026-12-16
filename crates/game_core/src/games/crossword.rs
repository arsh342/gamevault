//! Crossword: a mini barred-grid crossword (single player).
//!
//! Grids are 180°-symmetric templates with striped black cells; checked
//! columns run down the edges and through the middle. Slots are maximal
//! white runs of length ≥ 3; length-1 runs are unchecked letters belonging
//! only to their perpendicular slot, and length-2 runs never occur.
//!
//! Generation fills slots by backtracking (MRV slot order) from the clued
//! wordlist in `data/crossword/clues.txt` — every placed word has a clue.
//! The same seed always generates the same puzzle.

use std::collections::{HashMap, HashSet};
use std::sync::OnceLock;

use rand::RngExt;
use serde::{Deserialize, Serialize};

use crate::puzzle::{PuzzleDifficulty, PuzzleResult, PuzzleStatus, PuzzleTimer};
use crate::rng::{GameRng, derive_seed, seeded};
use crate::rules::{Outcome, Rules, Seat};

/// One clued slot in the grid.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct Clue {
    /// Standard crossword number (shared when a cell starts both directions).
    pub number: u8,
    pub across: bool,
    /// Cell indices (row-major) from first to last letter.
    pub cells: Vec<u16>,
    pub text: String,
}

const CLUES_TSV: &str = include_str!("../../data/crossword/clues.txt");

type WordIndex = HashMap<(usize, usize, u8), Vec<&'static str>>;

fn wordlist() -> (
    &'static HashMap<usize, Vec<&'static str>>,
    &'static HashMap<&'static str, &'static str>,
    &'static WordIndex,
) {
    static LISTS: OnceLock<(
        HashMap<usize, Vec<&'static str>>,
        HashMap<&'static str, &'static str>,
        WordIndex,
    )> = OnceLock::new();
    let (by_len, clues, index) = LISTS.get_or_init(|| {
        let mut by_len: HashMap<usize, Vec<&'static str>> = HashMap::new();
        let mut clues: HashMap<&'static str, &'static str> = HashMap::new();
        let mut index: WordIndex = HashMap::new();
        for line in CLUES_TSV.lines() {
            if let Some((word, clue)) = line.split_once('\t') {
                by_len.entry(word.len()).or_default().push(word);
                clues.insert(word, clue);
                for (pos, b) in word.bytes().enumerate() {
                    index.entry((word.len(), pos, b)).or_default().push(word);
                }
            }
        }
        (by_len, clues, index)
    });
    (by_len, clues, index)
}

/// Grid dimensions (width, height) per difficulty. Hard is rectangular
/// (9 wide x 7 tall): its edge columns are 7-letter slots (plentiful words)
/// constraining 9-letter across rows — a square 9x9 needs ~150 nine-letter
/// clued words to fill reliably and is deferred.
fn dims_for(difficulty: PuzzleDifficulty) -> (usize, usize) {
    match difficulty {
        PuzzleDifficulty::Easy => (5, 5),
        PuzzleDifficulty::Medium | PuzzleDifficulty::Custom => (7, 7),
        PuzzleDifficulty::Hard | PuzzleDifficulty::Expert => (9, 7),
    }
}

/// Whether the centre column is checked (a down slot) at this difficulty.
/// Only Easy checks it: 5-letter words are plentiful enough to fill.
fn centre_checked(difficulty: PuzzleDifficulty) -> bool {
    matches!(difficulty, PuzzleDifficulty::Easy)
}

/// The barred template: odd-indexed rows bar every column except the
/// checked ones (both edges, plus the centre when `centre`), keeping
/// 180° rotational symmetry. Runs of length 1 are unchecked letters.
fn template_for(width: usize, height: usize, centre: bool) -> Vec<String> {
    let mut rows = Vec::with_capacity(height);
    for r in 0..height {
        if r % 2 == 1 {
            let mut row = String::with_capacity(width);
            for c in 0..width {
                let checked = c == 0 || c == width - 1 || (centre && c == width / 2);
                row.push(if checked { '.' } else { '#' });
            }
            rows.push(row);
        } else {
            rows.push(".".repeat(width));
        }
    }
    rows
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct Crossword {
    difficulty: PuzzleDifficulty,
    width: u8,
    height: u8,
    /// Row-major: true = black cell.
    black: Vec<bool>,
    /// Solution letters (b'A'..=b'Z'); 0 on black cells.
    solution: Vec<u8>,
    /// Player entries; 0 = empty (always 0 on black cells).
    entries: Vec<u8>,
    clues: Vec<Clue>,
    status: PuzzleStatus,
    timer: PuzzleTimer,
    moves: u32,
    hints_used: u32,
    result: Option<PuzzleResult>,
}

/// A move: set (or erase) one cell. `letter` is 0 (erase) or b'A'..=b'Z'.
pub type CrosswordMove = (u16, u8);

impl Crossword {
    /// Generates a new puzzle. The same seed + difficulty always generate
    /// the same puzzle.
    pub fn new(difficulty: PuzzleDifficulty, seed: u64) -> Self {
        let (width, height) = dims_for(difficulty);
        let rows = template_for(width, height, centre_checked(difficulty));
        let black: Vec<bool> = rows.iter().flat_map(|r| r.bytes().map(|b| b == b'#')).collect();
        let slots = extract_slots(&black, width, height);
        let solution = generate(&slots, width * height, seed);
        let clues = build_clues(&black, width, height, &slots, &solution);
        Self {
            difficulty,
            width: width as u8,
            height: height as u8,
            black,
            solution,
            entries: vec![0; width * height],
            clues,
            status: PuzzleStatus::Ready,
            timer: PuzzleTimer::new(),
            moves: 0,
            hints_used: 0,
            result: None,
        }
    }

    pub fn width(&self) -> u8 {
        self.width
    }

    pub fn height(&self) -> u8 {
        self.height
    }

    pub fn difficulty(&self) -> PuzzleDifficulty {
        self.difficulty
    }

    pub fn status(&self) -> PuzzleStatus {
        self.status
    }

    pub fn result(&self) -> Option<PuzzleResult> {
        self.result
    }

    pub fn clues(&self) -> &[Clue] {
        &self.clues
    }

    pub fn cell_count(&self) -> usize {
        self.black.len()
    }

    pub fn is_black(&self, cell: u16) -> bool {
        self.black[cell as usize]
    }

    /// Player entry at `cell`: 0 if empty (or black).
    pub fn entry_at(&self, cell: u16) -> u8 {
        self.entries[cell as usize]
    }

    /// Solution letter at `cell` (0 on black cells). Clients must only
    /// reveal this once the game is over (or via an explicit check/hint).
    pub fn solution_at(&self, cell: u16) -> u8 {
        self.solution[cell as usize]
    }

    pub fn moves_made(&self) -> u32 {
        self.moves
    }

    /// Number counter for the generic puzzle plumbing (same as moves_made).
    pub fn moves(&self) -> u32 {
        self.moves
    }

    pub fn is_paused(&self) -> bool {
        self.timer.is_paused()
    }

    pub fn start(&mut self, now_ms: u64) {
        if self.status == PuzzleStatus::Ready {
            self.status = PuzzleStatus::Playing;
        }
        self.timer.start(now_ms);
    }

    pub fn pause(&mut self, now_ms: u64) {
        self.timer.pause(now_ms);
    }

    pub fn resume(&mut self, now_ms: u64) {
        self.timer.resume(now_ms);
    }

    pub fn elapsed_ms(&self, now_ms: u64) -> u64 {
        self.timer.elapsed_ms(now_ms)
    }

    fn letter_valid(letter: u8) -> bool {
        letter == 0 || (b'A'..=b'Z').contains(&letter)
    }

    fn apply_letter(&mut self, mv: CrosswordMove) {
        let (cell, letter) = mv;
        let idx = cell as usize;
        if self.status.is_over()
            || idx >= self.black.len()
            || self.black[idx]
            || !Self::letter_valid(letter)
        {
            return;
        }
        if self.status == PuzzleStatus::Ready {
            self.status = PuzzleStatus::Playing;
        }
        self.entries[idx] = letter;
        self.moves += 1;
        if self.entries == self.solution {
            self.status = PuzzleStatus::Won;
        }
    }

    fn finish(&mut self, won: bool, now_ms: u64) {
        self.status = if won { PuzzleStatus::Won } else { PuzzleStatus::Lost };
        self.timer.stop(now_ms);
        self.result = Some(PuzzleResult {
            difficulty: self.difficulty,
            won,
            elapsed_ms: self.timer.elapsed_ms(now_ms),
            moves: self.moves,
            hints_used: self.hints_used,
            mistakes: 0,
        });
    }

    /// Plays a move with timing, mirroring the other puzzles' inherent API.
    pub fn play(&mut self, mv: CrosswordMove, now_ms: u64) {
        if self.status.is_over() {
            return;
        }
        self.start(now_ms);
        self.apply_letter(mv);
        if self.status == PuzzleStatus::Won {
            self.finish(true, now_ms);
        }
    }

    pub fn hints_used(&self) -> u32 {
        self.hints_used
    }

    /// Reveals the correct letter for `cell` (or, when `None`, the first
    /// white cell whose entry is empty or wrong). Counts as a hint; can
    /// complete the grid for the win. Returns the revealed (cell, letter).
    pub fn hint(&mut self, cell: Option<u16>, now_ms: u64) -> Option<CrosswordMove> {
        if self.status.is_over() {
            return None;
        }
        let target = match cell {
            // An explicit cell must be wrong/empty; no fallback (the caller
            // picks the next wrong cell itself when it wants "anywhere").
            Some(c) => {
                let idx = c as usize;
                (idx < self.black.len()
                    && !self.black[idx]
                    && self.entries[idx] != self.solution[idx])
                    .then_some(idx)
            }
            None => (0..self.black.len())
                .find(|&i| !self.black[i] && self.entries[i] != self.solution[i]),
        }?;
        self.start(now_ms);
        self.entries[target] = self.solution[target];
        self.hints_used += 1;
        let revealed = (target as u16, self.solution[target]);
        if self.entries == self.solution {
            self.finish(true, now_ms);
        }
        Some(revealed)
    }

    /// Gives up: fills the whole grid with the solution and ends the game
    /// as a loss (never recorded as a win).
    pub fn reveal(&mut self, now_ms: u64) {
        if self.status.is_over() {
            return;
        }
        self.start(now_ms);
        self.entries = self.solution.clone();
        self.finish(false, now_ms);
    }

    fn cell_number(&self, cell: usize) -> u8 {
        self.clues
            .iter()
            .filter(|c| c.cells.first() == Some(&(cell as u16)))
            .map(|c| c.number)
            .min()
            .unwrap_or(0)
    }

    /// Crossword number printed in a cell (0 = none).
    pub fn number_at(&self, cell: u16) -> u8 {
        self.cell_number(cell as usize)
    }
}

impl Default for Crossword {
    fn default() -> Self {
        Self::new(PuzzleDifficulty::Easy, 0)
    }
}

impl Rules for Crossword {
    type Move = CrosswordMove;

    fn seats(&self) -> u8 {
        1
    }

    fn to_move(&self) -> Seat {
        0
    }

    fn legal_moves(&self, out: &mut Vec<CrosswordMove>) {
        if self.status.is_over() {
            return;
        }
        for (idx, &black) in self.black.iter().enumerate() {
            if black {
                continue;
            }
            out.push((idx as u16, 0));
            for letter in b'A'..=b'Z' {
                out.push((idx as u16, letter));
            }
        }
    }

    fn fresh_state(&self, seed: u64, games_started: u64) -> Self {
        for attempt in 0..100u64 {
            let candidate = Self::new(
                self.difficulty,
                derive_seed(seed, games_started.wrapping_mul(100).wrapping_add(attempt)),
            );
            if candidate.solution != self.solution {
                return candidate;
            }
        }
        Self::new(self.difficulty, derive_seed(seed, games_started))
    }

    fn apply(&mut self, mv: CrosswordMove) {
        self.apply_letter(mv);
    }

    fn is_legal(&self, mv: CrosswordMove) -> bool {
        let (cell, letter) = mv;
        !self.status.is_over()
            && (cell as usize) < self.black.len()
            && !self.black[cell as usize]
            && Self::letter_valid(letter)
    }

    fn outcome(&self) -> Outcome {
        match self.status {
            PuzzleStatus::Won => Outcome::Won(0),
            PuzzleStatus::Lost => Outcome::Lost(0),
            _ => Outcome::Ongoing,
        }
    }

    fn encode_move(&self, mv: CrosswordMove) -> u32 {
        ((mv.0 as u32) << 8) | mv.1 as u32
    }

    fn decode_move(&self, code: u32) -> Option<CrosswordMove> {
        let cell = (code >> 8) as u16;
        let letter = (code & 0xFF) as u8;
        let mv = (cell, letter);
        self.is_legal(mv).then_some(mv)
    }
}

/// One slot: cell indices in order.
type Slot = Vec<usize>;

fn extract_slots(black: &[bool], width: usize, height: usize) -> Vec<Slot> {
    // Down slots come first: the solver's MRV tie-break then places the
    // constraining edge columns before the across words they constrain.
    let mut slots = Vec::new();
    extract_runs(&mut slots, black, width, height, true);
    extract_runs(&mut slots, black, width, height, false);
    slots
}

fn extract_runs(slots: &mut Vec<Slot>, black: &[bool], width: usize, height: usize, down: bool) {
    if down {
        for c in 0..width {
            let mut start = 0;
            while start < height {
                if black[start * width + c] {
                    start += 1;
                    continue;
                }
                let mut end = start;
                while end < height && !black[end * width + c] {
                    end += 1;
                }
                if end - start >= 3 {
                    slots.push((start..end).map(|r| r * width + c).collect());
                }
                debug_assert!(end - start != 2, "template must not contain 2-letter runs");
                start = end;
            }
        }
        return;
    }
    // Across runs.
    for r in 0..height {
        let mut start = 0;
        while start < width {
            if black[r * width + start] {
                start += 1;
                continue;
            }
            let mut end = start;
            while end < width && !black[r * width + end] {
                end += 1;
            }
            if end - start >= 3 {
                slots.push((start..end).map(|c| r * width + c).collect());
            }
            debug_assert!(end - start != 2, "template must not contain 2-letter runs");
            start = end;
        }
    }
}

fn build_clues(
    black: &[bool],
    width: usize,
    height: usize,
    slots: &[Slot],
    solution: &[u8],
) -> Vec<Clue> {
    let (_, clue_map, _) = wordlist();
    // Number cells that start a slot, in reading order.
    let mut numbers: HashMap<usize, u8> = HashMap::new();
    let mut next = 1u8;
    for cell in 0..width * height {
        let starts = slots.iter().any(|s| s.first() == Some(&cell));
        if starts {
            numbers.insert(cell, next);
            next += 1;
        }
    }
    let _ = black;
    let mut clues: Vec<Clue> = Vec::with_capacity(slots.len());
    for slot in slots {
        let word: String = slot.iter().map(|&c| solution[c] as char).collect();
        let text = clue_map.get(word.as_str()).copied().unwrap_or("").to_string();
        clues.push(Clue {
            number: numbers[&slot[0]],
            across: slot[1] == slot[0] + 1,
            cells: slot.iter().map(|&c| c as u16).collect(),
            text,
        });
    }
    clues
}

/// Backtracking fill. MRV slot choice; candidates filtered by placed letters.
fn fill(
    slots: &[Slot],
    cell_len: usize,
    by_len: &HashMap<usize, Vec<&'static str>>,
    index: &WordIndex,
    rng: &mut GameRng,
    allow_reuse: bool,
    budget: &mut u64,
) -> Option<Vec<u8>> {
    fn candidates(
        slot: &[usize],
        letters: &[u8],
        words: &[&'static str],
        index: &WordIndex,
        used: &HashSet<&'static str>,
        allow_reuse: bool,
    ) -> Vec<&'static str> {
        // Intersect from the smallest positional bucket for placed letters.
        let mut pool: Option<&Vec<&'static str>> = None;
        for (pos, &cell) in slot.iter().enumerate() {
            if letters[cell] != 0 {
                if let Some(bucket) = index.get(&(slot.len(), pos, letters[cell])) {
                    if pool.is_none_or(|p| bucket.len() < p.len()) {
                        pool = Some(bucket);
                    }
                } else {
                    return Vec::new();
                }
            }
        }
        let pool = pool.map(|v| v.as_slice()).unwrap_or(words);
        pool.iter()
            .copied()
            .filter(|w| {
                (allow_reuse || !used.contains(w))
                    && slot
                        .iter()
                        .zip(w.bytes())
                        .all(|(&cell, b)| letters[cell] == 0 || letters[cell] == b)
            })
            .collect()
    }

    fn rec(
        slots: &[Slot],
        letters: &mut [u8],
        assigned: &mut [bool],
        by_len: &HashMap<usize, Vec<&'static str>>,
        index: &WordIndex,
        used: &mut HashSet<&'static str>,
        rng: &mut GameRng,
        allow_reuse: bool,
        budget: &mut u64,
    ) -> bool {
        if *budget == 0 {
            return false;
        }
        *budget -= 1;
        // Pick the unassigned slot with fewest candidates (MRV).
        let mut best: Option<(usize, Vec<&'static str>)> = None;
        for (i, slot) in slots.iter().enumerate() {
            if assigned[i] {
                continue;
            }
            let words = by_len.get(&slot.len()).map(|v| v.as_slice()).unwrap_or(&[]);
            let cands = candidates(slot, letters, words, index, used, allow_reuse);
            if cands.is_empty() {
                return false;
            }
            if best.as_ref().map(|(_, c)| cands.len() < c.len()).unwrap_or(true) {
                best = Some((i, cands));
                if best.as_ref().unwrap().1.len() == 1 {
                    break;
                }
            }
        }
        let Some((slot_idx, mut cands)) = best else {
            return true; // every slot fully crossed
        };
        // Shuffle candidate order (seeded), then try each.
        for i in (1..cands.len()).rev() {
            let j = rng.random_range(0..=i);
            cands.swap(i, j);
        }
        let slot = &slots[slot_idx];
        for word in cands {
            let mut placed: Vec<usize> = Vec::with_capacity(slot.len());
            for (&cell, b) in slot.iter().zip(word.bytes()) {
                if letters[cell] == 0 {
                    letters[cell] = b;
                    placed.push(cell);
                }
            }
            assigned[slot_idx] = true;
            used.insert(word);
            if rec(slots, letters, assigned, by_len, index, used, rng, allow_reuse, budget) {
                return true;
            }
            used.remove(word);
            assigned[slot_idx] = false;
            for cell in placed {
                letters[cell] = 0;
            }
            if *budget == 0 {
                return false;
            }
        }
        false
    }

    let mut letters = vec![0u8; cell_len];
    let mut assigned = vec![false; slots.len()];
    let mut used: HashSet<&'static str> = HashSet::new();
    rec(slots, &mut letters, &mut assigned, by_len, index, &mut used, rng, allow_reuse, budget)
        .then_some(letters)
}

fn generate(slots: &[Slot], cell_len: usize, seed: u64) -> Vec<u8> {
    let (by_len, _, index) = wordlist();
    for attempt in 0..64u64 {
        let mut rng = seeded(derive_seed(seed, attempt));
        let mut budget = 250_000u64;
        if let Some(solution) = fill(slots, cell_len, by_len, index, &mut rng, false, &mut budget) {
            return solution;
        }
    }
    // Fallback phase: allow word reuse (still fully clued, still valid).
    for attempt in 0..64u64 {
        let mut rng = seeded(derive_seed(seed, 10_000 + attempt));
        let mut budget = 250_000u64;
        if let Some(solution) = fill(slots, cell_len, by_len, index, &mut rng, true, &mut budget) {
            return solution;
        }
    }
    // Beyond the bounded phases, keep deriving fresh streams (the Tangram
    // precedent) rather than panicking in `Crossword::new`: the shipped
    // templates fill on an early attempt for observed seeds (the sweep
    // test covers hundreds of generations), and each retry is an
    // independent stream, so this loop terminates in practice.
    let mut attempt = 0u64;
    loop {
        let mut rng = seeded(derive_seed(seed, 20_000 + attempt));
        let mut budget = 250_000u64;
        if let Some(solution) = fill(slots, cell_len, by_len, index, &mut rng, true, &mut budget) {
            return solution;
        }
        attempt = attempt.wrapping_add(1);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn white_word(game: &Crossword, clue: &Clue) -> String {
        clue.cells.iter().map(|&c| game.solution_at(c) as char).collect()
    }

    #[test]
    fn templates_are_symmetric_with_valid_runs() {
        for difficulty in [PuzzleDifficulty::Easy, PuzzleDifficulty::Medium, PuzzleDifficulty::Hard]
        {
            let (width, height) = dims_for(difficulty);
            let rows = template_for(width, height, centre_checked(difficulty));
            assert_eq!(rows.len(), height, "{difficulty:?}");
            for row in &rows {
                assert_eq!(row.len(), width);
            }
            let black: Vec<bool> = rows.iter().flat_map(|r| r.bytes().map(|b| b == b'#')).collect();
            // 180-degree rotational symmetry.
            for r in 0..height {
                for c in 0..width {
                    assert_eq!(
                        black[r * width + c],
                        black[(height - 1 - r) * width + (width - 1 - c)],
                        "{difficulty:?} symmetry at ({r},{c})"
                    );
                }
            }
            // No 2-letter runs; every slot >= 3.
            let slots = extract_slots(&black, width, height);
            assert!(!slots.is_empty());
            for slot in &slots {
                assert!(slot.len() >= 3, "{difficulty:?} short slot {slot:?}");
            }
        }
    }

    #[test]
    fn generation_is_valid_and_deterministic() {
        for difficulty in [PuzzleDifficulty::Easy, PuzzleDifficulty::Medium, PuzzleDifficulty::Hard]
        {
            for seed in [0u64, 1, 2, 3] {
                let game = Crossword::new(difficulty, seed);
                let again = Crossword::new(difficulty, seed);
                assert_eq!(
                    game.solution, again.solution,
                    "{difficulty:?} seed {seed} not deterministic"
                );
                // Every white cell filled with A-Z; blacks are 0.
                for (i, &black) in game.black.iter().enumerate() {
                    if black {
                        assert_eq!(game.solution[i], 0);
                    } else {
                        assert!(
                            (b'A'..=b'Z').contains(&game.solution[i]),
                            "{difficulty:?} seed {seed} cell {i}"
                        );
                    }
                }
                // Every clue's word is in the clued wordlist.
                let (_, clue_map, _) = wordlist();
                assert_eq!(
                    game.clues.len(),
                    extract_slots(&game.black, game.width as usize, game.height as usize).len()
                );
                for clue in game.clues() {
                    let word = white_word(&game, clue);
                    assert!(clue_map.contains_key(word.as_str()), "unclued word {word}");
                    assert_eq!(clue.text, *clue_map[word.as_str()]);
                }
            }
        }
    }

    #[test]
    fn many_seeds_generate_for_each_size() {
        for difficulty in [PuzzleDifficulty::Easy, PuzzleDifficulty::Medium, PuzzleDifficulty::Hard]
        {
            for seed in 0..12u64 {
                let game = Crossword::new(difficulty, seed);
                assert_eq!(game.status(), PuzzleStatus::Ready);
            }
        }
    }

    #[test]
    fn fresh_seeds_generate_valid_clued_puzzles() {
        // Sweep seeds outside the small ranges above: generation must
        // succeed (never panic) and every slot must carry a real clue.
        let (_, clue_map, _) = wordlist();
        for difficulty in [
            PuzzleDifficulty::Easy,
            PuzzleDifficulty::Medium,
            PuzzleDifficulty::Hard,
            PuzzleDifficulty::Expert,
        ] {
            for seed in 0..200u64 {
                let game = Crossword::new(difficulty, seed);
                for (i, &black) in game.black.iter().enumerate() {
                    if black {
                        assert_eq!(game.solution[i], 0, "{difficulty:?} seed {seed} cell {i}");
                    } else {
                        assert!(
                            (b'A'..=b'Z').contains(&game.solution[i]),
                            "{difficulty:?} seed {seed} cell {i}"
                        );
                    }
                }
                assert_eq!(
                    game.clues.len(),
                    extract_slots(&game.black, game.width as usize, game.height as usize).len(),
                    "{difficulty:?} seed {seed}"
                );
                for clue in game.clues() {
                    let word = white_word(&game, clue);
                    assert!(clue_map.contains_key(word.as_str()), "unclued word {word}");
                    assert!(!clue.text.is_empty(), "empty clue text for {word}");
                }
            }
        }
    }

    #[test]
    fn set_erase_and_win() {
        let mut game = Crossword::new(PuzzleDifficulty::Easy, 7);
        let first_white = game.black.iter().position(|&b| !b).unwrap() as u16;
        let solution_letter = game.solution_at(first_white);
        let wrong = if solution_letter == b'A' { b'B' } else { b'A' };

        game.play((first_white, wrong), 100);
        assert_eq!(game.status(), PuzzleStatus::Playing);
        assert_eq!(game.entry_at(first_white), wrong);

        game.play((first_white, 0), 200);
        assert_eq!(game.entry_at(first_white), 0);

        // Fill everything correctly -> won; timer stops, result recorded.
        let solution = game.solution.clone();
        for (idx, &letter) in solution.iter().enumerate() {
            if letter != 0 {
                game.play((idx as u16, letter), 300);
            }
        }
        assert_eq!(game.status(), PuzzleStatus::Won);
        let result = game.result().expect("result on win");
        assert!(result.won);
        assert_eq!(result.difficulty, PuzzleDifficulty::Easy);

        // Moves after the win are ignored.
        let moves = game.moves_made();
        game.play((first_white, wrong), 400);
        assert_eq!(game.moves_made(), moves);
        assert_eq!(game.entry_at(first_white), solution_letter);
    }

    #[test]
    fn hint_reveals_counts_and_can_win() {
        let mut game = Crossword::new(PuzzleDifficulty::Easy, 9);
        let solution = game.solution.clone();
        // Fill all but one white cell correctly.
        let mut last_white = 0u16;
        for (idx, &letter) in solution.iter().enumerate() {
            if letter != 0 {
                last_white = idx as u16;
            }
        }
        for (idx, &letter) in solution.iter().enumerate() {
            if letter != 0 && idx as u16 != last_white {
                game.play((idx as u16, letter), 100);
            }
        }
        assert_eq!(game.entry_at(last_white), 0);
        let revealed = game.hint(Some(last_white), 200).expect("hint reveals");
        assert_eq!(revealed, (last_white, solution[last_white as usize]));
        assert_eq!(game.hints_used(), 1);
        assert_eq!(game.status(), PuzzleStatus::Won);
        assert_eq!(game.result().unwrap().hints_used, 1);
        assert!(game.result().unwrap().won);
        // No hints after the game is over.
        assert!(game.hint(None, 300).is_none());
    }

    #[test]
    fn hint_anywhere_picks_first_wrong_cell() {
        let mut game = Crossword::new(PuzzleDifficulty::Easy, 4);
        let first_white = game.black.iter().position(|&b| !b).unwrap() as u16;
        let wrong = if game.solution_at(first_white) == b'A' { b'B' } else { b'A' };
        game.play((first_white, wrong), 100);
        let revealed = game.hint(None, 200).expect("hint anywhere");
        assert_eq!(revealed.0, first_white);
        assert_eq!(game.entry_at(first_white), game.solution_at(first_white));
    }

    #[test]
    fn reveal_fills_grid_and_loses() {
        let mut game = Crossword::new(PuzzleDifficulty::Medium, 2);
        game.reveal(500);
        assert_eq!(game.status(), PuzzleStatus::Lost);
        assert_eq!(game.entries, game.solution);
        let result = game.result().unwrap();
        assert!(!result.won);
        // Reveal after the end is a no-op.
        game.play((0, b'A'), 600);
        assert_eq!(game.status(), PuzzleStatus::Lost);
    }

    #[test]
    fn encode_decode_round_trip_and_rejects_bad_codes() {
        let game = Crossword::new(PuzzleDifficulty::Medium, 3);
        for cell in [0u16, 5, 24, 48] {
            for letter in [0u8, b'A', b'M', b'Z'] {
                let mv = (cell, letter);
                if game.is_legal(mv) {
                    assert_eq!(game.decode_move(game.encode_move(mv)), Some(mv));
                }
            }
        }
        // Black cell and invalid letter never decode.
        let black_cell = game.black.iter().position(|&b| b).unwrap() as u16;
        assert_eq!(game.decode_move(game.encode_move((black_cell, b'A'))), None);
        assert_eq!(game.decode_move(((0u32) << 8) | 1), None);
        assert_eq!(game.decode_move(((0u32) << 8) | b'a' as u32), None);
    }

    #[test]
    fn fresh_state_changes_the_grid() {
        let game = Crossword::new(PuzzleDifficulty::Easy, 11);
        let next = game.fresh_state(11, 1);
        assert_ne!(next.solution, game.solution);
        assert_eq!(next.status(), PuzzleStatus::Ready);
    }

    #[test]
    fn rules_apply_and_outcome() {
        use crate::rules::{Outcome as O, Rules as _};
        let mut game = Crossword::new(PuzzleDifficulty::Easy, 5);
        assert_eq!(game.outcome(), O::Ongoing);
        let solution = game.solution.clone();
        for (idx, &letter) in solution.iter().enumerate() {
            if letter != 0 {
                assert!(game.is_legal((idx as u16, letter)));
                game.apply((idx as u16, letter));
            }
        }
        assert_eq!(game.outcome(), O::Won(0));
        let mut legal = Vec::new();
        game.legal_moves(&mut legal);
        assert!(legal.is_empty());
    }
}
