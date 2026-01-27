import { create } from 'zustand';
import AsyncStorage from '@react-native-async-storage/async-storage';
import * as Haptics from 'expo-haptics';
import { gameAudio } from '../hooks/useSoundAndHaptics';

// ==================== TYPES ====================
export type Difficulty = 'easy' | 'medium' | 'hard' | 'expert';
type Cell = number | null;
type Grid = Cell[][];

interface SudokuState {
  puzzle: Grid;
  solution: Grid;
  userGrid: Grid;
  initialGrid: Grid;
  selectedCell: { row: number; col: number } | null;
  difficulty: Difficulty;
  mistakes: number;
  maxMistakes: number;
  timer: number;
  isRunning: boolean;
  isComplete: boolean;
  gameOver: boolean;
  notes: boolean[][][];
  notesMode: boolean;
  hintsUsed: number;
  scores: Record<Difficulty, { best: number; games: number; wins: number }>;

  // Actions
  initialize: () => Promise<void>;
  setDifficulty: (difficulty: Difficulty) => void;
  startGame: () => void;
  selectCell: (row: number, col: number) => void;
  enterNumber: (num: number) => void;
  clearCell: () => void;
  toggleNotesMode: () => void;
  useHint: () => void;
  tick: () => void;
  resetGame: () => void;
  pauseGame: () => void;
  resumeGame: () => void;
}

// ==================== HELPERS ====================
const STORAGE_KEY = 'sudoku_scores_v1';

const triggerHaptic = (type: 'tap' | 'success' | 'error') => {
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
  }
};

// Generate a valid Sudoku puzzle
const generateSudoku = (
  difficulty: Difficulty,
): { puzzle: Grid; solution: Grid } => {
  // Create a solved grid first
  const solution = createSolvedGrid();

  // Remove numbers based on difficulty
  const cellsToRemove = {
    easy: 35,
    medium: 45,
    hard: 52,
    expert: 58,
  }[difficulty];

  const puzzle = solution.map((row) => [...row]);
  let removed = 0;

  while (removed < cellsToRemove) {
    const row = Math.floor(Math.random() * 9);
    const col = Math.floor(Math.random() * 9);

    if (puzzle[row][col] !== null) {
      puzzle[row][col] = null;
      removed++;
    }
  }

  return { puzzle, solution };
};

const createSolvedGrid = (): Grid => {
  const grid: Grid = Array(9)
    .fill(null)
    .map(() => Array(9).fill(null));
  fillGrid(grid);
  return grid;
};

const fillGrid = (grid: Grid): boolean => {
  for (let row = 0; row < 9; row++) {
    for (let col = 0; col < 9; col++) {
      if (grid[row][col] === null) {
        const numbers = shuffleArray([1, 2, 3, 4, 5, 6, 7, 8, 9]);

        for (const num of numbers) {
          if (isValidPlacement(grid, row, col, num)) {
            grid[row][col] = num;

            if (fillGrid(grid)) {
              return true;
            }

            grid[row][col] = null;
          }
        }

        return false;
      }
    }
  }
  return true;
};

const isValidPlacement = (
  grid: Grid,
  row: number,
  col: number,
  num: number,
): boolean => {
  // Check row
  if (grid[row].includes(num)) return false;

  // Check column
  for (let r = 0; r < 9; r++) {
    if (grid[r][col] === num) return false;
  }

  // Check 3x3 box
  const boxRow = Math.floor(row / 3) * 3;
  const boxCol = Math.floor(col / 3) * 3;

  for (let r = boxRow; r < boxRow + 3; r++) {
    for (let c = boxCol; c < boxCol + 3; c++) {
      if (grid[r][c] === num) return false;
    }
  }

  return true;
};

const shuffleArray = <T>(array: T[]): T[] => {
  const shuffled = [...array];
  for (let i = shuffled.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1));
    [shuffled[i], shuffled[j]] = [shuffled[j], shuffled[i]];
  }
  return shuffled;
};

const createEmptyNotes = (): boolean[][][] => {
  return Array(9)
    .fill(null)
    .map(() =>
      Array(9)
        .fill(null)
        .map(() => Array(9).fill(false)),
    );
};

const checkComplete = (userGrid: Grid, solution: Grid): boolean => {
  for (let row = 0; row < 9; row++) {
    for (let col = 0; col < 9; col++) {
      if (userGrid[row][col] !== solution[row][col]) {
        return false;
      }
    }
  }
  return true;
};

// ==================== STORE ====================
export const useSudokuStore = create<SudokuState>((set, get) => ({
  puzzle: [],
  solution: [],
  userGrid: [],
  initialGrid: [],
  selectedCell: null,
  difficulty: 'easy',
  mistakes: 0,
  maxMistakes: 3,
  timer: 0,
  isRunning: false,
  isComplete: false,
  gameOver: false,
  notes: [],
  notesMode: false,
  hintsUsed: 0,
  scores: {
    easy: { best: 0, games: 0, wins: 0 },
    medium: { best: 0, games: 0, wins: 0 },
    hard: { best: 0, games: 0, wins: 0 },
    expert: { best: 0, games: 0, wins: 0 },
  },

  initialize: async () => {
    try {
      const stored = await AsyncStorage.getItem(STORAGE_KEY);
      if (stored) {
        const scores = JSON.parse(stored);
        set({ scores });
      }
    } catch (error) {
      console.error('Error loading sudoku scores:', error);
    }
  },

  setDifficulty: (difficulty) => {
    set({ difficulty });
  },

  startGame: () => {
    const { difficulty } = get();
    const { puzzle, solution } = generateSudoku(difficulty);
    const userGrid = puzzle.map((row) => [...row]);
    const initialGrid = puzzle.map((row) => [...row]);

    set({
      puzzle,
      solution,
      userGrid,
      initialGrid,
      selectedCell: null,
      mistakes: 0,
      timer: 0,
      isRunning: true,
      isComplete: false,
      gameOver: false,
      notes: createEmptyNotes(),
      notesMode: false,
      hintsUsed: 0,
    });
  },

  selectCell: (row, col) => {
    const { initialGrid } = get();
    // Only allow selecting cells that weren't pre-filled
    if (initialGrid[row][col] === null) {
      set({ selectedCell: { row, col } });
      gameAudio.select();
    }
  },

  enterNumber: (num) => {
    const {
      selectedCell,
      userGrid,
      solution,
      initialGrid,
      mistakes,
      maxMistakes,
      notesMode,
      notes,
    } = get();

    if (!selectedCell || get().gameOver || get().isComplete) return;

    const { row, col } = selectedCell;

    // Can't change pre-filled cells
    if (initialGrid[row][col] !== null) return;

    if (notesMode) {
      // Toggle note
      const newNotes = notes.map((r) => r.map((c) => [...c]));
      newNotes[row][col][num - 1] = !newNotes[row][col][num - 1];
      set({ notes: newNotes });
      gameAudio.select();
    } else {
      // Enter number
      const newGrid = userGrid.map((r) => [...r]);
      newGrid[row][col] = num;

      // Clear notes for this cell
      const newNotes = notes.map((r) => r.map((c) => [...c]));
      newNotes[row][col] = Array(9).fill(false);

      if (solution[row][col] !== num) {
        // Wrong answer
        const newMistakes = mistakes + 1;
        gameAudio.defeat();

        if (newMistakes >= maxMistakes) {
          set({
            userGrid: newGrid,
            mistakes: newMistakes,
            gameOver: true,
            isRunning: false,
            notes: newNotes,
          });
        } else {
          set({ userGrid: newGrid, mistakes: newMistakes, notes: newNotes });
        }
      } else {
        // Correct
        gameAudio.move();
        set({ userGrid: newGrid, notes: newNotes });

        // Check if complete
        if (checkComplete(newGrid, solution)) {
          const { timer, difficulty, scores } = get();
          gameAudio.victory();

          const newScores = { ...scores };
          newScores[difficulty] = {
            best:
              newScores[difficulty].best === 0
                ? timer
                : Math.min(newScores[difficulty].best, timer),
            games: newScores[difficulty].games + 1,
            wins: newScores[difficulty].wins + 1,
          };

          AsyncStorage.setItem(STORAGE_KEY, JSON.stringify(newScores));

          set({ isComplete: true, isRunning: false, scores: newScores });
        }
      }
    }
  },

  clearCell: () => {
    const { selectedCell, userGrid, initialGrid, notes } = get();

    if (!selectedCell) return;

    const { row, col } = selectedCell;

    // Can't clear pre-filled cells
    if (initialGrid[row][col] !== null) return;

    const newGrid = userGrid.map((r) => [...r]);
    newGrid[row][col] = null;

    const newNotes = notes.map((r) => r.map((c) => [...c]));
    newNotes[row][col] = Array(9).fill(false);

    set({ userGrid: newGrid, notes: newNotes });
    gameAudio.select();
  },

  toggleNotesMode: () => {
    set((state) => ({ notesMode: !state.notesMode }));
    gameAudio.select();
  },

  useHint: () => {
    const { selectedCell, userGrid, solution, initialGrid, hintsUsed } = get();

    if (!selectedCell) return;

    const { row, col } = selectedCell;

    // Can't hint on pre-filled cells
    if (initialGrid[row][col] !== null) return;

    // Already correct
    if (userGrid[row][col] === solution[row][col]) return;

    const newGrid = userGrid.map((r) => [...r]);
    newGrid[row][col] = solution[row][col];

    set({ userGrid: newGrid, hintsUsed: hintsUsed + 1 });
    gameAudio.impact();

    // Check if complete
    if (checkComplete(newGrid, solution)) {
      set({ isComplete: true, isRunning: false });
    }
  },

  tick: () => {
    const { isRunning, gameOver, isComplete } = get();
    if (isRunning && !gameOver && !isComplete) {
      set((state) => ({ timer: state.timer + 1 }));
    }
  },

  resetGame: () => {
    get().startGame();
  },

  pauseGame: () => {
    set({ isRunning: false });
  },

  resumeGame: () => {
    set({ isRunning: true });
  },
}));
