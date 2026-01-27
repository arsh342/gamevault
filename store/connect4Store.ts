import { create } from 'zustand';
import { Platform } from 'react-native';
import * as Haptics from 'expo-haptics';
import AsyncStorage from '@react-native-async-storage/async-storage';
import { gameAudio } from '../hooks/useSoundAndHaptics';

// Types
export type GameMode = 'ai' | 'multiplayer';
export type Difficulty = 'easy' | 'medium' | 'hard';
type Player = 'Red' | 'Yellow';
type Cell = Player | null;
type Board = Cell[][];

export interface Move {
  player: Player;
  column: number;
  row: number;
  timestamp: number;
}

export interface GameHistory {
  mode: GameMode;
  playerRedName: string;
  playerYellowName: string;
  playerChoice: Player;
  winner: Player | 'draw';
  moves: Move[];
  timestamp: number;
}

interface Scores {
  ai: { Red: number; Yellow: number };
  multiplayer: { Red: number; Yellow: number };
}

interface Connect4State {
  mode: GameMode;
  difficulty: Difficulty;
  board: Board;
  currentPlayer: Player;
  winner: Player | 'draw' | null;
  scores: Scores;
  moveHistory: Move[];
  isAIThinking: boolean;
  playerChoice: Player;
  playerRedName: string;
  playerYellowName: string;
  gameHistory: GameHistory[];
  winningCells: [number, number][];
  setMode: (mode: GameMode) => void;
  setDifficulty: (difficulty: Difficulty) => void;
  makeMove: (column: number) => void;
  resetGame: () => void;
  resetScores: () => void;
  setPlayerChoice: (choice: Player) => void;
  setPlayerRedName: (name: string) => void;
  setPlayerYellowName: (name: string) => void;
  deleteHistoryItem: (index: number) => void;
  initialize: () => Promise<void>;
}

// Constants
const ROWS = 6;
const COLS = 7;
const AI_MOVE_DELAY_MS = 500;

const STORAGE_KEYS = {
  SCORES: 'connect4_scores',
  HISTORY: 'connect4_history',
  NAMES: 'connect4_names',
} as const;

const createEmptyBoard = (): Board => {
  return Array(ROWS)
    .fill(null)
    .map(() => Array(COLS).fill(null));
};

// Storage helpers
const storageHelpers = {
  async saveScores(scores: Scores): Promise<void> {
    try {
      await AsyncStorage.setItem(STORAGE_KEYS.SCORES, JSON.stringify(scores));
    } catch (e) {
      console.error('Failed to save scores:', e);
    }
  },
  async loadScores(): Promise<Scores | null> {
    try {
      const jsonValue = await AsyncStorage.getItem(STORAGE_KEYS.SCORES);
      return jsonValue ? JSON.parse(jsonValue) : null;
    } catch (e) {
      console.error('Failed to load scores:', e);
      return null;
    }
  },
  async saveHistory(history: GameHistory[]): Promise<void> {
    try {
      await AsyncStorage.setItem(STORAGE_KEYS.HISTORY, JSON.stringify(history));
    } catch (e) {
      console.error('Failed to save history:', e);
    }
  },
  async loadHistory(): Promise<GameHistory[] | null> {
    try {
      const jsonValue = await AsyncStorage.getItem(STORAGE_KEYS.HISTORY);
      return jsonValue ? JSON.parse(jsonValue) : null;
    } catch (e) {
      console.error('Failed to load history:', e);
      return null;
    }
  },
  async saveNames(
    playerRedName: string,
    playerYellowName: string,
  ): Promise<void> {
    try {
      await AsyncStorage.setItem(
        STORAGE_KEYS.NAMES,
        JSON.stringify({ playerRedName, playerYellowName }),
      );
    } catch (e) {
      console.error('Failed to save names:', e);
    }
  },
  async loadNames(): Promise<{
    playerRedName: string;
    playerYellowName: string;
  } | null> {
    try {
      const jsonValue = await AsyncStorage.getItem(STORAGE_KEYS.NAMES);
      return jsonValue ? JSON.parse(jsonValue) : null;
    } catch (e) {
      console.error('Failed to load names:', e);
      return null;
    }
  },
};

// Game logic helpers
const gameHelpers = {
  getLowestEmptyRow(board: Board, col: number): number {
    for (let row = ROWS - 1; row >= 0; row--) {
      if (board[row][col] === null) {
        return row;
      }
    }
    return -1;
  },

  checkWinner(board: Board): {
    winner: Player | 'draw' | null;
    winningCells: [number, number][];
  } {
    // Check horizontal
    for (let row = 0; row < ROWS; row++) {
      for (let col = 0; col <= COLS - 4; col++) {
        const cell = board[row][col];
        if (
          cell &&
          cell === board[row][col + 1] &&
          cell === board[row][col + 2] &&
          cell === board[row][col + 3]
        ) {
          return {
            winner: cell,
            winningCells: [
              [row, col],
              [row, col + 1],
              [row, col + 2],
              [row, col + 3],
            ],
          };
        }
      }
    }

    // Check vertical
    for (let row = 0; row <= ROWS - 4; row++) {
      for (let col = 0; col < COLS; col++) {
        const cell = board[row][col];
        if (
          cell &&
          cell === board[row + 1][col] &&
          cell === board[row + 2][col] &&
          cell === board[row + 3][col]
        ) {
          return {
            winner: cell,
            winningCells: [
              [row, col],
              [row + 1, col],
              [row + 2, col],
              [row + 3, col],
            ],
          };
        }
      }
    }

    // Check diagonal (bottom-left to top-right)
    for (let row = 3; row < ROWS; row++) {
      for (let col = 0; col <= COLS - 4; col++) {
        const cell = board[row][col];
        if (
          cell &&
          cell === board[row - 1][col + 1] &&
          cell === board[row - 2][col + 2] &&
          cell === board[row - 3][col + 3]
        ) {
          return {
            winner: cell,
            winningCells: [
              [row, col],
              [row - 1, col + 1],
              [row - 2, col + 2],
              [row - 3, col + 3],
            ],
          };
        }
      }
    }

    // Check diagonal (top-left to bottom-right)
    for (let row = 0; row <= ROWS - 4; row++) {
      for (let col = 0; col <= COLS - 4; col++) {
        const cell = board[row][col];
        if (
          cell &&
          cell === board[row + 1][col + 1] &&
          cell === board[row + 2][col + 2] &&
          cell === board[row + 3][col + 3]
        ) {
          return {
            winner: cell,
            winningCells: [
              [row, col],
              [row + 1, col + 1],
              [row + 2, col + 2],
              [row + 3, col + 3],
            ],
          };
        }
      }
    }

    // Check for draw
    const isDraw = board[0].every((cell) => cell !== null);
    if (isDraw) {
      return { winner: 'draw', winningCells: [] };
    }

    return { winner: null, winningCells: [] };
  },

  evaluateWindow(window: Cell[], player: Player): number {
    const opponent: Player = player === 'Red' ? 'Yellow' : 'Red';
    let score = 0;

    const playerCount = window.filter((cell) => cell === player).length;
    const opponentCount = window.filter((cell) => cell === opponent).length;
    const emptyCount = window.filter((cell) => cell === null).length;

    if (playerCount === 4) score += 100;
    else if (playerCount === 3 && emptyCount === 1) score += 5;
    else if (playerCount === 2 && emptyCount === 2) score += 2;

    if (opponentCount === 3 && emptyCount === 1) score -= 4;

    return score;
  },

  evaluateBoard(board: Board, player: Player): number {
    let score = 0;

    // Center column preference
    const centerCol = Math.floor(COLS / 2);
    const centerCount = board.filter((row) => row[centerCol] === player).length;
    score += centerCount * 3;

    // Horizontal
    for (let row = 0; row < ROWS; row++) {
      for (let col = 0; col <= COLS - 4; col++) {
        const window = [
          board[row][col],
          board[row][col + 1],
          board[row][col + 2],
          board[row][col + 3],
        ];
        score += this.evaluateWindow(window, player);
      }
    }

    // Vertical
    for (let col = 0; col < COLS; col++) {
      for (let row = 0; row <= ROWS - 4; row++) {
        const window = [
          board[row][col],
          board[row + 1][col],
          board[row + 2][col],
          board[row + 3][col],
        ];
        score += this.evaluateWindow(window, player);
      }
    }

    // Diagonals
    for (let row = 0; row <= ROWS - 4; row++) {
      for (let col = 0; col <= COLS - 4; col++) {
        const window = [
          board[row][col],
          board[row + 1][col + 1],
          board[row + 2][col + 2],
          board[row + 3][col + 3],
        ];
        score += this.evaluateWindow(window, player);
      }
    }

    for (let row = 3; row < ROWS; row++) {
      for (let col = 0; col <= COLS - 4; col++) {
        const window = [
          board[row][col],
          board[row - 1][col + 1],
          board[row - 2][col + 2],
          board[row - 3][col + 3],
        ];
        score += this.evaluateWindow(window, player);
      }
    }

    return score;
  },

  getValidColumns(board: Board): number[] {
    return Array.from({ length: COLS }, (_, i) => i).filter(
      (col) => board[0][col] === null,
    );
  },

  minimax(
    board: Board,
    depth: number,
    alpha: number,
    beta: number,
    isMaximizing: boolean,
    aiPlayer: Player,
  ): number {
    const { winner } = this.checkWinner(board);
    const opponent: Player = aiPlayer === 'Red' ? 'Yellow' : 'Red';

    if (winner === aiPlayer) return 1000000 + depth;
    if (winner === opponent) return -1000000 - depth;
    if (winner === 'draw' || depth === 0)
      return this.evaluateBoard(board, aiPlayer);

    const validCols = this.getValidColumns(board);

    if (isMaximizing) {
      let maxEval = -Infinity;
      for (const col of validCols) {
        const row = this.getLowestEmptyRow(board, col);
        board[row][col] = aiPlayer;
        const evalScore = this.minimax(
          board,
          depth - 1,
          alpha,
          beta,
          false,
          aiPlayer,
        );
        board[row][col] = null;
        maxEval = Math.max(maxEval, evalScore);
        alpha = Math.max(alpha, evalScore);
        if (beta <= alpha) break;
      }
      return maxEval;
    } else {
      let minEval = Infinity;
      for (const col of validCols) {
        const row = this.getLowestEmptyRow(board, col);
        board[row][col] = opponent;
        const evalScore = this.minimax(
          board,
          depth - 1,
          alpha,
          beta,
          true,
          aiPlayer,
        );
        board[row][col] = null;
        minEval = Math.min(minEval, evalScore);
        beta = Math.min(beta, evalScore);
        if (beta <= alpha) break;
      }
      return minEval;
    }
  },

  getAIMove(board: Board, difficulty: Difficulty, aiPlayer: Player): number {
    const validCols = this.getValidColumns(board);

    if (difficulty === 'easy') {
      return validCols[Math.floor(Math.random() * validCols.length)];
    }

    // Hard mode - use minimax
    let bestScore = -Infinity;
    let bestCol = validCols[0];
    const depth = 5;

    for (const col of validCols) {
      const row = this.getLowestEmptyRow(board, col);
      board[row][col] = aiPlayer;
      const score = this.minimax(
        board,
        depth,
        -Infinity,
        Infinity,
        false,
        aiPlayer,
      );
      board[row][col] = null;

      if (score > bestScore) {
        bestScore = score;
        bestCol = col;
      }
    }

    return bestCol;
  },
};

// Haptic helpers
const triggerHaptic = (
  type: 'move' | 'win' | 'draw' | 'error' = 'move',
): void => {
  if (Platform.OS === 'web') return;

  const hapticMap = {
    move: () => Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light),
    win: () =>
      Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success),
    draw: () =>
      Haptics.notificationAsync(Haptics.NotificationFeedbackType.Warning),
    error: () =>
      Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error),
  };

  hapticMap[type]();
};

// Store creation
export const useConnect4Store = create<Connect4State>((set, get) => ({
  mode: 'ai',
  difficulty: 'medium',
  board: createEmptyBoard(),
  currentPlayer: 'Red',
  winner: null,
  scores: { ai: { Red: 0, Yellow: 0 }, multiplayer: { Red: 0, Yellow: 0 } },
  moveHistory: [],
  isAIThinking: false,
  playerChoice: 'Red',
  playerRedName: 'Player',
  playerYellowName: 'AI',
  gameHistory: [],
  winningCells: [],

  setMode: (mode: GameMode) => {
    set({
      mode,
      board: createEmptyBoard(),
      currentPlayer: 'Red',
      winner: null,
      moveHistory: [],
      isAIThinking: false,
      winningCells: [],
    });
  },

  setDifficulty: (difficulty) => set({ difficulty }),

  setPlayerChoice: (choice) => set({ playerChoice: choice }),

  setPlayerRedName: (name) => {
    set({ playerRedName: name });
    storageHelpers.saveNames(name, get().playerYellowName);
  },

  setPlayerYellowName: (name) => {
    set({ playerYellowName: name });
    storageHelpers.saveNames(get().playerRedName, name);
  },

  deleteHistoryItem: (index: number) => {
    const currentHistory = get().gameHistory;
    const match = currentHistory[index];
    const newHistory = currentHistory.filter((_, i) => i !== index);
    let newScores = { ...get().scores };
    if (match && match.winner !== 'draw') {
      newScores[match.mode][match.winner] = Math.max(
        0,
        newScores[match.mode][match.winner] - 1,
      );
    }
    if (newHistory.length === 0) {
      newScores = {
        ai: { Red: 0, Yellow: 0 },
        multiplayer: { Red: 0, Yellow: 0 },
      };
    }
    set({ gameHistory: newHistory, scores: newScores });
    storageHelpers.saveHistory(newHistory);
    storageHelpers.saveScores(newScores);
  },

  makeMove: (column: number) => {
    const state = get();
    if (state.winner || state.isAIThinking) {
      gameAudio.select();
      return;
    }

    const row = gameHelpers.getLowestEmptyRow(state.board, column);
    if (row === -1) {
      gameAudio.select();
      return;
    }

    const newBoard = state.board.map((r) => [...r]);
    newBoard[row][column] = state.currentPlayer;

    const newMoveHistory = [
      ...state.moveHistory,
      { player: state.currentPlayer, column, row, timestamp: Date.now() },
    ];

    const { winner, winningCells } = gameHelpers.checkWinner(newBoard);

    if (winner) {
      if (winner === 'draw') {
        gameAudio.draw();
      } else if (
        winner === state.playerChoice ||
        state.mode === 'multiplayer'
      ) {
        gameAudio.victory();
      } else {
        gameAudio.defeat();
      }
      const newScores = { ...state.scores };
      if (winner !== 'draw') {
        newScores[state.mode][winner] += 1;
      }
      const gameHistory = [
        ...state.gameHistory,
        {
          mode: state.mode,
          playerRedName: state.playerRedName,
          playerYellowName: state.playerYellowName,
          playerChoice: state.playerChoice,
          winner,
          moves: newMoveHistory,
          timestamp: Date.now(),
        },
      ];
      set({
        board: newBoard,
        winner,
        moveHistory: newMoveHistory,
        scores: newScores,
        gameHistory,
        winningCells,
      });
      storageHelpers.saveHistory(gameHistory);
      storageHelpers.saveScores(newScores);
      return;
    }

    gameAudio.move();
    const nextPlayer: Player = state.currentPlayer === 'Red' ? 'Yellow' : 'Red';

    set({
      board: newBoard,
      currentPlayer: nextPlayer,
      moveHistory: newMoveHistory,
    });

    // AI move
    if (state.mode === 'ai' && nextPlayer !== state.playerChoice) {
      set({ isAIThinking: true });
      setTimeout(() => {
        const currentState = get();
        if (currentState.winner) {
          set({ isAIThinking: false });
          return;
        }

        const aiPlayer: Player =
          currentState.playerChoice === 'Red' ? 'Yellow' : 'Red';
        const aiCol = gameHelpers.getAIMove(
          currentState.board,
          currentState.difficulty,
          aiPlayer,
        );
        const aiRow = gameHelpers.getLowestEmptyRow(currentState.board, aiCol);

        if (aiRow !== -1) {
          const aiBoard = currentState.board.map((r) => [...r]);
          aiBoard[aiRow][aiCol] = aiPlayer;

          const aiMoveHistory: Move[] = [
            ...currentState.moveHistory,
            {
              player: aiPlayer,
              column: aiCol,
              row: aiRow,
              timestamp: Date.now(),
            },
          ];

          const { winner: aiWinner, winningCells: aiWinningCells } =
            gameHelpers.checkWinner(aiBoard);

          if (aiWinner) {
            if (aiWinner === 'draw') {
              gameAudio.draw();
            } else if (aiWinner === currentState.playerChoice) {
              gameAudio.victory();
            } else {
              gameAudio.defeat();
            }
            const newScores = { ...currentState.scores };
            if (aiWinner !== 'draw') {
              newScores[currentState.mode][aiWinner] += 1;
            }
            const gameHistory = [
              ...currentState.gameHistory,
              {
                mode: currentState.mode,
                playerRedName: currentState.playerRedName,
                playerYellowName: currentState.playerYellowName,
                playerChoice: currentState.playerChoice,
                winner: aiWinner,
                moves: aiMoveHistory,
                timestamp: Date.now(),
              },
            ];
            set({
              board: aiBoard,
              winner: aiWinner,
              moveHistory: aiMoveHistory,
              scores: newScores,
              gameHistory,
              winningCells: aiWinningCells,
              isAIThinking: false,
            });
            storageHelpers.saveHistory(gameHistory);
            storageHelpers.saveScores(newScores);
          } else {
            set({
              board: aiBoard,
              currentPlayer: currentState.playerChoice,
              moveHistory: aiMoveHistory,
              isAIThinking: false,
            });
          }
        } else {
          set({ isAIThinking: false });
        }
      }, AI_MOVE_DELAY_MS);
    }
  },

  resetGame: () => {
    set({
      board: createEmptyBoard(),
      currentPlayer: 'Red',
      winner: null,
      moveHistory: [],
      winningCells: [],
    });
  },

  resetScores: () => {
    const newScores = {
      ai: { Red: 0, Yellow: 0 },
      multiplayer: { Red: 0, Yellow: 0 },
    };
    set({ scores: newScores, gameHistory: [] });
    storageHelpers.saveScores(newScores);
    storageHelpers.saveHistory([]);
  },

  initialize: async () => {
    const [savedScores, savedHistory, savedNames] = await Promise.all([
      storageHelpers.loadScores(),
      storageHelpers.loadHistory(),
      storageHelpers.loadNames(),
    ]);
    const updates: Partial<Connect4State> = {};
    if (savedScores) updates.scores = savedScores;
    if (savedHistory) updates.gameHistory = savedHistory;
    if (savedNames) {
      updates.playerRedName = savedNames.playerRedName;
      updates.playerYellowName = savedNames.playerYellowName;
    }
    set(updates);
  },
}));
