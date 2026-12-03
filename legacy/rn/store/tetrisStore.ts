import { create } from 'zustand';
import AsyncStorage from '@react-native-async-storage/async-storage';
import * as Haptics from 'expo-haptics';
import { gameAudio } from '../hooks/useSoundAndHaptics';

// ==================== TYPES ====================
export type TetrominoType = 'I' | 'O' | 'T' | 'S' | 'Z' | 'J' | 'L';

export interface Position {
  x: number;
  y: number;
}

export interface Tetromino {
  type: TetrominoType;
  position: Position;
  rotation: number;
  shape: number[][];
}

type Cell = TetrominoType | null;
type Board = Cell[][];

interface TetrisState {
  board: Board;
  currentPiece: Tetromino | null;
  nextPiece: TetrominoType;
  score: number;
  highScore: number;
  level: number;
  lines: number;
  isPlaying: boolean;
  isPaused: boolean;
  gameOver: boolean;
  dropSpeed: number;

  // Actions
  initialize: () => Promise<void>;
  startGame: () => void;
  movePiece: (direction: 'left' | 'right' | 'down') => boolean;
  rotatePiece: () => void;
  hardDrop: () => void;
  tick: () => void;
  pauseGame: () => void;
  resumeGame: () => void;
  resetGame: () => void;
}

// ==================== CONSTANTS ====================
const BOARD_WIDTH = 10;
const BOARD_HEIGHT = 20;
const STORAGE_KEY = 'tetris_highscore_v1';

const TETROMINO_SHAPES: Record<TetrominoType, number[][][]> = {
  I: [[[1, 1, 1, 1]], [[1], [1], [1], [1]]],
  O: [
    [
      [1, 1],
      [1, 1],
    ],
  ],
  T: [
    [
      [0, 1, 0],
      [1, 1, 1],
    ],
    [
      [1, 0],
      [1, 1],
      [1, 0],
    ],
    [
      [1, 1, 1],
      [0, 1, 0],
    ],
    [
      [0, 1],
      [1, 1],
      [0, 1],
    ],
  ],
  S: [
    [
      [0, 1, 1],
      [1, 1, 0],
    ],
    [
      [1, 0],
      [1, 1],
      [0, 1],
    ],
  ],
  Z: [
    [
      [1, 1, 0],
      [0, 1, 1],
    ],
    [
      [0, 1],
      [1, 1],
      [1, 0],
    ],
  ],
  J: [
    [
      [1, 0, 0],
      [1, 1, 1],
    ],
    [
      [1, 1],
      [1, 0],
      [1, 0],
    ],
    [
      [1, 1, 1],
      [0, 0, 1],
    ],
    [
      [0, 1],
      [0, 1],
      [1, 1],
    ],
  ],
  L: [
    [
      [0, 0, 1],
      [1, 1, 1],
    ],
    [
      [1, 0],
      [1, 0],
      [1, 1],
    ],
    [
      [1, 1, 1],
      [1, 0, 0],
    ],
    [
      [1, 1],
      [0, 1],
      [0, 1],
    ],
  ],
};

export const TETROMINO_COLORS: Record<TetrominoType, string> = {
  I: '#00F5FF',
  O: '#FFE135',
  T: '#A855F7',
  S: '#22C55E',
  Z: '#EF4444',
  J: '#3B82F6',
  L: '#F97316',
};

const POINTS = {
  SINGLE: 100,
  DOUBLE: 300,
  TRIPLE: 500,
  TETRIS: 800,
  SOFT_DROP: 1,
  HARD_DROP: 2,
};

// ==================== HELPERS ====================
const createEmptyBoard = (): Board => {
  return Array(BOARD_HEIGHT)
    .fill(null)
    .map(() => Array(BOARD_WIDTH).fill(null));
};

const getRandomTetromino = (): TetrominoType => {
  const types: TetrominoType[] = ['I', 'O', 'T', 'S', 'Z', 'J', 'L'];
  return types[Math.floor(Math.random() * types.length)];
};

const createTetromino = (type: TetrominoType): Tetromino => {
  const shape = TETROMINO_SHAPES[type][0];
  return {
    type,
    position: { x: Math.floor((BOARD_WIDTH - shape[0].length) / 2), y: 0 },
    rotation: 0,
    shape,
  };
};

const getRotatedShape = (type: TetrominoType, rotation: number): number[][] => {
  const shapes = TETROMINO_SHAPES[type];
  return shapes[rotation % shapes.length];
};

const isValidPosition = (
  board: Board,
  piece: Tetromino,
  offsetX = 0,
  offsetY = 0,
  newShape?: number[][],
): boolean => {
  const shape = newShape || piece.shape;
  const newX = piece.position.x + offsetX;
  const newY = piece.position.y + offsetY;

  for (let y = 0; y < shape.length; y++) {
    for (let x = 0; x < shape[y].length; x++) {
      if (shape[y][x]) {
        const boardX = newX + x;
        const boardY = newY + y;

        if (boardX < 0 || boardX >= BOARD_WIDTH || boardY >= BOARD_HEIGHT) {
          return false;
        }

        if (boardY >= 0 && board[boardY][boardX] !== null) {
          return false;
        }
      }
    }
  }

  return true;
};

const lockPiece = (board: Board, piece: Tetromino): Board => {
  const newBoard = board.map((row) => [...row]);

  for (let y = 0; y < piece.shape.length; y++) {
    for (let x = 0; x < piece.shape[y].length; x++) {
      if (piece.shape[y][x]) {
        const boardX = piece.position.x + x;
        const boardY = piece.position.y + y;

        if (boardY >= 0 && boardY < BOARD_HEIGHT) {
          newBoard[boardY][boardX] = piece.type;
        }
      }
    }
  }

  return newBoard;
};

const clearLines = (
  board: Board,
): { newBoard: Board; linesCleared: number } => {
  const newBoard = board.filter((row) => row.some((cell) => cell === null));
  const linesCleared = BOARD_HEIGHT - newBoard.length;

  while (newBoard.length < BOARD_HEIGHT) {
    newBoard.unshift(Array(BOARD_WIDTH).fill(null));
  }

  return { newBoard, linesCleared };
};

const getDropSpeed = (level: number): number => {
  return Math.max(100, 1000 - (level - 1) * 100);
};

const triggerHaptic = (
  type: 'move' | 'rotate' | 'drop' | 'clear' | 'gameover',
) => {
  switch (type) {
    case 'move':
      Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light);
      break;
    case 'rotate':
      Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Medium);
      break;
    case 'drop':
      Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Heavy);
      break;
    case 'clear':
      Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success);
      break;
    case 'gameover':
      Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error);
      break;
  }
};

// ==================== STORE ====================
export const useTetrisStore = create<TetrisState>((set, get) => ({
  board: createEmptyBoard(),
  currentPiece: null,
  nextPiece: 'I',
  score: 0,
  highScore: 0,
  level: 1,
  lines: 0,
  isPlaying: false,
  isPaused: false,
  gameOver: false,
  dropSpeed: 1000,

  initialize: async () => {
    try {
      const stored = await AsyncStorage.getItem(STORAGE_KEY);
      if (stored) {
        set({ highScore: parseInt(stored, 10) });
      }
    } catch (error) {
      console.error('Error loading tetris high score:', error);
    }
  },

  startGame: () => {
    const firstPiece = getRandomTetromino();
    const nextPiece = getRandomTetromino();

    set({
      board: createEmptyBoard(),
      currentPiece: createTetromino(firstPiece),
      nextPiece,
      score: 0,
      level: 1,
      lines: 0,
      isPlaying: true,
      isPaused: false,
      gameOver: false,
      dropSpeed: 1000,
    });
  },

  movePiece: (direction) => {
    const { board, currentPiece, score } = get();

    if (!currentPiece || get().isPaused || get().gameOver) return false;

    const offsets = {
      left: { x: -1, y: 0 },
      right: { x: 1, y: 0 },
      down: { x: 0, y: 1 },
    };

    const offset = offsets[direction];

    if (isValidPosition(board, currentPiece, offset.x, offset.y)) {
      gameAudio.move();

      set({
        currentPiece: {
          ...currentPiece,
          position: {
            x: currentPiece.position.x + offset.x,
            y: currentPiece.position.y + offset.y,
          },
        },
        score: direction === 'down' ? score + POINTS.SOFT_DROP : score,
      });

      return true;
    }

    return false;
  },

  rotatePiece: () => {
    const { board, currentPiece } = get();

    if (!currentPiece || get().isPaused || get().gameOver) return;

    const newRotation =
      (currentPiece.rotation + 1) % TETROMINO_SHAPES[currentPiece.type].length;
    const newShape = getRotatedShape(currentPiece.type, newRotation);

    // Try normal rotation
    if (isValidPosition(board, currentPiece, 0, 0, newShape)) {
      gameAudio.select();
      set({
        currentPiece: {
          ...currentPiece,
          rotation: newRotation,
          shape: newShape,
        },
      });
      return;
    }

    // Try wall kicks
    const kicks = [-1, 1, -2, 2];
    for (const kick of kicks) {
      if (isValidPosition(board, currentPiece, kick, 0, newShape)) {
        gameAudio.select();
        set({
          currentPiece: {
            ...currentPiece,
            position: {
              ...currentPiece.position,
              x: currentPiece.position.x + kick,
            },
            rotation: newRotation,
            shape: newShape,
          },
        });
        return;
      }
    }
  },

  hardDrop: () => {
    const { board, currentPiece, score } = get();

    if (!currentPiece || get().isPaused || get().gameOver) return;

    let dropDistance = 0;
    while (isValidPosition(board, currentPiece, 0, dropDistance + 1)) {
      dropDistance++;
    }

    gameAudio.impact();

    const droppedPiece = {
      ...currentPiece,
      position: {
        ...currentPiece.position,
        y: currentPiece.position.y + dropDistance,
      },
    };

    // Lock the piece
    const newBoard = lockPiece(board, droppedPiece);
    const { newBoard: clearedBoard, linesCleared } = clearLines(newBoard);

    // Calculate score
    let lineScore = 0;
    if (linesCleared === 1) lineScore = POINTS.SINGLE;
    else if (linesCleared === 2) lineScore = POINTS.DOUBLE;
    else if (linesCleared === 3) lineScore = POINTS.TRIPLE;
    else if (linesCleared === 4) lineScore = POINTS.TETRIS;

    if (linesCleared > 0) {
      gameAudio.victory();
    }

    const newScore =
      score + dropDistance * POINTS.HARD_DROP + lineScore * get().level;
    const newLines = get().lines + linesCleared;
    const newLevel = Math.floor(newLines / 10) + 1;

    // Spawn next piece
    const nextType = get().nextPiece;
    const newNextPiece = getRandomTetromino();
    const newPiece = createTetromino(nextType);

    // Check game over
    if (!isValidPosition(clearedBoard, newPiece)) {
      gameAudio.defeat();

      const highScore = Math.max(newScore, get().highScore);
      if (highScore > get().highScore) {
        AsyncStorage.setItem(STORAGE_KEY, highScore.toString());
      }

      set({
        board: clearedBoard,
        currentPiece: null,
        score: newScore,
        highScore,
        gameOver: true,
        isPlaying: false,
      });
      return;
    }

    set({
      board: clearedBoard,
      currentPiece: newPiece,
      nextPiece: newNextPiece,
      score: newScore,
      lines: newLines,
      level: newLevel,
      dropSpeed: getDropSpeed(newLevel),
    });
  },

  tick: () => {
    const { board, currentPiece, nextPiece, score, level, lines, highScore } =
      get();

    if (!currentPiece || get().isPaused || get().gameOver) return;

    // Try to move down
    if (isValidPosition(board, currentPiece, 0, 1)) {
      set({
        currentPiece: {
          ...currentPiece,
          position: {
            ...currentPiece.position,
            y: currentPiece.position.y + 1,
          },
        },
      });
    } else {
      // Lock the piece
      const newBoard = lockPiece(board, currentPiece);
      const { newBoard: clearedBoard, linesCleared } = clearLines(newBoard);

      // Calculate score
      let lineScore = 0;
      if (linesCleared === 1) lineScore = POINTS.SINGLE;
      else if (linesCleared === 2) lineScore = POINTS.DOUBLE;
      else if (linesCleared === 3) lineScore = POINTS.TRIPLE;
      else if (linesCleared === 4) lineScore = POINTS.TETRIS;

      if (linesCleared > 0) {
        gameAudio.victory();
      }

      const newScore = score + lineScore * level;
      const newLines = lines + linesCleared;
      const newLevel = Math.floor(newLines / 10) + 1;

      // Spawn next piece
      const newPiece = createTetromino(nextPiece);
      const newNextPiece = getRandomTetromino();

      // Check game over
      if (!isValidPosition(clearedBoard, newPiece)) {
        gameAudio.defeat();

        const newHighScore = Math.max(newScore, highScore);
        if (newHighScore > highScore) {
          AsyncStorage.setItem(STORAGE_KEY, newHighScore.toString());
        }

        set({
          board: clearedBoard,
          currentPiece: null,
          score: newScore,
          highScore: newHighScore,
          gameOver: true,
          isPlaying: false,
        });
        return;
      }

      set({
        board: clearedBoard,
        currentPiece: newPiece,
        nextPiece: newNextPiece,
        score: newScore,
        lines: newLines,
        level: newLevel,
        dropSpeed: getDropSpeed(newLevel),
      });
    }
  },

  pauseGame: () => {
    set({ isPaused: true });
  },

  resumeGame: () => {
    set({ isPaused: false });
  },

  resetGame: () => {
    get().startGame();
  },
}));
