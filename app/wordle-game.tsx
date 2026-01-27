import React, { useEffect, useMemo, useCallback } from 'react';
import {
  View,
  Text,
  StyleSheet,
  TouchableOpacity,
  Dimensions,
} from 'react-native';
import { useRouter } from 'expo-router';
import { useThemeStore, getThemeColors } from '../store/themeStore';
import { useWordleStore, LetterState } from '../store/wordleStore';
import Animated, {
  FadeIn,
  FadeInUp,
  useAnimatedStyle,
  useSharedValue,
  withSequence,
  withTiming,
  withDelay,
  FlipInEasyX,
} from 'react-native-reanimated';
import {
  ArrowLeft,
  Delete,
  CornerDownLeft,
  RotateCcw,
} from 'lucide-react-native';
import { LinearGradient } from 'expo-linear-gradient';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

const { width: SCREEN_WIDTH } = Dimensions.get('window');
const TILE_SIZE = Math.min((SCREEN_WIDTH - 60) / 5, 62);
const TILE_GAP = 6;
const KEY_WIDTH = Math.min((SCREEN_WIDTH - 60) / 10, 32);
const KEY_HEIGHT = 52;

const KEYBOARD_ROWS = [
  ['Q', 'W', 'E', 'R', 'T', 'Y', 'U', 'I', 'O', 'P'],
  ['A', 'S', 'D', 'F', 'G', 'H', 'J', 'K', 'L'],
  ['DEL', 'Z', 'X', 'C', 'V', 'B', 'N', 'M', 'ENTER'],
];

const getStateColor = (state: LetterState, colors: any): string => {
  switch (state) {
    case 'correct':
      return '#22C55E';
    case 'present':
      return '#EAB308';
    case 'absent':
      return '#6B7280';
    default:
      return colors.card;
  }
};

interface TileProps {
  letter: string;
  state: LetterState;
  colors: any;
  index: number;
  isCurrentRow: boolean;
}

const Tile = ({ letter, state, colors, index, isCurrentRow }: TileProps) => {
  const backgroundColor =
    state === 'empty' ? colors.card : getStateColor(state, colors);
  const borderColor = letter
    ? state === 'empty'
      ? colors.text
      : backgroundColor
    : colors.border;

  return (
    <Animated.View
      entering={
        state !== 'empty'
          ? FlipInEasyX.delay(index * 200).duration(400)
          : undefined
      }
      style={[
        styles.tile,
        {
          backgroundColor,
          borderColor,
          width: TILE_SIZE,
          height: TILE_SIZE,
        },
      ]}
    >
      <Text
        style={[
          styles.tileLetter,
          { color: state === 'empty' ? colors.text : '#fff' },
        ]}
      >
        {letter}
      </Text>
    </Animated.View>
  );
};

interface KeyProps {
  label: string;
  state?: LetterState;
  onPress: () => void;
  colors: any;
  isWide?: boolean;
}

const Key = ({ label, state, onPress, colors, isWide }: KeyProps) => {
  const backgroundColor = state ? getStateColor(state, colors) : colors.card;
  const textColor = state && state !== 'empty' ? '#fff' : colors.text;

  return (
    <TouchableOpacity
      onPress={onPress}
      activeOpacity={0.7}
      style={[
        styles.key,
        {
          backgroundColor,
          width: isWide ? KEY_WIDTH * 1.5 : KEY_WIDTH,
          height: KEY_HEIGHT,
        },
      ]}
    >
      {label === 'DEL' ? (
        <Delete size={20} color={textColor} />
      ) : label === 'ENTER' ? (
        <CornerDownLeft size={20} color={textColor} />
      ) : (
        <Text style={[styles.keyText, { color: textColor }]}>{label}</Text>
      )}
    </TouchableOpacity>
  );
};

export default function WordleGame() {
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { theme, primaryColor, secondaryColor, accentColor } = useThemeStore();
  const colors = useMemo(
    () => getThemeColors(theme, { primaryColor, secondaryColor, accentColor }),
    [theme, primaryColor, secondaryColor, accentColor],
  );

  const {
    guesses,
    currentGuess,
    currentRow,
    gameOver,
    won,
    keyboardState,
    message,
    shake,
    wordLength,
    addLetter,
    removeLetter,
    submitGuess,
    resetGame,
    clearMessage,
  } = useWordleStore();

  // Shake animation
  const shakeOffset = useSharedValue(0);

  useEffect(() => {
    if (shake) {
      shakeOffset.value = withSequence(
        withTiming(-10, { duration: 50 }),
        withTiming(10, { duration: 50 }),
        withTiming(-10, { duration: 50 }),
        withTiming(10, { duration: 50 }),
        withTiming(0, { duration: 50 }),
      );
    }
  }, [shake]);

  const shakeStyle = useAnimatedStyle(() => ({
    transform: [{ translateX: shakeOffset.value }],
  }));

  // Clear message after delay
  useEffect(() => {
    if (message && !gameOver) {
      const timer = setTimeout(clearMessage, 2000);
      return () => clearTimeout(timer);
    }
  }, [message, gameOver]);

  const handleKeyPress = useCallback(
    (key: string) => {
      if (key === 'ENTER') {
        submitGuess();
      } else if (key === 'DEL') {
        removeLetter();
      } else {
        addLetter(key);
      }
    },
    [submitGuess, removeLetter, addLetter],
  );

  const renderRow = (rowIndex: number) => {
    const isCurrentRowActive = rowIndex === currentRow && !gameOver;
    const row = guesses[rowIndex];

    return (
      <Animated.View
        key={rowIndex}
        style={[styles.row, isCurrentRowActive && shakeStyle]}
      >
        {Array(wordLength)
          .fill(null)
          .map((_, colIndex) => {
            const letter =
              isCurrentRowActive && colIndex < currentGuess.length
                ? currentGuess[colIndex]
                : row[colIndex].char;
            const state = isCurrentRowActive ? 'empty' : row[colIndex].state;

            return (
              <Tile
                key={colIndex}
                letter={letter}
                state={state}
                colors={colors}
                index={colIndex}
                isCurrentRow={isCurrentRowActive}
              />
            );
          })}
      </Animated.View>
    );
  };

  return (
    <View style={[styles.container, { backgroundColor: colors.background }]}>
      {/* Header */}
      <View style={[styles.header, { paddingTop: insets.top + 10 }]}>
        <TouchableOpacity
          onPress={() => router.back()}
          style={[styles.headerButton, { backgroundColor: colors.card }]}
        >
          <ArrowLeft size={24} color={colors.text} />
        </TouchableOpacity>

        <Text style={[styles.headerTitle, { color: colors.text }]}>Wordle</Text>

        <TouchableOpacity
          onPress={resetGame}
          style={[styles.headerButton, { backgroundColor: colors.card }]}
        >
          <RotateCcw size={24} color={colors.text} />
        </TouchableOpacity>
      </View>

      {/* Message Toast */}
      {message && (
        <Animated.View
          entering={FadeIn.duration(200)}
          style={[styles.messageContainer, { backgroundColor: colors.text }]}
        >
          <Text style={[styles.messageText, { color: colors.background }]}>
            {message}
          </Text>
        </Animated.View>
      )}

      {/* Game Board */}
      <View style={styles.boardContainer}>
        {Array(6)
          .fill(null)
          .map((_, index) => renderRow(index))}
      </View>

      {/* Keyboard */}
      <View style={styles.keyboardContainer}>
        {KEYBOARD_ROWS.map((row, rowIndex) => (
          <View key={rowIndex} style={styles.keyboardRow}>
            {row.map((key) => (
              <Key
                key={key}
                label={key}
                state={keyboardState[key]}
                onPress={() => handleKeyPress(key)}
                colors={colors}
                isWide={key === 'ENTER' || key === 'DEL'}
              />
            ))}
          </View>
        ))}
      </View>

      {/* Game Over Overlay */}
      {gameOver && (
        <Animated.View
          entering={FadeIn.delay(1500)}
          style={[styles.overlay, { backgroundColor: 'rgba(0,0,0,0.8)' }]}
        >
          <View
            style={[styles.overlayContent, { backgroundColor: colors.card }]}
          >
            <Text
              style={[
                styles.overlayTitle,
                { color: won ? '#22C55E' : '#EF4444' },
              ]}
            >
              {won ? 'You Won!' : 'Game Over'}
            </Text>

            <Text style={[styles.overlayMessage, { color: colors.text }]}>
              {message}
            </Text>

            <View style={styles.overlayButtons}>
              <TouchableOpacity onPress={resetGame} activeOpacity={0.9}>
                <LinearGradient
                  colors={['#22C55E', '#16A34A']}
                  style={styles.overlayButton}
                >
                  <RotateCcw size={20} color="#fff" />
                  <Text style={styles.overlayButtonText}>Play Again</Text>
                </LinearGradient>
              </TouchableOpacity>

              <TouchableOpacity
                onPress={() => router.back()}
                style={[
                  styles.overlayButtonSecondary,
                  { borderColor: colors.border },
                ]}
              >
                <Text
                  style={[
                    styles.overlayButtonTextSecondary,
                    { color: colors.text },
                  ]}
                >
                  Exit
                </Text>
              </TouchableOpacity>
            </View>
          </View>
        </Animated.View>
      )}
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
  },
  header: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingHorizontal: 20,
    paddingBottom: 10,
  },
  headerButton: {
    width: 44,
    height: 44,
    borderRadius: 22,
    justifyContent: 'center',
    alignItems: 'center',
  },
  headerTitle: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 24,
  },
  messageContainer: {
    position: 'absolute',
    top: 120,
    alignSelf: 'center',
    paddingHorizontal: 20,
    paddingVertical: 12,
    borderRadius: 8,
    zIndex: 100,
  },
  messageText: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 16,
  },
  boardContainer: {
    flex: 1,
    justifyContent: 'center',
    alignItems: 'center',
    gap: TILE_GAP,
    paddingVertical: 20,
  },
  row: {
    flexDirection: 'row',
    gap: TILE_GAP,
  },
  tile: {
    borderRadius: 8,
    borderWidth: 2,
    justifyContent: 'center',
    alignItems: 'center',
  },
  tileLetter: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 28,
  },
  keyboardContainer: {
    paddingHorizontal: 8,
    paddingBottom: 20,
    gap: 8,
    marginBottom: 20,
  },
  keyboardRow: {
    flexDirection: 'row',
    justifyContent: 'center',
    gap: 5,
  },
  key: {
    borderRadius: 6,
    justifyContent: 'center',
    alignItems: 'center',
  },
  keyText: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 14,
  },
  overlay: {
    ...StyleSheet.absoluteFillObject,
    justifyContent: 'center',
    alignItems: 'center',
    padding: 20,
  },
  overlayContent: {
    width: '100%',
    maxWidth: 340,
    padding: 24,
    borderRadius: 24,
    alignItems: 'center',
  },
  overlayTitle: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 28,
    marginBottom: 8,
  },
  overlayMessage: {
    fontFamily: 'SpaceGrotesk-Regular',
    fontSize: 18,
    marginBottom: 24,
    textAlign: 'center',
  },
  overlayButtons: {
    width: '100%',
    gap: 12,
  },
  overlayButton: {
    flexDirection: 'row',
    height: 52,
    borderRadius: 26,
    justifyContent: 'center',
    alignItems: 'center',
    gap: 8,
  },
  overlayButtonText: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 16,
    color: '#fff',
  },
  overlayButtonSecondary: {
    height: 52,
    borderRadius: 26,
    borderWidth: 2,
    justifyContent: 'center',
    alignItems: 'center',
  },
  overlayButtonTextSecondary: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 16,
  },
});
