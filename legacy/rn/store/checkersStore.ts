import { create } from 'zustand';
import { Platform } from 'react-native';
import * as Haptics from 'expo-haptics';
import AsyncStorage from '@react-native-async-storage/async-storage';
import { gameAudio } from '../hooks/useSoundAndHaptics';

// Types
export type PlayerColor = 'red' | 'black';
export type GameMode = 'ai' | 'multiplayer';
export type PieceType = 'normal' | 'king';

export interface Piece {
  color: PlayerColor;
  type: PieceType;
  row: number;
  col: number;
}

export interface Move {
  fromRow: number;
  fromCol: number;
  toRow: number;
  toCol: number;
  captures?: { row: number; col: number }[];
}

interface CheckersGameState {
  mode: GameMode;
  board: (Piece | null)[][];
  currentPlayer: PlayerColor;
  selectedPiece: { row: number; col: number } | null;
  validMoves: Move[];
  mustCapture: boolean;
  winner: PlayerColor | null;
  scores: Record<PlayerColor, number>;
  playerNames: Record<PlayerColor, string>;
  isAI: boolean;
  initialize: () => Promise<void>;
  setMode: (mode: GameMode) => void;
  setPlayerName: (color: PlayerColor, name: string) => void;
  selectPiece: (row: number, col: number) => void;
  makeMove: (move: Move) => void;
  resetGame: () => void;
}

const STORAGE_KEY = 'checkers_scores';

const createInitialBoard = (): (Piece | null)[][] => {
  const board: (Piece | null)[][] = Array(8)
    .fill(null)
    .map(() => Array(8).fill(null));

  // Place black pieces (top)
  for (let row = 0; row < 3; row++) {
    for (let col = 0; col < 8; col++) {
      if ((row + col) % 2 === 1) {
        board[row][col] = { color: 'black', type: 'normal', row, col };
      }
    }
  }

  // Place red pieces (bottom)
  for (let row = 5; row < 8; row++) {
    for (let col = 0; col < 8; col++) {
      if ((row + col) % 2 === 1) {
        board[row][col] = { color: 'red', type: 'normal', row, col };
      }
    }
  }

  return board;
};

const triggerHaptic = (
  type: 'move' | 'capture' | 'king' | 'win' | 'error' = 'move',
): void => {
  if (Platform.OS === 'web') return;

  const hapticMap = {
    move: () => Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light),
    capture: () => Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Medium),
    king: () =>
      Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success),
    win: () =>
      Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success),
    error: () =>
      Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error),
  };

  hapticMap[type]();
};

const getValidMoves = (board: (Piece | null)[][], piece: Piece): Move[] => {
  const moves: Move[] = [];
  const { row, col, color, type } = piece;

  // Directions: normal pieces move forward only, kings can move both ways
  const directions =
    type === 'king'
      ? [
          [-1, -1],
          [-1, 1],
          [1, -1],
          [1, 1],
        ]
      : color === 'red'
        ? [
            [-1, -1],
            [-1, 1],
          ] // Red moves up
        : [
            [1, -1],
            [1, 1],
          ]; // Black moves down

  // Check for captures first
  for (const [dr, dc] of directions) {
    const jumpRow = row + dr * 2;
    const jumpCol = col + dc * 2;
    const midRow = row + dr;
    const midCol = col + dc;

    if (jumpRow >= 0 && jumpRow < 8 && jumpCol >= 0 && jumpCol < 8) {
      const midPiece = board[midRow][midCol];
      const targetCell = board[jumpRow][jumpCol];

      if (midPiece && midPiece.color !== color && !targetCell) {
        moves.push({
          fromRow: row,
          fromCol: col,
          toRow: jumpRow,
          toCol: jumpCol,
          captures: [{ row: midRow, col: midCol }],
        });
      }
    }
  }

  // If no captures, check regular moves
  if (moves.length === 0) {
    for (const [dr, dc] of directions) {
      const newRow = row + dr;
      const newCol = col + dc;

      if (newRow >= 0 && newRow < 8 && newCol >= 0 && newCol < 8) {
        if (!board[newRow][newCol]) {
          moves.push({
            fromRow: row,
            fromCol: col,
            toRow: newRow,
            toCol: newCol,
          });
        }
      }
    }
  }

  return moves;
};

const hasCaptureMoves = (
  board: (Piece | null)[][],
  color: PlayerColor,
): boolean => {
  for (let row = 0; row < 8; row++) {
    for (let col = 0; col < 8; col++) {
      const piece = board[row][col];
      if (piece && piece.color === color) {
        const moves = getValidMoves(board, piece);
        if (moves.some((m) => m.captures && m.captures.length > 0)) {
          return true;
        }
      }
    }
  }
  return false;
};

const getAllValidMoves = (
  board: (Piece | null)[][],
  color: PlayerColor,
): Move[] => {
  const allMoves: Move[] = [];
  const mustCapture = hasCaptureMoves(board, color);

  for (let row = 0; row < 8; row++) {
    for (let col = 0; col < 8; col++) {
      const piece = board[row][col];
      if (piece && piece.color === color) {
        const moves = getValidMoves(board, piece);
        for (const move of moves) {
          if (mustCapture) {
            if (move.captures && move.captures.length > 0) {
              allMoves.push(move);
            }
          } else {
            allMoves.push(move);
          }
        }
      }
    }
  }

  return allMoves;
};

const checkWinner = (
  board: (Piece | null)[][],
  currentPlayer: PlayerColor,
): PlayerColor | null => {
  const opponent: PlayerColor = currentPlayer === 'red' ? 'black' : 'red';

  // Check if opponent has any pieces
  let opponentPieces = 0;
  for (let row = 0; row < 8; row++) {
    for (let col = 0; col < 8; col++) {
      if (board[row][col]?.color === opponent) {
        opponentPieces++;
      }
    }
  }

  if (opponentPieces === 0) {
    return currentPlayer;
  }

  // Check if opponent has any valid moves
  const opponentMoves = getAllValidMoves(board, opponent);
  if (opponentMoves.length === 0) {
    return currentPlayer;
  }

  return null;
};

export const useCheckersStore = create<CheckersGameState>((set, get) => ({
  mode: 'multiplayer',
  board: createInitialBoard(),
  currentPlayer: 'red',
  selectedPiece: null,
  validMoves: [],
  mustCapture: false,
  winner: null,
  scores: { red: 0, black: 0 },
  playerNames: { red: 'Red', black: 'Black' },
  isAI: false,

  initialize: async () => {
    try {
      const savedScores = await AsyncStorage.getItem(STORAGE_KEY);
      if (savedScores) {
        set({ scores: JSON.parse(savedScores) });
      }
    } catch (e) {
      console.error('Failed to load checkers scores:', e);
    }
  },

  setMode: (mode: GameMode) => {
    set({
      mode,
      isAI: mode === 'ai',
      playerNames:
        mode === 'ai'
          ? { red: 'You', black: 'AI' }
          : { red: 'Red', black: 'Black' },
    });
  },

  setPlayerName: (color: PlayerColor, name: string) => {
    set((state) => ({
      playerNames: { ...state.playerNames, [color]: name },
    }));
  },

  selectPiece: (row: number, col: number) => {
    const state = get();
    if (state.winner) return;

    const piece = state.board[row][col];

    // Check if clicking on a valid move destination
    const clickedMove = state.validMoves.find(
      (m) => m.toRow === row && m.toCol === col,
    );
    if (clickedMove) {
      get().makeMove(clickedMove);
      return;
    }

    // Select a piece
    if (piece && piece.color === state.currentPlayer) {
      const moves = getValidMoves(state.board, piece);
      const mustCapture = hasCaptureMoves(state.board, state.currentPlayer);

      // Filter moves based on must capture rule
      const validMoves = mustCapture
        ? moves.filter((m) => m.captures && m.captures.length > 0)
        : moves;

      if (validMoves.length > 0) {
        gameAudio.select();
        set({ selectedPiece: { row, col }, validMoves, mustCapture });
      } else {
        gameAudio.select();
      }
    }
  },

  makeMove: (move: Move) => {
    const state = get();
    if (state.winner) return;

    if (move.captures && move.captures.length > 0) {
      gameAudio.impact();
    } else {
      gameAudio.move();
    }

    const newBoard = state.board.map((row) => [...row]);
    const piece = newBoard[move.fromRow][move.fromCol]!;

    // Move piece
    newBoard[move.fromRow][move.fromCol] = null;
    newBoard[move.toRow][move.toCol] = {
      ...piece,
      row: move.toRow,
      col: move.toCol,
    };

    // Remove captured pieces
    if (move.captures) {
      for (const cap of move.captures) {
        newBoard[cap.row][cap.col] = null;
      }
    }

    // Check for king promotion
    let promoted = false;
    if (piece.type === 'normal') {
      if (
        (piece.color === 'red' && move.toRow === 0) ||
        (piece.color === 'black' && move.toRow === 7)
      ) {
        newBoard[move.toRow][move.toCol]!.type = 'king';
        promoted = true;
        gameAudio.victory();
      }
    }

    // Check for additional captures (multi-jump)
    const movedPiece = newBoard[move.toRow][move.toCol]!;
    const additionalCaptures = getValidMoves(newBoard, movedPiece).filter(
      (m) => m.captures && m.captures.length > 0,
    );

    if (
      move.captures &&
      move.captures.length > 0 &&
      additionalCaptures.length > 0 &&
      !promoted
    ) {
      // Continue capturing with same piece
      set({
        board: newBoard,
        selectedPiece: { row: move.toRow, col: move.toCol },
        validMoves: additionalCaptures,
        mustCapture: true,
      });
      return;
    }

    // Check for winner
    const winner = checkWinner(newBoard, state.currentPlayer);

    if (winner) {
      if (winner === 'red' && state.mode === 'ai') {
        gameAudio.victory();
      } else if (winner === 'black' && state.mode === 'ai') {
        gameAudio.defeat();
      } else {
        gameAudio.victory();
      }
      const newScores = { ...state.scores };
      newScores[winner]++;
      AsyncStorage.setItem(STORAGE_KEY, JSON.stringify(newScores));

      set({
        board: newBoard,
        winner,
        scores: newScores,
        selectedPiece: null,
        validMoves: [],
      });
      return;
    }

    // Switch player
    const nextPlayer: PlayerColor =
      state.currentPlayer === 'red' ? 'black' : 'red';

    set({
      board: newBoard,
      currentPlayer: nextPlayer,
      selectedPiece: null,
      validMoves: [],
      mustCapture: false,
    });

    // AI move
    if (state.isAI && nextPlayer === 'black' && !winner) {
      setTimeout(() => {
        const aiMoves = getAllValidMoves(get().board, 'black');
        if (aiMoves.length > 0) {
          // Prefer captures, then random
          const captures = aiMoves.filter(
            (m) => m.captures && m.captures.length > 0,
          );
          const move =
            captures.length > 0
              ? captures[Math.floor(Math.random() * captures.length)]
              : aiMoves[Math.floor(Math.random() * aiMoves.length)];

          get().selectPiece(move.fromRow, move.fromCol);
          setTimeout(() => get().makeMove(move), 300);
        }
      }, 500);
    }
  },

  resetGame: () => {
    set({
      board: createInitialBoard(),
      currentPlayer: 'red',
      selectedPiece: null,
      validMoves: [],
      mustCapture: false,
      winner: null,
    });
  },
}));
