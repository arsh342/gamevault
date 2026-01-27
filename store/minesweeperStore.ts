import { create } from 'zustand';
import AsyncStorage from '@react-native-async-storage/async-storage';
import * as Haptics from 'expo-haptics';
import { gameAudio } from '../hooks/useSoundAndHaptics';

// ==================== TYPES ====================
export type Difficulty = 'easy' | 'medium' | 'hard';
export type CellState = 'hidden' | 'revealed' | 'flagged';

export interface Cell {
  isMine: boolean;
  adjacentMines: number;
  state: CellState;
}

interface DifficultyConfig {
  rows: number;
  cols: number;
  mines: number;
}

interface MinesweeperState {
  grid: Cell[][];
  difficulty: Difficulty;
  rows: number;
  cols: number;
  mines: number;
  minesRemaining: number;
  isPlaying: boolean;
  gameOver: boolean;
  won: boolean;
  timer: number;
  isFirstClick: boolean;
  flagMode: boolean;
  stats: Record<
    Difficulty,
    { played: number; won: number; bestTime: number | null }
  >;

  // Actions
  initialize: () => Promise<void>;
  setDifficulty: (difficulty: Difficulty) => void;
  startGame: () => void;
  revealCell: (row: number, col: number) => void;
  toggleFlag: (row: number, col: number) => void;
  toggleFlagMode: () => void;
  tick: () => void;
  resetGame: () => void;
}

// ==================== CONSTANTS ====================
const STORAGE_KEY = 'minesweeper_stats_v1';

const DIFFICULTY_CONFIG: Record<Difficulty, DifficultyConfig> = {
  easy: { rows: 8, cols: 8, mines: 10 },
  medium: { rows: 12, cols: 10, mines: 25 },
  hard: { rows: 16, cols: 12, mines: 50 },
};

const triggerHaptic = (type: 'tap' | 'success' | 'error' | 'flag') => {
  switch (type) {
    case 'tap':
      Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light);
      break;
    case 'success':
      Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success);
      break;
    case 'error':
      Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error);
      break;
    case 'flag':
      Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Medium);
      break;
  }
};

const createEmptyGrid = (rows: number, cols: number): Cell[][] => {
  return Array(rows)
    .fill(null)
    .map(() =>
      Array(cols)
        .fill(null)
        .map(() => ({
          isMine: false,
          adjacentMines: 0,
          state: 'hidden' as CellState,
        })),
    );
};

const placeMines = (
  grid: Cell[][],
  mines: number,
  excludeRow: number,
  excludeCol: number,
): Cell[][] => {
  const rows = grid.length;
  const cols = grid[0].length;
  const newGrid = grid.map((row) => row.map((cell) => ({ ...cell })));

  let placedMines = 0;
  while (placedMines < mines) {
    const row = Math.floor(Math.random() * rows);
    const col = Math.floor(Math.random() * cols);

    // Don't place mine on first click or adjacent cells
    const isExcluded =
      Math.abs(row - excludeRow) <= 1 && Math.abs(col - excludeCol) <= 1;

    if (!newGrid[row][col].isMine && !isExcluded) {
      newGrid[row][col].isMine = true;
      placedMines++;
    }
  }

  // Calculate adjacent mines
  for (let row = 0; row < rows; row++) {
    for (let col = 0; col < cols; col++) {
      if (!newGrid[row][col].isMine) {
        let count = 0;
        for (let dr = -1; dr <= 1; dr++) {
          for (let dc = -1; dc <= 1; dc++) {
            const nr = row + dr;
            const nc = col + dc;
            if (
              nr >= 0 &&
              nr < rows &&
              nc >= 0 &&
              nc < cols &&
              newGrid[nr][nc].isMine
            ) {
              count++;
            }
          }
        }
        newGrid[row][col].adjacentMines = count;
      }
    }
  }

  return newGrid;
};

const floodReveal = (grid: Cell[][], row: number, col: number): Cell[][] => {
  const rows = grid.length;
  const cols = grid[0].length;
  const newGrid = grid.map((r) => r.map((c) => ({ ...c })));

  const stack: [number, number][] = [[row, col]];

  while (stack.length > 0) {
    const [r, c] = stack.pop()!;

    if (r < 0 || r >= rows || c < 0 || c >= cols) continue;
    if (newGrid[r][c].state !== 'hidden') continue;

    newGrid[r][c].state = 'revealed';

    if (newGrid[r][c].adjacentMines === 0 && !newGrid[r][c].isMine) {
      for (let dr = -1; dr <= 1; dr++) {
        for (let dc = -1; dc <= 1; dc++) {
          if (dr !== 0 || dc !== 0) {
            stack.push([r + dr, c + dc]);
          }
        }
      }
    }
  }

  return newGrid;
};

const checkWin = (grid: Cell[][]): boolean => {
  for (const row of grid) {
    for (const cell of row) {
      if (!cell.isMine && cell.state === 'hidden') {
        return false;
      }
    }
  }
  return true;
};

const revealAllMines = (grid: Cell[][]): Cell[][] => {
  return grid.map((row) =>
    row.map((cell) => ({
      ...cell,
      state: cell.isMine ? 'revealed' : cell.state,
    })),
  );
};

// ==================== STORE ====================
export const useMinesweeperStore = create<MinesweeperState>((set, get) => ({
  grid: [],
  difficulty: 'easy',
  rows: 8,
  cols: 8,
  mines: 10,
  minesRemaining: 10,
  isPlaying: false,
  gameOver: false,
  won: false,
  timer: 0,
  isFirstClick: true,
  flagMode: false,
  stats: {
    easy: { played: 0, won: 0, bestTime: null },
    medium: { played: 0, won: 0, bestTime: null },
    hard: { played: 0, won: 0, bestTime: null },
  },

  initialize: async () => {
    try {
      const saved = await AsyncStorage.getItem(STORAGE_KEY);
      if (saved) {
        const stats = JSON.parse(saved);
        set({ stats });
      }
    } catch (error) {
      console.error('Failed to load stats:', error);
    }
  },

  setDifficulty: (difficulty: Difficulty) => {
    const config = DIFFICULTY_CONFIG[difficulty];
    set({
      difficulty,
      rows: config.rows,
      cols: config.cols,
      mines: config.mines,
    });
  },

  startGame: () => {
    const { rows, cols, mines } = get();
    const grid = createEmptyGrid(rows, cols);

    set({
      grid,
      minesRemaining: mines,
      isPlaying: true,
      gameOver: false,
      won: false,
      timer: 0,
      isFirstClick: true,
      flagMode: false,
    });
  },

  revealCell: (row: number, col: number) => {
    const {
      grid,
      isFirstClick,
      mines,
      gameOver,
      flagMode,
      difficulty,
      stats,
      timer,
    } = get();

    if (gameOver) return;

    const cell = grid[row][col];

    // In flag mode, toggle flag instead
    if (flagMode) {
      get().toggleFlag(row, col);
      return;
    }

    if (cell.state !== 'hidden') return;

    gameAudio.move();

    let newGrid = grid;

    // First click - place mines avoiding this cell
    if (isFirstClick) {
      newGrid = placeMines(grid, mines, row, col);
      set({ isFirstClick: false });
    }

    // Hit a mine
    if (newGrid[row][col].isMine) {
      gameAudio.defeat();
      newGrid = revealAllMines(newGrid);
      newGrid[row][col] = { ...newGrid[row][col], state: 'revealed' };

      // Update stats
      const newStats = { ...stats };
      newStats[difficulty].played += 1;
      AsyncStorage.setItem(STORAGE_KEY, JSON.stringify(newStats)).catch(
        console.error,
      );

      set({
        grid: newGrid,
        gameOver: true,
        won: false,
        isPlaying: false,
        stats: newStats,
      });
      return;
    }

    // Reveal cell(s)
    newGrid = floodReveal(newGrid, row, col);

    // Check win
    if (checkWin(newGrid)) {
      gameAudio.victory();

      // Update stats
      const newStats = { ...stats };
      newStats[difficulty].played += 1;
      newStats[difficulty].won += 1;
      if (
        newStats[difficulty].bestTime === null ||
        timer < newStats[difficulty].bestTime
      ) {
        newStats[difficulty].bestTime = timer;
      }
      AsyncStorage.setItem(STORAGE_KEY, JSON.stringify(newStats)).catch(
        console.error,
      );

      set({
        grid: newGrid,
        gameOver: true,
        won: true,
        isPlaying: false,
        stats: newStats,
      });
      return;
    }

    set({ grid: newGrid });
  },

  toggleFlag: (row: number, col: number) => {
    const { grid, minesRemaining, gameOver } = get();

    if (gameOver) return;

    const cell = grid[row][col];
    if (cell.state === 'revealed') return;

    gameAudio.impact();

    const newGrid = grid.map((r) => r.map((c) => ({ ...c })));

    if (cell.state === 'hidden') {
      newGrid[row][col].state = 'flagged';
      set({ grid: newGrid, minesRemaining: minesRemaining - 1 });
    } else {
      newGrid[row][col].state = 'hidden';
      set({ grid: newGrid, minesRemaining: minesRemaining + 1 });
    }
  },

  toggleFlagMode: () => {
    gameAudio.select();
    set({ flagMode: !get().flagMode });
  },

  tick: () => {
    const { isPlaying, gameOver, isFirstClick } = get();
    if (isPlaying && !gameOver && !isFirstClick) {
      set({ timer: get().timer + 1 });
    }
  },

  resetGame: () => {
    get().startGame();
  },
}));
