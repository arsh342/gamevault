import { create } from 'zustand';
import AsyncStorage from '@react-native-async-storage/async-storage';
import * as Haptics from 'expo-haptics';
import { gameAudio } from '../hooks/useSoundAndHaptics';

// ==================== TYPES ====================
export type GameMode = 'ai' | 'local';
export type PlayerColor = 'blue' | 'red';
export type Difficulty = 'easy' | 'medium' | 'hard';

interface Line {
  row: number;
  col: number;
  isHorizontal: boolean;
  owner: PlayerColor | null;
}

interface Box {
  row: number;
  col: number;
  owner: PlayerColor | null;
}

interface Player {
  color: PlayerColor;
  name: string;
  score: number;
  isAI: boolean;
}

interface DotsBoxesState {
  // Game setup
  mode: GameMode;
  gridSize: number;
  difficulty: Difficulty;

  // Game state
  players: Player[];
  currentPlayerIndex: number;
  horizontalLines: (PlayerColor | null)[][];
  verticalLines: (PlayerColor | null)[][];
  boxes: (PlayerColor | null)[][];
  winner: PlayerColor | 'draw' | null;
  gameStarted: boolean;

  // Scores
  scores: { blue: number; red: number };

  // Actions
  setMode: (mode: GameMode) => void;
  setGridSize: (size: number) => void;
  setDifficulty: (difficulty: Difficulty) => void;
  setPlayerName: (color: PlayerColor, name: string) => void;
  startGame: () => void;
  makeMove: (row: number, col: number, isHorizontal: boolean) => void;
  resetGame: () => void;
  initialize: () => Promise<void>;
}

// ==================== HELPERS ====================
const STORAGE_KEYS = {
  scores: 'dotsboxes_scores',
  names: 'dotsboxes_names',
};

const triggerHaptic = (type: 'move' | 'capture' | 'win' | 'error') => {
  switch (type) {
    case 'move':
      Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light);
      break;
    case 'capture':
      Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Medium);
      break;
    case 'win':
      Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success);
      break;
    case 'error':
      Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error);
      break;
  }
};

const createEmptyGrid = <T>(
  rows: number,
  cols: number,
  defaultValue: T,
): T[][] => {
  return Array(rows)
    .fill(null)
    .map(() => Array(cols).fill(defaultValue));
};

const createInitialPlayers = (isAIMode: boolean): Player[] => [
  { color: 'blue', name: 'Player 1', score: 0, isAI: false },
  {
    color: 'red',
    name: isAIMode ? 'AI' : 'Player 2',
    score: 0,
    isAI: isAIMode,
  },
];

const checkBoxCompletion = (
  row: number,
  col: number,
  horizontalLines: (PlayerColor | null)[][],
  verticalLines: (PlayerColor | null)[][],
): boolean => {
  const top = horizontalLines[row]?.[col] !== null;
  const bottom = horizontalLines[row + 1]?.[col] !== null;
  const left = verticalLines[row]?.[col] !== null;
  const right = verticalLines[row]?.[col + 1] !== null;
  return top && bottom && left && right;
};

const getAvailableMoves = (
  gridSize: number,
  horizontalLines: (PlayerColor | null)[][],
  verticalLines: (PlayerColor | null)[][],
): { row: number; col: number; isHorizontal: boolean }[] => {
  const moves: { row: number; col: number; isHorizontal: boolean }[] = [];

  // Horizontal lines
  for (let row = 0; row <= gridSize; row++) {
    for (let col = 0; col < gridSize; col++) {
      if (horizontalLines[row][col] === null) {
        moves.push({ row, col, isHorizontal: true });
      }
    }
  }

  // Vertical lines
  for (let row = 0; row < gridSize; row++) {
    for (let col = 0; col <= gridSize; col++) {
      if (verticalLines[row][col] === null) {
        moves.push({ row, col, isHorizontal: false });
      }
    }
  }

  return moves;
};

const countBoxSides = (
  row: number,
  col: number,
  horizontalLines: (PlayerColor | null)[][],
  verticalLines: (PlayerColor | null)[][],
): number => {
  let count = 0;
  if (horizontalLines[row]?.[col] !== null) count++;
  if (horizontalLines[row + 1]?.[col] !== null) count++;
  if (verticalLines[row]?.[col] !== null) count++;
  if (verticalLines[row]?.[col + 1] !== null) count++;
  return count;
};

const getAIMove = (
  gridSize: number,
  horizontalLines: (PlayerColor | null)[][],
  verticalLines: (PlayerColor | null)[][],
  difficulty: Difficulty,
): { row: number; col: number; isHorizontal: boolean } | null => {
  const availableMoves = getAvailableMoves(
    gridSize,
    horizontalLines,
    verticalLines,
  );
  if (availableMoves.length === 0) return null;

  // Easy: Random move
  if (difficulty === 'easy') {
    return availableMoves[Math.floor(Math.random() * availableMoves.length)];
  }

  // Medium/Hard: Strategic moves

  // Priority 1: Complete a box (3 sides already drawn)
  for (const move of availableMoves) {
    const testH = horizontalLines.map((row) => [...row]);
    const testV = verticalLines.map((row) => [...row]);

    if (move.isHorizontal) {
      testH[move.row][move.col] = 'red';
    } else {
      testV[move.row][move.col] = 'red';
    }

    // Check if this move completes any box
    const boxesToCheck: { row: number; col: number }[] = [];
    if (move.isHorizontal) {
      if (move.row > 0) boxesToCheck.push({ row: move.row - 1, col: move.col });
      if (move.row < gridSize)
        boxesToCheck.push({ row: move.row, col: move.col });
    } else {
      if (move.col > 0) boxesToCheck.push({ row: move.row, col: move.col - 1 });
      if (move.col < gridSize)
        boxesToCheck.push({ row: move.row, col: move.col });
    }

    for (const box of boxesToCheck) {
      if (checkBoxCompletion(box.row, box.col, testH, testV)) {
        return move;
      }
    }
  }

  // Priority 2 (Hard only): Avoid giving opponent a box
  if (difficulty === 'hard') {
    const safeMoves = availableMoves.filter((move) => {
      const testH = horizontalLines.map((row) => [...row]);
      const testV = verticalLines.map((row) => [...row]);

      if (move.isHorizontal) {
        testH[move.row][move.col] = 'red';
      } else {
        testV[move.row][move.col] = 'red';
      }

      // Check adjacent boxes
      const boxesToCheck: { row: number; col: number }[] = [];
      if (move.isHorizontal) {
        if (move.row > 0)
          boxesToCheck.push({ row: move.row - 1, col: move.col });
        if (move.row < gridSize)
          boxesToCheck.push({ row: move.row, col: move.col });
      } else {
        if (move.col > 0)
          boxesToCheck.push({ row: move.row, col: move.col - 1 });
        if (move.col < gridSize)
          boxesToCheck.push({ row: move.row, col: move.col });
      }

      // Avoid moves that give opponent 3 sides
      for (const box of boxesToCheck) {
        const sides = countBoxSides(box.row, box.col, testH, testV);
        if (sides === 3) return false;
      }

      return true;
    });

    if (safeMoves.length > 0) {
      return safeMoves[Math.floor(Math.random() * safeMoves.length)];
    }
  }

  // Fallback: Random move
  return availableMoves[Math.floor(Math.random() * availableMoves.length)];
};

// ==================== STORE ====================
export const useDotsBoxesStore = create<DotsBoxesState>((set, get) => ({
  mode: 'ai',
  gridSize: 4,
  difficulty: 'medium',
  players: createInitialPlayers(true),
  currentPlayerIndex: 0,
  horizontalLines: createEmptyGrid(5, 4, null),
  verticalLines: createEmptyGrid(4, 5, null),
  boxes: createEmptyGrid(4, 4, null),
  winner: null,
  gameStarted: false,
  scores: { blue: 0, red: 0 },

  initialize: async () => {
    try {
      const [savedScores, savedNames] = await Promise.all([
        AsyncStorage.getItem(STORAGE_KEYS.scores),
        AsyncStorage.getItem(STORAGE_KEYS.names),
      ]);

      if (savedScores) {
        set({ scores: JSON.parse(savedScores) });
      }

      if (savedNames) {
        const names = JSON.parse(savedNames);
        const state = get();
        const updatedPlayers = state.players.map((p) => ({
          ...p,
          name: names[p.color] || p.name,
        }));
        set({ players: updatedPlayers });
      }
    } catch (error) {
      console.error('Failed to load saved data:', error);
    }
  },

  setMode: (mode) => {
    const players = createInitialPlayers(mode === 'ai');
    set({ mode, players });
  },

  setGridSize: (gridSize) => set({ gridSize }),

  setDifficulty: (difficulty) => set({ difficulty }),

  setPlayerName: (color, name) => {
    const state = get();
    const updatedPlayers = state.players.map((p) =>
      p.color === color ? { ...p, name } : p,
    );
    set({ players: updatedPlayers });

    // Save names
    const names = { blue: updatedPlayers[0].name, red: updatedPlayers[1].name };
    AsyncStorage.setItem(STORAGE_KEYS.names, JSON.stringify(names));
  },

  startGame: () => {
    const { gridSize } = get();
    set({
      horizontalLines: createEmptyGrid(gridSize + 1, gridSize, null),
      verticalLines: createEmptyGrid(gridSize, gridSize + 1, null),
      boxes: createEmptyGrid(gridSize, gridSize, null),
      currentPlayerIndex: 0,
      winner: null,
      gameStarted: true,
      players: get().players.map((p) => ({ ...p, score: 0 })),
    });
  },

  makeMove: (row, col, isHorizontal) => {
    const state = get();
    const {
      horizontalLines,
      verticalLines,
      boxes,
      players,
      currentPlayerIndex,
      gridSize,
      mode,
      difficulty,
    } = state;

    if (state.winner) return;

    // Check if line is already taken
    if (isHorizontal) {
      if (horizontalLines[row][col] !== null) {
        gameAudio.select();
        return;
      }
    } else {
      if (verticalLines[row][col] !== null) {
        gameAudio.select();
        return;
      }
    }

    const currentPlayer = players[currentPlayerIndex];

    // Place the line
    const newHorizontalLines = horizontalLines.map((r) => [...r]);
    const newVerticalLines = verticalLines.map((r) => [...r]);

    if (isHorizontal) {
      newHorizontalLines[row][col] = currentPlayer.color;
    } else {
      newVerticalLines[row][col] = currentPlayer.color;
    }

    // Check for completed boxes
    const newBoxes = boxes.map((r) => [...r]);
    let boxesCompleted = 0;

    const boxesToCheck: { row: number; col: number }[] = [];
    if (isHorizontal) {
      if (row > 0) boxesToCheck.push({ row: row - 1, col });
      if (row < gridSize) boxesToCheck.push({ row, col });
    } else {
      if (col > 0) boxesToCheck.push({ row, col: col - 1 });
      if (col < gridSize) boxesToCheck.push({ row, col });
    }

    for (const box of boxesToCheck) {
      if (
        newBoxes[box.row][box.col] === null &&
        checkBoxCompletion(
          box.row,
          box.col,
          newHorizontalLines,
          newVerticalLines,
        )
      ) {
        newBoxes[box.row][box.col] = currentPlayer.color;
        boxesCompleted++;
      }
    }

    // Update player scores
    const newPlayers = players.map((p, idx) =>
      idx === currentPlayerIndex
        ? { ...p, score: p.score + boxesCompleted }
        : p,
    );

    if (boxesCompleted > 0) {
      gameAudio.impact();
    } else {
      gameAudio.move();
    }

    // Check for game end
    const totalBoxes = gridSize * gridSize;
    const filledBoxes = newBoxes.flat().filter((b) => b !== null).length;

    let winner: PlayerColor | 'draw' | null = null;
    if (filledBoxes === totalBoxes) {
      const blueScore = newPlayers[0].score;
      const redScore = newPlayers[1].score;

      if (blueScore > redScore) {
        winner = 'blue';
      } else if (redScore > blueScore) {
        winner = 'red';
      } else {
        winner = 'draw';
      }

      if (winner === 'draw') {
        gameAudio.draw();
      } else {
        gameAudio.victory();
      }

      // Update stored scores
      const newScores = { ...state.scores };
      if (winner === 'blue') newScores.blue++;
      else if (winner === 'red') newScores.red++;

      AsyncStorage.setItem(STORAGE_KEYS.scores, JSON.stringify(newScores));
      set({ scores: newScores });
    }

    // Next player (same player if they completed a box)
    const nextPlayerIndex =
      boxesCompleted > 0 ? currentPlayerIndex : (currentPlayerIndex + 1) % 2;

    set({
      horizontalLines: newHorizontalLines,
      verticalLines: newVerticalLines,
      boxes: newBoxes,
      players: newPlayers,
      currentPlayerIndex: nextPlayerIndex,
      winner,
    });

    // AI move
    if (!winner && mode === 'ai' && nextPlayerIndex === 1) {
      setTimeout(() => {
        const aiMove = getAIMove(
          gridSize,
          newHorizontalLines,
          newVerticalLines,
          difficulty,
        );
        if (aiMove) {
          get().makeMove(aiMove.row, aiMove.col, aiMove.isHorizontal);
        }
      }, 500);
    }
  },

  resetGame: () => {
    const { gridSize, mode } = get();
    set({
      horizontalLines: createEmptyGrid(gridSize + 1, gridSize, null),
      verticalLines: createEmptyGrid(gridSize, gridSize + 1, null),
      boxes: createEmptyGrid(gridSize, gridSize, null),
      currentPlayerIndex: 0,
      winner: null,
      players: createInitialPlayers(mode === 'ai').map((p, i) => ({
        ...p,
        name: get().players[i]?.name || p.name,
        score: 0,
      })),
    });
  },
}));
