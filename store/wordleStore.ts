import { create } from 'zustand';
import AsyncStorage from '@react-native-async-storage/async-storage';
import * as Haptics from 'expo-haptics';
import { gameAudio } from '../hooks/useSoundAndHaptics';

// ==================== TYPES ====================
export type LetterState = 'correct' | 'present' | 'absent' | 'empty';

export interface Letter {
  char: string;
  state: LetterState;
}

interface WordleState {
  targetWord: string;
  guesses: Letter[][];
  currentGuess: string;
  currentRow: number;
  gameOver: boolean;
  won: boolean;
  maxAttempts: number;
  wordLength: number;
  keyboardState: Record<string, LetterState>;
  stats: {
    played: number;
    won: number;
    currentStreak: number;
    maxStreak: number;
    guessDistribution: number[];
  };
  message: string | null;
  shake: boolean;

  // Actions
  initialize: () => Promise<void>;
  startGame: () => void;
  addLetter: (letter: string) => void;
  removeLetter: () => void;
  submitGuess: () => void;
  resetGame: () => void;
  clearMessage: () => void;
}

// ==================== WORD LIST ====================
const WORDS = [
  'ABOUT',
  'ABOVE',
  'ABUSE',
  'ACTOR',
  'ACUTE',
  'ADMIT',
  'ADOPT',
  'ADULT',
  'AFTER',
  'AGAIN',
  'AGENT',
  'AGREE',
  'AHEAD',
  'ALARM',
  'ALBUM',
  'ALERT',
  'ALIKE',
  'ALIVE',
  'ALLOW',
  'ALONE',
  'ALONG',
  'ALTER',
  'AMONG',
  'ANGEL',
  'ANGER',
  'ANGLE',
  'ANGRY',
  'APART',
  'APPLE',
  'APPLY',
  'ARENA',
  'ARGUE',
  'ARISE',
  'ARRAY',
  'ASIDE',
  'ASSET',
  'AVOID',
  'AWARD',
  'AWARE',
  'BADLY',
  'BAKER',
  'BASES',
  'BASIC',
  'BASIN',
  'BASIS',
  'BEACH',
  'BEGAN',
  'BEGIN',
  'BEGUN',
  'BEING',
  'BELOW',
  'BENCH',
  'BIBLE',
  'BIRTH',
  'BLACK',
  'BLADE',
  'BLAME',
  'BLANK',
  'BLAST',
  'BLEND',
  'BLESS',
  'BLIND',
  'BLOCK',
  'BLOOD',
  'BLOOM',
  'BLOWN',
  'BOARD',
  'BOOST',
  'BOOTH',
  'BOUND',
  'BRAIN',
  'BRAND',
  'BRASS',
  'BRAVE',
  'BREAD',
  'BREAK',
  'BREED',
  'BRICK',
  'BRIDE',
  'BRIEF',
  'BRING',
  'BROAD',
  'BROKE',
  'BROWN',
  'BUILD',
  'BUILT',
  'BURST',
  'BUYER',
  'CABLE',
  'CALIF',
  'CARRY',
  'CATCH',
  'CAUSE',
  'CHAIN',
  'CHAIR',
  'CHALK',
  'CHAMP',
  'CHAOS',
  'CHARM',
  'CHART',
  'CHASE',
  'CHEAP',
  'CHECK',
  'CHEEK',
  'CHESS',
  'CHEST',
  'CHIEF',
  'CHILD',
  'CHINA',
  'CHOSE',
  'CIVIL',
  'CLAIM',
  'CLASS',
  'CLEAN',
  'CLEAR',
  'CLIMB',
  'CLOCK',
  'CLOSE',
  'CLOTH',
  'CLOUD',
  'COACH',
  'COAST',
  'COULD',
  'COUNT',
  'COURT',
  'COVER',
  'CRACK',
  'CRAFT',
  'CRASH',
  'CRAZY',
  'CREAM',
  'CRIME',
  'CROSS',
  'CROWD',
  'CROWN',
  'CURVE',
  'CYCLE',
  'DAILY',
  'DANCE',
  'DATED',
  'DEALT',
  'DEATH',
  'DEBUT',
  'DELAY',
  'DEPTH',
  'DOING',
  'DOUBT',
  'DOZEN',
  'DRAFT',
  'DRAMA',
  'DRANK',
  'DRAWN',
  'DREAM',
  'DRESS',
  'DRINK',
  'DRIVE',
  'DROVE',
  'DYING',
  'EAGER',
  'EARLY',
  'EARTH',
  'EIGHT',
  'ELITE',
  'EMPTY',
  'ENEMY',
  'ENJOY',
  'ENTER',
  'ENTRY',
  'EQUAL',
  'ERROR',
  'EVENT',
  'EVERY',
  'EXACT',
  'EXIST',
  'EXTRA',
  'FAITH',
  'FALSE',
  'FANCY',
  'FAULT',
  'FAVOR',
  'FEAST',
  'FEVER',
  'FIBER',
  'FIELD',
  'FIFTH',
  'FIFTY',
  'FIGHT',
  'FINAL',
  'FIRST',
  'FIXED',
  'FLAME',
  'FLASH',
  'FLESH',
  'FLOAT',
  'FLOOD',
  'FLOOR',
  'FLUID',
  'FOCUS',
  'FORCE',
  'FORTH',
  'FORUM',
  'FOUND',
  'FRAME',
  'FRANK',
  'FRAUD',
  'FRESH',
  'FRONT',
  'FRUIT',
  'FULLY',
  'FUNNY',
  'GHOST',
  'GIANT',
  'GIVEN',
  'GLASS',
  'GLOBE',
  'GLORY',
  'GOING',
  'GRACE',
  'GRADE',
  'GRAIN',
  'GRAND',
  'GRANT',
  'GRASS',
  'GRAVE',
  'GREAT',
  'GREEN',
  'GROSS',
  'GROUP',
  'GROWN',
  'GUARD',
  'GUESS',
  'GUEST',
  'GUIDE',
  'HAPPY',
  'HARRY',
  'HEART',
  'HEAVY',
  'HENCE',
  'HENRY',
  'HORSE',
  'HOTEL',
  'HOUSE',
  'HUMAN',
  'IDEAL',
  'IMAGE',
  'INDEX',
  'INNER',
  'INPUT',
  'ISSUE',
  'JAPAN',
  'JIMMY',
  'JOINT',
  'JONES',
  'JUDGE',
  'JUICE',
  'KNOWN',
  'LABEL',
  'LARGE',
  'LASER',
  'LATER',
  'LAUGH',
  'LAYER',
  'LEARN',
  'LEASE',
  'LEAST',
  'LEAVE',
  'LEGAL',
  'LEVEL',
  'LEWIS',
  'LIGHT',
  'LIMIT',
  'LINKS',
  'LIVES',
  'LOCAL',
  'LOOSE',
  'LOWER',
  'LUCKY',
  'LUNCH',
  'LYING',
  'MAGIC',
  'MAJOR',
  'MAKER',
  'MARCH',
  'MARIA',
  'MARRY',
  'MATCH',
  'MAYBE',
  'MAYOR',
  'MEANT',
  'MEDIA',
  'METAL',
  'MIGHT',
  'MINOR',
  'MINUS',
  'MIXED',
  'MODEL',
  'MONEY',
  'MONTH',
  'MORAL',
  'MOTOR',
  'MOUNT',
  'MOUSE',
  'MOUTH',
  'MOVIE',
  'MUSIC',
  'NEEDS',
  'NEVER',
  'NEWLY',
  'NIGHT',
  'NOISE',
  'NORTH',
  'NOTED',
  'NOVEL',
  'NURSE',
  'OCCUR',
  'OCEAN',
  'OFFER',
  'OFTEN',
  'ORDER',
  'OTHER',
  'OUGHT',
  'PAINT',
  'PANEL',
  'PAPER',
  'PARTY',
  'PEACE',
  'PETER',
  'PHASE',
  'PHONE',
  'PHOTO',
  'PIECE',
  'PILOT',
  'PITCH',
  'PLACE',
  'PLAIN',
  'PLANE',
  'PLANT',
  'PLATE',
  'POINT',
  'POUND',
  'POWER',
  'PRESS',
  'PRICE',
  'PRIDE',
  'PRIME',
  'PRINT',
  'PRIOR',
  'PRIZE',
  'PROOF',
  'PROUD',
  'PROVE',
  'QUEEN',
  'QUICK',
  'QUIET',
  'QUITE',
  'RADIO',
  'RAISE',
  'RANGE',
  'RAPID',
  'RATIO',
  'REACH',
  'READY',
  'REALM',
  'REBEL',
  'REFER',
  'REIGN',
  'RELAX',
  'REPLY',
  'RIGHT',
  'RIVER',
  'ROBOT',
  'ROCKY',
  'ROGER',
  'ROMAN',
  'ROUGH',
  'ROUND',
  'ROUTE',
  'ROYAL',
  'RURAL',
  'SCALE',
  'SCENE',
  'SCOPE',
  'SCORE',
  'SENSE',
  'SERVE',
  'SEVEN',
  'SHALL',
  'SHAPE',
  'SHARE',
  'SHARP',
  'SHEET',
  'SHELF',
  'SHELL',
  'SHIFT',
  'SHINE',
  'SHIRT',
  'SHOCK',
  'SHOOT',
  'SHORT',
  'SHOWN',
  'SIGHT',
  'SINCE',
  'SIXTH',
  'SIXTY',
  'SIZED',
  'SKILL',
  'SLEEP',
  'SLIDE',
  'SMALL',
  'SMART',
  'SMILE',
  'SMITH',
  'SMOKE',
  'SOLID',
  'SOLVE',
  'SORRY',
  'SOUND',
  'SOUTH',
  'SPACE',
  'SPARE',
  'SPEAK',
  'SPEED',
  'SPEND',
  'SPENT',
  'SPLIT',
  'SPOKE',
  'SPORT',
  'STAFF',
  'STAGE',
  'STAKE',
  'STAND',
  'START',
  'STATE',
  'STEAM',
  'STEEL',
  'STEEP',
  'STICK',
  'STILL',
  'STOCK',
  'STONE',
  'STOOD',
  'STORE',
  'STORM',
  'STORY',
  'STRIP',
  'STUCK',
  'STUDY',
  'STUFF',
  'STYLE',
  'SUGAR',
  'SUITE',
  'SUPER',
  'SWEET',
  'SWING',
  'TABLE',
  'TAKEN',
  'TASTE',
  'TAXES',
  'TEACH',
  'TEETH',
  'TEXAS',
  'THANK',
  'THEFT',
  'THEIR',
  'THEME',
  'THERE',
  'THESE',
  'THICK',
  'THING',
  'THINK',
  'THIRD',
  'THOSE',
  'THREE',
  'THREW',
  'THROW',
  'TIGHT',
  'TIMER',
  'TIRED',
  'TITLE',
  'TODAY',
  'TOKEN',
  'TOOTH',
  'TOPIC',
  'TOTAL',
  'TOUCH',
  'TOUGH',
  'TOWER',
  'TRACK',
  'TRADE',
  'TRAIL',
  'TRAIN',
  'TREAT',
  'TREND',
  'TRIAL',
  'TRIBE',
  'TRICK',
  'TRIED',
  'TRIES',
  'TRUCK',
  'TRULY',
  'TRUST',
  'TRUTH',
  'TWICE',
  'UNCLE',
  'UNDER',
  'UNION',
  'UNITY',
  'UNTIL',
  'UPPER',
  'UPSET',
  'URBAN',
  'USAGE',
  'USUAL',
  'VALID',
  'VALUE',
  'VIDEO',
  'VIRUS',
  'VISIT',
  'VITAL',
  'VOCAL',
  'VOICE',
  'WASTE',
  'WATCH',
  'WATER',
  'WHEEL',
  'WHERE',
  'WHICH',
  'WHILE',
  'WHITE',
  'WHOLE',
  'WHOSE',
  'WOMAN',
  'WOMEN',
  'WORLD',
  'WORRY',
  'WORSE',
  'WORST',
  'WORTH',
  'WOULD',
  'WOUND',
  'WRITE',
  'WRONG',
  'WROTE',
  'YIELD',
  'YOUNG',
  'YOUTH',
  'ZEBRA',
  'ZONES',
];

// ==================== CONSTANTS ====================
const STORAGE_KEY = 'wordle_stats_v1';
const WORD_LENGTH = 5;
const MAX_ATTEMPTS = 6;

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

const getRandomWord = (): string => {
  return WORDS[Math.floor(Math.random() * WORDS.length)];
};

const createEmptyGuesses = (): Letter[][] => {
  return Array(MAX_ATTEMPTS)
    .fill(null)
    .map(() =>
      Array(WORD_LENGTH)
        .fill(null)
        .map(() => ({ char: '', state: 'empty' as LetterState })),
    );
};

const checkGuess = (guess: string, target: string): Letter[] => {
  const result: Letter[] = [];
  const targetChars = target.split('');
  const guessChars = guess.split('');
  const used = Array(WORD_LENGTH).fill(false);

  // First pass: mark correct letters
  for (let i = 0; i < WORD_LENGTH; i++) {
    if (guessChars[i] === targetChars[i]) {
      result[i] = { char: guessChars[i], state: 'correct' };
      used[i] = true;
    } else {
      result[i] = { char: guessChars[i], state: 'absent' };
    }
  }

  // Second pass: mark present letters
  for (let i = 0; i < WORD_LENGTH; i++) {
    if (result[i].state !== 'correct') {
      for (let j = 0; j < WORD_LENGTH; j++) {
        if (!used[j] && guessChars[i] === targetChars[j]) {
          result[i] = { char: guessChars[i], state: 'present' };
          used[j] = true;
          break;
        }
      }
    }
  }

  return result;
};

const isValidWord = (word: string): boolean => {
  // For simplicity, accept any 5-letter word
  // In a real app, you'd check against a dictionary
  return word.length === WORD_LENGTH && /^[A-Z]+$/.test(word);
};

// ==================== STORE ====================
export const useWordleStore = create<WordleState>((set, get) => ({
  targetWord: '',
  guesses: createEmptyGuesses(),
  currentGuess: '',
  currentRow: 0,
  gameOver: false,
  won: false,
  maxAttempts: MAX_ATTEMPTS,
  wordLength: WORD_LENGTH,
  keyboardState: {},
  stats: {
    played: 0,
    won: 0,
    currentStreak: 0,
    maxStreak: 0,
    guessDistribution: [0, 0, 0, 0, 0, 0],
  },
  message: null,
  shake: false,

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
    get().startGame();
  },

  startGame: () => {
    const targetWord = getRandomWord();
    set({
      targetWord,
      guesses: createEmptyGuesses(),
      currentGuess: '',
      currentRow: 0,
      gameOver: false,
      won: false,
      keyboardState: {},
      message: null,
      shake: false,
    });
  },

  addLetter: (letter: string) => {
    const { currentGuess, gameOver, wordLength } = get();
    if (gameOver || currentGuess.length >= wordLength) return;

    gameAudio.select();
    set({ currentGuess: currentGuess + letter.toUpperCase() });
  },

  removeLetter: () => {
    const { currentGuess, gameOver } = get();
    if (gameOver || currentGuess.length === 0) return;

    gameAudio.select();
    set({ currentGuess: currentGuess.slice(0, -1) });
  },

  submitGuess: () => {
    const {
      currentGuess,
      targetWord,
      currentRow,
      guesses,
      keyboardState,
      stats,
      maxAttempts,
      wordLength,
    } = get();

    if (currentGuess.length !== wordLength) {
      gameAudio.select();
      set({ message: 'Not enough letters', shake: true });
      setTimeout(() => set({ shake: false }), 500);
      return;
    }

    if (!isValidWord(currentGuess)) {
      gameAudio.select();
      set({ message: 'Invalid word', shake: true });
      setTimeout(() => set({ shake: false }), 500);
      return;
    }

    const result = checkGuess(currentGuess, targetWord);
    const newGuesses = [...guesses];
    newGuesses[currentRow] = result;

    // Update keyboard state
    const newKeyboardState = { ...keyboardState };
    result.forEach(({ char, state }) => {
      const currentState = newKeyboardState[char];
      if (state === 'correct') {
        newKeyboardState[char] = 'correct';
      } else if (state === 'present' && currentState !== 'correct') {
        newKeyboardState[char] = 'present';
      } else if (!currentState) {
        newKeyboardState[char] = state;
      }
    });

    const won = currentGuess === targetWord;
    const gameOver = won || currentRow >= maxAttempts - 1;

    // Update stats if game over
    if (gameOver) {
      const newStats = { ...stats };
      newStats.played += 1;

      if (won) {
        gameAudio.victory();
        newStats.won += 1;
        newStats.currentStreak += 1;
        newStats.maxStreak = Math.max(
          newStats.maxStreak,
          newStats.currentStreak,
        );
        newStats.guessDistribution[currentRow] += 1;
        set({
          message: [
            'Genius!',
            'Magnificent!',
            'Impressive!',
            'Splendid!',
            'Great!',
            'Phew!',
          ][currentRow],
        });
      } else {
        gameAudio.defeat();
        newStats.currentStreak = 0;
        set({ message: `The word was ${targetWord}` });
      }

      // Save stats
      AsyncStorage.setItem(STORAGE_KEY, JSON.stringify(newStats)).catch(
        console.error,
      );
      set({ stats: newStats });
    } else {
      gameAudio.move();
    }

    set({
      guesses: newGuesses,
      currentGuess: '',
      currentRow: currentRow + 1,
      gameOver,
      won,
      keyboardState: newKeyboardState,
    });
  },

  resetGame: () => {
    get().startGame();
  },

  clearMessage: () => {
    set({ message: null });
  },
}));
