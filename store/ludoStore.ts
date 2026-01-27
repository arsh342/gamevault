import { create } from 'zustand';
import { Platform } from 'react-native';
import * as Haptics from 'expo-haptics';
import AsyncStorage from '@react-native-async-storage/async-storage';
import { gameAudio } from '../hooks/useSoundAndHaptics';

// ==================== TYPES ====================
export type PlayerColor = 'red' | 'green' | 'yellow' | 'blue';
export type GameMode = 'ai' | 'multiplayer';
export type PlayerCount = 2 | 3 | 4;

export interface PlayerPiece {
  id: string;
  pos: number;
  travelCount: number;
}

export interface LudoPlayer {
  color: PlayerColor;
  pieces: PlayerPiece[];
  isAI: boolean;
  name: string;
}

export interface LudoGameState {
  mode: GameMode;
  playerCount: PlayerCount;
  players: LudoPlayer[];
  currentPlayerIndex: number;
  diceValue: number;
  isDiceRolled: boolean;
  isRolling: boolean;
  pileSelectionPlayer: number;
  cellSelectionPlayer: number;
  touchDiceBlock: boolean;
  currentPositions: { id: string; pos: number }[];
  winner: PlayerColor | null;
  fireworks: boolean;
  scores: Record<PlayerColor, number>;

  initialize: () => Promise<void>;
  setMode: (mode: GameMode) => void;
  setPlayerCount: (count: PlayerCount) => void;
  setPlayerName: (color: PlayerColor, name: string) => void;
  setPlayerAI: (color: PlayerColor, isAI: boolean) => void;
  rollDice: () => void;
  handlePieceMove: (pieceId: string, currentPos: number) => Promise<void>;
  resetGame: () => void;
  announceWinner: (color: PlayerColor | null) => void;
  updateFireworks: (show: boolean) => void;
}

// ==================== CONSTANTS (matching reference repo) ====================
const STORAGE_KEYS = {
  SCORES: 'ludo_scores_v3',
  NAMES: 'ludo_names_v3',
} as const;

// Color mappings
export const COLOR_TO_PREFIX: Record<PlayerColor, string> = {
  red: 'A',
  green: 'B',
  yellow: 'C',
  blue: 'D',
};

export const PREFIX_TO_COLOR: Record<string, PlayerColor> = {
  A: 'red',
  B: 'green',
  C: 'yellow',
  D: 'blue',
};

// Player number mapping
export const COLOR_TO_PLAYER: Record<PlayerColor, number> = {
  red: 1,
  green: 2,
  yellow: 3,
  blue: 4,
};

// Plot data for the board paths (matching reference exactly)
export const plot1Data: number[] = [
  13, 14, 15, 16, 17, 18, 12, 221, 222, 223, 224, 225, 11, 10, 9, 8, 7, 6,
];

export const plot2Data: number[] = [
  24, 25, 26, 23, 331, 27, 22, 332, 28, 21, 333, 29, 20, 334, 30, 19, 335, 31,
];

export const plot3Data: number[] = [
  32, 33, 34, 35, 36, 37, 445, 444, 443, 442, 441, 38, 44, 43, 42, 41, 40, 39,
];

export const plot4Data: number[] = [
  5, 115, 45, 4, 114, 46, 3, 113, 47, 2, 112, 48, 1, 111, 49, 52, 51, 50,
];

// Safe spots where pieces cannot be captured
export const safeSpots: number[] = [
  111, 112, 113, 114, 115, 221, 222, 223, 224, 225, 331, 332, 333, 334, 335,
  441, 442, 443, 444, 445, 1, 14, 27, 40,
];

// Star spots (additional safe spots)
export const starSpots: number[] = [9, 22, 35, 48];

// Arrow indicator spots (entry to victory lane)
export const arrowSpots: number[] = [12, 51, 38, 25];

// Starting positions for each player when leaving home
export const startingPoints: number[] = [1, 14, 27, 40];

// Turning points where players enter victory lane
export const turningPoints: number[] = [52, 13, 26, 39];

// First cell of victory lane for each player
export const victoryStart: number[] = [111, 221, 331, 441];

// ==================== COLORS ====================
export const COLORS = {
  red: '#d5151d',
  green: '#00a049',
  yellow: '#ffde17',
  blue: '#28aeff',
  white: '#FFFFFF',
  black: '#000000',
  grey: 'grey',
  borderColor: '#eeeeee',
};

// ==================== HELPERS ====================
const createInitialPieces = (color: PlayerColor): PlayerPiece[] => {
  const prefix = COLOR_TO_PREFIX[color];
  return [
    { id: `${prefix}1`, pos: 0, travelCount: 0 },
    { id: `${prefix}2`, pos: 0, travelCount: 0 },
    { id: `${prefix}3`, pos: 0, travelCount: 0 },
    { id: `${prefix}4`, pos: 0, travelCount: 0 },
  ];
};

const createInitialPlayers = (
  playerCount: PlayerCount,
  isAIMode: boolean,
): LudoPlayer[] => {
  const allColors: PlayerColor[] = ['red', 'green', 'yellow', 'blue'];
  const colors =
    playerCount === 2
      ? (['red', 'yellow'] as PlayerColor[])
      : playerCount === 3
        ? (['red', 'green', 'yellow'] as PlayerColor[])
        : allColors;

  return colors.map((color, index) => ({
    color,
    pieces: createInitialPieces(color),
    isAI: isAIMode && index > 0,
    name: color.charAt(0).toUpperCase() + color.slice(1),
  }));
};

const getInitialState = () => ({
  mode: 'ai' as GameMode,
  playerCount: 2 as PlayerCount,
  players: createInitialPlayers(2, true),
  currentPlayerIndex: 0,
  diceValue: 1,
  isDiceRolled: false,
  isRolling: false,
  pileSelectionPlayer: -1,
  cellSelectionPlayer: -1,
  touchDiceBlock: false,
  currentPositions: [] as { id: string; pos: number }[],
  winner: null as PlayerColor | null,
  fireworks: false,
  scores: { red: 0, green: 0, yellow: 0, blue: 0 } as Record<
    PlayerColor,
    number
  >,
});

// Storage helpers
const storageHelpers = {
  async saveScores(scores: Record<PlayerColor, number>): Promise<void> {
    try {
      await AsyncStorage.setItem(STORAGE_KEYS.SCORES, JSON.stringify(scores));
    } catch (e) {
      console.error('Failed to save scores:', e);
    }
  },

  async loadScores(): Promise<Record<PlayerColor, number> | null> {
    try {
      const json = await AsyncStorage.getItem(STORAGE_KEYS.SCORES);
      return json ? JSON.parse(json) : null;
    } catch (e) {
      console.error('Failed to load scores:', e);
      return null;
    }
  },

  async saveNames(names: Record<PlayerColor, string>): Promise<void> {
    try {
      await AsyncStorage.setItem(STORAGE_KEYS.NAMES, JSON.stringify(names));
    } catch (e) {
      console.error('Failed to save names:', e);
    }
  },

  async loadNames(): Promise<Record<PlayerColor, string> | null> {
    try {
      const json = await AsyncStorage.getItem(STORAGE_KEYS.NAMES);
      return json ? JSON.parse(json) : null;
    } catch (e) {
      console.error('Failed to load names:', e);
      return null;
    }
  },
};

// Haptic feedback
const triggerHaptic = (
  type:
    | 'roll'
    | 'move'
    | 'capture'
    | 'win'
    | 'safe'
    | 'home'
    | 'error' = 'move',
): void => {
  if (Platform.OS === 'web') return;

  const hapticMap = {
    roll: () => Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Medium),
    move: () => Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light),
    capture: () =>
      Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success),
    win: () =>
      Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success),
    safe: () => Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light),
    home: () =>
      Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success),
    error: () =>
      Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error),
  };

  hapticMap[type]();
};

const delay = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms));

// Get player number from piece ID
export const getPlayerNoFromId = (pieceId: string): number => {
  const prefix = pieceId[0];
  return prefix === 'A' ? 1 : prefix === 'B' ? 2 : prefix === 'C' ? 3 : 4;
};

// Get color from piece ID
export const getColorFromPieceId = (pieceId: string): PlayerColor => {
  return PREFIX_TO_COLOR[pieceId[0]];
};

// Check if piece can move
export const canPieceMove = (
  piece: PlayerPiece,
  diceValue: number,
  playerNo: number,
): boolean => {
  if (piece.travelCount >= 57) return false;
  if (piece.pos === 0) return diceValue === 6;

  const newTravelCount = piece.travelCount + diceValue;
  if (newTravelCount > 57) return false;

  return true;
};

// Get movable pieces
export const getMovablePieces = (
  player: LudoPlayer,
  diceValue: number,
): PlayerPiece[] => {
  const playerNo = COLOR_TO_PLAYER[player.color];
  return player.pieces.filter((piece) =>
    canPieceMove(piece, diceValue, playerNo),
  );
};

// Calculate next position
const getNextPosition = (
  currentPos: number,
  playerNo: number,
  currentTravelCount: number,
): number => {
  if (currentPos === 0) {
    return startingPoints[playerNo - 1];
  }

  const turningPoint = turningPoints[playerNo - 1];
  if (currentPos === turningPoint && currentTravelCount >= 51) {
    return victoryStart[playerNo - 1];
  }

  if (currentPos >= 100) {
    return currentPos + 1;
  }

  let nextPos = currentPos + 1;
  if (nextPos > 52) {
    nextPos = 1;
  }

  return nextPos;
};

// Check winning criteria
const checkWinningCriteria = (pieces: PlayerPiece[]): boolean => {
  return pieces.every((piece) => piece.travelCount >= 57);
};

// ==================== STORE ====================
export const useLudoStore = create<LudoGameState>((set, get) => ({
  ...getInitialState(),

  initialize: async () => {
    const [savedScores, savedNames] = await Promise.all([
      storageHelpers.loadScores(),
      storageHelpers.loadNames(),
    ]);

    if (savedScores) {
      set({ scores: savedScores });
    }

    if (savedNames) {
      const state = get();
      const updatedPlayers = state.players.map((p) => ({
        ...p,
        name: savedNames[p.color] || p.name,
      }));
      set({ players: updatedPlayers });
    }
  },

  setMode: (mode: GameMode) => {
    const state = get();
    set({
      mode,
      players: createInitialPlayers(state.playerCount, mode === 'ai'),
    });
  },

  setPlayerCount: (count: PlayerCount) => {
    const state = get();
    set({
      playerCount: count,
      players: createInitialPlayers(count, state.mode === 'ai'),
      currentPlayerIndex: 0,
      diceValue: 1,
      isDiceRolled: false,
      isRolling: false,
      pileSelectionPlayer: -1,
      cellSelectionPlayer: -1,
      touchDiceBlock: false,
      currentPositions: [],
      winner: null,
      fireworks: false,
    });
  },

  setPlayerName: (color: PlayerColor, name: string) => {
    const state = get();
    const updatedPlayers = state.players.map((p) =>
      p.color === color ? { ...p, name } : p,
    );
    set({ players: updatedPlayers });

    const names = updatedPlayers.reduce(
      (acc, p) => ({ ...acc, [p.color]: p.name }),
      {} as Record<PlayerColor, string>,
    );
    storageHelpers.saveNames(names);
  },

  setPlayerAI: (color: PlayerColor, isAI: boolean) => {
    const state = get();
    const updatedPlayers = state.players.map((p) =>
      p.color === color ? { ...p, isAI } : p,
    );
    set({ players: updatedPlayers });
  },

  rollDice: () => {
    const state = get();
    if (state.isRolling || state.winner || state.touchDiceBlock) return;

    set({ isRolling: true, isDiceRolled: false });
    gameAudio.move();

    setTimeout(() => {
      const diceValue = Math.floor(Math.random() * 6) + 1;
      const currentPlayer = state.players[state.currentPlayerIndex];
      const movablePieces = getMovablePieces(currentPlayer, diceValue);

      if (movablePieces.length === 0) {
        set({
          diceValue,
          isRolling: false,
          isDiceRolled: true,
          pileSelectionPlayer: -1,
          cellSelectionPlayer: -1,
        });

        setTimeout(() => {
          const nextPlayerIndex =
            (state.currentPlayerIndex + 1) % state.players.length;
          set({
            currentPlayerIndex: nextPlayerIndex,
            isDiceRolled: false,
            touchDiceBlock: false,
          });

          const nextPlayer = state.players[nextPlayerIndex];
          if (nextPlayer.isAI && !get().winner) {
            setTimeout(() => get().rollDice(), 800);
          }
        }, 800);
      } else if (movablePieces.length === 1) {
        set({
          diceValue,
          isRolling: false,
          isDiceRolled: true,
          touchDiceBlock: true,
        });

        setTimeout(() => {
          const piece = movablePieces[0];
          get().handlePieceMove(piece.id, piece.pos);
        }, 400);
      } else {
        const piecesInHome = currentPlayer.pieces.filter((p) => p.pos === 0);
        const piecesOnBoard = currentPlayer.pieces.filter(
          (p) => p.pos > 0 && p.travelCount < 57,
        );
        const canMoveFromHome = diceValue === 6 && piecesInHome.length > 0;
        const canMoveOnBoard = piecesOnBoard.some((p) =>
          canPieceMove(p, diceValue, COLOR_TO_PLAYER[currentPlayer.color]),
        );

        set({
          diceValue,
          isRolling: false,
          isDiceRolled: true,
          pileSelectionPlayer: canMoveFromHome ? state.currentPlayerIndex : -1,
          cellSelectionPlayer: canMoveOnBoard ? state.currentPlayerIndex : -1,
          touchDiceBlock: true,
        });

        if (currentPlayer.isAI) {
          setTimeout(() => {
            const sortedPieces = [...movablePieces].sort(
              (a, b) => b.travelCount - a.travelCount,
            );
            get().handlePieceMove(sortedPieces[0].id, sortedPieces[0].pos);
          }, 600);
        }
      }
    }, 600);
  },

  handlePieceMove: async (pieceId: string, currentPos: number) => {
    const state = get();
    const { players, currentPlayerIndex, diceValue, winner } = state;

    if (winner) return;

    const playerNo = getPlayerNoFromId(pieceId);
    const playerIndex = players.findIndex(
      (p) => COLOR_TO_PLAYER[p.color] === playerNo,
    );
    const player = players[playerIndex];
    const pieceIndex = player.pieces.findIndex((p) => p.id === pieceId);
    const piece = player.pieces[pieceIndex];

    if (!piece || !canPieceMove(piece, diceValue, playerNo)) {
      gameAudio.select();
      return;
    }

    gameAudio.move();

    set({
      pileSelectionPlayer: -1,
      cellSelectionPlayer: -1,
      touchDiceBlock: true,
    });

    let newPos = piece.pos;
    let newTravelCount = piece.travelCount;

    // If piece is at home (pos 0), just move it to starting position, don't advance 6 steps
    const isLeavingHome = piece.pos === 0;
    const stepsToMove = isLeavingHome ? 1 : diceValue;

    for (let i = 0; i < stepsToMove; i++) {
      newPos = getNextPosition(newPos, playerNo, newTravelCount);
      newTravelCount++;

      const updatedPlayers = get().players.map((p, idx) => {
        if (idx === playerIndex) {
          return {
            ...p,
            pieces: p.pieces.map((pc, pi) => {
              if (pi === pieceIndex) {
                return { ...pc, pos: newPos, travelCount: newTravelCount };
              }
              return pc;
            }),
          };
        }
        return p;
      });

      let newCurrentPositions = get().currentPositions.filter(
        (cp) => cp.id !== pieceId,
      );
      if (newPos > 0 && newTravelCount < 57) {
        newCurrentPositions.push({ id: pieceId, pos: newPos });
      }

      set({ players: updatedPlayers, currentPositions: newCurrentPositions });
      await delay(200);
    }

    let captured = false;
    if (
      newPos > 0 &&
      newPos <= 52 &&
      !safeSpots.includes(newPos) &&
      !starSpots.includes(newPos)
    ) {
      const currentPlayers = get().players;

      for (let i = 0; i < currentPlayers.length; i++) {
        if (i === playerIndex) continue;

        for (let j = 0; j < currentPlayers[i].pieces.length; j++) {
          const otherPiece = currentPlayers[i].pieces[j];
          if (
            otherPiece.pos === newPos &&
            otherPiece.pos > 0 &&
            otherPiece.travelCount < 57
          ) {
            captured = true;
            gameAudio.impact();

            const finalCapturePlayers = get().players.map((p, idx) => {
              if (idx === i) {
                return {
                  ...p,
                  pieces: p.pieces.map((pc, pi) => {
                    if (pi === j) {
                      return { ...pc, pos: 0, travelCount: 0 };
                    }
                    return pc;
                  }),
                };
              }
              return p;
            });

            const newPositions = get().currentPositions.filter(
              (cp) => cp.id !== otherPiece.id,
            );
            set({
              players: finalCapturePlayers,
              currentPositions: newPositions,
            });
          }
        }
      }
    }

    const reachedHome = newTravelCount >= 57;
    if (reachedHome) {
      gameAudio.impact();
      set({ fireworks: true });

      const currentPlayers = get().players;
      const updatedPlayer = currentPlayers[playerIndex];
      if (checkWinningCriteria(updatedPlayer.pieces)) {
        gameAudio.victory();

        const newScores = { ...get().scores };
        newScores[player.color] += 1;
        storageHelpers.saveScores(newScores);

        set({
          winner: player.color,
          scores: newScores,
          touchDiceBlock: true,
        });
        return;
      }

      setTimeout(() => {
        if (!get().winner) {
          set({ fireworks: false });
        }
      }, 2500);
    }

    if (safeSpots.includes(newPos) || starSpots.includes(newPos)) {
      gameAudio.select();
    }

    const rollAgain = diceValue === 6 || reachedHome || captured;

    await delay(300);

    if (rollAgain) {
      set({ isDiceRolled: false, touchDiceBlock: false });

      if (player.isAI && !get().winner) {
        setTimeout(() => get().rollDice(), 800);
      }
    } else {
      const currentPlayers = get().players;
      const nextPlayerIndex = (currentPlayerIndex + 1) % currentPlayers.length;
      set({
        currentPlayerIndex: nextPlayerIndex,
        isDiceRolled: false,
        touchDiceBlock: false,
      });

      const nextPlayer = currentPlayers[nextPlayerIndex];
      if (nextPlayer.isAI && !get().winner) {
        setTimeout(() => get().rollDice(), 800);
      }
    }
  },

  resetGame: () => {
    const state = get();
    set({
      players: createInitialPlayers(state.playerCount, state.mode === 'ai'),
      currentPlayerIndex: 0,
      diceValue: 1,
      isDiceRolled: false,
      isRolling: false,
      pileSelectionPlayer: -1,
      cellSelectionPlayer: -1,
      touchDiceBlock: false,
      currentPositions: [],
      winner: null,
      fireworks: false,
    });
  },

  announceWinner: (color: PlayerColor | null) => {
    set({ winner: color });
  },

  updateFireworks: (show: boolean) => {
    set({ fireworks: show });
  },
}));
