import React, { useCallback, useMemo } from 'react';
import {
  View,
  Text,
  TouchableOpacity,
  StyleSheet,
  useWindowDimensions,
} from 'react-native';
import { useRouter } from 'expo-router';
import { useConnect4Store } from '../store/connect4Store';
import { useThemeStore, getThemeColors } from '../store/themeStore';
import Animated, {
  FadeIn,
  FadeInUp,
  FadeInLeft,
  FadeInRight,
  useAnimatedStyle,
  withSpring,
  withTiming,
} from 'react-native-reanimated';
import { RotateCcw, ArrowLeft } from 'lucide-react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

const AnimatedTouchableOpacity =
  Animated.createAnimatedComponent(TouchableOpacity);

const ROWS = 6;
const COLS = 7;

type CellProps = {
  value: 'Red' | 'Yellow' | null;
  isWinning: boolean;
  onPress: () => void;
  disabled: boolean;
  colors: ReturnType<typeof getThemeColors>;
};

const Cell = React.memo(
  ({ value, isWinning, onPress, disabled, colors }: CellProps) => {
    const animatedStyle = useAnimatedStyle(() => ({
      transform: [{ scale: withSpring(isWinning ? 1.15 : 1) }],
    }));

    const pieceColor =
      value === 'Red'
        ? '#EF4444'
        : value === 'Yellow'
          ? '#EAB308'
          : 'transparent';
    const pieceBorderColor =
      value === 'Red'
        ? '#DC2626'
        : value === 'Yellow'
          ? '#CA8A04'
          : colors.border;

    return (
      <TouchableOpacity
        onPress={onPress}
        disabled={disabled}
        style={styles.cellTouchable}
      >
        <Animated.View
          style={[
            styles.cell,
            animatedStyle,
            {
              backgroundColor: colors.secondary,
              borderColor: colors.border,
            },
          ]}
        >
          <Animated.View
            style={[
              styles.piece,
              {
                backgroundColor: pieceColor,
                borderColor: pieceBorderColor,
                borderWidth: value ? 3 : 0,
                opacity: value ? 1 : 0.3,
              },
            ]}
          />
        </Animated.View>
      </TouchableOpacity>
    );
  },
);

Cell.displayName = 'Cell';

export default function Connect4Game() {
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { width, height } = useWindowDimensions();

  const {
    board,
    currentPlayer,
    winner,
    scores,
    mode,
    isAIThinking,
    playerChoice,
    playerRedName,
    playerYellowName,
    winningCells,
    makeMove,
    resetGame,
  } = useConnect4Store();

  const { theme, primaryColor, secondaryColor, accentColor } = useThemeStore();
  const colors = useMemo(
    () => getThemeColors(theme, { primaryColor, secondaryColor, accentColor }),
    [theme, primaryColor, secondaryColor, accentColor],
  );

  const isLandscape = width > height;
  const boardPadding = 10;
  const boardBorder = 3;
  const boardWidth = isLandscape
    ? height * 0.7
    : width - 60 - boardPadding * 2 - boardBorder * 2;
  const cellSize = boardWidth / COLS;

  const handleColumnPress = useCallback(
    (col: number) => {
      if (!winner && !isAIThinking) {
        makeMove(col);
      }
    },
    [winner, isAIThinking, makeMove],
  );

  const isWinningCell = useCallback(
    (row: number, col: number) => {
      return winningCells.some(([r, c]) => r === row && c === col);
    },
    [winningCells],
  );

  const statusText = useMemo(() => {
    if (winner === 'draw') return "It's a Draw!";
    if (winner) {
      const winnerName = winner === 'Red' ? playerRedName : playerYellowName;
      return `${winnerName} Wins!`;
    }
    if (isAIThinking) return 'AI is thinking...';
    const currentName =
      currentPlayer === 'Red' ? playerRedName : playerYellowName;
    return `${currentName}'s Turn`;
  }, [winner, currentPlayer, isAIThinking, playerRedName, playerYellowName]);

  const currentPlayerColor = currentPlayer === 'Red' ? '#EF4444' : '#EAB308';

  return (
    <Animated.View
      entering={FadeIn}
      style={[
        styles.container,
        {
          backgroundColor: colors.background,
          paddingTop: insets.top + 10,
          paddingBottom: insets.bottom + 10,
        },
      ]}
    >
      {/* Header */}
      <View style={styles.header}>
        <AnimatedTouchableOpacity
          entering={FadeInLeft.delay(200)}
          onPress={() => router.back()}
          style={[
            styles.button,
            { backgroundColor: colors.card, borderColor: colors.border },
          ]}
        >
          <ArrowLeft size={24} color={colors.text} />
        </AnimatedTouchableOpacity>

        <Animated.Text
          entering={FadeInUp.delay(200)}
          style={[styles.title, { color: colors.text }]}
        >
          Connect 4
        </Animated.Text>

        <AnimatedTouchableOpacity
          entering={FadeInRight.delay(200)}
          onPress={resetGame}
          style={[
            styles.button,
            { backgroundColor: colors.card, borderColor: colors.border },
          ]}
        >
          <RotateCcw size={24} color={colors.text} />
        </AnimatedTouchableOpacity>
      </View>

      {/* Score */}
      <Animated.View
        entering={FadeInUp.delay(300)}
        style={[
          styles.scoreContainer,
          { backgroundColor: colors.card, borderColor: colors.border },
        ]}
      >
        <View style={styles.scoreItem}>
          <View style={[styles.scoreColor, { backgroundColor: '#EF4444' }]} />
          <Text style={[styles.scoreName, { color: colors.text }]}>
            {playerRedName}
          </Text>
          <Text style={[styles.scoreValue, { color: colors.text }]}>
            {scores[mode].Red}
          </Text>
        </View>
        <View
          style={[styles.scoreDivider, { backgroundColor: colors.border }]}
        />
        <View style={styles.scoreItem}>
          <View style={[styles.scoreColor, { backgroundColor: '#EAB308' }]} />
          <Text style={[styles.scoreName, { color: colors.text }]}>
            {playerYellowName}
          </Text>
          <Text style={[styles.scoreValue, { color: colors.text }]}>
            {scores[mode].Yellow}
          </Text>
        </View>
      </Animated.View>

      {/* Status */}
      <Animated.View
        entering={FadeInUp.delay(400)}
        style={styles.statusContainer}
      >
        <View
          style={[
            styles.turnIndicator,
            { backgroundColor: currentPlayerColor },
          ]}
        />
        <Text style={[styles.statusText, { color: colors.text }]}>
          {statusText}
        </Text>
      </Animated.View>

      {/* Board */}
      <Animated.View
        entering={FadeInUp.delay(500)}
        style={[
          styles.boardContainer,
          {
            backgroundColor: colors.primary,
            borderColor: colors.border,
            width: boardWidth + boardPadding * 2,
            padding: boardPadding,
          },
        ]}
      >
        {board.map((row, rowIndex) => (
          <View key={rowIndex} style={styles.row}>
            {row.map((cell, colIndex) => (
              <Cell
                key={`${rowIndex}-${colIndex}`}
                value={cell}
                isWinning={isWinningCell(rowIndex, colIndex)}
                onPress={() => handleColumnPress(colIndex)}
                disabled={!!winner || isAIThinking}
                colors={colors}
              />
            ))}
          </View>
        ))}
      </Animated.View>

      {/* Winner overlay */}
      {winner && (
        <Animated.View
          entering={FadeIn.delay(300)}
          style={[styles.winnerOverlay]}
        >
          <TouchableOpacity
            onPress={resetGame}
            style={[styles.playAgainButton, { backgroundColor: colors.accent }]}
          >
            <Text style={styles.playAgainText}>Play Again</Text>
          </TouchableOpacity>
        </Animated.View>
      )}
    </Animated.View>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
    alignItems: 'center',
    paddingHorizontal: 20,
  },
  header: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    width: '100%',
    marginBottom: 16,
  },
  button: {
    padding: 12,
    borderRadius: 24,
    borderWidth: 2,
  },
  title: {
    fontSize: 24,
    fontFamily: 'SpaceGrotesk-Bold',
  },
  scoreContainer: {
    flexDirection: 'row',
    alignItems: 'center',
    padding: 16,
    borderRadius: 36,
    borderWidth: 2,
    marginBottom: 16,
  },
  scoreItem: {
    flexDirection: 'row',
    alignItems: 'center',
    paddingHorizontal: 16,
  },
  scoreColor: {
    width: 16,
    height: 16,
    borderRadius: 8,
    marginRight: 8,
  },
  scoreName: {
    fontSize: 14,
    fontFamily: 'SpaceGrotesk-Regular',
    marginRight: 8,
  },
  scoreValue: {
    fontSize: 20,
    fontFamily: 'SpaceGrotesk-Bold',
  },
  scoreDivider: {
    width: 2,
    height: 30,
  },
  statusContainer: {
    flexDirection: 'row',
    alignItems: 'center',
    marginBottom: 20,
  },
  turnIndicator: {
    width: 20,
    height: 20,
    borderRadius: 10,
    marginRight: 10,
  },
  statusText: {
    fontSize: 18,
    fontFamily: 'SpaceGrotesk-Bold',
  },
  boardContainer: {
    borderRadius: 32,
    borderWidth: 3,
  },
  row: {
    flexDirection: 'row',
  },
  cellTouchable: {
    flex: 1,
    aspectRatio: 1,
    padding: 3,
  },
  cell: {
    flex: 1,
    borderRadius: 100,
    borderWidth: 2,
    justifyContent: 'center',
    alignItems: 'center',
  },
  piece: {
    width: '85%',
    height: '85%',
    borderRadius: 100,
  },
  winnerOverlay: {
    position: 'absolute',
    bottom: 120,
  },
  playAgainButton: {
    paddingHorizontal: 32,
    paddingVertical: 16,
    borderRadius: 30,
  },
  playAgainText: {
    color: '#fff',
    fontSize: 18,
    fontFamily: 'SpaceGrotesk-Bold',
  },
});
