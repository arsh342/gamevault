import { create } from 'zustand';
import { Platform } from 'react-native';
import * as Haptics from 'expo-haptics';
import AsyncStorage from '@react-native-async-storage/async-storage';
import { gameAudio } from '../hooks/useSoundAndHaptics';

// Types
export type GameMode = 'single' | 'multiplayer';
export type Difficulty = 'easy' | 'medium' | 'hard';

export interface Card {
  id: number;
  emoji: string;
  isFlipped: boolean;
  isMatched: boolean;
}

interface MemoryGameState {
  mode: GameMode;
  difficulty: Difficulty;
  cards: Card[];
  flippedCards: number[];
  currentPlayer: 1 | 2;
  scores: { player1: number; player2: number };
  playerNames: { player1: string; player2: string };
  moves: number;
  isProcessing: boolean;
  gameOver: boolean;
  bestScores: Record<Difficulty, number>;
  initialize: () => Promise<void>;
  setMode: (mode: GameMode) => void;
  setDifficulty: (difficulty: Difficulty) => void;
  setPlayerName: (player: 'player1' | 'player2', name: string) => void;
  flipCard: (cardId: number) => void;
  resetGame: () => void;
}

const STORAGE_KEY = 'memory_best_scores';

const EMOJIS = [
  '🎮',
  '🎲',
  '🎯',
  '🎪',
  '🎨',
  '🎭',
  '🎰',
  '🎱',
  '🚀',
  '🌟',
  '⭐',
  '🌙',
  '☀️',
  '🌈',
  '🔥',
  '💎',
  '🍎',
  '🍕',
  '🍦',
  '🍩',
  '🎂',
  '🍭',
  '🍪',
  '🧁',
  '🐶',
  '🐱',
  '🦊',
  '🐼',
  '🦁',
  '🐸',
  '🦋',
  '🐙',
];

const GRID_SIZES: Record<Difficulty, number> = {
  easy: 4, // 4x4 = 16 cards = 8 pairs
  medium: 5, // 4x5 = 20 cards = 10 pairs
  hard: 6, // 4x6 = 24 cards = 12 pairs
};

const createCards = (difficulty: Difficulty): Card[] => {
  const gridSize = GRID_SIZES[difficulty];
  const pairCount = (4 * gridSize) / 2;
  const selectedEmojis = EMOJIS.slice(0, pairCount);

  const cards: Card[] = [];
  let id = 0;

  for (const emoji of selectedEmojis) {
    cards.push({ id: id++, emoji, isFlipped: false, isMatched: false });
    cards.push({ id: id++, emoji, isFlipped: false, isMatched: false });
  }

  // Shuffle cards
  for (let i = cards.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1));
    [cards[i], cards[j]] = [cards[j], cards[i]];
  }

  return cards;
};

const triggerHaptic = (
  type: 'flip' | 'match' | 'noMatch' | 'win' = 'flip',
): void => {
  if (Platform.OS === 'web') return;

  const hapticMap = {
    flip: () => Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light),
    match: () =>
      Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success),
    noMatch: () => Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Medium),
    win: () =>
      Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success),
  };

  hapticMap[type]();
};

export const useMemoryStore = create<MemoryGameState>((set, get) => ({
  mode: 'single',
  difficulty: 'easy',
  cards: createCards('easy'),
  flippedCards: [],
  currentPlayer: 1,
  scores: { player1: 0, player2: 0 },
  playerNames: { player1: 'Player 1', player2: 'Player 2' },
  moves: 0,
  isProcessing: false,
  gameOver: false,
  bestScores: { easy: 0, medium: 0, hard: 0 },

  initialize: async () => {
    try {
      const savedScores = await AsyncStorage.getItem(STORAGE_KEY);
      if (savedScores) {
        set({ bestScores: JSON.parse(savedScores) });
      }
    } catch (e) {
      console.error('Failed to load memory scores:', e);
    }
  },

  setMode: (mode: GameMode) => {
    set({
      mode,
      playerNames:
        mode === 'single'
          ? { player1: 'You', player2: 'Player 2' }
          : { player1: 'Player 1', player2: 'Player 2' },
    });
    get().resetGame();
  },

  setDifficulty: (difficulty: Difficulty) => {
    set({ difficulty });
    get().resetGame();
  },

  setPlayerName: (player: 'player1' | 'player2', name: string) => {
    set((state) => ({
      playerNames: { ...state.playerNames, [player]: name },
    }));
  },

  flipCard: (cardId: number) => {
    const state = get();
    if (state.isProcessing || state.gameOver) return;

    const card = state.cards.find((c) => c.id === cardId);
    if (!card || card.isFlipped || card.isMatched) return;
    if (state.flippedCards.length >= 2) return;

    gameAudio.move();

    const newCards = state.cards.map((c) =>
      c.id === cardId ? { ...c, isFlipped: true } : c,
    );

    const newFlippedCards = [...state.flippedCards, cardId];

    set({ cards: newCards, flippedCards: newFlippedCards });

    // Check for match if two cards are flipped
    if (newFlippedCards.length === 2) {
      set({ isProcessing: true });

      const [firstId, secondId] = newFlippedCards;
      const firstCard = newCards.find((c) => c.id === firstId)!;
      const secondCard = newCards.find((c) => c.id === secondId)!;

      const newMoves = state.moves + 1;

      setTimeout(() => {
        if (firstCard.emoji === secondCard.emoji) {
          // Match found!
          gameAudio.impact();

          const matchedCards = state.cards.map((c) =>
            c.id === firstId || c.id === secondId
              ? { ...c, isMatched: true }
              : c,
          );

          const currentPlayerKey =
            state.currentPlayer === 1 ? 'player1' : 'player2';
          const newScores = {
            ...state.scores,
            [currentPlayerKey]: state.scores[currentPlayerKey] + 1,
          };

          // Check if game over
          const allMatched = matchedCards.every((c) => c.isMatched);

          if (allMatched) {
            gameAudio.victory();

            // Update best score for single player
            if (state.mode === 'single') {
              const currentBest = state.bestScores[state.difficulty];
              if (currentBest === 0 || newMoves < currentBest) {
                const newBestScores = {
                  ...state.bestScores,
                  [state.difficulty]: newMoves,
                };
                AsyncStorage.setItem(
                  STORAGE_KEY,
                  JSON.stringify(newBestScores),
                );
                set({ bestScores: newBestScores });
              }
            }
          }

          set({
            cards: matchedCards,
            flippedCards: [],
            scores: newScores,
            moves: newMoves,
            isProcessing: false,
            gameOver: allMatched,
          });
        } else {
          // No match
          gameAudio.select();

          const unflippedCards = state.cards.map((c) =>
            c.id === firstId || c.id === secondId
              ? { ...c, isFlipped: false }
              : c,
          );

          // Switch player in multiplayer mode
          const nextPlayer =
            state.mode === 'multiplayer'
              ? ((state.currentPlayer === 1 ? 2 : 1) as 1 | 2)
              : state.currentPlayer;

          set({
            cards: unflippedCards,
            flippedCards: [],
            currentPlayer: nextPlayer,
            moves: newMoves,
            isProcessing: false,
          });
        }
      }, 800);
    }
  },

  resetGame: () => {
    const state = get();
    set({
      cards: createCards(state.difficulty),
      flippedCards: [],
      currentPlayer: 1,
      scores: { player1: 0, player2: 0 },
      moves: 0,
      isProcessing: false,
      gameOver: false,
    });
  },
}));
