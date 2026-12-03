import { create } from 'zustand';
import AsyncStorage from '@react-native-async-storage/async-storage';
import * as Haptics from 'expo-haptics';
import { gameAudio } from '../hooks/useSoundAndHaptics';

const STORAGE_KEY = 'word-search-stats';

type Difficulty = 'easy' | 'medium' | 'hard';

interface Position {
  row: number;
  col: number;
}

interface Word {
  word: string;
  found: boolean;
  positions: Position[];
}

interface WordSearchState {
  grid: string[][];
  words: Word[];
  selectedCells: Position[];
  foundCells: Set<string>;
  gridSize: number;
  difficulty: Difficulty;
  gamesPlayed: number;
  gamesWon: number;
  isPlaying: boolean;
  timeElapsed: number;
  bestTime: number | null;

  initialize: () => Promise<void>;
  startGame: (difficulty: Difficulty) => void;
  selectCell: (row: number, col: number) => void;
  clearSelection: () => void;
  checkWord: () => void;
  incrementTime: () => void;
  resetGame: () => void;
}

const WORD_LISTS: Record<Difficulty, string[]> = {
  easy: [
    'CAT',
    'DOG',
    'SUN',
    'HAT',
    'RUN',
    'FUN',
    'BIG',
    'RED',
    'TOP',
    'CUP',
    'BAT',
    'MAP',
    'PEN',
    'BOX',
    'FOX',
    'HOP',
    'JOG',
    'MOP',
    'NUT',
    'PIG',
    'RAT',
    'VAN',
    'WEB',
    'ZIP',
    'BED',
    'BUS',
    'CAN',
    'DIG',
    'EGG',
    'FAN',
  ],
  medium: [
    'APPLE',
    'BEACH',
    'CANDY',
    'DANCE',
    'EAGLE',
    'FLAME',
    'GRAPE',
    'HOUSE',
    'JUICE',
    'KITE',
    'LEMON',
    'MONEY',
    'NIGHT',
    'OCEAN',
    'PIANO',
    'QUEEN',
    'RIVER',
    'STORM',
    'TIGER',
    'UNDER',
    'VOICE',
    'WATER',
    'YOUTH',
    'ZEBRA',
    'BRICK',
    'CHAIR',
    'DREAM',
    'EMPTY',
    'FROST',
    'GLASS',
    'HAPPY',
    'IMAGE',
  ],
  hard: [
    'ABSOLUTE',
    'BACTERIA',
    'CALENDAR',
    'DAUGHTER',
    'ELEPHANT',
    'FESTIVAL',
    'GEOMETRY',
    'HOSPITAL',
    'INNOCENT',
    'JUVENILE',
    'KEYBOARD',
    'LANGUAGE',
    'MAGNETIC',
    'NATIONAL',
    'OBSTACLE',
    'PARALLEL',
    'QUESTION',
    'RAILROAD',
    'SANDWICH',
    'TOGETHER',
    'UMBRELLA',
    'VACATION',
    'WORKSHOP',
    'YOURSELF',
  ],
};

const GRID_SIZES: Record<Difficulty, number> = {
  easy: 8,
  medium: 10,
  hard: 12,
};

const WORD_COUNTS: Record<Difficulty, number> = {
  easy: 5,
  medium: 7,
  hard: 9,
};

const DIRECTIONS = [
  { dr: 0, dc: 1 }, // right
  { dr: 1, dc: 0 }, // down
  { dr: 1, dc: 1 }, // diagonal down-right
  { dr: -1, dc: 1 }, // diagonal up-right
  { dr: 0, dc: -1 }, // left
  { dr: -1, dc: 0 }, // up
  { dr: -1, dc: -1 }, // diagonal up-left
  { dr: 1, dc: -1 }, // diagonal down-left
];

const triggerHaptic = (type: 'tap' | 'success' | 'error') => {
  switch (type) {
    case 'tap':
      Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light);
      break;
    case 'success':
      Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success);
      break;
    case 'error':
      Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Medium);
      break;
  }
};

const getRandomWords = (difficulty: Difficulty, count: number): string[] => {
  const wordList = [...WORD_LISTS[difficulty]];
  const selected: string[] = [];

  while (selected.length < count && wordList.length > 0) {
    const index = Math.floor(Math.random() * wordList.length);
    selected.push(wordList.splice(index, 1)[0]);
  }

  return selected;
};

const canPlaceWord = (
  grid: string[][],
  word: string,
  startRow: number,
  startCol: number,
  direction: { dr: number; dc: number },
): boolean => {
  const size = grid.length;

  for (let i = 0; i < word.length; i++) {
    const row = startRow + i * direction.dr;
    const col = startCol + i * direction.dc;

    if (row < 0 || row >= size || col < 0 || col >= size) return false;
    if (grid[row][col] !== '' && grid[row][col] !== word[i]) return false;
  }

  return true;
};

const placeWord = (
  grid: string[][],
  word: string,
  startRow: number,
  startCol: number,
  direction: { dr: number; dc: number },
): Position[] => {
  const positions: Position[] = [];

  for (let i = 0; i < word.length; i++) {
    const row = startRow + i * direction.dr;
    const col = startCol + i * direction.dc;
    grid[row][col] = word[i];
    positions.push({ row, col });
  }

  return positions;
};

const createGrid = (
  difficulty: Difficulty,
): { grid: string[][]; words: Word[] } => {
  const size = GRID_SIZES[difficulty];
  const wordCount = WORD_COUNTS[difficulty];
  const selectedWords = getRandomWords(difficulty, wordCount);

  const grid: string[][] = Array(size)
    .fill(null)
    .map(() => Array(size).fill(''));
  const words: Word[] = [];

  // Place words
  for (const word of selectedWords) {
    let placed = false;
    let attempts = 0;

    while (!placed && attempts < 100) {
      const direction =
        DIRECTIONS[Math.floor(Math.random() * DIRECTIONS.length)];
      const startRow = Math.floor(Math.random() * size);
      const startCol = Math.floor(Math.random() * size);

      if (canPlaceWord(grid, word, startRow, startCol, direction)) {
        const positions = placeWord(grid, word, startRow, startCol, direction);
        words.push({ word, found: false, positions });
        placed = true;
      }

      attempts++;
    }
  }

  // Fill empty cells with random letters
  const letters = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ';
  for (let row = 0; row < size; row++) {
    for (let col = 0; col < size; col++) {
      if (grid[row][col] === '') {
        grid[row][col] = letters[Math.floor(Math.random() * letters.length)];
      }
    }
  }

  return { grid, words };
};

const positionsMatch = (pos1: Position[], pos2: Position[]): boolean => {
  if (pos1.length !== pos2.length) return false;

  // Check forward
  const forwardMatch = pos1.every(
    (p, i) => p.row === pos2[i].row && p.col === pos2[i].col,
  );
  if (forwardMatch) return true;

  // Check reverse
  const reversed = [...pos2].reverse();
  return pos1.every(
    (p, i) => p.row === reversed[i].row && p.col === reversed[i].col,
  );
};

export const useWordSearchStore = create<WordSearchState>((set, get) => ({
  grid: [],
  words: [],
  selectedCells: [],
  foundCells: new Set(),
  gridSize: 8,
  difficulty: 'easy',
  gamesPlayed: 0,
  gamesWon: 0,
  isPlaying: false,
  timeElapsed: 0,
  bestTime: null,

  initialize: async () => {
    try {
      const saved = await AsyncStorage.getItem(STORAGE_KEY);
      if (saved) {
        const { gamesPlayed, gamesWon, bestTime } = JSON.parse(saved);
        set({ gamesPlayed, gamesWon, bestTime });
      }
    } catch (error) {
      console.error('Failed to load word search stats:', error);
    }
  },

  startGame: (difficulty: Difficulty) => {
    const { grid, words } = createGrid(difficulty);
    set({
      grid,
      words,
      selectedCells: [],
      foundCells: new Set(),
      gridSize: GRID_SIZES[difficulty],
      difficulty,
      isPlaying: true,
      timeElapsed: 0,
    });
  },

  selectCell: (row: number, col: number) => {
    const { selectedCells, gridSize } = get();
    gameAudio.select();

    // If no cells selected, start new selection
    if (selectedCells.length === 0) {
      set({ selectedCells: [{ row, col }] });
      return;
    }

    const lastCell = selectedCells[selectedCells.length - 1];

    // If clicking the same cell, do nothing
    if (lastCell.row === row && lastCell.col === col) {
      return;
    }

    // Check if the new cell is adjacent and in a valid direction
    const firstCell = selectedCells[0];

    if (selectedCells.length === 1) {
      // Second cell - establish direction
      const dr = Math.sign(row - firstCell.row);
      const dc = Math.sign(col - firstCell.col);

      // Must be adjacent
      const rowDiff = Math.abs(row - firstCell.row);
      const colDiff = Math.abs(col - firstCell.col);

      if (rowDiff <= 1 && colDiff <= 1) {
        set({ selectedCells: [...selectedCells, { row, col }] });
      }
    } else {
      // Subsequent cells - must continue in same direction
      const dr = Math.sign(selectedCells[1].row - firstCell.row);
      const dc = Math.sign(selectedCells[1].col - firstCell.col);

      const expectedRow = lastCell.row + dr;
      const expectedCol = lastCell.col + dc;

      if (
        row === expectedRow &&
        col === expectedCol &&
        row >= 0 &&
        row < gridSize &&
        col >= 0 &&
        col < gridSize
      ) {
        set({ selectedCells: [...selectedCells, { row, col }] });
      }
    }
  },

  clearSelection: () => {
    set({ selectedCells: [] });
  },

  checkWord: () => {
    const {
      selectedCells,
      words,
      foundCells,
      gamesPlayed,
      gamesWon,
      bestTime,
      timeElapsed,
    } = get();

    if (selectedCells.length < 2) {
      set({ selectedCells: [] });
      return;
    }

    // Find if selection matches any word
    const foundWord = words.find(
      (w) => !w.found && positionsMatch(selectedCells, w.positions),
    );

    if (foundWord) {
      gameAudio.impact();

      const newFoundCells = new Set(foundCells);
      selectedCells.forEach((pos) =>
        newFoundCells.add(`${pos.row}-${pos.col}`),
      );

      const newWords = words.map((w) =>
        w.word === foundWord.word ? { ...w, found: true } : w,
      );

      const allFound = newWords.every((w) => w.found);

      if (allFound) {
        // Game won!
        gameAudio.victory();
        const newGamesPlayed = gamesPlayed + 1;
        const newGamesWon = gamesWon + 1;
        const newBestTime =
          bestTime === null ? timeElapsed : Math.min(bestTime, timeElapsed);

        set({
          words: newWords,
          foundCells: newFoundCells,
          selectedCells: [],
          isPlaying: false,
          gamesPlayed: newGamesPlayed,
          gamesWon: newGamesWon,
          bestTime: newBestTime,
        });

        AsyncStorage.setItem(
          STORAGE_KEY,
          JSON.stringify({
            gamesPlayed: newGamesPlayed,
            gamesWon: newGamesWon,
            bestTime: newBestTime,
          }),
        );
      } else {
        set({
          words: newWords,
          foundCells: newFoundCells,
          selectedCells: [],
        });
      }
    } else {
      gameAudio.select();
      set({ selectedCells: [] });
    }
  },

  incrementTime: () => {
    const { isPlaying, timeElapsed } = get();
    if (isPlaying) {
      set({ timeElapsed: timeElapsed + 1 });
    }
  },

  resetGame: () => {
    const { difficulty } = get();
    const { grid, words } = createGrid(difficulty);
    set({
      grid,
      words,
      selectedCells: [],
      foundCells: new Set(),
      isPlaying: true,
      timeElapsed: 0,
    });
  },
}));
