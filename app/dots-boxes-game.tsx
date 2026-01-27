import React, { useEffect, useCallback, useMemo } from 'react';
import {
  View,
  Text,
  TouchableOpacity,
  StyleSheet,
  Dimensions,
} from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { useRouter } from 'expo-router';
import { useThemeStore } from '../store/themeStore';
import { useDotsBoxesStore, PlayerColor } from '../store/dotsBoxesStore';
import Animated, {
  FadeIn,
  FadeInDown,
  useAnimatedStyle,
  useSharedValue,
  withSpring,
} from 'react-native-reanimated';
import { Ionicons } from '@expo/vector-icons';

const { width: SCREEN_WIDTH } = Dimensions.get('window');

const COLORS = {
  blue: '#3B82F6',
  red: '#EF4444',
  dot: '#374151',
  line: '#D1D5DB',
  lineHover: '#9CA3AF',
};

interface DotProps {
  size: number;
}

const Dot: React.FC<DotProps> = React.memo(({ size }) => (
  <View
    style={[styles.dot, { width: size, height: size, borderRadius: size / 2 }]}
  />
));

interface LineProps {
  isHorizontal: boolean;
  owner: PlayerColor | null;
  onPress: () => void;
  cellSize: number;
  dotSize: number;
  disabled: boolean;
}

const Line: React.FC<LineProps> = React.memo(
  ({ isHorizontal, owner, onPress, cellSize, dotSize, disabled }) => {
    const scale = useSharedValue(1);

    const animatedStyle = useAnimatedStyle(() => ({
      transform: [{ scale: scale.value }],
    }));

    const handlePress = () => {
      if (!owner && !disabled) {
        scale.value = withSpring(1.1, {}, () => {
          scale.value = withSpring(1);
        });
        onPress();
      }
    };

    const lineLength = cellSize - dotSize;
    const lineThickness = 8;

    const bgColor = owner ? COLORS[owner] : COLORS.line;

    return (
      <TouchableOpacity
        onPress={handlePress}
        disabled={!!owner || disabled}
        activeOpacity={0.7}
        style={{ alignItems: 'center', justifyContent: 'center' }}
      >
        <Animated.View
          style={[
            { backgroundColor: bgColor, borderRadius: lineThickness / 2 },
            isHorizontal
              ? { width: lineLength, height: lineThickness }
              : { width: lineThickness, height: lineLength },
            animatedStyle,
          ]}
        />
      </TouchableOpacity>
    );
  },
);

interface BoxProps {
  owner: PlayerColor | null;
  size: number;
}

const Box: React.FC<BoxProps> = React.memo(({ owner, size }) => {
  if (!owner) return <View style={{ width: size, height: size }} />;

  return (
    <Animated.View
      entering={FadeIn.duration(300)}
      style={[
        styles.box,
        { width: size, height: size, backgroundColor: COLORS[owner] + '40' },
      ]}
    >
      <View
        style={[styles.boxInner, { backgroundColor: COLORS[owner] + '60' }]}
      />
    </Animated.View>
  );
});

export default function DotsBoxesGame() {
  const router = useRouter();
  const { theme } = useThemeStore();
  const isDarkMode = theme === 'dark';

  const {
    players,
    currentPlayerIndex,
    horizontalLines,
    verticalLines,
    boxes,
    winner,
    gridSize,
    makeMove,
    resetGame,
    mode,
  } = useDotsBoxesStore();

  const currentPlayer = players[currentPlayerIndex];

  // Calculate sizes
  const BOARD_PADDING = 20;
  const BOARD_SIZE = SCREEN_WIDTH - BOARD_PADDING * 2;
  const DOT_SIZE = 16;
  const CELL_SIZE = (BOARD_SIZE - DOT_SIZE) / gridSize;
  const BOX_SIZE = CELL_SIZE - DOT_SIZE;

  const backgroundColor = isDarkMode ? '#121212ff' : '#f5f5f5';
  const cardBg = isDarkMode ? '#1d1d1dff' : '#ffffff';
  const textColor = isDarkMode ? '#ffffff' : '#121212ff';

  const isAITurn = mode === 'ai' && currentPlayerIndex === 1 && !winner;

  // Render board
  const renderBoard = useMemo(() => {
    const rows = [];
    const LINE_LENGTH = CELL_SIZE - DOT_SIZE;

    for (let row = 0; row <= gridSize; row++) {
      const rowElements = [];

      for (let col = 0; col <= gridSize; col++) {
        // Add dot
        rowElements.push(<Dot key={`dot-${row}-${col}`} size={DOT_SIZE} />);

        // Add horizontal line (except last column)
        if (col < gridSize) {
          rowElements.push(
            <Line
              key={`h-${row}-${col}`}
              isHorizontal={true}
              owner={horizontalLines[row]?.[col] || null}
              onPress={() => makeMove(row, col, true)}
              cellSize={CELL_SIZE}
              dotSize={DOT_SIZE}
              disabled={isAITurn}
            />,
          );
        }
      }

      rows.push(
        <View key={`row-${row}`} style={styles.boardRow}>
          {rowElements}
        </View>,
      );

      // Add vertical lines and boxes row (except last row)
      if (row < gridSize) {
        const middleRowElements = [];

        for (let col = 0; col <= gridSize; col++) {
          // Add vertical line (centered in DOT_SIZE width)
          middleRowElements.push(
            <View
              key={`v-wrapper-${row}-${col}`}
              style={{
                width: DOT_SIZE,
                height: LINE_LENGTH,
                alignItems: 'center',
                justifyContent: 'center',
              }}
            >
              <Line
                key={`v-${row}-${col}`}
                isHorizontal={false}
                owner={verticalLines[row]?.[col] || null}
                onPress={() => makeMove(row, col, false)}
                cellSize={CELL_SIZE}
                dotSize={DOT_SIZE}
                disabled={isAITurn}
              />
            </View>,
          );

          // Add box (except last column)
          if (col < gridSize) {
            middleRowElements.push(
              <Box
                key={`box-${row}-${col}`}
                owner={boxes[row]?.[col] || null}
                size={LINE_LENGTH}
              />,
            );
          }
        }

        rows.push(
          <View key={`middle-${row}`} style={styles.boardRow}>
            {middleRowElements}
          </View>,
        );
      }
    }

    return rows;
  }, [
    gridSize,
    horizontalLines,
    verticalLines,
    boxes,
    CELL_SIZE,
    DOT_SIZE,
    BOX_SIZE,
    isAITurn,
    makeMove,
  ]);

  return (
    <SafeAreaView style={[styles.container, { backgroundColor }]}>
      <View style={styles.header}>
        <TouchableOpacity
          onPress={() => router.back()}
          style={styles.backButton}
        >
          <Ionicons name="arrow-back" size={24} color={textColor} />
        </TouchableOpacity>
        <Text style={[styles.headerTitle, { color: textColor }]}>
          Dots & Boxes
        </Text>
        <TouchableOpacity onPress={resetGame} style={styles.resetButton}>
          <Ionicons name="refresh" size={24} color={textColor} />
        </TouchableOpacity>
      </View>

      {/* Score Board */}
      <View style={[styles.scoreBoard, { backgroundColor: cardBg }]}>
        <View
          style={[
            styles.playerScore,
            currentPlayerIndex === 0 && styles.activePlayer,
          ]}
        >
          <View style={[styles.playerDot, { backgroundColor: COLORS.blue }]} />
          <Text style={[styles.playerName, { color: textColor }]}>
            {players[0].name}
          </Text>
          <Text style={[styles.score, { color: COLORS.blue }]}>
            {players[0].score}
          </Text>
        </View>
        <View style={styles.scoreDivider} />
        <View
          style={[
            styles.playerScore,
            currentPlayerIndex === 1 && styles.activePlayer,
          ]}
        >
          <View style={[styles.playerDot, { backgroundColor: COLORS.red }]} />
          <Text style={[styles.playerName, { color: textColor }]}>
            {players[1].name}
          </Text>
          <Text style={[styles.score, { color: COLORS.red }]}>
            {players[1].score}
          </Text>
        </View>
      </View>

      {/* Turn Indicator */}
      <View
        style={[
          styles.turnIndicator,
          { backgroundColor: COLORS[currentPlayer.color] },
        ]}
      >
        <Text style={styles.turnText}>
          {isAITurn ? 'AI is thinking...' : `${currentPlayer.name}'s Turn`}
        </Text>
      </View>

      {/* Board */}
      <View style={styles.boardWrapper}>
        <View style={[styles.board, { padding: BOARD_PADDING }]}>
          {renderBoard}
        </View>
      </View>

      {/* Winner Overlay */}
      {winner && (
        <Animated.View
          entering={FadeIn.duration(300)}
          style={styles.winnerOverlay}
        >
          <View style={[styles.winnerCard, { backgroundColor: cardBg }]}>
            <Text style={[styles.winnerTitle, { color: textColor }]}>
              {winner === 'draw' ? "It's a Draw!" : 'Winner!'}
            </Text>
            {winner !== 'draw' && (
              <Text style={[styles.winnerName, { color: COLORS[winner] }]}>
                {players.find((p) => p.color === winner)?.name}
              </Text>
            )}
            <Text style={[styles.finalScore, { color: textColor }]}>
              {players[0].score} - {players[1].score}
            </Text>
            <View style={styles.winnerButtons}>
              <TouchableOpacity
                onPress={resetGame}
                style={[styles.winnerButton, { backgroundColor: COLORS.blue }]}
              >
                <Text style={styles.winnerButtonText}>Play Again</Text>
              </TouchableOpacity>
              <TouchableOpacity
                onPress={() => router.back()}
                style={[styles.winnerButton, { backgroundColor: '#6B7280' }]}
              >
                <Text style={styles.winnerButtonText}>Exit</Text>
              </TouchableOpacity>
            </View>
          </View>
        </Animated.View>
      )}
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  container: { flex: 1 },
  header: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingHorizontal: 16,
    paddingVertical: 8,
  },
  backButton: { padding: 8 },
  headerTitle: { fontSize: 20, fontWeight: 'bold' },
  resetButton: { padding: 8 },
  scoreBoard: {
    flexDirection: 'row',
    marginHorizontal: 16,
    marginTop: 8,
    borderRadius: 40,
    padding: 16,
    shadowColor: '#000',
    shadowOffset: { width: 0, height: 2 },
    shadowOpacity: 0.1,
    shadowRadius: 24,
    elevation: 4,
  },
  playerScore: {
    flex: 1,
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
    padding: 8,
    borderRadius: 24,
  },
  activePlayer: { backgroundColor: 'rgba(97, 95, 95, 0.5)' , borderRadius: 24},
  playerDot: { width: 16, height: 16, borderRadius: 8 },
  playerName: { flex: 1, fontSize: 14, fontWeight: '600' },
  score: { fontSize: 24, fontWeight: 'bold' },
  scoreDivider: { width: 1, backgroundColor: '#E5E7EB', marginHorizontal: 8 },
  turnIndicator: {
    alignSelf: 'center',
    paddingVertical: 8,
    paddingHorizontal: 20,
    borderRadius: 24,
    marginTop: 16,
  },
  turnText: { color: '#fff', fontWeight: 'bold', fontSize: 14 },
  boardWrapper: { flex: 1, alignItems: 'center', justifyContent: 'center' },
  board: {
    backgroundColor: '#fff',
    borderRadius: 16,
    shadowColor: '#000',
    shadowOffset: { width: 0, height: 4 },
    shadowOpacity: 0.15,
    shadowRadius: 12,
    elevation: 8,
  },
  boardRow: { flexDirection: 'row', alignItems: 'center' },
  dot: { backgroundColor: COLORS.dot, zIndex: 10 },
  line: { backgroundColor: COLORS.line },
  box: { alignItems: 'center', justifyContent: 'center' },
  boxInner: { width: '60%', height: '60%', borderRadius: 4 },
  winnerOverlay: {
    ...StyleSheet.absoluteFillObject,
    backgroundColor: 'rgba(0,0,0,0.7)',
    alignItems: 'center',
    justifyContent: 'center',
    zIndex: 100,
  },
  winnerCard: {
    width: '80%',
    padding: 24,
    borderRadius: 20,
    alignItems: 'center',
  },
  winnerEmoji: { fontSize: 60, marginBottom: 16 },
  winnerTitle: { fontSize: 28, fontWeight: 'bold', marginBottom: 8 },
  winnerName: { fontSize: 24, fontWeight: '600', marginBottom: 8 },
  finalScore: { fontSize: 32, fontWeight: 'bold', marginBottom: 24 },
  winnerButtons: { flexDirection: 'row', gap: 16 },
  winnerButton: {
    paddingVertical: 12,
    paddingHorizontal: 24,
    borderRadius: 24,
  },
  winnerButtonText: { color: '#fff', fontSize: 16, fontWeight: 'bold' },
});
