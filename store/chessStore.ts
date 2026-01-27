import { create } from 'zustand';
import { Platform } from 'react-native';
import * as Haptics from 'expo-haptics';
import AsyncStorage from '@react-native-async-storage/async-storage';
import { gameAudio } from '../hooks/useSoundAndHaptics';

// Types
export type PieceType =
  | 'king'
  | 'queen'
  | 'rook'
  | 'bishop'
  | 'knight'
  | 'pawn';
export type PlayerColor = 'white' | 'black';
export type GameMode = 'ai' | 'local';

export interface Piece {
  type: PieceType;
  color: PlayerColor;
  hasMoved?: boolean;
}

export interface Move {
  fromRow: number;
  fromCol: number;
  toRow: number;
  toCol: number;
  piece: Piece;
  captured?: Piece;
  isPromotion?: boolean;
  isCastling?: 'kingside' | 'queenside';
  isEnPassant?: boolean;
}

export interface Position {
  row: number;
  col: number;
}

interface ChessState {
  board: (Piece | null)[][];
  currentPlayer: PlayerColor;
  selectedPiece: Position | null;
  validMoves: Position[];
  capturedPieces: { white: Piece[]; black: Piece[] };
  moveHistory: Move[];
  isCheck: boolean;
  isCheckmate: boolean;
  isStalemate: boolean;
  winner: PlayerColor | null;
  mode: GameMode;
  playerNames: { white: string; black: string };
  scores: { white: number; black: number };
  lastMove: Move | null;
  enPassantTarget: Position | null;
  initialize: () => Promise<void>;
  setMode: (mode: GameMode) => void;
  setPlayerNames: (names: { white: string; black: string }) => void;
  selectPiece: (row: number, col: number) => void;
  resetGame: () => void;
}

const STORAGE_KEY = 'chess_scores';

const PIECE_VALUES: Record<PieceType, number> = {
  pawn: 1,
  knight: 3,
  bishop: 3,
  rook: 5,
  queen: 9,
  king: 0,
};

const triggerHaptic = (
  type: 'select' | 'move' | 'capture' | 'check' | 'win' = 'move',
): void => {
  if (Platform.OS === 'web') return;
  switch (type) {
    case 'select':
      Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light);
      break;
    case 'move':
      Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Medium);
      break;
    case 'capture':
    case 'check':
      Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Heavy);
      break;
    case 'win':
      Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success);
      break;
  }
};

const createInitialBoard = (): (Piece | null)[][] => {
  const board: (Piece | null)[][] = Array(8)
    .fill(null)
    .map(() => Array(8).fill(null));

  // Black pieces (top)
  const backRow: PieceType[] = [
    'rook',
    'knight',
    'bishop',
    'queen',
    'king',
    'bishop',
    'knight',
    'rook',
  ];
  for (let col = 0; col < 8; col++) {
    board[0][col] = { type: backRow[col], color: 'black', hasMoved: false };
    board[1][col] = { type: 'pawn', color: 'black', hasMoved: false };
  }

  // White pieces (bottom)
  for (let col = 0; col < 8; col++) {
    board[6][col] = { type: 'pawn', color: 'white', hasMoved: false };
    board[7][col] = { type: backRow[col], color: 'white', hasMoved: false };
  }

  return board;
};

const isValidPosition = (row: number, col: number): boolean => {
  return row >= 0 && row < 8 && col >= 0 && col < 8;
};

const getKingPosition = (
  board: (Piece | null)[][],
  color: PlayerColor,
): Position | null => {
  for (let row = 0; row < 8; row++) {
    for (let col = 0; col < 8; col++) {
      const piece = board[row][col];
      if (piece && piece.type === 'king' && piece.color === color) {
        return { row, col };
      }
    }
  }
  return null;
};

const isSquareAttacked = (
  board: (Piece | null)[][],
  row: number,
  col: number,
  byColor: PlayerColor,
): boolean => {
  // Check all pieces of the attacking color
  for (let r = 0; r < 8; r++) {
    for (let c = 0; c < 8; c++) {
      const piece = board[r][c];
      if (piece && piece.color === byColor) {
        const moves = getRawMoves(board, r, c, null, false);
        if (moves.some((m) => m.row === row && m.col === col)) {
          return true;
        }
      }
    }
  }
  return false;
};

const isInCheck = (board: (Piece | null)[][], color: PlayerColor): boolean => {
  const kingPos = getKingPosition(board, color);
  if (!kingPos) return false;
  const opponentColor = color === 'white' ? 'black' : 'white';
  return isSquareAttacked(board, kingPos.row, kingPos.col, opponentColor);
};

const getRawMoves = (
  board: (Piece | null)[][],
  row: number,
  col: number,
  enPassantTarget: Position | null,
  includeCastling: boolean = true,
): Position[] => {
  const piece = board[row][col];
  if (!piece) return [];

  const moves: Position[] = [];
  const { type, color } = piece;
  const direction = color === 'white' ? -1 : 1;

  switch (type) {
    case 'pawn': {
      // Forward move
      const newRow = row + direction;
      if (isValidPosition(newRow, col) && !board[newRow][col]) {
        moves.push({ row: newRow, col });
        // Double move from starting position
        const startRow = color === 'white' ? 6 : 1;
        if (row === startRow && !board[row + 2 * direction][col]) {
          moves.push({ row: row + 2 * direction, col });
        }
      }
      // Captures
      for (const dc of [-1, 1]) {
        const newCol = col + dc;
        if (isValidPosition(newRow, newCol)) {
          const target = board[newRow][newCol];
          if (target && target.color !== color) {
            moves.push({ row: newRow, col: newCol });
          }
          // En passant
          if (
            enPassantTarget &&
            enPassantTarget.row === newRow &&
            enPassantTarget.col === newCol
          ) {
            moves.push({ row: newRow, col: newCol });
          }
        }
      }
      break;
    }

    case 'knight': {
      const knightMoves = [
        [-2, -1],
        [-2, 1],
        [-1, -2],
        [-1, 2],
        [1, -2],
        [1, 2],
        [2, -1],
        [2, 1],
      ];
      for (const [dr, dc] of knightMoves) {
        const newRow = row + dr;
        const newCol = col + dc;
        if (isValidPosition(newRow, newCol)) {
          const target = board[newRow][newCol];
          if (!target || target.color !== color) {
            moves.push({ row: newRow, col: newCol });
          }
        }
      }
      break;
    }

    case 'bishop': {
      const directions = [
        [-1, -1],
        [-1, 1],
        [1, -1],
        [1, 1],
      ];
      for (const [dr, dc] of directions) {
        for (let i = 1; i < 8; i++) {
          const newRow = row + dr * i;
          const newCol = col + dc * i;
          if (!isValidPosition(newRow, newCol)) break;
          const target = board[newRow][newCol];
          if (!target) {
            moves.push({ row: newRow, col: newCol });
          } else {
            if (target.color !== color)
              moves.push({ row: newRow, col: newCol });
            break;
          }
        }
      }
      break;
    }

    case 'rook': {
      const directions = [
        [-1, 0],
        [1, 0],
        [0, -1],
        [0, 1],
      ];
      for (const [dr, dc] of directions) {
        for (let i = 1; i < 8; i++) {
          const newRow = row + dr * i;
          const newCol = col + dc * i;
          if (!isValidPosition(newRow, newCol)) break;
          const target = board[newRow][newCol];
          if (!target) {
            moves.push({ row: newRow, col: newCol });
          } else {
            if (target.color !== color)
              moves.push({ row: newRow, col: newCol });
            break;
          }
        }
      }
      break;
    }

    case 'queen': {
      const directions = [
        [-1, -1],
        [-1, 0],
        [-1, 1],
        [0, -1],
        [0, 1],
        [1, -1],
        [1, 0],
        [1, 1],
      ];
      for (const [dr, dc] of directions) {
        for (let i = 1; i < 8; i++) {
          const newRow = row + dr * i;
          const newCol = col + dc * i;
          if (!isValidPosition(newRow, newCol)) break;
          const target = board[newRow][newCol];
          if (!target) {
            moves.push({ row: newRow, col: newCol });
          } else {
            if (target.color !== color)
              moves.push({ row: newRow, col: newCol });
            break;
          }
        }
      }
      break;
    }

    case 'king': {
      const directions = [
        [-1, -1],
        [-1, 0],
        [-1, 1],
        [0, -1],
        [0, 1],
        [1, -1],
        [1, 0],
        [1, 1],
      ];
      for (const [dr, dc] of directions) {
        const newRow = row + dr;
        const newCol = col + dc;
        if (isValidPosition(newRow, newCol)) {
          const target = board[newRow][newCol];
          if (!target || target.color !== color) {
            moves.push({ row: newRow, col: newCol });
          }
        }
      }

      // Castling
      if (includeCastling && !piece.hasMoved && !isInCheck(board, color)) {
        const backRow = color === 'white' ? 7 : 0;
        // Kingside
        const kingsideRook = board[backRow][7];
        if (
          kingsideRook &&
          kingsideRook.type === 'rook' &&
          !kingsideRook.hasMoved
        ) {
          if (!board[backRow][5] && !board[backRow][6]) {
            const opponentColor = color === 'white' ? 'black' : 'white';
            if (
              !isSquareAttacked(board, backRow, 5, opponentColor) &&
              !isSquareAttacked(board, backRow, 6, opponentColor)
            ) {
              moves.push({ row: backRow, col: 6 });
            }
          }
        }
        // Queenside
        const queensideRook = board[backRow][0];
        if (
          queensideRook &&
          queensideRook.type === 'rook' &&
          !queensideRook.hasMoved
        ) {
          if (!board[backRow][1] && !board[backRow][2] && !board[backRow][3]) {
            const opponentColor = color === 'white' ? 'black' : 'white';
            if (
              !isSquareAttacked(board, backRow, 2, opponentColor) &&
              !isSquareAttacked(board, backRow, 3, opponentColor)
            ) {
              moves.push({ row: backRow, col: 2 });
            }
          }
        }
      }
      break;
    }
  }

  return moves;
};

const getValidMoves = (
  board: (Piece | null)[][],
  row: number,
  col: number,
  enPassantTarget: Position | null,
): Position[] => {
  const piece = board[row][col];
  if (!piece) return [];

  const rawMoves = getRawMoves(board, row, col, enPassantTarget);
  const validMoves: Position[] = [];

  for (const move of rawMoves) {
    // Simulate the move
    const newBoard = board.map((r) => [...r]);
    newBoard[move.row][move.col] = { ...piece, hasMoved: true };
    newBoard[row][col] = null;

    // Handle en passant capture
    if (
      piece.type === 'pawn' &&
      enPassantTarget &&
      move.row === enPassantTarget.row &&
      move.col === enPassantTarget.col
    ) {
      const captureRow = piece.color === 'white' ? move.row + 1 : move.row - 1;
      newBoard[captureRow][move.col] = null;
    }

    // Handle castling - move the rook
    if (piece.type === 'king' && Math.abs(move.col - col) === 2) {
      if (move.col === 6) {
        // Kingside
        newBoard[move.row][5] = newBoard[move.row][7];
        newBoard[move.row][7] = null;
      } else if (move.col === 2) {
        // Queenside
        newBoard[move.row][3] = newBoard[move.row][0];
        newBoard[move.row][0] = null;
      }
    }

    // Check if the move leaves the king in check
    if (!isInCheck(newBoard, piece.color)) {
      validMoves.push(move);
    }
  }

  return validMoves;
};

const hasAnyValidMoves = (
  board: (Piece | null)[][],
  color: PlayerColor,
  enPassantTarget: Position | null,
): boolean => {
  for (let row = 0; row < 8; row++) {
    for (let col = 0; col < 8; col++) {
      const piece = board[row][col];
      if (piece && piece.color === color) {
        const moves = getValidMoves(board, row, col, enPassantTarget);
        if (moves.length > 0) return true;
      }
    }
  }
  return false;
};

const makeAIMove = (state: ChessState): Partial<ChessState> | null => {
  if (state.mode !== 'ai' || state.currentPlayer !== 'black') return null;

  const allMoves: { from: Position; to: Position; score: number }[] = [];

  for (let row = 0; row < 8; row++) {
    for (let col = 0; col < 8; col++) {
      const piece = state.board[row][col];
      if (piece && piece.color === 'black') {
        const moves = getValidMoves(
          state.board,
          row,
          col,
          state.enPassantTarget,
        );
        for (const move of moves) {
          let score = Math.random() * 10; // Base randomness
          const target = state.board[move.row][move.col];
          if (target) {
            score += PIECE_VALUES[target.type] * 10; // Prioritize captures
          }
          // Prioritize center control
          if (
            move.row >= 3 &&
            move.row <= 4 &&
            move.col >= 3 &&
            move.col <= 4
          ) {
            score += 2;
          }
          allMoves.push({ from: { row, col }, to: move, score });
        }
      }
    }
  }

  if (allMoves.length === 0) return null;

  // Sort by score and pick one of the top moves
  allMoves.sort((a, b) => b.score - a.score);
  const topMoves = allMoves.slice(0, Math.min(3, allMoves.length));
  const selectedMove = topMoves[Math.floor(Math.random() * topMoves.length)];

  return executeMove(
    state,
    selectedMove.from.row,
    selectedMove.from.col,
    selectedMove.to.row,
    selectedMove.to.col,
  );
};

const executeMove = (
  state: ChessState,
  fromRow: number,
  fromCol: number,
  toRow: number,
  toCol: number,
): Partial<ChessState> => {
  const piece = state.board[fromRow][fromCol]!;
  const newBoard = state.board.map((r) => [...r]);
  const captured = newBoard[toRow][toCol];
  const newCaptured = { ...state.capturedPieces };

  let newEnPassantTarget: Position | null = null;
  let isCastling: 'kingside' | 'queenside' | undefined;
  let isEnPassant = false;

  // Handle en passant capture
  if (
    piece.type === 'pawn' &&
    state.enPassantTarget &&
    toRow === state.enPassantTarget.row &&
    toCol === state.enPassantTarget.col
  ) {
    const captureRow = piece.color === 'white' ? toRow + 1 : toRow - 1;
    const capturedPawn = newBoard[captureRow][toCol]!;
    newCaptured[piece.color].push(capturedPawn);
    newBoard[captureRow][toCol] = null;
    isEnPassant = true;
  }

  // Handle castling
  if (piece.type === 'king' && Math.abs(toCol - fromCol) === 2) {
    if (toCol === 6) {
      isCastling = 'kingside';
      newBoard[toRow][5] = { ...newBoard[toRow][7]!, hasMoved: true };
      newBoard[toRow][7] = null;
    } else if (toCol === 2) {
      isCastling = 'queenside';
      newBoard[toRow][3] = { ...newBoard[toRow][0]!, hasMoved: true };
      newBoard[toRow][0] = null;
    }
  }

  // Set en passant target if pawn moved two squares
  if (piece.type === 'pawn' && Math.abs(toRow - fromRow) === 2) {
    newEnPassantTarget = { row: (fromRow + toRow) / 2, col: fromCol };
  }

  // Move the piece
  newBoard[toRow][toCol] = { ...piece, hasMoved: true };
  newBoard[fromRow][fromCol] = null;

  // Handle pawn promotion (auto-promote to queen for simplicity)
  const promotionRow = piece.color === 'white' ? 0 : 7;
  if (piece.type === 'pawn' && toRow === promotionRow) {
    newBoard[toRow][toCol] = {
      type: 'queen',
      color: piece.color,
      hasMoved: true,
    };
  }

  // Add captured piece
  if (captured && !isEnPassant) {
    newCaptured[piece.color].push(captured);
  }

  const move: Move = {
    fromRow,
    fromCol,
    toRow,
    toCol,
    piece,
    captured: captured || undefined,
    isPromotion: piece.type === 'pawn' && toRow === promotionRow,
    isCastling,
    isEnPassant,
  };

  const nextPlayer = state.currentPlayer === 'white' ? 'black' : 'white';
  const inCheck = isInCheck(newBoard, nextPlayer);
  const hasValidMoves = hasAnyValidMoves(
    newBoard,
    nextPlayer,
    newEnPassantTarget,
  );

  let winner: PlayerColor | null = null;
  let isCheckmate = false;
  let isStalemate = false;

  if (!hasValidMoves) {
    if (inCheck) {
      isCheckmate = true;
      winner = state.currentPlayer;
      gameAudio.victory();
    } else {
      isStalemate = true;
      gameAudio.draw();
    }
  } else if (captured) {
    gameAudio.impact();
  } else if (inCheck) {
    gameAudio.heavyImpact();
  } else {
    gameAudio.move();
  }

  return {
    board: newBoard,
    currentPlayer: nextPlayer,
    selectedPiece: null,
    validMoves: [],
    capturedPieces: newCaptured,
    moveHistory: [...state.moveHistory, move],
    isCheck: inCheck,
    isCheckmate,
    isStalemate,
    winner,
    lastMove: move,
    enPassantTarget: newEnPassantTarget,
  };
};

export const useChessStore = create<ChessState>((set, get) => ({
  board: createInitialBoard(),
  currentPlayer: 'white',
  selectedPiece: null,
  validMoves: [],
  capturedPieces: { white: [], black: [] },
  moveHistory: [],
  isCheck: false,
  isCheckmate: false,
  isStalemate: false,
  winner: null,
  mode: 'local',
  playerNames: { white: 'White', black: 'Black' },
  scores: { white: 0, black: 0 },
  lastMove: null,
  enPassantTarget: null,

  initialize: async () => {
    try {
      const stored = await AsyncStorage.getItem(STORAGE_KEY);
      if (stored) {
        const scores = JSON.parse(stored);
        set({ scores });
      }
    } catch (error) {
      console.error('Failed to load chess scores:', error);
    }
  },

  setMode: (mode) => set({ mode }),

  setPlayerNames: (names) => set({ playerNames: names }),

  selectPiece: (row, col) => {
    const state = get();
    if (state.winner || state.isStalemate) return;

    const { board, currentPlayer, selectedPiece, validMoves, enPassantTarget } =
      state;

    // Check if clicking on a valid move destination
    if (
      selectedPiece &&
      validMoves.some((m) => m.row === row && m.col === col)
    ) {
      const updates = executeMove(
        state,
        selectedPiece.row,
        selectedPiece.col,
        row,
        col,
      );
      set(updates);

      // Save scores if game ended
      if (updates.winner) {
        const newScores = { ...state.scores };
        newScores[updates.winner]++;
        set({ scores: newScores });
        AsyncStorage.setItem(STORAGE_KEY, JSON.stringify(newScores));
      }

      // AI move
      if (!updates.winner && !updates.isStalemate && state.mode === 'ai') {
        setTimeout(() => {
          const currentState = get();
          if (currentState.currentPlayer === 'black') {
            const aiUpdates = makeAIMove(currentState);
            if (aiUpdates) {
              set(aiUpdates);
              if (aiUpdates.winner) {
                const newScores = { ...currentState.scores };
                newScores[aiUpdates.winner]++;
                set({ scores: newScores });
                AsyncStorage.setItem(STORAGE_KEY, JSON.stringify(newScores));
              }
            }
          }
        }, 500);
      }
      return;
    }

    // Select a new piece
    const piece = board[row][col];
    if (piece && piece.color === currentPlayer) {
      gameAudio.select();
      const moves = getValidMoves(board, row, col, enPassantTarget);
      set({ selectedPiece: { row, col }, validMoves: moves });
    } else {
      set({ selectedPiece: null, validMoves: [] });
    }
  },

  resetGame: () => {
    set({
      board: createInitialBoard(),
      currentPlayer: 'white',
      selectedPiece: null,
      validMoves: [],
      capturedPieces: { white: [], black: [] },
      moveHistory: [],
      isCheck: false,
      isCheckmate: false,
      isStalemate: false,
      winner: null,
      lastMove: null,
      enPassantTarget: null,
    });
  },
}));
